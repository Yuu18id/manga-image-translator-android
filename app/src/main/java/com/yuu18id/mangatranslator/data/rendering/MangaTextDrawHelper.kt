package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import kotlin.math.max
import kotlin.math.min

object MangaTextDrawHelper {

    fun drawBlockBackgroundFill(
        canvas: Canvas,
        bounds: RectF,
        bgColor: Int,
        paint: Paint
    ) {
        paint.style = Paint.Style.FILL
        paint.color = bgColor
        val minDim = min(bounds.width(), bounds.height())
        val cornerRadius = (minDim * 0.14f).coerceIn(6f, 24f)
        canvas.drawRoundRect(bounds, cornerRadius, cornerRadius, paint)
    }

    /**
     * Generates a smooth, symmetrical, beautifully proportioned Manga Heart Path.
     */
    fun createMangaHeartPath(
        cx: Float,
        cy: Float,
        width: Float,
        height: Float,
        path: Path = Path()
    ): Path {
        path.reset()
        val topY = cy - height * 0.50f
        val bottomY = cy + height * 0.50f
        val notchY = cy - height * 0.16f
        val leftX = cx - width * 0.50f
        val rightX = cx + width * 0.50f

        path.moveTo(cx, notchY)
        // Left lobe (notch -> top left peak -> left outer curve -> bottom point)
        path.cubicTo(
            cx - width * 0.16f, topY - height * 0.08f,
            leftX, topY + height * 0.02f,
            leftX, cy - height * 0.05f
        )
        path.cubicTo(
            leftX, cy + height * 0.22f,
            cx - width * 0.18f, bottomY - height * 0.10f,
            cx, bottomY
        )
        // Right lobe (bottom point -> right outer curve -> top right peak -> notch)
        path.cubicTo(
            cx + width * 0.18f, bottomY - height * 0.10f,
            rightX, cy + height * 0.22f,
            rightX, cy - height * 0.05f
        )
        path.cubicTo(
            rightX, topY + height * 0.02f,
            cx + width * 0.16f, topY - height * 0.08f,
            cx, notchY
        )
        path.close()
        return path
    }

    data class TextRun(
        val text: String,
        val useFallbackFont: Boolean
    )

    private const val CODEPOINT_HEAVY_HEART = 0x2764 // ❤
    private const val CODEPOINT_SOLID_HEART = 0x2665 // ♥
    private const val CODEPOINT_WHITE_HEART = 0x2661 // ♡
    private const val CODEPOINT_VS15 = 0xFE0E
    private const val CODEPOINT_VS16 = 0xFE0F

    class DrawScratch {
        internal val heartPath = Path()
        internal val boundsRect = Rect()
        internal val fontMetrics = Paint.FontMetrics()
        internal val runBuffer = ArrayList<TextRun>(4)
        internal val runTextBuilder = StringBuilder()
        internal var runWidths = FloatArray(16)

        internal fun ensureRunWidthCapacity(count: Int) {
            if (runWidths.size < count) {
                runWidths = FloatArray(count.coerceAtLeast(16))
            }
        }
    }

    /**
     * Splits [line] into contiguous runs between the primary font (letters, digits, whitespace,
     * and glyphs absent from fallback) and the fallback font (non-letter, non-digit characters
     * supported by [fallbackCoverage], plus letters/digits missing from [primaryCoverage]).
     */
    fun segmentLineRuns(
        line: String,
        primaryCoverage: FontGlyphCoverage,
        fallbackCoverage: FontGlyphCoverage
    ): List<TextRun> {
        if (line.isEmpty()) return emptyList()
        val runs = ArrayList<TextRun>(4)
        segmentLineRunsInto(line, primaryCoverage, fallbackCoverage, runs, StringBuilder())
        return runs
    }

