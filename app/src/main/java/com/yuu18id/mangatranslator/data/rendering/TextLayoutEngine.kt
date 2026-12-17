package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Paint
import android.graphics.Rect
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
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
        fontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
        importedFontId: String? = null
    ): LayoutResult {
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(emptyList(), 16f, 0f, 0f, emptyList())
        }

        val resolvedLang = language ?: Language.ENG
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily, importedFontId)
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily, importedFontId)

        val isCJK = language != null && language in CJK_LANGUAGES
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

        val useCharacterWrapping = !isVerticalLayout && isCharacterWrapFont(fontFamily, importedFontId)
        val maxAllowedFontSize = computeMaxAllowedHorizontalFontSize(
            cleanText = cleanText,
            maxAvailableHeight = maxAvailableHeight,
            estimatedOriginalFontSize = estimatedOriginalFontSize,
            useCharacterWrapping = useCharacterWrapping
        )

        val minSize = (minAllowedFontSize + offset).coerceAtLeast(10f)
        val effectiveOffsetForMax = if (useCharacterWrapping) 0f else offset
        val maxSize = (maxAllowedFontSize + effectiveOffsetForMax).coerceAtLeast(minSize + 2f)

        return if (isVerticalLayout) {
            layoutVertical(cleanText, paint, minSize, maxSize, maxAvailableWidth, maxAvailableHeight, fontFallback)
        } else {
            layoutHorizontalBinarySearch(
                text = cleanText,
                paint = paint,
                minSize = minSize,
                maxSize = maxSize,
                maxWidth = maxAvailableWidth,
                maxHeight = maxAvailableHeight,
                fontFallback = fontFallback,
                useCharacterWrapping = useCharacterWrapping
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
        importedFontId: String? = null
    ): LayoutResult {
        val cleanText = TextPostProcessor.processText(text.trim())
        if (cleanText.isEmpty()) {
            return LayoutResult(emptyList(), fontSize, 0f, 0f, emptyList())
        }

        val resolvedLang = language ?: Language.ENG
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = fontManager.getTypefaceForLanguage(resolvedLang, fontStyle, fontFamily, importedFontId)
            textSize = fontSize
        }
        val fontFallback = fontManager.getFallbackSpec(resolvedLang, fontStyle, fontFamily, importedFontId)

        val isCJK = language != null && language in CJK_LANGUAGES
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
            val useCharacterWrapping = isCharacterWrapFont(fontFamily, importedFontId)
            val lines = wrapHorizontalBalanced(cleanText, paint, maxAvailableWidth, fontFallback, useCharacterWrapping)
            val lineSpacing = fontSize * LINE_HEIGHT_MULTIPLIER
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
        fontFallback: TextFontFallback? = null,
        useCharacterWrapping: Boolean = false
    ): LayoutResult {
        return searchOptimalHorizontalLayout(
            text = text,
            minSize = minSize,
            maxSize = maxSize,
            hardMinSize = min(minSize, HARD_MIN_HORIZONTAL_FONT_SIZE),
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            useCharacterWrapping = useCharacterWrapping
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
        useCharacterWrapping: Boolean = false
    ): List<String> {
        if (useCharacterWrapping) {
            return wrapCharacterLines(text, maxSpan) { line ->
                MangaTextDrawHelper.measureLineWidth(line, paint, fontFallback)
            }
        }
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
        private val CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)
        private const val HARD_MIN_HORIZONTAL_FONT_SIZE = 6.0f
        internal const val LINE_HEIGHT_MULTIPLIER = 1.18f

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
        ): Boolean = importedFontId.isNullOrBlank() && fontFamily == CustomFontFamily.MANGO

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
            useCharacterWrapping: Boolean
        ): Float {
            if (useCharacterWrapping) {
                // Allow character-wrapped display fonts (e.g. Mango) to scale freely to the box dimensions
                val lineCount = splitExplicitLines(cleanText).size.coerceAtLeast(1)
                return maxAvailableHeight / (lineCount * LINE_HEIGHT_MULTIPLIER)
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
            measureAtFontSize: (line: String, fontSize: Float) -> Float
        ): LayoutResult {
            val allowedMaxWidth = maxWidth * 1.05f
            val preparedExplicitLines = if (useCharacterWrapping) splitExplicitLines(text) else null
            val preparedParagraphs = if (useCharacterWrapping) null else preparseParagraphs(text)

            fun evaluateAt(size: Float): LayoutResult {
                val wrapped = if (useCharacterWrapping) {
                    wrapPreparedCharacterLines(preparedExplicitLines!!, text, maxWidth) { line ->
                        measureAtFontSize(line, size)
                    }
                } else {
                    wrapPreparedHorizontalLines(preparedParagraphs!!, text, maxWidth) { line ->
                        measureAtFontSize(line, size)
                    }
                }
                val lineSpacing = size * LINE_HEIGHT_MULTIPLIER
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
         * Character-wraps [text] within [maxSpan], breaking words across lines when needed and
         * appending a hyphen (`-`) to split non-CJK word segments while keeping clean space breaks,
         * trailing punctuation, and explicit `\n` line breaks intact.
         */
        internal fun wrapCharacterLines(
            text: String,
            maxSpan: Float,
            measureWidth: (String) -> Float
        ): List<String> {
            return wrapPreparedCharacterLines(splitExplicitLines(text), text, maxSpan, measureWidth)
        }

        private fun wrapPreparedCharacterLines(
            paragraphs: List<String>,
            originalText: String,
            maxSpan: Float,
            measureWidth: (String) -> Float
        ): List<String> {
            val lines = mutableListOf<String>()
            val scratch = StringBuilder()

            for (paragraph in paragraphs) {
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
            return wrapPreparedHorizontalLines(preparseParagraphs(text), text, maxSpan, measureWidth)
        }

        private fun wrapPreparedHorizontalLines(
            paragraphs: List<List<PreparsedWord>>,
            originalText: String,
            maxSpan: Float,
            measureWidth: (String) -> Float
        ): List<String> {
            val lines = ArrayList<String>(4)

            for (words in paragraphs) {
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
            }

            // Balance orphan words (if last line has only 1 word and previous line has >= 3 words)
            if (lines.size >= 2) {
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
