package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Paint
import android.graphics.Rect
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextDirection
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

data class LayoutResult(
    val lines: List<String>,
    val fontSize: Float,
    val totalWidth: Float,
    val totalHeight: Float,
    val lineHeights: List<Float>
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
        fontFamily: com.yuu18id.mangatranslator.domain.model.CustomFontFamily = com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS
    ): LayoutResult {
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(emptyList(), 16f, 0f, 0f, emptyList())
        }

        val resolvedLang = language ?: Language.ENG
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily)
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily)

        val isCJK = language in listOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
        val isVerticalLayout = when (config.direction) {
            TextDirection.HORIZONTAL -> false
            TextDirection.VERTICAL -> true
            TextDirection.AUTO -> isCJK && isVertical
        }

        // Available area with comfortable padding for speech bubble aesthetics & stroke outline allowance
        val offset = config.fontSizeOffset.toFloat()
        val estimatedEffectiveFontSize = max(12f, estimatedOriginalFontSize + offset)
        val strokeAllowance = if (config.disableFontBorder) 0f else max(3.5f, estimatedEffectiveFontSize * 0.20f)

        // Safe usable area inside dynamically computed bubble bounds
        val maxAvailableWidth = max(targetWidth * 0.94f - strokeAllowance, 25f)
        val maxAvailableHeight = max(targetHeight * 0.92f - strokeAllowance, 25f)

        val minAllowedFontSize = max(11f, if (config.fontSizeMinimum > 0) config.fontSizeMinimum.toFloat() else 12f)

        // Dynamic maximum font size allows roomy balloons to stay neatly proportioned
        val words = cleanText.split(Regex("\\s+")).filter { it.isNotBlank() }
        val maxAllowedFontSize = when {
            words.size <= 2 -> min(maxAvailableHeight * 0.50f, max(36f, estimatedOriginalFontSize * 1.50f))
            words.size <= 5 -> min(maxAvailableHeight * 0.40f, max(30f, estimatedOriginalFontSize * 1.30f))
            words.size <= 10 -> min(maxAvailableHeight * 0.32f, max(26f, estimatedOriginalFontSize * 1.15f))
            else -> min(maxAvailableHeight * 0.28f, max(23f, estimatedOriginalFontSize * 1.05f))
        }

        val minSize = (minAllowedFontSize + offset).coerceAtLeast(10f)
        val maxSize = (maxAllowedFontSize + offset).coerceAtLeast(minSize + 2f)

        return if (isVerticalLayout) {
            layoutVertical(cleanText, paint, minSize, maxSize, maxAvailableWidth, maxAvailableHeight, fontFallback)
        } else {
            layoutHorizontalBinarySearch(cleanText, paint, minSize, maxSize, maxAvailableWidth, maxAvailableHeight, fontFallback)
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
        fontFamily: com.yuu18id.mangatranslator.domain.model.CustomFontFamily = com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS
    ): LayoutResult {
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(emptyList(), fontSize, 0f, 0f, emptyList())
        }

        val resolvedLang = language ?: Language.ENG
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily)
            textSize = fontSize
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily)

        val isCJK = language in listOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
        val isVerticalLayout = when (config.direction) {
            TextDirection.HORIZONTAL -> false
            TextDirection.VERTICAL -> true
            TextDirection.AUTO -> isCJK && isVertical
        }

        val strokeAllowance = if (config.disableFontBorder) 0f else max(3.5f, fontSize * 0.20f)
        val maxAvailableWidth = max(targetWidth - strokeAllowance, 25f)
        val maxAvailableHeight = max(targetHeight - strokeAllowance, 25f)

        return if (isVerticalLayout) {
            val lines = wrapVertical(cleanText, paint, maxAvailableHeight)
            var totalW = 0f
            var totalH = 0f
            for (line in lines) {
                val lineWidth = MangaTextDrawHelper.measureVerticalMaxWidth(line, paint, fontFallback)
                val lineHeight = line.codePointCount(0, line.length) * fontSize * 1.15f
                totalW += lineWidth * 1.25f
                totalH = max(totalH, lineHeight)
            }
            val lineHeights = List(lines.size) { fontSize * 1.15f }
            LayoutResult(lines, fontSize, totalW, totalH, lineHeights)
        } else {
            val lines = wrapHorizontalBalanced(cleanText, paint, maxAvailableWidth, fontFallback)
            val lineSpacing = fontSize * 1.18f
            val totalH = lines.size * lineSpacing
            val totalW = lines.maxOfOrNull { MangaTextDrawHelper.measureLineWidth(it, paint, fontFallback) } ?: 0f
            val lineHeights = List(lines.size) { lineSpacing }
            LayoutResult(lines, fontSize, totalW, totalH, lineHeights)
        }
    }

    private fun layoutHorizontalBinarySearch(
        text: String,
        paint: Paint,
        minSize: Float,
        maxSize: Float,
        maxWidth: Float,
        maxHeight: Float,
        fontFallback: TextFontFallback? = null
    ): LayoutResult {
        return searchOptimalHorizontalLayout(
            text = text,
            minSize = minSize,
            maxSize = maxSize,
            hardMinSize = min(minSize, HARD_MIN_HORIZONTAL_FONT_SIZE),
            maxWidth = maxWidth,
            maxHeight = maxHeight
        ) { line, fontSize ->
            paint.textSize = fontSize
            MangaTextDrawHelper.measureLineWidth(line, paint, fontFallback)
        }
    }

    private fun wrapHorizontalBalanced(
        text: String,
        paint: Paint,
        maxSpan: Float,
        fontFallback: TextFontFallback? = null
    ): List<String> {
        return wrapHorizontalLines(text, maxSpan) { line ->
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
        fontFallback: TextFontFallback? = null
    ): LayoutResult {
        var currentSize = maxSize
        var bestSize = minSize
        var bestLines = listOf(text)
        var bestTotalWidth = 0f
        var bestTotalHeight = 0f

        while (currentSize >= minSize) {
            paint.textSize = currentSize
            val lines = wrapVertical(text, paint, maxHeight)

            var totalW = 0f
            var totalH = 0f
            for (line in lines) {
                val lineWidth = MangaTextDrawHelper.measureVerticalMaxWidth(line, paint, fontFallback)
                val lineHeight = line.codePointCount(0, line.length) * currentSize * 1.15f
                totalW += lineWidth * 1.25f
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

        val lineHeights = List(bestLines.size) { bestSize * 1.15f }
        return LayoutResult(bestLines, bestSize, bestTotalWidth, bestTotalHeight, lineHeights)
    }

    private fun wrapVertical(text: String, paint: Paint, maxHeight: Float): List<String> {
        val lines = mutableListOf<String>()
        var currentLine = StringBuilder()
        var currentHeight = 0f
        val charHeight = paint.textSize * 1.15f

        for (char in text) {
            if (char == '\n') {
                if (currentLine.isNotEmpty()) {
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder()
                    currentHeight = 0f
                }
                continue
            }

            if (currentHeight + charHeight > maxHeight && currentLine.isNotEmpty()) {
                lines.add(currentLine.toString())
                currentLine = StringBuilder(char.toString())
                currentHeight = charHeight
            } else {
                currentLine.append(char)
                currentHeight += charHeight
            }
        }
        if (currentLine.isNotEmpty()) {
            lines.add(currentLine.toString())
        }

        return if (lines.isEmpty()) listOf(text) else lines
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val HARD_MIN_HORIZONTAL_FONT_SIZE = 6.0f

        internal fun containsCjkScript(token: String): Boolean {
            for (ch in token) {
                val code = ch.code
                if (code in 0x3040..0x30FF || // Hiragana & Katakana
                    code in 0x3400..0x4DBF || // CJK Extension A
                    code in 0x4E00..0x9FFF || // CJK Unified Ideographs
                    code in 0xF900..0xFAFF || // CJK Compatibility Ideographs
                    code in 0xAC00..0xD7AF || // Hangul Syllables
                    code in 0x1100..0x11FF    // Hangul Jamo
                ) {
                    return true
                }
            }
            return false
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
            measureAtFontSize: (line: String, fontSize: Float) -> Float
        ): LayoutResult {
            val allowedMaxWidth = maxWidth * 1.05f

            fun evaluateAt(size: Float): LayoutResult {
                val wrapped = wrapHorizontalLines(text, maxWidth) { line -> measureAtFontSize(line, size) }
                val lineSpacing = size * 1.18f
                val totalH = wrapped.size * lineSpacing
                val totalW = wrapped.maxOfOrNull { measureAtFontSize(it, size) } ?: 0f
                return LayoutResult(wrapped, size, totalW, totalH, List(wrapped.size) { lineSpacing })
            }

            fun searchRange(lowInit: Float, highInit: Float): LayoutResult? {
                if (highInit < lowInit) return null
                var low = lowInit
                var high = highInit
                var best: LayoutResult? = null
                var iterations = 0
                while (high - low >= 0.4f && iterations < 16) {
                    iterations++
                    val mid = (low + high) * 0.5f
                    val candidate = evaluateAt(mid)
                    if (candidate.totalWidth <= allowedMaxWidth && candidate.totalHeight <= maxHeight) {
                        best = candidate
                        low = mid
                    } else {
                        high = mid
                    }
                }
                if (best == null) {
                    val atLow = evaluateAt(lowInit)
                    if (atLow.totalWidth <= allowedMaxWidth && atLow.totalHeight <= maxHeight) {
                        best = atLow
                    }
                }
                return best
            }

            searchRange(minSize, maxSize)?.let { return it }

            val effectiveHardMin = hardMinSize.coerceAtMost(minSize)
            if (effectiveHardMin < minSize) {
                searchRange(effectiveHardMin, minSize)?.let { return it }
            }

            return evaluateAt(effectiveHardMin)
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
            val lines = mutableListOf<String>()
            val paragraphs = text.split("\n")

            for (paragraph in paragraphs) {
                val words = paragraph.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
                if (words.isEmpty()) continue

                var currentLine = StringBuilder()
                var currentSpan = 0f

                for (word in words) {
                    val wordWidth = measureWidth(word)
                    if (wordWidth > maxSpan) {
                        if (currentLine.isNotEmpty()) {
                            lines.add(currentLine.toString())
                            currentLine = StringBuilder()
                            currentSpan = 0f
                        }
                        if (containsCjkScript(word)) {
                            appendWrappedLongToken(word, maxSpan, measureWidth, lines, currentLine)
                            currentSpan = if (currentLine.isNotEmpty()) measureWidth(currentLine.toString()) else 0f
                        } else {
                            lines.add(word)
                        }
                        continue
                    }

                    val wordWithSpace = if (currentLine.isEmpty()) word else " $word"
                    val wordSpan = measureWidth(wordWithSpace)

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
            }

            // Balance orphan words (if last line has only 1 word and previous line has >= 3 words)
            if (lines.size >= 2) {
                val lastLine = lines.last()
                val prevLine = lines[lines.size - 2]
                val lastWords = lastLine.split(" ")
                val prevWords = prevLine.split(" ")
                if (lastWords.size == 1 && prevWords.size >= 3) {
                    val movedWord = prevWords.last()
                    val newPrev = prevWords.dropLast(1).joinToString(" ")
                    val newLast = "$movedWord $lastLine"
                    if (measureWidth(newLast) <= maxSpan) {
                        lines[lines.size - 2] = newPrev
                        lines[lines.size - 1] = newLast
                    }
                }
            }

            return if (lines.isEmpty()) listOf(text) else lines
        }

        private fun appendWrappedLongToken(
            token: String,
            maxSpan: Float,
            measureWidth: (String) -> Float,
            completedLines: MutableList<String>,
            activeBuffer: StringBuilder
        ) {
            for (ch in token) {
                val candidate = activeBuffer.toString() + ch
                if (measureWidth(candidate) > maxSpan && activeBuffer.isNotEmpty()) {
                    completedLines.add(activeBuffer.toString())
                    activeBuffer.setLength(0)
                }
                activeBuffer.append(ch)
            }
        }
    }
}