    private fun segmentLineRunsInto(
        line: String,
        primaryCoverage: FontGlyphCoverage,
        fallbackCoverage: FontGlyphCoverage,
        outRuns: MutableList<TextRun>,
        buffer: StringBuilder
    ) {
        outRuns.clear()
        buffer.setLength(0)
        if (line.isEmpty()) return

        var currentUseFallback: Boolean? = null

        var i = 0
        while (i < line.length) {
            val rawCp = line.codePointAt(i)
            i += Character.charCount(rawCp)

            val resolvedCp = if (rawCp == CODEPOINT_HEAVY_HEART && fallbackCoverage.hasCodePoint(CODEPOINT_SOLID_HEART)) {
                CODEPOINT_SOLID_HEART
            } else {
                rawCp
            }

            if ((rawCp == CODEPOINT_HEAVY_HEART || rawCp == CODEPOINT_SOLID_HEART || rawCp == CODEPOINT_WHITE_HEART) && i < line.length) {
                val nextCp = line.codePointAt(i)
                if (nextCp == CODEPOINT_VS15 || nextCp == CODEPOINT_VS16) {
                    i += Character.charCount(nextCp)
                }
            }

            val useFallback = when {
                Character.isWhitespace(resolvedCp) -> false
                isCombiningMark(resolvedCp) && currentUseFallback != null -> currentUseFallback
                Character.isLetter(resolvedCp) || Character.isDigit(resolvedCp) ->
                    !primaryCoverage.hasCodePoint(resolvedCp) && fallbackCoverage.hasCodePoint(resolvedCp)
                else -> fallbackCoverage.hasCodePoint(resolvedCp)
            }

            if (currentUseFallback != null && currentUseFallback != useFallback && buffer.isNotEmpty()) {
                outRuns.add(TextRun(buffer.toString(), currentUseFallback))
                buffer.setLength(0)
            }
            currentUseFallback = useFallback
            buffer.appendCodePoint(resolvedCp)
        }

        if (buffer.isNotEmpty() && currentUseFallback != null) {
            outRuns.add(TextRun(buffer.toString(), currentUseFallback))
        }
    }

