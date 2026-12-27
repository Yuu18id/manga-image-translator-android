package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Paint
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextDirection
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

data class LayoutResult(
    val lines: List<String>,
    val fontSize: Float,
    val totalWidth: Float,
    val totalHeight: Float,
    val lineHeights: List<Float>,
    val lineSpacingMultiplier: Float = TextLayoutEngine.LINE_HEIGHT_MULTIPLIER,
    val letterSpacing: Float = 0f,
    val flowMode: TextFlowMode = TextFlowMode.NORMAL,
    val jitterAmount: Float = 0f,
    val jitterSeed: Int = 0,
    val paragraphEndIndices: Set<Int> = emptySet()
)

@Singleton
class TextLayoutEngine @Inject constructor(
    private val fontManager: FontManager
) {
    fun calculateLayout(
        text: String,
        targetWidth: Float,
        targetHeight: Float,
        estimatedOriginalFontSize: Float,
        language: Language?,
        config: RenderConfig,
        isVertical: Boolean,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        importedFontId: String? = null,
        outlineWidthRatio: Float? = null,
        lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
        letterSpacing: Float = 0f,
        useHyphenWrap: Boolean? = null,
        flowMode: TextFlowMode = TextFlowMode.NORMAL,
        jitterAmount: Float = 0f,
        jitterSeed: Int = 0
    ): LayoutResult {
        val safeLineSpacing = TextBlock.clampLineSpacingMultiplier(lineSpacingMultiplier)
        val safeLetterSpacing = TextBlock.clampLetterSpacing(letterSpacing)
        val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(
                emptyList(), 16f, 0f, 0f, emptyList(),
                safeLineSpacing, safeLetterSpacing, flowMode, safeJitter, jitterSeed
            )
        }

        val resolvedLang = language ?: Language.ENG
        val isCJK = language != null && language in CJK_LANGUAGES
        val isVerticalLayout = if (flowMode == TextFlowMode.CASCADE) {
            false
        } else {
            when (config.direction) {
                TextDirection.HORIZONTAL -> false
                TextDirection.VERTICAL -> true
                TextDirection.AUTO -> isCJK && isVertical
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily, importedFontId)
            this.letterSpacing = if (isVerticalLayout || flowMode == TextFlowMode.CASCADE) 0f else safeLetterSpacing
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily, importedFontId)

        // Available area with comfortable padding for speech bubble aesthetics & stroke outline allowance
        val offset = config.fontSizeOffset.toFloat()
        val estimatedEffectiveFontSize = max(12f, estimatedOriginalFontSize + offset)
        val strokeAllowance = computeStrokeAllowance(
            fontSize = estimatedEffectiveFontSize,
            disableFontBorder = config.disableFontBorder,
            outlineWidthRatio = outlineWidthRatio
        )

        // Safe usable area inside dynamically computed bubble bounds
        val maxAvailableWidth = max(targetWidth * 0.94f - strokeAllowance, 25f)
        val maxAvailableHeight = max(targetHeight * 0.92f - strokeAllowance, 25f)

        val minAllowedFontSize = max(11f, if (config.fontSizeMinimum > 0) config.fontSizeMinimum.toFloat() else 12f)

        if (flowMode == TextFlowMode.CASCADE) {
            val minCascade = min((minAllowedFontSize + offset).coerceAtLeast(8f), 10f)
            val maxCascade = min(maxAvailableWidth * 1.15f, maxAvailableHeight * 0.90f).coerceAtLeast(minCascade + 2f)
            val scratch = MangaTextDrawHelper.DrawScratch()
            return searchOptimalCascadeLayout(
                text = cleanText,
                minSize = minCascade,
                maxSize = maxCascade,
                hardMinSize = HARD_MIN_HORIZONTAL_FONT_SIZE,
                maxWidth = maxAvailableWidth,
                maxHeight = maxAvailableHeight,
                lineSpacingMultiplier = safeLineSpacing,
                letterSpacing = safeLetterSpacing,
                jitterAmount = safeJitter,
                jitterSeed = jitterSeed
            ) { fontSize ->
                paint.textSize = fontSize
                val m = MangaTextDrawHelper.computeCascadeMetrics(
                    text = cleanText,
                    textPaint = paint,
                    maxSpanWidth = maxAvailableWidth,
                    lineSpacingMultiplier = safeLineSpacing,
                    letterSpacing = safeLetterSpacing,
                    jitterAmount = safeJitter,
                    jitterSeed = jitterSeed,
                    outlineWidthRatio = outlineWidthRatio,
                    disableFontBorder = config.disableFontBorder,
                    fontFallback = fontFallback,
                    scratch = scratch
                )
                m.totalWidth to m.totalHeight
            }
        }

        val isMangoDisplayFont = isCharacterWrapFont(fontFamily, importedFontId)
        val effectiveCharacterWrapping = !isVerticalLayout && (useHyphenWrap ?: isMangoDisplayFont)
        val maxAllowedFontSize = computeMaxAllowedHorizontalFontSize(
            cleanText = cleanText,
            maxAvailableHeight = maxAvailableHeight,
            estimatedOriginalFontSize = estimatedOriginalFontSize,
            useCharacterWrapping = effectiveCharacterWrapping,
            lineSpacingMultiplier = safeLineSpacing
        )

        val minSize = (minAllowedFontSize + offset).coerceAtLeast(10f)
        val effectiveOffsetForMax = if (isMangoDisplayFont) 0f else offset
        val maxSize = (maxAllowedFontSize + effectiveOffsetForMax).coerceAtLeast(minSize + 2f)

        return if (isVerticalLayout) {
            layoutVertical(
                text = cleanText,
                paint = paint,
                minSize = minSize,
                maxSize = maxSize,
                maxWidth = maxAvailableWidth,
                maxHeight = maxAvailableHeight,
                fontFallback = fontFallback,
                lineSpacingMultiplier = safeLineSpacing,
                letterSpacing = safeLetterSpacing,
                flowMode = flowMode,
                jitterAmount = safeJitter,
                jitterSeed = jitterSeed
            )
        } else {
            layoutHorizontalBinarySearch(
                text = cleanText,
                paint = paint,
                minSize = minSize,
                maxSize = maxSize,
                maxWidth = maxAvailableWidth,
                maxHeight = maxAvailableHeight,
                fontFallback = fontFallback,
                useCharacterWrapping = effectiveCharacterWrapping,
                lineSpacingMultiplier = safeLineSpacing,
                letterSpacing = safeLetterSpacing,
                flowMode = flowMode,
                jitterAmount = safeJitter,
                jitterSeed = jitterSeed
            )
        }
    }

    fun layoutWithFontSize(
        text: String,
        targetWidth: Float,
        targetHeight: Float,
        fontSize: Float,
        language: Language?,
        config: RenderConfig,
        isVertical: Boolean,
        fontStyle: CustomFontStyle = CustomFontStyle.NORMAL,
        fontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        importedFontId: String? = null,
        outlineWidthRatio: Float? = null,
        lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
        letterSpacing: Float = 0f,
        useHyphenWrap: Boolean? = null,
        flowMode: TextFlowMode = TextFlowMode.NORMAL,
        jitterAmount: Float = 0f,
        jitterSeed: Int = 0
    ): LayoutResult {
        val safeLineSpacing = TextBlock.clampLineSpacingMultiplier(lineSpacingMultiplier)
        val safeLetterSpacing = TextBlock.clampLetterSpacing(letterSpacing)
        val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(
                emptyList(), fontSize, 0f, 0f, emptyList(),
                safeLineSpacing, safeLetterSpacing, flowMode, safeJitter, jitterSeed
            )
        }

        val resolvedLang = language ?: Language.ENG
        val isCJK = language != null && language in CJK_LANGUAGES
        val isVerticalLayout = if (flowMode == TextFlowMode.CASCADE) {
            false
        } else {
            when (config.direction) {
                TextDirection.HORIZONTAL -> false
                TextDirection.VERTICAL -> true
                TextDirection.AUTO -> isCJK && isVertical
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily, importedFontId)
            textSize = fontSize
            this.letterSpacing = if (isVerticalLayout || flowMode == TextFlowMode.CASCADE) 0f else safeLetterSpacing
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily, importedFontId)

        val strokeAllowance = computeStrokeAllowance(
            fontSize = fontSize,
            disableFontBorder = config.disableFontBorder,
            outlineWidthRatio = outlineWidthRatio
        )
        val maxAvailableWidth = max(targetWidth - strokeAllowance, 25f)
        val maxAvailableHeight = max(targetHeight - strokeAllowance, 25f)

        return when {
            flowMode == TextFlowMode.CASCADE -> {
                val m = MangaTextDrawHelper.computeCascadeMetrics(
                    text = cleanText,
                    textPaint = paint,
                    maxSpanWidth = maxAvailableWidth,
                    lineSpacingMultiplier = safeLineSpacing,
                    letterSpacing = safeLetterSpacing,
                    jitterAmount = safeJitter,
                    jitterSeed = jitterSeed,
                    outlineWidthRatio = outlineWidthRatio,
                    disableFontBorder = config.disableFontBorder,
                    fontFallback = fontFallback
                )
                LayoutResult(
                    lines = listOf(cleanText),
                    fontSize = fontSize,
                    totalWidth = m.totalWidth,
                    totalHeight = m.totalHeight,
                    lineHeights = listOf(m.totalHeight),
                    lineSpacingMultiplier = safeLineSpacing,
                    letterSpacing = safeLetterSpacing,
                    flowMode = TextFlowMode.CASCADE,
                    jitterAmount = safeJitter,
                    jitterSeed = jitterSeed
                )
            }
            isVerticalLayout -> {
                val charStepMultiplier = computeVerticalCharStepMultiplier(safeLetterSpacing)
                val columnGapMultiplier = 1.25f * (safeLineSpacing / LINE_HEIGHT_MULTIPLIER)
                val lines = wrapVertical(cleanText, paint, maxAvailableHeight, charStepMultiplier, fontFallback)
                var totalW = 0f
                var totalH = 0f
                for (line in lines) {
                    val lineWidth = MangaTextDrawHelper.measureVerticalMaxWidth(line, paint, fontFallback)
                    val lineHeight = estimateVerticalLineHeight(line, fontSize, charStepMultiplier, fontFallback)
                    totalW += lineWidth * columnGapMultiplier
                    totalH = max(totalH, lineHeight)
                }
                val lineHeights = List(lines.size) { fontSize * charStepMultiplier }
                LayoutResult(
                    lines, fontSize, totalW, totalH, lineHeights,
                    safeLineSpacing, safeLetterSpacing, flowMode, safeJitter, jitterSeed
                )
            }
            else -> {
                val effectiveCharacterWrapping = resolveEffectiveHyphenWrap(useHyphenWrap, fontFamily, importedFontId)
                val paragraphEnds = LinkedHashSet<Int>()
                val lines = wrapHorizontalBalanced(cleanText, paint, maxAvailableWidth, fontFallback, effectiveCharacterWrapping, paragraphEnds)
                val lineSpacing = fontSize * safeLineSpacing
                val totalH = lines.size * lineSpacing
                val totalW = lines.maxOfOrNull { MangaTextDrawHelper.measureLineWidth(it, paint, fontFallback) } ?: 0f
                val lineHeights = List(lines.size) { lineSpacing }
                LayoutResult(
                    lines, fontSize, totalW, totalH, lineHeights,
                    safeLineSpacing, safeLetterSpacing, flowMode, safeJitter, jitterSeed,
                    paragraphEnds
                )
            }
        }
    }

    private fun layoutHorizontalBinarySearch(
        text: String,
        paint: Paint,
        minSize: Float,
        maxSize: Float,
        maxWidth: Float,
        maxHeight: Float,
        fontFallback: TextFontFallback? = null,
        useCharacterWrapping: Boolean = false,
        lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
        letterSpacing: Float = 0f,
        flowMode: TextFlowMode = TextFlowMode.NORMAL,
        jitterAmount: Float = 0f,
        jitterSeed: Int = 0
    ): LayoutResult {
        return searchOptimalHorizontalLayout(
            text = text,
            minSize = minSize,
            maxSize = maxSize,
            hardMinSize = min(minSize, HARD_MIN_HORIZONTAL_FONT_SIZE),
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            useCharacterWrapping = useCharacterWrapping,
            lineSpacingMultiplier = lineSpacingMultiplier,
            letterSpacing = letterSpacing,
            flowMode = flowMode,
            jitterAmount = jitterAmount,
            jitterSeed = jitterSeed
        ) { line, fontSize ->
            paint.textSize = fontSize
            MangaTextDrawHelper.measureLineWidth(line, paint, fontFallback)
        }
    }

    private fun wrapHorizontalBalanced(
        text: String,
        paint: Paint,
        maxSpan: Float,
        fontFallback: TextFontFallback? = null,
        useCharacterWrapping: Boolean = false,
        outParagraphEnds: MutableSet<Int>? = null
    ): List<String> {
        if (useCharacterWrapping) {
            return wrapPreparedCharacterLines(splitExplicitLines(text), text, maxSpan, outParagraphEnds) { line ->
                MangaTextDrawHelper.measureLineWidth(line, paint, fontFallback)
            }
        }
        return wrapPreparedHorizontalLines(preparseParagraphs(text), text, maxSpan, outParagraphEnds) { line ->
            MangaTextDrawHelper.measureLineWidth(line, paint, fontFallback)
        }
    }

    private fun layoutVertical(
        text: String,
        paint: Paint,
        minSize: Float,
        maxSize: Float,
        maxWidth: Float,
        maxHeight: Float,
        fontFallback: TextFontFallback? = null,
        lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
        letterSpacing: Float = 0f,
        flowMode: TextFlowMode = TextFlowMode.NORMAL,
        jitterAmount: Float = 0f,
        jitterSeed: Int = 0
    ): LayoutResult {
        val charStepMultiplier = computeVerticalCharStepMultiplier(letterSpacing)
        val columnGapMultiplier = 1.25f * (lineSpacingMultiplier / LINE_HEIGHT_MULTIPLIER)
        var currentSize = maxSize
        var bestSize = minSize
        var bestLines = listOf(text)
        var bestTotalWidth = 0f
        var bestTotalHeight = 0f

        while (currentSize >= minSize) {
            paint.textSize = currentSize
            val lines = wrapVertical(text, paint, maxHeight, charStepMultiplier, fontFallback)

            var totalW = 0f
            var totalH = 0f
            for (line in lines) {
                val lineWidth = MangaTextDrawHelper.measureVerticalMaxWidth(line, paint, fontFallback)
                val lineHeight = estimateVerticalLineHeight(line, currentSize, charStepMultiplier, fontFallback)
                totalW += lineWidth * columnGapMultiplier
                totalH = max(totalH, lineHeight)
            }

            bestSize = currentSize
            bestLines = lines
            bestTotalWidth = totalW
            bestTotalHeight = totalH

            if (totalW <= maxWidth && totalH <= maxHeight) {
                break
            }
            currentSize -= 1.5f
        }

        val lineHeights = List(bestLines.size) { bestSize * charStepMultiplier }
        return LayoutResult(
            bestLines, bestSize, bestTotalWidth, bestTotalHeight, lineHeights,
            lineSpacingMultiplier, letterSpacing, flowMode, jitterAmount, jitterSeed
        )
    }

    private fun wrapVertical(
        text: String,
        paint: Paint,
        maxHeight: Float,
        charStepMultiplier: Float = 1.15f,
        fontFallback: TextFontFallback? = null
    ): List<String> = wrapVerticalLines(text, paint.textSize, maxHeight, charStepMultiplier, fontFallback)

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
        private const val HARD_MIN_HORIZONTAL_FONT_SIZE = 6.0f
        internal const val LINE_HEIGHT_MULTIPLIER = TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER

        internal fun computeStrokeAllowance(
            fontSize: Float,
            disableFontBorder: Boolean,
            outlineWidthRatio: Float? = null
        ): Float {
            if (disableFontBorder) return 0f
            if (outlineWidthRatio == null) {
                return max(3.5f, fontSize * 0.20f)
            }
            return max(2.5f, TextBlock.computeEffectiveStrokeWidth(fontSize, outlineWidthRatio) * 0.72f)
        }

        internal fun computeVerticalCharStepMultiplier(letterSpacing: Float): Float {
            val safe = TextBlock.clampLetterSpacing(letterSpacing)
            return (1.15f + safe * 1.4f).coerceIn(0.85f, 1.85f)
        }

        internal fun estimateVerticalLineHeight(
            line: String,
            baseFontSize: Float,
            charStepMultiplier: Float,
            fontFallback: TextFontFallback? = null
        ): Float {
            var height = 0f
            var idx = 0
            while (idx < line.length) {
                val cp = Character.codePointAt(line, idx)
                val charSize = if (fontFallback != null &&
                    MangaTextDrawHelper.shouldUseFallbackForCluster(
                        cp,
                        fontFallback.primaryCoverage,
                        fontFallback.fallbackCoverage
                    )
                ) {
                    fontFallback.resolveFallbackTextSize(baseFontSize)
                } else {
                    baseFontSize
                }
                height += charSize * charStepMultiplier
                idx += Character.charCount(cp)
            }
            return height
        }

        internal fun wrapVerticalLines(
            text: String,
            baseFontSize: Float,
            maxHeight: Float,
            charStepMultiplier: Float = 1.15f,
            fontFallback: TextFontFallback? = null
        ): List<String> {
            val lines = mutableListOf<String>()
            var currentLine = StringBuilder()
            var currentHeight = 0f

            var idx = 0
            while (idx < text.length) {
                val cp = Character.codePointAt(text, idx)
                val charCount = Character.charCount(cp)
                if (cp == '\n'.code) {
                    if (currentLine.isNotEmpty()) {
                        lines.add(currentLine.toString())
                        currentLine = StringBuilder()
                        currentHeight = 0f
                    }
                    idx += charCount
                    continue
                }

                val charSize = if (fontFallback != null &&
                    MangaTextDrawHelper.shouldUseFallbackForCluster(
                        cp,
                        fontFallback.primaryCoverage,
                        fontFallback.fallbackCoverage
                    )
                ) {
                    fontFallback.resolveFallbackTextSize(baseFontSize)
                } else {
                    baseFontSize
                }
                val charHeight = charSize * charStepMultiplier

                if (currentHeight + charHeight > maxHeight && currentLine.isNotEmpty()) {
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder().apply { append(text, idx, idx + charCount) }
                    currentHeight = charHeight
                } else {
                    currentLine.append(text, idx, idx + charCount)
                    currentHeight += charHeight
                }
                idx += charCount
            }
            if (currentLine.isNotEmpty()) {
                lines.add(currentLine.toString())
            }

            return if (lines.isEmpty()) listOf(text) else lines
        }

        internal fun resolveEffectiveHyphenWrap(
            customHyphenWrap: Boolean?,
            fontFamily: CustomFontFamily,
            importedFontId: String? = null
        ): Boolean = customHyphenWrap ?: isCharacterWrapFont(fontFamily, importedFontId)

        private class PreparsedWord(
            val word: String,
            val spacedWord: String,
            val isCjk: Boolean
        )

        private fun preparseParagraphs(text: String): List<List<PreparsedWord>> {
            val rawParagraphs = text.split("\n")
            val result = ArrayList<List<PreparsedWord>>(rawParagraphs.size)
            for (paragraph in rawParagraphs) {
                val words = paragraph.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
                if (words.isEmpty()) continue
                val prepared = ArrayList<PreparsedWord>(words.size)
                for (w in words) {
                    prepared.add(PreparsedWord(word = w, spacedWord = " $w", isCjk = containsCjkScript(w)))
                }
                result.add(prepared)
            }
            return result
        }

        internal fun isCharacterWrapFont(
            fontFamily: CustomFontFamily,
            importedFontId: String? = null
        ): Boolean = CustomFontFamily.usesCharacterWrapByDefault(fontFamily, importedFontId)

        /**
         * Splits [text] strictly on explicit newline characters (`\n`), dropping blank lines.
         */
        internal fun splitExplicitLines(text: String): List<String> {
            val lines = text.split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            return if (lines.isEmpty()) listOf(text) else lines
        }

        internal fun computeMaxAllowedHorizontalFontSize(
            cleanText: String,
            maxAvailableHeight: Float,
            estimatedOriginalFontSize: Float,
            useCharacterWrapping: Boolean,
            lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER
        ): Float {
            val safeSpacing = TextBlock.clampLineSpacingMultiplier(lineSpacingMultiplier)
            if (useCharacterWrapping) {
                // Allow character-wrapped display fonts (e.g. Mango) to scale freely to the box dimensions
                val lineCount = splitExplicitLines(cleanText).size.coerceAtLeast(1)
                return maxAvailableHeight / (lineCount * safeSpacing)
            }
            // Dynamic maximum font size allows roomy dialogue balloons to stay neatly proportioned
            val words = cleanText.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
            return when {
                words.size <= 2 -> min(maxAvailableHeight * 0.50f, max(36f, estimatedOriginalFontSize * 1.50f))
                words.size <= 5 -> min(maxAvailableHeight * 0.40f, max(30f, estimatedOriginalFontSize * 1.30f))
                words.size <= 10 -> min(maxAvailableHeight * 0.32f, max(26f, estimatedOriginalFontSize * 1.15f))
                else -> min(maxAvailableHeight * 0.28f, max(23f, estimatedOriginalFontSize * 1.05f))
            }
        }

        internal fun containsCjkCodePoint(codePoint: Int): Boolean {
            return codePoint in 0x3040..0x30FF || // Hiragana & Katakana
                codePoint in 0x3400..0x4DBF || // CJK Extension A
                codePoint in 0x4E00..0x9FFF || // CJK Unified Ideographs
                codePoint in 0xF900..0xFAFF || // CJK Compatibility Ideographs
                codePoint in 0xAC00..0xD7AF || // Hangul Syllables
                codePoint in 0x1100..0x11FF    // Hangul Jamo
        }

        internal fun containsCjkScript(token: String): Boolean {
            for (ch in token) {
                if (containsCjkCodePoint(ch.code)) {
                    return true
                }
            }
            return false
        }

        private fun isCombiningMarkCp(codePoint: Int): Boolean {
            val type = Character.getType(codePoint)
            return type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
        }

        private fun splitCodePointUnits(text: String): List<String> {
            if (text.isEmpty()) return emptyList()
            val units = ArrayList<String>(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                var end = i + Character.charCount(cp)
                while (end < text.length) {
                    val nextCp = text.codePointAt(end)
                    if (!isCombiningMarkCp(nextCp)) break
                    end += Character.charCount(nextCp)
                }
                units.add(text.substring(i, end))
                i = end
            }
            return units
        }

        private fun isBlankUnit(unit: String): Boolean {
            if (unit.isEmpty()) return true
            val cp = unit.codePointAt(0)
            return Character.isWhitespace(cp)
        }

        private fun isDashUnit(unit: String): Boolean {
            return unit == "-" || unit == "\u2010" || unit == "\u2013" || unit == "\u2014"
        }

        private fun isHyphenatableWordUnit(unit: String): Boolean {
            if (unit.isEmpty()) return false
            val cp = unit.codePointAt(0)
            return !containsCjkCodePoint(cp) && Character.isLetterOrDigit(cp)
        }

        private fun joinUnits(units: List<String>, start: Int, end: Int, out: StringBuilder): String {
            out.setLength(0)
            for (i in start until end) {
                out.append(units[i])
            }
            return out.toString()
        }

        /**
         * Finds the largest font size where every non-CJK word stays intact without overflowing
         * [maxWidth] x [maxHeight]. If [minSize] is still too large for a narrow bubble, retries
         * smoothly down to [hardMinSize] before finally keeping every word unbroken on its own line.
         */
        internal fun searchOptimalHorizontalLayout(
            text: String,
            minSize: Float,
            maxSize: Float,
            hardMinSize: Float = min(minSize, HARD_MIN_HORIZONTAL_FONT_SIZE),
            maxWidth: Float,
            maxHeight: Float,
            useCharacterWrapping: Boolean = false,
            lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
            letterSpacing: Float = 0f,
            flowMode: TextFlowMode = TextFlowMode.NORMAL,
            jitterAmount: Float = 0f,
            jitterSeed: Int = 0,
            measureAtFontSize: (line: String, fontSize: Float) -> Float
        ): LayoutResult {
            val safeLineSpacing = TextBlock.clampLineSpacingMultiplier(lineSpacingMultiplier)
            val safeLetterSpacing = TextBlock.clampLetterSpacing(letterSpacing)
            val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
            val allowedMaxWidth = maxWidth * 1.05f
            val preparedExplicitLines = if (useCharacterWrapping) splitExplicitLines(text) else null
            val preparedParagraphs = if (useCharacterWrapping) null else preparseParagraphs(text)

            fun evaluateAt(size: Float): LayoutResult {
                val paragraphEnds = LinkedHashSet<Int>()
                val wrapped = if (useCharacterWrapping) {
                    wrapPreparedCharacterLines(preparedExplicitLines!!, text, maxWidth, paragraphEnds) { line ->
                        measureAtFontSize(line, size)
                    }
                } else {
                    wrapPreparedHorizontalLines(preparedParagraphs!!, text, maxWidth, paragraphEnds) { line ->
                        measureAtFontSize(line, size)
                    }
                }
                val lineSpacing = size * safeLineSpacing
                val totalH = wrapped.size * lineSpacing
                val totalW = wrapped.maxOfOrNull { measureAtFontSize(it, size) } ?: 0f
                return LayoutResult(
                    wrapped, size, totalW, totalH, List(wrapped.size) { lineSpacing },
                    safeLineSpacing, safeLetterSpacing, flowMode, safeJitter, jitterSeed,
                    paragraphEnds
                )
            }

            fun fitsLimits(candidate: LayoutResult): Boolean {
                val s = candidate.fontSize
                val extraW = s * (safeJitter * 0.20f)
                val extraH = s * (safeJitter * 0.22f + when (flowMode) {
                    TextFlowMode.ARCH -> 0.42f
                    TextFlowMode.WAVE -> 0.34f
                    else -> 0f
                })
                return (candidate.totalWidth + extraW) <= allowedMaxWidth &&
                    (candidate.totalHeight + extraH) <= maxHeight
            }

            return runFontSizeBinarySearch(
                minSize = minSize,
                maxSize = maxSize,
                hardMinSize = hardMinSize,
                evaluateAt = ::evaluateAt,
                fitsLimits = ::fitsLimits
            )
        }

        private inline fun searchLayoutRange(
            lowInit: Float,
            highInit: Float,
            crossinline evaluateAt: (Float) -> LayoutResult,
            crossinline fitsLimits: (LayoutResult) -> Boolean
        ): LayoutResult? {
            if (highInit < lowInit) return null
            var low = lowInit
            var high = highInit
            var best: LayoutResult? = null
            var iterations = 0
            while (high - low >= 0.4f && iterations < 16) {
                iterations++
                val mid = (low + high) * 0.5f
                val candidate = evaluateAt(mid)
                if (fitsLimits(candidate)) {
                    best = candidate
                    low = mid
                } else {
                    high = mid
                }
            }
            if (best == null) {
                val atLow = evaluateAt(lowInit)
                if (fitsLimits(atLow)) {
                    best = atLow
                }
            }
            return best
        }

        private inline fun runFontSizeBinarySearch(
            minSize: Float,
            maxSize: Float,
            hardMinSize: Float,
            crossinline evaluateAt: (Float) -> LayoutResult,
            crossinline fitsLimits: (LayoutResult) -> Boolean
        ): LayoutResult {
            searchLayoutRange(minSize, maxSize, evaluateAt, fitsLimits)?.let { return it }

            val effectiveHardMin = hardMinSize.coerceAtMost(minSize)
            if (effectiveHardMin < minSize) {
                searchLayoutRange(effectiveHardMin, minSize, evaluateAt, fitsLimits)?.let { return it }
            }

            return evaluateAt(effectiveHardMin)
        }

        internal fun searchOptimalCascadeLayout(
            text: String,
            minSize: Float,
            maxSize: Float,
            hardMinSize: Float = HARD_MIN_HORIZONTAL_FONT_SIZE,
            maxWidth: Float,
            maxHeight: Float,
            lineSpacingMultiplier: Float = LINE_HEIGHT_MULTIPLIER,
            letterSpacing: Float = 0f,
            jitterAmount: Float = 0f,
            jitterSeed: Int = 0,
            measureCascadeAtSize: (fontSize: Float) -> Pair<Float, Float>
        ): LayoutResult {
            val safeLineSpacing = TextBlock.clampLineSpacingMultiplier(lineSpacingMultiplier)
            val safeLetterSpacing = TextBlock.clampLetterSpacing(letterSpacing)
            val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
            val allowedMaxWidth = maxWidth * 1.04f
            val allowedMaxHeight = maxHeight * 1.02f

            fun evaluateAt(size: Float): LayoutResult {
                val (totalW, totalH) = measureCascadeAtSize(size)
                return LayoutResult(
                    lines = listOf(text),
                    fontSize = size,
                    totalWidth = totalW,
                    totalHeight = totalH,
                    lineHeights = listOf(totalH),
                    lineSpacingMultiplier = safeLineSpacing,
                    letterSpacing = safeLetterSpacing,
                    flowMode = TextFlowMode.CASCADE,
                    jitterAmount = safeJitter,
                    jitterSeed = jitterSeed
                )
            }

            fun fitsLimits(candidate: LayoutResult): Boolean {
                val fitW = candidate.totalWidth * (1f + safeJitter * 0.14f)
                val fitH = candidate.totalHeight * (1f + safeJitter * 0.08f)
                return fitW <= allowedMaxWidth && fitH <= allowedMaxHeight
            }

            return runFontSizeBinarySearch(
                minSize = minSize,
                maxSize = maxSize,
                hardMinSize = hardMinSize,
                evaluateAt = ::evaluateAt,
                fitsLimits = ::fitsLimits
            )
        }

        /**
         * Character-wraps [text] within [maxSpan], breaking words across lines when needed and
         * appending a hyphen (`-`) to split non-CJK word segments while keeping clean space breaks,
         * trailing punctuation, and explicit `\n` line breaks intact.
         */
        internal fun wrapCharacterLines(
            text: String,
            maxSpan: Float,
            measureWidth: (String) -> Float
        ): List<String> {
            return wrapPreparedCharacterLines(splitExplicitLines(text), text, maxSpan, null, measureWidth)
        }

        private fun wrapPreparedCharacterLines(
            paragraphs: List<String>,
            originalText: String,
            maxSpan: Float,
            outParagraphEnds: MutableSet<Int>? = null,
            measureWidth: (String) -> Float
        ): List<String> {
            val lines = mutableListOf<String>()
            val scratch = StringBuilder()

            for (paragraph in paragraphs) {
                val prevLineCount = lines.size
                val units = splitCodePointUnits(paragraph)
                var start = 0
                while (start < units.size) {
                    while (start < units.size && isBlankUnit(units[start])) {
                        start++
                    }
                    if (start >= units.size) break

                    scratch.setLength(0)
                    scratch.append(units[start])
                    var fitEnd = start + 1
                    while (fitEnd < units.size) {
                        val unit = units[fitEnd]
                        val prevLen = scratch.length
                        scratch.append(unit)
                        if (measureWidth(scratch.toString()) > maxSpan) {
                            scratch.setLength(prevLen)
                            break
                        }
                        fitEnd++
                    }

                    if (fitEnd >= units.size) {
                        val trailing = joinUnits(units, start, units.size, scratch).trimEnd()
                        if (trailing.isNotEmpty()) {
                            lines.add(trailing)
                        }
                        break
                    }

                    val leftUnit = units[fitEnd - 1]
                    val rightUnit = units[fitEnd]
                    val isCjkBoundary = containsCjkCodePoint(leftUnit.codePointAt(0)) ||
                        containsCjkCodePoint(rightUnit.codePointAt(0))
                    val isCleanWordBoundary = isBlankUnit(leftUnit) || isBlankUnit(rightUnit) || isCjkBoundary

                    if (isCleanWordBoundary) {
                        val completed = joinUnits(units, start, fitEnd, scratch).trimEnd()
                        if (completed.isNotEmpty()) {
                            lines.add(completed)
                        }
                        start = fitEnd
                        continue
                    }

                    // Mid-token split: locate contiguous token bounds around fitEnd
                    var wordStart = fitEnd - 1
                    while (wordStart > start && !isBlankUnit(units[wordStart - 1])) {
                        wordStart--
                    }

                    if (fitEnd - 1 > wordStart && isDashUnit(leftUnit) && isHyphenatableWordUnit(rightUnit)) {
                        val completed = joinUnits(units, start, fitEnd, scratch).trimEnd()
                        if (completed.isNotEmpty()) {
                            lines.add(completed)
                        }
                        start = fitEnd
                        continue
                    }

                    var chosenCut = -1
                    var useHyphenAtCut = false
                    for (cut in fitEnd downTo (wordStart + 1)) {
                        val prev = units[cut - 1]
                        val next = units[cut]
                        if (cut < fitEnd && cut - 1 > wordStart && isDashUnit(prev)) {
                            val prefix = joinUnits(units, start, cut, scratch)
                            if (measureWidth(prefix) <= maxSpan) {
                                chosenCut = cut
                                useHyphenAtCut = false
                                break
                            }
                        }
                        if (isHyphenatableWordUnit(prev) && isHyphenatableWordUnit(next)) {
                            val prefix = joinUnits(units, start, cut, scratch)
                            val withHyphen = "$prefix-"
                            if (measureWidth(withHyphen) <= maxSpan) {
                                chosenCut = cut
                                useHyphenAtCut = true
                                break
                            }
                        }
                    }

                    when {
                        chosenCut > wordStart -> {
                            val prefix = joinUnits(units, start, chosenCut, scratch)
                            lines.add(if (useHyphenAtCut) "$prefix-" else prefix)
                            start = chosenCut
                        }
                        wordStart > start -> {
                            // No hyphenated fragment fit inside the remaining tail on this line:
                            // cleanly wrap at the space before the broken word with no hyphen.
                            val completed = joinUnits(units, start, wordStart, scratch).trimEnd()
                            if (completed.isNotEmpty()) {
                                lines.add(completed)
                            }
                            start = wordStart
                        }
                        else -> {
                            // Degenerate narrow box or punctuation-only cut: emit without hyphen.
                            val completed = joinUnits(units, start, fitEnd, scratch).trimEnd()
                            if (completed.isNotEmpty()) {
                                lines.add(completed)
                            }
                            start = fitEnd
                        }
                    }
                }
                if (outParagraphEnds != null && lines.size > prevLineCount) {
                    outParagraphEnds.add(lines.lastIndex)
                }
            }

            return if (lines.isEmpty()) listOf(originalText) else lines
        }

        /**
         * Word-wraps [text] within [maxSpan]. Keeps non-CJK words intact on a single line so words
         * are never split letter-by-letter, while allowing character-level wrapping only for
         * spaceless CJK runs exceeding [maxSpan].
         */
        internal fun wrapHorizontalLines(
            text: String,
            maxSpan: Float,
            measureWidth: (String) -> Float
        ): List<String> {
            return wrapPreparedHorizontalLines(preparseParagraphs(text), text, maxSpan, null, measureWidth)
        }

        private fun wrapPreparedHorizontalLines(
            paragraphs: List<List<PreparsedWord>>,
            originalText: String,
            maxSpan: Float,
            outParagraphEnds: MutableSet<Int>? = null,
            measureWidth: (String) -> Float
        ): List<String> {
            val lines = ArrayList<String>(4)

            for (words in paragraphs) {
                val prevLineCount = lines.size
                var currentLine = StringBuilder()
                var currentSpan = 0f

                for (entry in words) {
                    val word = entry.word
                    val wordWidth = measureWidth(word)
                    if (wordWidth > maxSpan) {
                        if (currentLine.isNotEmpty()) {
                            lines.add(currentLine.toString())
                            currentLine = StringBuilder()
                            currentSpan = 0f
                        }
                        if (entry.isCjk) {
                            appendWrappedLongToken(word, maxSpan, measureWidth, lines, currentLine)
                            currentSpan = if (currentLine.isNotEmpty()) measureWidth(currentLine.toString()) else 0f
                        } else {
                            lines.add(word)
                        }
                        continue
                    }

                    val wordWithSpace = if (currentLine.isEmpty()) word else entry.spacedWord
                    val wordSpan = if (currentLine.isEmpty()) wordWidth else measureWidth(wordWithSpace)

                    if (currentSpan + wordSpan > maxSpan && currentLine.isNotEmpty()) {
                        lines.add(currentLine.toString())
                        currentLine = StringBuilder(word)
                        currentSpan = wordWidth
                    } else {
                        currentLine.append(wordWithSpace)
                        currentSpan += wordSpan
                    }
                }
                if (currentLine.isNotEmpty()) {
                    lines.add(currentLine.toString())
                }
                if (outParagraphEnds != null && lines.size > prevLineCount) {
                    outParagraphEnds.add(lines.lastIndex)
                }
            }

            // Balance orphan words (if last line has only 1 word and previous line has >= 3 words)
            if (lines.size >= 2 && (outParagraphEnds == null || (lines.size - 2) !in outParagraphEnds)) {
                val lastLine = lines[lines.size - 1]
                val prevLine = lines[lines.size - 2]
                if (lastLine.indexOf(' ') < 0) {
                    val lastSpaceIdx = prevLine.lastIndexOf(' ')
                    if (lastSpaceIdx > 0 && prevLine.lastIndexOf(' ', lastSpaceIdx - 1) >= 0) {
                        val movedWord = prevLine.substring(lastSpaceIdx + 1)
                        val newPrev = prevLine.substring(0, lastSpaceIdx)
                        val newLast = "$movedWord $lastLine"
                        if (measureWidth(newLast) <= maxSpan) {
                            lines[lines.size - 2] = newPrev
                            lines[lines.size - 1] = newLast
                        }
                    }
                }
            }

            return if (lines.isEmpty()) listOf(originalText) else lines
        }

        private fun appendWrappedLongToken(
            token: String,
            maxSpan: Float,
            measureWidth: (String) -> Float,
            completedLines: MutableList<String>,
            activeBuffer: StringBuilder
        ) {
            var idx = 0
            while (idx < token.length) {
                val cp = Character.codePointAt(token, idx)
                val charCount = Character.charCount(cp)
                val prevLen = activeBuffer.length
                activeBuffer.append(token, idx, idx + charCount)
                if (measureWidth(activeBuffer.toString()) > maxSpan && prevLen > 0) {
                    activeBuffer.setLength(prevLen)
                    completedLines.add(activeBuffer.toString())
                    activeBuffer.setLength(0)
                    activeBuffer.append(token, idx, idx + charCount)
                }
                idx += charCount
            }
        }
    }
}
