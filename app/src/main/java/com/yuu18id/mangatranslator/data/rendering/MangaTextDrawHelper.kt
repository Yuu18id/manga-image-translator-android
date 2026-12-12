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
        val buffer = StringBuilder()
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
                runs.add(TextRun(buffer.toString(), currentUseFallback))
                buffer.setLength(0)
            }
            currentUseFallback = useFallback
            buffer.appendCodePoint(resolvedCp)
        }

        if (buffer.isNotEmpty() && currentUseFallback != null) {
            runs.add(TextRun(buffer.toString(), currentUseFallback))
        }
        return runs
    }

    private fun isCombiningMark(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private inline fun forEachFallbackRun(
        line: String,
        textPaint: Paint,
        strokePaint: Paint?,
        fontFallback: TextFontFallback,
        onRun: (String) -> Unit
    ) {
        val runs = segmentLineRuns(line, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)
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

    private inline fun forEachCodePoint(text: String, onCodePoint: (String) -> Unit) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            onCodePoint(text.substring(i, i + count))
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

        if (!line.contains("♥") && !line.contains("♡")) {
            return textPaint.measureText(line)
        }

        var totalWidth = 0f
        val heartWidth = textPaint.textSize * 0.90f
        var textStartIndex = -1

        for (i in line.indices) {
            val c = line[i]
            if (c == '♥' || c == '♡') {
                if (textStartIndex != -1) {
                    val textChunk = line.substring(textStartIndex, i)
                    totalWidth += textPaint.measureText(textChunk)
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
            val textChunk = line.substring(textStartIndex)
            totalWidth += textPaint.measureText(textChunk)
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
                forEachCodePoint(runText) { glyphStr ->
                    maxCharWidth = max(maxCharWidth, textPaint.measureText(glyphStr))
                }
            }
        } else {
            forEachCodePoint(line) { glyphStr ->
                maxCharWidth = max(maxCharWidth, textPaint.measureText(glyphStr))
            }
        }
        return maxCharWidth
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
        fontFallback: TextFontFallback? = null
    ) {
        val fontMetrics = textPaint.fontMetrics
        val textHeight = fontMetrics.descent - fontMetrics.ascent
        val lineSpacing = layoutResult.fontSize * 1.18f
        val totalBlockHeight = (layoutResult.lines.size - 1) * lineSpacing + textHeight
        val firstLineBaseline = bounds.centerY() - totalBlockHeight / 2f - fontMetrics.ascent

        val heartPath = Path()

        for ((index, line) in layoutResult.lines.withIndex()) {
            val lineWidth = measureLineWidth(line, textPaint, fontFallback)
            val startX = computeStartX(alignment, bounds, lineWidth)
            val lineY = firstLineBaseline + index * lineSpacing

            if (fontFallback != null) {
                var curX = startX
                forEachFallbackRun(line, textPaint, strokePaint, fontFallback) { runText ->
                    if (!disableFontBorder && strokePaint != null) {
                        canvas.drawText(runText, curX, lineY, strokePaint)
                    }
                    canvas.drawText(runText, curX, lineY, textPaint)
                    curX += textPaint.measureText(runText)
                }
            } else if (!line.contains("♥") && !line.contains("♡")) {
                if (!disableFontBorder && strokePaint != null) {
                    canvas.drawText(line, startX, lineY, strokePaint)
                }
                canvas.drawText(line, startX, lineY, textPaint)
            } else {
                // Line has hearts: split and draw each chunk with exact vector hearts
                val fontSize = textPaint.textSize
                val heartW = fontSize * 0.90f
                val heartH = fontSize * 0.82f
                val heartCy = lineY - fontSize * 0.35f

                var curX = startX
                var textStartIndex = -1

                for (i in line.indices) {
                    val c = line[i]
                    if (c == '♥' || c == '♡') {
                        if (textStartIndex != -1) {
                            val textChunk = line.substring(textStartIndex, i)
                            val chunkW = textPaint.measureText(textChunk)
                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(textChunk, curX, lineY, strokePaint)
                            }
                            canvas.drawText(textChunk, curX, lineY, textPaint)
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
                        curX += heartW
                    } else {
                        if (textStartIndex == -1) {
                            textStartIndex = i
                        }
                    }
                }
                if (textStartIndex != -1) {
                    val textChunk = line.substring(textStartIndex)
                    if (!disableFontBorder && strokePaint != null) {
                        canvas.drawText(textChunk, curX, lineY, strokePaint)
                    }
                    canvas.drawText(textChunk, curX, lineY, textPaint)
                }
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
        fontFallback: TextFontFallback? = null
    ) {
        var currentX = bounds.right - (bounds.width() - layoutResult.totalWidth) / 2f - (layoutResult.lineHeights.firstOrNull() ?: 0f) / 2f
        val heartPath = Path()
        val boundsRect = Rect()

        for ((index, line) in layoutResult.lines.withIndex()) {
            var currentY = bounds.top + (bounds.height() - calculateVerticalLineHeight(line, textPaint, fontFallback)) / 2f

            if (fontFallback != null) {
                forEachFallbackRun(line, textPaint, strokePaint, fontFallback) { runText ->
                    forEachCodePoint(runText) { charStr ->
                        val charWidth = textPaint.measureText(charStr)
                        textPaint.getTextBounds(charStr, 0, charStr.length, boundsRect)

                        val charX = currentX - charWidth / 2f
                        currentY += boundsRect.height()

                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(charStr, charX, currentY, strokePaint)
                        }
                        canvas.drawText(charStr, charX, currentY, textPaint)

                        currentY += textPaint.fontMetrics.descent
                    }
                }
            } else {
                for (char in line) {
                    if (char == '♥' || char == '♡') {
                        val fontSize = textPaint.textSize
                        val heartW = fontSize * 0.90f
                        val heartH = fontSize * 0.82f
                        val heartCx = currentX
                        val heartCy = currentY + heartH / 2f

                        createMangaHeartPath(heartCx, heartCy, heartW * 0.90f, heartH * 0.90f, heartPath)

                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawPath(heartPath, strokePaint)
                        }
                        // Solid heart: filled with font color
                        canvas.drawPath(heartPath, textPaint)
                        currentY += heartH + textPaint.fontMetrics.descent
                    } else {
                        val charStr = char.toString()
                        val charWidth = textPaint.measureText(charStr)
                        textPaint.getTextBounds(charStr, 0, 1, boundsRect)

                        val charX = currentX - charWidth / 2f
                        currentY += boundsRect.height()

                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(charStr, charX, currentY, strokePaint)
                        }
                        canvas.drawText(charStr, charX, currentY, textPaint)

                        currentY += textPaint.fontMetrics.descent
                    }
                }
            }

            if (index + 1 < layoutResult.lineHeights.size) {
                currentX -= layoutResult.lineHeights[index + 1] * 1.2f
            }
        }
    }

    private fun calculateVerticalLineHeight(
        line: String,
        paint: Paint,
        fontFallback: TextFontFallback? = null
    ): Float {
        var height = 0f
        val bounds = Rect()
        if (fontFallback != null) {
            forEachFallbackRun(line, paint, null, fontFallback) { runText ->
                forEachCodePoint(runText) { glyphStr ->
                    paint.getTextBounds(glyphStr, 0, glyphStr.length, bounds)
                    height += bounds.height() + paint.fontMetrics.descent
                }
            }
            return height
        }

        for (char in line) {
            if (char == '♥' || char == '♡') {
                height += (paint.textSize * 0.82f) + paint.fontMetrics.descent
            } else {
                paint.getTextBounds(char.toString(), 0, 1, bounds)
                height += bounds.height() + paint.fontMetrics.descent
            }
        }
        return height
    }
}