    private fun isCombiningMark(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private const val SINGLE_RUN_PRIMARY = 0
    private const val SINGLE_RUN_FALLBACK = 1
    private const val NEEDS_SEGMENTATION = 2

    private fun classifySingleFallbackState(
        line: String,
        primaryCoverage: FontGlyphCoverage,
        fallbackCoverage: FontGlyphCoverage
    ): Int {
        var currentUseFallback: Boolean? = null
        val fallbackHasSolidHeart = fallbackCoverage.hasCodePoint(CODEPOINT_SOLID_HEART)
        var i = 0
        while (i < line.length) {
            val rawCp = line.codePointAt(i)
            i += Character.charCount(rawCp)

            if (rawCp == CODEPOINT_HEAVY_HEART && fallbackHasSolidHeart) {
                return NEEDS_SEGMENTATION
            }
            if ((rawCp == CODEPOINT_HEAVY_HEART || rawCp == CODEPOINT_SOLID_HEART || rawCp == CODEPOINT_WHITE_HEART) && i < line.length) {
                val nextCp = line.codePointAt(i)
                if (nextCp == CODEPOINT_VS15 || nextCp == CODEPOINT_VS16) {
                    return NEEDS_SEGMENTATION
                }
            }

            val useFallback = when {
                Character.isWhitespace(rawCp) -> false
                isCombiningMark(rawCp) && currentUseFallback != null -> currentUseFallback
                Character.isLetter(rawCp) || Character.isDigit(rawCp) ->
                    !primaryCoverage.hasCodePoint(rawCp) && fallbackCoverage.hasCodePoint(rawCp)
                else -> fallbackCoverage.hasCodePoint(rawCp)
            }

            if (currentUseFallback != null && currentUseFallback != useFallback) {
                return NEEDS_SEGMENTATION
            }
            currentUseFallback = useFallback
        }
        return if (currentUseFallback == true) SINGLE_RUN_FALLBACK else SINGLE_RUN_PRIMARY
    }

    private inline fun forEachFallbackRun(
        line: String,
        textPaint: Paint,
        strokePaint: Paint?,
        fontFallback: TextFontFallback,
        scratch: DrawScratch? = null,
        onRun: (String) -> Unit
    ) {
        if (line.isEmpty()) return

        when (classifySingleFallbackState(line, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)) {
            SINGLE_RUN_PRIMARY -> {
                onRun(line)
                return
            }
            SINGLE_RUN_FALLBACK -> {
                val origTextTypeface = textPaint.typeface
                val origStrokeTypeface = strokePaint?.typeface
                try {
                    textPaint.typeface = fontFallback.fallbackTypeface
                    strokePaint?.typeface = fontFallback.fallbackTypeface
                    onRun(line)
                } finally {
                    textPaint.typeface = origTextTypeface
                    strokePaint?.typeface = origStrokeTypeface
                }
                return
            }
        }

        val runs = if (scratch != null) {
            segmentLineRunsInto(
                line,
                fontFallback.primaryCoverage,
                fontFallback.fallbackCoverage,
                scratch.runBuffer,
                scratch.runTextBuilder
            )
            scratch.runBuffer
        } else {
            segmentLineRuns(line, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)
        }
        val origTextTypeface = textPaint.typeface
        val origStrokeTypeface = strokePaint?.typeface
        try {
            for (run in runs) {
                textPaint.typeface = if (run.useFallbackFont) fontFallback.fallbackTypeface else origTextTypeface
                strokePaint?.typeface = if (run.useFallbackFont) fontFallback.fallbackTypeface else origStrokeTypeface
                onRun(run.text)
            }
        } finally {
            textPaint.typeface = origTextTypeface
            strokePaint?.typeface = origStrokeTypeface
        }
    }

    private inline fun forEachCodePointRange(text: String, onCodePoint: (start: Int, end: Int) -> Unit) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            onCodePoint(i, i + count)
            i += count
        }
    }

    /**
     * Measures the exact render width of a line, accounting for font fallback runs or custom
     * vector heart dimensions when no per-character fallback is active.
     */
    fun measureLineWidth(
        line: String,
        textPaint: Paint,
        fontFallback: TextFontFallback? = null
    ): Float {
        if (fontFallback != null) {
            var totalWidth = 0f
            forEachFallbackRun(line, textPaint, null, fontFallback) { runText ->
                totalWidth += textPaint.measureText(runText)
            }
            return totalWidth
        }

        if (!line.contains('♥') && !line.contains('♡')) {
            return textPaint.measureText(line)
        }

        var totalWidth = 0f
        val heartWidth = computeHeartAdvance(textPaint.textSize, textPaint.letterSpacing)
        var textStartIndex = -1

        for (i in line.indices) {
            val c = line[i]
            if (c == '♥' || c == '♡') {
                if (textStartIndex != -1) {
                    totalWidth += textPaint.measureText(line, textStartIndex, i)
                    textStartIndex = -1
                }
                totalWidth += heartWidth
            } else {
                if (textStartIndex == -1) {
                    textStartIndex = i
                }
            }
        }
        if (textStartIndex != -1) {
            totalWidth += textPaint.measureText(line, textStartIndex, line.length)
        }
        return totalWidth
    }

    fun measureVerticalMaxWidth(
        line: String,
        textPaint: Paint,
        fontFallback: TextFontFallback? = null
    ): Float {
        var maxCharWidth = 0f
        if (fontFallback != null) {
            forEachFallbackRun(line, textPaint, null, fontFallback) { runText ->
                forEachCodePointRange(runText) { start, end ->
                    maxCharWidth = max(maxCharWidth, textPaint.measureText(runText, start, end))
                }
            }
        } else {
            forEachCodePointRange(line) { start, end ->
                maxCharWidth = max(maxCharWidth, textPaint.measureText(line, start, end))
            }
        }
        return maxCharWidth
    }

    internal fun computeHeartAdvance(fontSize: Float, letterSpacing: Float): Float {
        val baseHeartW = fontSize * 0.90f
        return (baseHeartW + letterSpacing * fontSize).coerceAtLeast(baseHeartW * 0.65f)
    }

    internal fun computeVerticalExtraCharGap(
        descent: Float,
        fontSize: Float,
        letterSpacing: Float
    ): Float {
        if (letterSpacing == 0f) return 0f
        val desired = fontSize * letterSpacing * 1.4f
        val minStepGap = -descent * 0.65f
        return max(desired, minStepGap)
    }

    fun computeStartX(alignment: TextAlignment, bounds: RectF, lineWidth: Float): Float {
        val effectiveAlignment = if (alignment == TextAlignment.AUTO) TextAlignment.CENTER else alignment
        return when (effectiveAlignment) {
            TextAlignment.LEFT -> bounds.left + 4f
            TextAlignment.RIGHT -> bounds.right - lineWidth - 4f
            else -> bounds.centerX() - lineWidth / 2f
        }
    }

    /**
     * Draws horizontal text lines using per-run font fallback (when provided) or vector-rendered
     * manga hearts matching the font color and stroke.
     */
    fun drawHorizontalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint?,
        alignment: TextAlignment,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null,
        scratch: DrawScratch? = null
    ) {
        val s = scratch ?: DrawScratch()
        val fontMetrics = s.fontMetrics
        val prevTextLetterSpacing = textPaint.letterSpacing
        val prevStrokeLetterSpacing = strokePaint?.letterSpacing
        textPaint.letterSpacing = layoutResult.letterSpacing
        strokePaint?.letterSpacing = layoutResult.letterSpacing
        try {
            textPaint.getFontMetrics(fontMetrics)
            val textHeight = fontMetrics.descent - fontMetrics.ascent
            val lineSpacing = layoutResult.fontSize * layoutResult.lineSpacingMultiplier
            val totalBlockHeight = (layoutResult.lines.size - 1) * lineSpacing + textHeight
            val firstLineBaseline = bounds.centerY() - totalBlockHeight / 2f - fontMetrics.ascent

            val heartPath = s.heartPath

            for ((index, line) in layoutResult.lines.withIndex()) {
                val lineY = firstLineBaseline + index * lineSpacing

                if (fontFallback != null) {
                    if (line.isEmpty()) continue
                    when (classifySingleFallbackState(line, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)) {
                        SINGLE_RUN_PRIMARY -> {
                            val startX = computeStartX(alignment, bounds, textPaint.measureText(line))
                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(line, startX, lineY, strokePaint)
                            }
                            canvas.drawText(line, startX, lineY, textPaint)
                        }
                        SINGLE_RUN_FALLBACK -> {
                            val origTextTypeface = textPaint.typeface
                            val origStrokeTypeface = strokePaint?.typeface
                            try {
                                textPaint.typeface = fontFallback.fallbackTypeface
                                strokePaint?.typeface = fontFallback.fallbackTypeface
                                val startX = computeStartX(alignment, bounds, textPaint.measureText(line))
                                if (!disableFontBorder && strokePaint != null) {
                                    canvas.drawText(line, startX, lineY, strokePaint)
                                }
                                canvas.drawText(line, startX, lineY, textPaint)
                            } finally {
                                textPaint.typeface = origTextTypeface
                                strokePaint?.typeface = origStrokeTypeface
                            }
                        }
                        else -> {
                            segmentLineRunsInto(
                                line,
                                fontFallback.primaryCoverage,
                                fontFallback.fallbackCoverage,
                                s.runBuffer,
                                s.runTextBuilder
                            )
                            val runs = s.runBuffer
                            s.ensureRunWidthCapacity(runs.size)
                            val origTextTypeface = textPaint.typeface
                            val origStrokeTypeface = strokePaint?.typeface
                            try {
                                var lineWidth = 0f
                                for (ri in 0 until runs.size) {
                                    val run = runs[ri]
                                    textPaint.typeface = if (run.useFallbackFont) fontFallback.fallbackTypeface else origTextTypeface
                                    val w = textPaint.measureText(run.text)
                                    s.runWidths[ri] = w
                                    lineWidth += w
                                }
                                var curX = computeStartX(alignment, bounds, lineWidth)
                                for (ri in 0 until runs.size) {
                                    val run = runs[ri]
                                    val tf = if (run.useFallbackFont) fontFallback.fallbackTypeface else origTextTypeface
                                    textPaint.typeface = tf
                                    strokePaint?.typeface = tf
                                    if (!disableFontBorder && strokePaint != null) {
                                        canvas.drawText(run.text, curX, lineY, strokePaint)
                                    }
                                    canvas.drawText(run.text, curX, lineY, textPaint)
                                    curX += s.runWidths[ri]
                                }
                            } finally {
                                textPaint.typeface = origTextTypeface
                                strokePaint?.typeface = origStrokeTypeface
                            }
                        }
                    }
                } else if (!line.contains('♥') && !line.contains('♡')) {
                    val lineWidth = textPaint.measureText(line)
                    val startX = computeStartX(alignment, bounds, lineWidth)
                    if (!disableFontBorder && strokePaint != null) {
                        canvas.drawText(line, startX, lineY, strokePaint)
                    }
                    canvas.drawText(line, startX, lineY, textPaint)
                } else {
                    // Line has hearts: split and draw each chunk with exact vector hearts
                    val lineWidth = measureLineWidth(line, textPaint, null)
                    val startX = computeStartX(alignment, bounds, lineWidth)
                    val fontSize = textPaint.textSize
                    val heartW = fontSize * 0.90f
                    val heartH = fontSize * 0.82f
                    val heartAdvance = computeHeartAdvance(fontSize, layoutResult.letterSpacing)
                    val heartCy = lineY - fontSize * 0.35f

                    var curX = startX
                    var textStartIndex = -1

                    for (i in line.indices) {
                        val c = line[i]
                        if (c == '♥' || c == '♡') {
                            if (textStartIndex != -1) {
                                val chunkW = textPaint.measureText(line, textStartIndex, i)
                                if (!disableFontBorder && strokePaint != null) {
                                    canvas.drawText(line, textStartIndex, i, curX, lineY, strokePaint)
                                }
                                canvas.drawText(line, textStartIndex, i, curX, lineY, textPaint)
                                curX += chunkW
                                textStartIndex = -1
                            }

                            val heartCx = curX + heartW / 2f
                            createMangaHeartPath(heartCx, heartCy, heartW * 0.90f, heartH * 0.90f, heartPath)

                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawPath(heartPath, strokePaint)
                            }

                            // Solid heart: filled with font color
                            canvas.drawPath(heartPath, textPaint)
                            curX += heartAdvance
                        } else {
                            if (textStartIndex == -1) {
                                textStartIndex = i
                            }
                        }
                    }
                    if (textStartIndex != -1) {
                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(line, textStartIndex, line.length, curX, lineY, strokePaint)
                        }
                        canvas.drawText(line, textStartIndex, line.length, curX, lineY, textPaint)
                    }
                }
            }
        } finally {
            textPaint.letterSpacing = prevTextLetterSpacing
            if (prevStrokeLetterSpacing != null) {
                strokePaint.letterSpacing = prevStrokeLetterSpacing
            }
        }
    }

    /**
     * Draws vertical text lines using per-run font fallback (when provided) or vector-rendered
     * manga hearts matching the font color and stroke.
     */
    fun drawVerticalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint?,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null,
        scratch: DrawScratch? = null
    ) {
        val s = scratch ?: DrawScratch()
        val prevTextLetterSpacing = textPaint.letterSpacing
        val prevStrokeLetterSpacing = strokePaint?.letterSpacing
        textPaint.letterSpacing = 0f
        strokePaint?.letterSpacing = 0f
        try {
            var currentX = bounds.right - (bounds.width() - layoutResult.totalWidth) / 2f - (layoutResult.lineHeights.firstOrNull() ?: 0f) / 2f
            val heartPath = s.heartPath
            val boundsRect = s.boundsRect
            val fontMetrics = s.fontMetrics
            if (fontFallback == null) {
                textPaint.getFontMetrics(fontMetrics)
            }
            val columnGapScale = layoutResult.lineSpacingMultiplier / TextLayoutEngine.LINE_HEIGHT_MULTIPLIER

            for ((index, line) in layoutResult.lines.withIndex()) {
                var currentY = bounds.top + (bounds.height() - calculateVerticalLineHeight(
                    line = line,
                    paint = textPaint,
                    fontFallback = fontFallback,
                    bounds = boundsRect,
                    fontMetrics = fontMetrics,
                    scratch = s,
                    letterSpacing = layoutResult.letterSpacing
                )) / 2f

                if (fontFallback != null) {
                    forEachFallbackRun(line, textPaint, strokePaint, fontFallback, s) { runText ->
                        textPaint.getFontMetrics(fontMetrics)
                        val extraGap = computeVerticalExtraCharGap(fontMetrics.descent, textPaint.textSize, layoutResult.letterSpacing)
                        val charStepDescent = fontMetrics.descent + extraGap
                        forEachCodePointRange(runText) { start, end ->
                            val charWidth = textPaint.measureText(runText, start, end)
                            textPaint.getTextBounds(runText, start, end, boundsRect)

                            val charX = currentX - charWidth / 2f
                            currentY += boundsRect.height()

                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(runText, start, end, charX, currentY, strokePaint)
                            }
                            canvas.drawText(runText, start, end, charX, currentY, textPaint)

                            currentY += charStepDescent
                        }
                    }
                } else {
                    val fontSize = textPaint.textSize
                    val extraGap = computeVerticalExtraCharGap(fontMetrics.descent, fontSize, layoutResult.letterSpacing)
                    val charStepDescent = fontMetrics.descent + extraGap
                    val heartW = fontSize * 0.90f
                    val heartH = fontSize * 0.82f
                    for (i in line.indices) {
                        val char = line[i]
                        if (char == '♥' || char == '♡') {
                            val heartCx = currentX
                            val heartCy = currentY + heartH / 2f

                            createMangaHeartPath(heartCx, heartCy, heartW * 0.90f, heartH * 0.90f, heartPath)

                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawPath(heartPath, strokePaint)
                            }
                            // Solid heart: filled with font color
                            canvas.drawPath(heartPath, textPaint)
                            currentY += heartH + charStepDescent
                        } else {
                            val charWidth = textPaint.measureText(line, i, i + 1)
                            textPaint.getTextBounds(line, i, i + 1, boundsRect)

                            val charX = currentX - charWidth / 2f
                            currentY += boundsRect.height()

                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(line, i, i + 1, charX, currentY, strokePaint)
                            }
                            canvas.drawText(line, i, i + 1, charX, currentY, textPaint)

                            currentY += charStepDescent
                        }
                    }
                }

                if (index + 1 < layoutResult.lineHeights.size) {
                    currentX -= layoutResult.lineHeights[index + 1] * 1.2f * columnGapScale
                }
            }
        } finally {
            textPaint.letterSpacing = prevTextLetterSpacing
            if (prevStrokeLetterSpacing != null) {
                strokePaint.letterSpacing = prevStrokeLetterSpacing
            }
        }
    }

    private fun calculateVerticalLineHeight(
        line: String,
        paint: Paint,
        fontFallback: TextFontFallback? = null,
        bounds: Rect = Rect(),
        fontMetrics: Paint.FontMetrics = Paint.FontMetrics(),
        scratch: DrawScratch? = null,
        letterSpacing: Float = 0f
    ): Float {
        var height = 0f
        if (fontFallback != null) {
            forEachFallbackRun(line, paint, null, fontFallback, scratch) { runText ->
                paint.getFontMetrics(fontMetrics)
                val charStepDescent = fontMetrics.descent + computeVerticalExtraCharGap(
                    fontMetrics.descent,
                    paint.textSize,
                    letterSpacing
                )
                forEachCodePointRange(runText) { start, end ->
                    paint.getTextBounds(runText, start, end, bounds)
                    height += bounds.height() + charStepDescent
                }
            }
            return height
        }

        paint.getFontMetrics(fontMetrics)
        val charStepDescent = fontMetrics.descent + computeVerticalExtraCharGap(
            fontMetrics.descent,
            paint.textSize,
            letterSpacing
        )
        val heartH = paint.textSize * 0.82f
        for (i in line.indices) {
            val char = line[i]
            if (char == '♥' || char == '♡') {
                height += heartH + charStepDescent
            } else {
                paint.getTextBounds(line, i, i + 1, bounds)
                height += bounds.height() + charStepDescent
            }
        }
        return height
    }
}
