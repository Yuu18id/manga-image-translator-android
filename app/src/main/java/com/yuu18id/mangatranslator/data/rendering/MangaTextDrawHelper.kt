package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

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
    private const val HEART_SOLID_STR = "\u2665"

    internal class GlyphPlanBuffer(initialCapacity: Int = 64) {
        var count: Int = 0
        var sourceTexts: Array<String> = Array(initialCapacity) { "" }
        var startOffsets: IntArray = IntArray(initialCapacity)
        var endOffsets: IntArray = IntArray(initialCapacity)
        var useFallback: BooleanArray = BooleanArray(initialCapacity)
        var isHeart: BooleanArray = BooleanArray(initialCapacity)
        var centerX: FloatArray = FloatArray(initialCapacity)
        var centerY: FloatArray = FloatArray(initialCapacity)
        var localDrawX: FloatArray = FloatArray(initialCapacity)
        var localDrawY: FloatArray = FloatArray(initialCapacity)
        var rotDeg: FloatArray = FloatArray(initialCapacity)
        var scaleX: FloatArray = FloatArray(initialCapacity)
        var scaleY: FloatArray = FloatArray(initialCapacity)

        fun clear() {
            count = 0
        }

        fun ensureCapacity(required: Int) {
            if (required <= sourceTexts.size) return
            val next = max(required, sourceTexts.size * 2)
            sourceTexts = sourceTexts.copyOf(next).let { arr ->
                Array(next) { idx -> if (idx < sourceTexts.size) arr[idx] ?: "" else "" }
            }
            startOffsets = startOffsets.copyOf(next)
            endOffsets = endOffsets.copyOf(next)
            useFallback = useFallback.copyOf(next)
            isHeart = isHeart.copyOf(next)
            centerX = centerX.copyOf(next)
            centerY = centerY.copyOf(next)
            localDrawX = localDrawX.copyOf(next)
            localDrawY = localDrawY.copyOf(next)
            rotDeg = rotDeg.copyOf(next)
            scaleX = scaleX.copyOf(next)
            scaleY = scaleY.copyOf(next)
        }
    }

    internal data class CascadeMetrics(
        val totalWidth: Float,
        val totalHeight: Float,
        val glyphCount: Int
    )

    internal data class GlyphJitterTransform(
        val rotDeg: Float,
        val shiftPrimary: Float,
        val shiftOrthogonal: Float,
        val scaleX: Float,
        val scaleY: Float
    )

    class DrawScratch {
        internal val heartPath = Path()
        internal val boundsRect = Rect()
        internal val fontMetrics = Paint.FontMetrics()
        internal val runBuffer = ArrayList<TextRun>(4)
        internal val runTextBuilder = StringBuilder()
        internal var runWidths = FloatArray(16)
        internal val glyphPlan = GlyphPlanBuffer()
        internal var tokenStarts = IntArray(16)
        internal var tokenEnds = IntArray(16)
        internal var tokenWidths = FloatArray(16)

        internal fun ensureRunWidthCapacity(count: Int) {
            if (runWidths.size < count) {
                runWidths = FloatArray(count.coerceAtLeast(16))
            }
        }

        internal fun ensureTokenCapacity(count: Int) {
            if (tokenStarts.size < count) {
                val next = max(count, tokenStarts.size * 2)
                tokenStarts = tokenStarts.copyOf(next)
                tokenEnds = tokenEnds.copyOf(next)
                tokenWidths = tokenWidths.copyOf(next)
            }
        }
    }

    internal fun hashMix32(a: Int, b: Int, c: Int): Int {
        var h = a xor -0x61c88647 // 0x9E3779B9
        h = (h xor b) * -0x7a143595 // 0x85EBCA6B
        h = (h xor (h ushr 13)) xor c
        h = h * -0x3d4d51cb // 0xC2B2AE35
        return h xor (h ushr 16)
    }

    internal fun signedUnitFloat(seed: Int, lineIdx: Int, glyphIdx: Int, channel: Int): Float {
        val h = hashMix32(seed xor (channel * 0x45d9f3b), lineIdx, glyphIdx)
        val u = (h ushr 8).toFloat() / 16777215f
        return u * 2f - 1f
    }

    internal fun computeGlyphJitterTransform(
        seed: Int,
        lineIdx: Int,
        glyphIdx: Int,
        fontSize: Float,
        jitterAmount: Float
    ): GlyphJitterTransform {
        val intensity = TextBlock.clampJitterAmount(jitterAmount)
        if (intensity <= 0.001f) {
            return GlyphJitterTransform(0f, 0f, 0f, 1f, 1f)
        }
        val altSign = if ((glyphIdx and 1) == 0) 1f else -1f
        val rotNoise = signedUnitFloat(seed, lineIdx, glyphIdx, 1)
        val rotDeg = (altSign * 0.48f + rotNoise * 0.52f) * (14f * intensity)
        val shiftPrimary = signedUnitFloat(seed, lineIdx, glyphIdx, 2) * (fontSize * 0.14f * intensity)
        val shiftOrthogonal = signedUnitFloat(seed, lineIdx, glyphIdx, 3) * (fontSize * 0.045f * intensity)
        val scaleX = 1f + signedUnitFloat(seed, lineIdx, glyphIdx, 4) * (0.14f * intensity)
        val scaleY = 1f + signedUnitFloat(seed, lineIdx, glyphIdx, 5) * (0.16f * intensity)
        return GlyphJitterTransform(
            rotDeg = rotDeg,
            shiftPrimary = shiftPrimary,
            shiftOrthogonal = shiftOrthogonal,
            scaleX = scaleX,
            scaleY = scaleY
        )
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

    private inline fun forEachGraphemeClusterRange(
        text: String,
        onCluster: (start: Int, end: Int, baseCodePoint: Int) -> Unit
    ) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            var end = i + Character.charCount(cp)
            if ((cp == CODEPOINT_HEAVY_HEART || cp == CODEPOINT_SOLID_HEART || cp == CODEPOINT_WHITE_HEART) && end < text.length) {
                val vsCp = text.codePointAt(end)
                if (vsCp == CODEPOINT_VS15 || vsCp == CODEPOINT_VS16) {
                    end += Character.charCount(vsCp)
                }
            }
            while (end < text.length) {
                val nextCp = text.codePointAt(end)
                if (!isCombiningMark(nextCp)) break
                end += Character.charCount(nextCp)
            }
            onCluster(i, end, cp)
            i = end
        }
    }

    private fun isHeartCodePoint(cp: Int): Boolean =
        cp == CODEPOINT_HEAVY_HEART || cp == CODEPOINT_SOLID_HEART || cp == CODEPOINT_WHITE_HEART

    private fun shouldUseFallbackForCluster(
        rawCp: Int,
        primaryCoverage: FontGlyphCoverage,
        fallbackCoverage: FontGlyphCoverage
    ): Boolean {
        val resolvedCp = if (rawCp == CODEPOINT_HEAVY_HEART && fallbackCoverage.hasCodePoint(CODEPOINT_SOLID_HEART)) {
            CODEPOINT_SOLID_HEART
        } else {
            rawCp
        }
        return when {
            Character.isWhitespace(resolvedCp) -> false
            Character.isLetter(resolvedCp) || Character.isDigit(resolvedCp) ->
                !primaryCoverage.hasCodePoint(resolvedCp) && fallbackCoverage.hasCodePoint(resolvedCp)
            else -> fallbackCoverage.hasCodePoint(resolvedCp)
        }
    }

    internal fun computeCascadeMetrics(
        text: String,
        textPaint: Paint,
        maxSpanWidth: Float,
        lineSpacingMultiplier: Float,
        letterSpacing: Float,
        jitterAmount: Float,
        jitterSeed: Int,
        outlineWidthRatio: Float? = null,
        strokeWidthOverride: Float? = null,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null,
        scratch: DrawScratch = DrawScratch(),
        fallbackGlyphBoxMeasure: ((unitText: String, fontSize: Float) -> Pair<Float, Float>)? = null
    ): CascadeMetrics {
        return prepareCascadeGlyphs(
            text = text,
            textPaint = textPaint,
            bounds = null,
            alignment = TextAlignment.CENTER,
            maxSpanWidth = maxSpanWidth,
            lineSpacingMultiplier = lineSpacingMultiplier,
            letterSpacing = letterSpacing,
            jitterAmount = jitterAmount,
            jitterSeed = jitterSeed,
            outlineWidthRatio = outlineWidthRatio,
            strokeWidthOverride = strokeWidthOverride,
            disableFontBorder = disableFontBorder,
            fontFallback = fontFallback,
            scratch = scratch,
            fallbackGlyphBoxMeasure = fallbackGlyphBoxMeasure
        )
    }

    private fun prepareCascadeGlyphs(
        text: String,
        textPaint: Paint,
        bounds: RectF?,
        alignment: TextAlignment,
        maxSpanWidth: Float,
        lineSpacingMultiplier: Float,
        letterSpacing: Float,
        jitterAmount: Float,
        jitterSeed: Int,
        outlineWidthRatio: Float?,
        strokeWidthOverride: Float?,
        disableFontBorder: Boolean,
        fontFallback: TextFontFallback?,
        scratch: DrawScratch,
        fallbackGlyphBoxMeasure: ((unitText: String, fontSize: Float) -> Pair<Float, Float>)? = null
    ): CascadeMetrics {
        val glyphs = scratch.glyphPlan
        glyphs.clear()
        val fontSize = textPaint.textSize
        if (text.isBlank() || fontSize <= 0f) {
            return CascadeMetrics(0f, 0f, 0)
        }

        val intensity = TextBlock.clampJitterAmount(jitterAmount)
        val lineScale = (lineSpacingMultiplier / TextLayoutEngine.LINE_HEIGHT_MULTIPLIER).coerceIn(0.60f, 1.80f)
        val extraCharGap = fontSize * letterSpacing * 0.75f
        val baseGlyphGap = max(fontSize * 0.04f, (fontSize * 0.10f + extraCharGap) * lineScale)
        val spaceStepY = max(fontSize * 0.14f, fontSize * 0.26f * lineScale)
        val newlineStepY = max(fontSize * 0.24f, fontSize * 0.44f * lineScale)
        val outlineReserve = if (disableFontBorder) 0f else {
            (strokeWidthOverride ?: TextBlock.computeEffectiveStrokeWidth(fontSize, outlineWidthRatio)) * 0.55f
        }
        val safeMaxSpan = max(maxSpanWidth, fontSize)
        val baseTypeface = textPaint.typeface
        val fallbackTypeface = fontFallback?.fallbackTypeface
        val prevLetterSpacing = textPaint.letterSpacing
        textPaint.letterSpacing = 0f

        var curTopY = 0f
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxVisualHeight = 0f
        var visibleIdx = 0
        var pendingBreakY = 0f
        var hasSeenGlyph = false

        try {
            forEachGraphemeClusterRange(text) { start, end, cp ->
                if (Character.isWhitespace(cp)) {
                    if (hasSeenGlyph) {
                        val breakStep = if (cp == '\n'.code || cp == '\r'.code) newlineStepY else spaceStepY
                        pendingBreakY = max(pendingBreakY, breakStep)
                    }
                    return@forEachGraphemeClusterRange
                }

                if (hasSeenGlyph) {
                    curTopY += if (pendingBreakY > 0f) pendingBreakY else baseGlyphGap
                    pendingBreakY = 0f
                }

                val isHeartGlyph = isHeartCodePoint(cp) &&
                    (fontFallback == null || !fontFallback.fallbackCoverage.hasCodePoint(CODEPOINT_SOLID_HEART))
                val useFallbackFont = !isHeartGlyph && fontFallback != null &&
                    shouldUseFallbackForCluster(cp, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)
                val sourceStr: String
                val drawStart: Int
                val drawEnd: Int
                if (!isHeartGlyph && cp == CODEPOINT_HEAVY_HEART &&
                    fontFallback != null && fontFallback.fallbackCoverage.hasCodePoint(CODEPOINT_SOLID_HEART)
                ) {
                    sourceStr = HEART_SOLID_STR
                    drawStart = 0
                    drawEnd = 1
                } else {
                    sourceStr = text
                    drawStart = start
                    drawEnd = end
                }

                val gW: Float
                val gH: Float
                val localDrawX: Float
                val localDrawY: Float
                if (isHeartGlyph) {
                    gW = fontSize * 0.90f
                    gH = fontSize * 0.82f
                    localDrawX = 0f
                    localDrawY = 0f
                } else {
                    val wantedTf = if (useFallbackFont && fallbackTypeface != null) fallbackTypeface else baseTypeface
                    if (textPaint.typeface !== wantedTf) {
                        textPaint.typeface = wantedTf
                    }
                    textPaint.getTextBounds(sourceStr, drawStart, drawEnd, scratch.boundsRect)
                    val measuredW = scratch.boundsRect.width().toFloat()
                    val measuredH = scratch.boundsRect.height().toFloat()
                    if (measuredW <= 0f && measuredH <= 0f) {
                        val fallbackBox = fallbackGlyphBoxMeasure?.invoke(sourceStr.substring(drawStart, drawEnd), fontSize)
                        val fbW = fallbackBox?.first ?: (fontSize * 0.62f)
                        val fbH = fallbackBox?.second ?: (fontSize * 0.76f)
                        gW = fbW
                        gH = fbH
                        localDrawX = -fbW * 0.5f
                        localDrawY = fbH * 0.42f
                    } else {
                        gW = max(measuredW, fontSize * 0.22f)
                        gH = max(measuredH, fontSize * 0.30f)
                        localDrawX = -(scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                        localDrawY = -(scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                    }
                }

                val j = computeGlyphJitterTransform(
                    seed = jitterSeed,
                    lineIdx = 0,
                    glyphIdx = visibleIdx,
                    fontSize = fontSize,
                    jitterAmount = intensity
                )
                val maxStaggerRoom = max(0f, (safeMaxSpan * 0.90f - gW * j.scaleX - outlineReserve) * 0.5f)
                val desiredStagger = fontSize * (0.11f + 0.12f * intensity)
                val zigAlt = if ((visibleIdx and 1) == 0) -1f else 1f
                val zigNoise = if (intensity > 0.001f) 0.75f + 0.45f * abs(signedUnitFloat(jitterSeed, 0, visibleIdx, 6)) else 1.0f
                val zigX = min(desiredStagger, maxStaggerRoom) * zigAlt * zigNoise

                val cxLocal = zigX + j.shiftOrthogonal
                val cyLocal = curTopY + gH * 0.5f + j.shiftPrimary * 0.45f
                val rot = j.rotDeg + if (intensity > 0.001f) 0f else zigAlt * 2.0f

                val idx = glyphs.count
                glyphs.ensureCapacity(idx + 1)
                glyphs.sourceTexts[idx] = sourceStr
                glyphs.startOffsets[idx] = drawStart
                glyphs.endOffsets[idx] = drawEnd
                glyphs.useFallback[idx] = useFallbackFont
                glyphs.isHeart[idx] = isHeartGlyph
                glyphs.centerX[idx] = cxLocal
                glyphs.centerY[idx] = cyLocal
                glyphs.localDrawX[idx] = localDrawX
                glyphs.localDrawY[idx] = localDrawY
                glyphs.rotDeg[idx] = rot
                glyphs.scaleX[idx] = j.scaleX
                glyphs.scaleY[idx] = j.scaleY
                glyphs.count = idx + 1

                val scaledHalfW = gW * j.scaleX * 0.5f
                minX = min(minX, cxLocal - scaledHalfW)
                maxX = max(maxX, cxLocal + scaledHalfW)

                curTopY += gH
                maxVisualHeight = curTopY
                hasSeenGlyph = true
                visibleIdx++
            }
        } finally {
            textPaint.typeface = baseTypeface
            textPaint.letterSpacing = prevLetterSpacing
        }

        if (glyphs.count == 0 || minX > maxX) {
            return CascadeMetrics(0f, 0f, 0)
        }

        val totalWidth = (maxX - minX).coerceAtLeast(fontSize * 0.3f)
        val totalHeight = maxVisualHeight.coerceAtLeast(fontSize * 0.4f)

        if (bounds != null) {
            val effectiveAlign = if (alignment == TextAlignment.AUTO) TextAlignment.CENTER else alignment
            val targetStackCenterX = when (effectiveAlign) {
                TextAlignment.LEFT -> bounds.left + totalWidth * 0.5f + 4f + outlineReserve * 0.5f
                TextAlignment.RIGHT -> bounds.right - totalWidth * 0.5f - 4f - outlineReserve * 0.5f
                else -> bounds.centerX()
            }
            val shiftX = targetStackCenterX - (minX + maxX) * 0.5f
            val shiftY = bounds.centerY() - totalHeight * 0.5f
            for (i in 0 until glyphs.count) {
                glyphs.centerX[i] += shiftX
                glyphs.centerY[i] += shiftY
            }
        }

        return CascadeMetrics(totalWidth = totalWidth, totalHeight = totalHeight, glyphCount = glyphs.count)
    }

    private fun prepareHorizontalStyledGlyphs(
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokeWidthPx: Float,
        alignment: TextAlignment,
        fontFallback: TextFontFallback?,
        scratch: DrawScratch
    ) {
        val glyphs = scratch.glyphPlan
        glyphs.clear()
        val fontSize = layoutResult.fontSize
        val lines = layoutResult.lines
        if (lines.isEmpty() || fontSize <= 0f) return

        val flowMode = layoutResult.flowMode
        val jitterAmount = TextBlock.clampJitterAmount(layoutResult.jitterAmount)
        val seed = layoutResult.jitterSeed
        val letterSpacing = layoutResult.letterSpacing
        val baseTypeface = textPaint.typeface
        val prevLetterSpacing = textPaint.letterSpacing
        val tightMul = if (jitterAmount > 0.001f) 1f - jitterAmount * 0.045f else 1f
        val halfRefSpan = max(layoutResult.totalWidth * 0.5f, fontSize * 1.5f)
        val archAmp = if (flowMode == TextFlowMode.ARCH) {
            min(fontSize * 0.44f, max(fontSize * 0.18f, layoutResult.totalWidth * 0.09f))
        } else {
            0f
        }
        val waveAmp = if (flowMode == TextFlowMode.WAVE) fontSize * 0.22f else 0f
        val waveSeedPhase = if (jitterAmount > 0.001f) signedUnitFloat(seed, 0, 0, 7) * 1.2f else 0f
        val wavelength = max(fontSize * 2.8f, layoutResult.totalWidth * 0.42f)

        textPaint.letterSpacing = letterSpacing
        try {
            textPaint.getFontMetrics(scratch.fontMetrics)
            val textHeight = scratch.fontMetrics.descent - scratch.fontMetrics.ascent
            val lineSpacing = fontSize * layoutResult.lineSpacingMultiplier
            val totalBlockHeight = (lines.size - 1) * lineSpacing + textHeight
            val firstLineBaseline = bounds.centerY() - totalBlockHeight / 2f - scratch.fontMetrics.ascent
            val heartW = fontSize * 0.90f
            val heartAdvance = computeHeartAdvance(fontSize, letterSpacing) * tightMul

            for ((lineIdx, line) in lines.withIndex()) {
                if (line.isEmpty()) continue
                val lineY = firstLineBaseline + lineIdx * lineSpacing
                textPaint.typeface = baseTypeface
                textPaint.letterSpacing = letterSpacing
                val rawLineWidth = measureLineWidth(line, textPaint, fontFallback)
                val effectiveLineWidth = rawLineWidth * tightMul
                val extraPerGap = computeJustifyExtraSpacePerGap(
                    alignment = alignment,
                    line = line,
                    lineIndex = lineIdx,
                    totalLines = lines.size,
                    lineWidth = effectiveLineWidth,
                    boundsWidth = bounds.width(),
                    fontSize = fontSize,
                    paragraphEndIndices = layoutResult.paragraphEndIndices,
                    strokeWidthPx = strokeWidthPx
                )
                val gapCount = if (extraPerGap > 0f) countWordSpaceGaps(line) else 0
                val visualWidth = effectiveLineWidth + gapCount * extraPerGap
                val lineStartX = computeStartX(alignment, bounds, effectiveLineWidth)
                val lineCenterX = lineStartX + visualWidth * 0.5f
                val lineWavePhase = lineIdx * 0.9f + waveSeedPhase

                var curX = lineStartX
                var glyphIdxInLine = 0
                var seenVisibleInLine = false
                var pendingGapExtra = false

                if (fontFallback != null) {
                    forEachFallbackRun(line, textPaint, null, fontFallback, scratch) { runText ->
                        val activeTf = textPaint.typeface
                        val isFallbackRun = activeTf !== baseTypeface
                        var prefixPrevW = 0f
                        forEachGraphemeClusterRange(runText) { start, end, cp ->
                            textPaint.typeface = activeTf
                            textPaint.letterSpacing = letterSpacing
                            val prefixNextW = textPaint.measureText(runText, 0, end)
                            val adv = (prefixNextW - prefixPrevW) * tightMul
                            prefixPrevW = prefixNextW

                            if (Character.isWhitespace(cp)) {
                                curX += adv
                                if (seenVisibleInLine && extraPerGap > 0f && !pendingGapExtra) {
                                    curX += extraPerGap
                                    pendingGapExtra = true
                                }
                                glyphIdxInLine++
                                return@forEachGraphemeClusterRange
                            }
                            seenVisibleInLine = true
                            pendingGapExtra = false

                            textPaint.letterSpacing = 0f
                            textPaint.getTextBounds(runText, start, end, scratch.boundsRect)
                            val hasInkBounds = scratch.boundsRect.width() > 0 || scratch.boundsRect.height() > 0
                            val rawCx = if (hasInkBounds) {
                                curX + (scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                            } else {
                                curX + adv * 0.5f
                            }
                            val rawCy = if (hasInkBounds) {
                                lineY + (scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                            } else {
                                lineY - fontSize * 0.35f
                            }
                            val localDrawX = if (hasInkBounds) {
                                -(scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                            } else {
                                -adv * 0.5f
                            }
                            val localDrawY = if (hasInkBounds) {
                                -(scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                            } else {
                                fontSize * 0.35f
                            }

                            val (flowDy, flowRot) = computeHorizontalFlowOffset(
                                flowMode = flowMode,
                                gx = rawCx,
                                lineStartX = lineStartX,
                                lineCenterX = lineCenterX,
                                halfRefSpan = halfRefSpan,
                                archAmp = archAmp,
                                waveAmp = waveAmp,
                                wavelength = wavelength,
                                wavePhase = lineWavePhase
                            )
                            val j = computeGlyphJitterTransform(
                                seed = seed,
                                lineIdx = lineIdx,
                                glyphIdx = glyphIdxInLine,
                                fontSize = fontSize,
                                jitterAmount = jitterAmount
                            )

                            val idx = glyphs.count
                            glyphs.ensureCapacity(idx + 1)
                            glyphs.sourceTexts[idx] = runText
                            glyphs.startOffsets[idx] = start
                            glyphs.endOffsets[idx] = end
                            glyphs.useFallback[idx] = isFallbackRun
                            glyphs.isHeart[idx] = false
                            glyphs.centerX[idx] = rawCx + j.shiftOrthogonal
                            glyphs.centerY[idx] = rawCy + flowDy + j.shiftPrimary
                            glyphs.localDrawX[idx] = localDrawX
                            glyphs.localDrawY[idx] = localDrawY
                            glyphs.rotDeg[idx] = flowRot + j.rotDeg
                            glyphs.scaleX[idx] = j.scaleX
                            glyphs.scaleY[idx] = j.scaleY
                            glyphs.count = idx + 1

                            curX += adv
                            glyphIdxInLine++
                        }
                    }
                    textPaint.typeface = baseTypeface
                } else {
                    var segPrefixBase = 0
                    var prefixPrevW = 0f
                    forEachGraphemeClusterRange(line) { start, end, cp ->
                        if (isHeartCodePoint(cp)) {
                            val rawCx = curX + heartW * 0.5f
                            val rawCy = lineY - fontSize * 0.35f
                            val (flowDy, flowRot) = computeHorizontalFlowOffset(
                                flowMode = flowMode,
                                gx = rawCx,
                                lineStartX = lineStartX,
                                lineCenterX = lineCenterX,
                                halfRefSpan = halfRefSpan,
                                archAmp = archAmp,
                                waveAmp = waveAmp,
                                wavelength = wavelength,
                                wavePhase = lineWavePhase
                            )
                            val j = computeGlyphJitterTransform(
                                seed = seed,
                                lineIdx = lineIdx,
                                glyphIdx = glyphIdxInLine,
                                fontSize = fontSize,
                                jitterAmount = jitterAmount
                            )
                            val idx = glyphs.count
                            glyphs.ensureCapacity(idx + 1)
                            glyphs.sourceTexts[idx] = line
                            glyphs.startOffsets[idx] = start
                            glyphs.endOffsets[idx] = end
                            glyphs.useFallback[idx] = false
                            glyphs.isHeart[idx] = true
                            glyphs.centerX[idx] = rawCx + j.shiftOrthogonal
                            glyphs.centerY[idx] = rawCy + flowDy + j.shiftPrimary
                            glyphs.localDrawX[idx] = 0f
                            glyphs.localDrawY[idx] = 0f
                            glyphs.rotDeg[idx] = flowRot + j.rotDeg
                            glyphs.scaleX[idx] = j.scaleX
                            glyphs.scaleY[idx] = j.scaleY
                            glyphs.count = idx + 1

                            curX += heartAdvance
                            seenVisibleInLine = true
                            pendingGapExtra = false
                            glyphIdxInLine++
                            segPrefixBase = end
                            prefixPrevW = 0f
                            return@forEachGraphemeClusterRange
                        }

                        textPaint.letterSpacing = letterSpacing
                        val prefixNextW = textPaint.measureText(line, segPrefixBase, end)
                        val adv = (prefixNextW - prefixPrevW) * tightMul
                        prefixPrevW = prefixNextW

                        if (Character.isWhitespace(cp)) {
                            curX += adv
                            if (seenVisibleInLine && extraPerGap > 0f && !pendingGapExtra) {
                                curX += extraPerGap
                                pendingGapExtra = true
                            }
                            glyphIdxInLine++
                            return@forEachGraphemeClusterRange
                        }
                        seenVisibleInLine = true
                        pendingGapExtra = false

                        textPaint.letterSpacing = 0f
                        textPaint.getTextBounds(line, start, end, scratch.boundsRect)
                        val hasInkBounds = scratch.boundsRect.width() > 0 || scratch.boundsRect.height() > 0
                        val rawCx = if (hasInkBounds) {
                            curX + (scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                        } else {
                            curX + adv * 0.5f
                        }
                        val rawCy = if (hasInkBounds) {
                            lineY + (scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                        } else {
                            lineY - fontSize * 0.35f
                        }
                        val localDrawX = if (hasInkBounds) {
                            -(scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                        } else {
                            -adv * 0.5f
                        }
                        val localDrawY = if (hasInkBounds) {
                            -(scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                        } else {
                            fontSize * 0.35f
                        }

                        val (flowDy, flowRot) = computeHorizontalFlowOffset(
                            flowMode = flowMode,
                            gx = rawCx,
                            lineStartX = lineStartX,
                            lineCenterX = lineCenterX,
                            halfRefSpan = halfRefSpan,
                            archAmp = archAmp,
                            waveAmp = waveAmp,
                            wavelength = wavelength,
                            wavePhase = lineWavePhase
                        )
                        val j = computeGlyphJitterTransform(
                            seed = seed,
                            lineIdx = lineIdx,
                            glyphIdx = glyphIdxInLine,
                            fontSize = fontSize,
                            jitterAmount = jitterAmount
                        )

                        val idx = glyphs.count
                        glyphs.ensureCapacity(idx + 1)
                        glyphs.sourceTexts[idx] = line
                        glyphs.startOffsets[idx] = start
                        glyphs.endOffsets[idx] = end
                        glyphs.useFallback[idx] = false
                        glyphs.isHeart[idx] = false
                        glyphs.centerX[idx] = rawCx + j.shiftOrthogonal
                        glyphs.centerY[idx] = rawCy + flowDy + j.shiftPrimary
                        glyphs.localDrawX[idx] = localDrawX
                        glyphs.localDrawY[idx] = localDrawY
                        glyphs.rotDeg[idx] = flowRot + j.rotDeg
                        glyphs.scaleX[idx] = j.scaleX
                        glyphs.scaleY[idx] = j.scaleY
                        glyphs.count = idx + 1

                        curX += adv
                        glyphIdxInLine++
                    }
                }
            }
        } finally {
            textPaint.typeface = baseTypeface
            textPaint.letterSpacing = prevLetterSpacing
        }
    }

    private fun prepareVerticalStyledGlyphs(
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        fontFallback: TextFontFallback?,
        scratch: DrawScratch
    ) {
        val glyphs = scratch.glyphPlan
        glyphs.clear()
        val fontSize = layoutResult.fontSize
        val lines = layoutResult.lines
        if (lines.isEmpty() || fontSize <= 0f) return

        val flowMode = layoutResult.flowMode
        val jitterAmount = TextBlock.clampJitterAmount(layoutResult.jitterAmount)
        val seed = layoutResult.jitterSeed
        val baseTypeface = textPaint.typeface
        val prevLetterSpacing = textPaint.letterSpacing
        textPaint.letterSpacing = 0f

        try {
            var currentX = bounds.right - (bounds.width() - layoutResult.totalWidth) / 2f - (layoutResult.lineHeights.firstOrNull() ?: 0f) / 2f
            val boundsRect = scratch.boundsRect
            val fontMetrics = scratch.fontMetrics
            if (fontFallback == null) {
                textPaint.getFontMetrics(fontMetrics)
            }
            val columnGapScale = layoutResult.lineSpacingMultiplier / TextLayoutEngine.LINE_HEIGHT_MULTIPLIER
            val heartW = fontSize * 0.90f
            val heartH = fontSize * 0.82f
            val waveSeedPhase = if (jitterAmount > 0.001f) signedUnitFloat(seed, 0, 0, 7) * 1.2f else 0f

            for ((colIdx, line) in lines.withIndex()) {
                val colHeight = calculateVerticalLineHeight(
                    line = line,
                    paint = textPaint,
                    fontFallback = fontFallback,
                    bounds = boundsRect,
                    fontMetrics = fontMetrics,
                    scratch = scratch,
                    letterSpacing = layoutResult.letterSpacing
                )
                val colTopY = bounds.top + (bounds.height() - colHeight) / 2f
                val colCenterY = colTopY + colHeight * 0.5f
                val halfSpan = max(colHeight * 0.5f, fontSize * 1.5f)
                val archAmp = if (flowMode == TextFlowMode.ARCH) {
                    min(fontSize * 0.36f, max(fontSize * 0.14f, colHeight * 0.08f))
                } else {
                    0f
                }
                val waveAmp = if (flowMode == TextFlowMode.WAVE) fontSize * 0.18f else 0f
                val wavelength = max(fontSize * 2.8f, colHeight * 0.42f)
                val colWavePhase = colIdx * 0.9f + waveSeedPhase

                var currentY = colTopY
                var glyphIdx = 0

                if (fontFallback != null) {
                    forEachFallbackRun(line, textPaint, null, fontFallback, scratch) { runText ->
                        val activeTf = textPaint.typeface
                        val isFallbackRun = activeTf !== baseTypeface
                        textPaint.getFontMetrics(fontMetrics)
                        val extraGap = computeVerticalExtraCharGap(fontMetrics.descent, fontSize, layoutResult.letterSpacing)
                        val charStepDescent = fontMetrics.descent + extraGap
                        forEachGraphemeClusterRange(runText) { start, end, cp ->
                            val charWidth = textPaint.measureText(runText, start, end)
                            textPaint.getTextBounds(runText, start, end, boundsRect)
                            val charX = currentX - charWidth / 2f
                            currentY += boundsRect.height()

                            if (!Character.isWhitespace(cp)) {
                                val hasInkBounds = boundsRect.width() > 0 || boundsRect.height() > 0
                                val rawCx = if (hasInkBounds) charX + (boundsRect.left + boundsRect.right) * 0.5f else currentX
                                val rawCy = if (hasInkBounds) currentY + (boundsRect.top + boundsRect.bottom) * 0.5f else currentY - fontSize * 0.35f
                                val (flowDx, flowRot) = computeVerticalFlowOffset(
                                    flowMode = flowMode,
                                    gy = rawCy,
                                    colStartY = colTopY,
                                    colCenterY = colCenterY,
                                    halfSpan = halfSpan,
                                    archAmp = archAmp,
                                    waveAmp = waveAmp,
                                    wavelength = wavelength,
                                    wavePhase = colWavePhase
                                )
                                val j = computeGlyphJitterTransform(
                                    seed = seed,
                                    lineIdx = colIdx,
                                    glyphIdx = glyphIdx,
                                    fontSize = fontSize,
                                    jitterAmount = jitterAmount
                                )
                                val idx = glyphs.count
                                glyphs.ensureCapacity(idx + 1)
                                glyphs.sourceTexts[idx] = runText
                                glyphs.startOffsets[idx] = start
                                glyphs.endOffsets[idx] = end
                                glyphs.useFallback[idx] = isFallbackRun
                                glyphs.isHeart[idx] = false
                                glyphs.centerX[idx] = rawCx + flowDx + j.shiftPrimary
                                glyphs.centerY[idx] = rawCy + j.shiftOrthogonal
                                glyphs.localDrawX[idx] = if (hasInkBounds) -(boundsRect.left + boundsRect.right) * 0.5f else -charWidth * 0.5f
                                glyphs.localDrawY[idx] = if (hasInkBounds) -(boundsRect.top + boundsRect.bottom) * 0.5f else fontSize * 0.35f
                                glyphs.rotDeg[idx] = flowRot + j.rotDeg
                                glyphs.scaleX[idx] = j.scaleX
                                glyphs.scaleY[idx] = j.scaleY
                                glyphs.count = idx + 1
                            }

                            currentY += charStepDescent
                            glyphIdx++
                        }
                    }
                    textPaint.typeface = baseTypeface
                } else {
                    val extraGap = computeVerticalExtraCharGap(fontMetrics.descent, fontSize, layoutResult.letterSpacing)
                    val charStepDescent = fontMetrics.descent + extraGap
                    forEachGraphemeClusterRange(line) { start, end, cp ->
                        if (isHeartCodePoint(cp)) {
                            val rawCy = currentY + heartH * 0.5f
                            val (flowDx, flowRot) = computeVerticalFlowOffset(
                                flowMode = flowMode,
                                gy = rawCy,
                                colStartY = colTopY,
                                colCenterY = colCenterY,
                                halfSpan = halfSpan,
                                archAmp = archAmp,
                                waveAmp = waveAmp,
                                wavelength = wavelength,
                                wavePhase = colWavePhase
                            )
                            val j = computeGlyphJitterTransform(
                                seed = seed,
                                lineIdx = colIdx,
                                glyphIdx = glyphIdx,
                                fontSize = fontSize,
                                jitterAmount = jitterAmount
                            )
                            val idx = glyphs.count
                            glyphs.ensureCapacity(idx + 1)
                            glyphs.sourceTexts[idx] = line
                            glyphs.startOffsets[idx] = start
                            glyphs.endOffsets[idx] = end
                            glyphs.useFallback[idx] = false
                            glyphs.isHeart[idx] = true
                            glyphs.centerX[idx] = currentX + flowDx + j.shiftPrimary
                            glyphs.centerY[idx] = rawCy + j.shiftOrthogonal
                            glyphs.localDrawX[idx] = 0f
                            glyphs.localDrawY[idx] = 0f
                            glyphs.rotDeg[idx] = flowRot + j.rotDeg
                            glyphs.scaleX[idx] = j.scaleX
                            glyphs.scaleY[idx] = j.scaleY
                            glyphs.count = idx + 1
                            currentY += heartH + charStepDescent
                            glyphIdx++
                            return@forEachGraphemeClusterRange
                        }

                        val charWidth = textPaint.measureText(line, start, end)
                        textPaint.getTextBounds(line, start, end, boundsRect)
                        val charX = currentX - charWidth / 2f
                        currentY += boundsRect.height()

                        if (!Character.isWhitespace(cp)) {
                            val hasInkBounds = boundsRect.width() > 0 || boundsRect.height() > 0
                            val rawCx = if (hasInkBounds) charX + (boundsRect.left + boundsRect.right) * 0.5f else currentX
                            val rawCy = if (hasInkBounds) currentY + (boundsRect.top + boundsRect.bottom) * 0.5f else currentY - fontSize * 0.35f
                            val (flowDx, flowRot) = computeVerticalFlowOffset(
                                flowMode = flowMode,
                                gy = rawCy,
                                colStartY = colTopY,
                                colCenterY = colCenterY,
                                halfSpan = halfSpan,
                                archAmp = archAmp,
                                waveAmp = waveAmp,
                                wavelength = wavelength,
                                wavePhase = colWavePhase
                            )
                            val j = computeGlyphJitterTransform(
                                seed = seed,
                                lineIdx = colIdx,
                                glyphIdx = glyphIdx,
                                fontSize = fontSize,
                                jitterAmount = jitterAmount
                            )
                            val idx = glyphs.count
                            glyphs.ensureCapacity(idx + 1)
                            glyphs.sourceTexts[idx] = line
                            glyphs.startOffsets[idx] = start
                            glyphs.endOffsets[idx] = end
                            glyphs.useFallback[idx] = false
                            glyphs.isHeart[idx] = false
                            glyphs.centerX[idx] = rawCx + flowDx + j.shiftPrimary
                            glyphs.centerY[idx] = rawCy + j.shiftOrthogonal
                            glyphs.localDrawX[idx] = if (hasInkBounds) -(boundsRect.left + boundsRect.right) * 0.5f else -charWidth * 0.5f
                            glyphs.localDrawY[idx] = if (hasInkBounds) -(boundsRect.top + boundsRect.bottom) * 0.5f else fontSize * 0.35f
                            glyphs.rotDeg[idx] = flowRot + j.rotDeg
                            glyphs.scaleX[idx] = j.scaleX
                            glyphs.scaleY[idx] = j.scaleY
                            glyphs.count = idx + 1
                        }

                        currentY += charStepDescent
                        glyphIdx++
                    }
                }

                if (colIdx + 1 < layoutResult.lineHeights.size) {
                    currentX -= layoutResult.lineHeights[colIdx + 1] * 1.2f * columnGapScale
                }
            }
        } finally {
            textPaint.typeface = baseTypeface
            textPaint.letterSpacing = prevLetterSpacing
        }
    }

    private fun computeHorizontalFlowOffset(
        flowMode: TextFlowMode,
        gx: Float,
        lineStartX: Float,
        lineCenterX: Float,
        halfRefSpan: Float,
        archAmp: Float,
        waveAmp: Float,
        wavelength: Float,
        wavePhase: Float
    ): Pair<Float, Float> {
        return when (flowMode) {
            TextFlowMode.ARCH -> {
                val u = ((gx - lineCenterX) / halfRefSpan).coerceIn(-1.2f, 1.2f)
                val dy = archAmp * (u * u - 0.35f)
                val rot = (u * 13f).coerceIn(-16f, 16f)
                dy to rot
            }
            TextFlowMode.WAVE -> {
                val theta = ((gx - lineStartX) / wavelength) * PI.toFloat() + wavePhase
                val dy = waveAmp * sin(theta)
                val rot = cos(theta) * 9f
                dy to rot
            }
            else -> 0f to 0f
        }
    }

    private fun computeVerticalFlowOffset(
        flowMode: TextFlowMode,
        gy: Float,
        colStartY: Float,
        colCenterY: Float,
        halfSpan: Float,
        archAmp: Float,
        waveAmp: Float,
        wavelength: Float,
        wavePhase: Float
    ): Pair<Float, Float> {
        return when (flowMode) {
            TextFlowMode.ARCH -> {
                val v = ((gy - colCenterY) / halfSpan).coerceIn(-1.2f, 1.2f)
                val dx = archAmp * (0.35f - v * v)
                val rot = (v * 11f).coerceIn(-14f, 14f)
                dx to rot
            }
            TextFlowMode.WAVE -> {
                val theta = ((gy - colStartY) / wavelength) * PI.toFloat() + wavePhase
                val dx = waveAmp * sin(theta)
                val rot = -cos(theta) * 8f
                dx to rot
            }
            else -> 0f to 0f
        }
    }

    private fun renderPreparedGlyphPass(
        canvas: Canvas,
        paint: Paint,
        baseTypeface: Typeface?,
        fallbackTypeface: Typeface?,
        fontSize: Float,
        scratch: DrawScratch
    ) {
        val glyphs = scratch.glyphPlan
        if (glyphs.count <= 0) return
        val heartW = fontSize * 0.90f
        val heartH = fontSize * 0.82f
        val prevLetterSpacing = paint.letterSpacing
        paint.letterSpacing = 0f
        try {
            for (i in 0 until glyphs.count) {
                val cx = glyphs.centerX[i]
                val cy = glyphs.centerY[i]
                val rot = glyphs.rotDeg[i]
                val sx = glyphs.scaleX[i]
                val sy = glyphs.scaleY[i]

                canvas.save()
                canvas.translate(cx, cy)
                if (rot != 0f) canvas.rotate(rot)
                if (sx != 1f || sy != 1f) canvas.scale(sx, sy)

                if (glyphs.isHeart[i]) {
                    createMangaHeartPath(0f, 0f, heartW * 0.90f, heartH * 0.90f, scratch.heartPath)
                    canvas.drawPath(scratch.heartPath, paint)
                } else {
                    val wantedTf = if (glyphs.useFallback[i] && fallbackTypeface != null) fallbackTypeface else baseTypeface
                    if (paint.typeface !== wantedTf) {
                        paint.typeface = wantedTf
                    }
                    canvas.drawText(
                        glyphs.sourceTexts[i],
                        glyphs.startOffsets[i],
                        glyphs.endOffsets[i],
                        glyphs.localDrawX[i],
                        glyphs.localDrawY[i],
                        paint
                    )
                }
                canvas.restore()
            }
        } finally {
            paint.typeface = baseTypeface
            paint.letterSpacing = prevLetterSpacing
        }
    }

    private fun shouldUseStyledTwoPass(layoutResult: LayoutResult): Boolean {
        return layoutResult.flowMode != TextFlowMode.NORMAL ||
            layoutResult.jitterAmount > 0.001f ||
            layoutResult.letterSpacing < -0.005f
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

    internal fun countWordSpaceGaps(line: String): Int {
        var gaps = 0
        var seenNonSpace = false
        var inGap = false
        for (i in 0 until line.length) {
            if (line[i].isWhitespace()) {
                if (seenNonSpace) inGap = true
            } else {
                if (inGap) gaps++
                seenNonSpace = true
                inGap = false
            }
        }
        return gaps
    }

    internal fun computeJustifyTargetSpan(
        boundsWidth: Float,
        lineWidth: Float,
        strokeWidthPx: Float = 0f
    ): Float {
        val rightMargin = max(4f, strokeWidthPx * 0.40f).coerceAtMost(boundsWidth * 0.15f)
        return (boundsWidth - 4f - rightMargin).coerceAtLeast(lineWidth)
    }

    internal fun computeJustifyExtraSpacePerGap(
        alignment: TextAlignment,
        line: String,
        lineIndex: Int,
        totalLines: Int,
        lineWidth: Float,
        boundsWidth: Float,
        fontSize: Float,
        paragraphEndIndices: Set<Int> = emptySet(),
        strokeWidthPx: Float = 0f
    ): Float {
        if (alignment != TextAlignment.JUSTIFY) return 0f
        if (totalLines <= 1 || lineIndex >= totalLines - 1) return 0f
        if (lineIndex in paragraphEndIndices) return 0f
        val gapCount = countWordSpaceGaps(line)
        if (gapCount <= 0) return 0f
        val targetSpan = computeJustifyTargetSpan(boundsWidth, lineWidth, strokeWidthPx)
        val slack = targetSpan - lineWidth
        if (slack <= 1f) return 0f
        val extraPerGap = slack / gapCount
        val maxSafeExtra = max(fontSize * 2.2f, 24f)
        return if (extraPerGap <= maxSafeExtra) extraPerGap else 0f
    }

    fun computeStartX(alignment: TextAlignment, bounds: RectF, lineWidth: Float): Float {
        val effectiveAlignment = if (alignment == TextAlignment.AUTO) TextAlignment.CENTER else alignment
        return when (effectiveAlignment) {
            TextAlignment.LEFT, TextAlignment.JUSTIFY -> bounds.left + 4f
            TextAlignment.RIGHT -> bounds.right - lineWidth - 4f
            else -> bounds.centerX() - lineWidth / 2f
        }
    }

    private fun drawHorizontalSegment(
        canvas: Canvas,
        segment: String,
        startX: Float,
        lineY: Float,
        letterSpacing: Float,
        textPaint: Paint,
        strokePaint: Paint?,
        disableFontBorder: Boolean,
        fontFallback: TextFontFallback?,
        scratch: DrawScratch
    ) {
        if (segment.isEmpty()) return
        val heartPath = scratch.heartPath
        if (fontFallback != null) {
            when (classifySingleFallbackState(segment, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)) {
                SINGLE_RUN_PRIMARY -> {
                    if (!disableFontBorder && strokePaint != null) {
                        canvas.drawText(segment, startX, lineY, strokePaint)
                    }
                    canvas.drawText(segment, startX, lineY, textPaint)
                }
                SINGLE_RUN_FALLBACK -> {
                    val origTextTypeface = textPaint.typeface
                    val origStrokeTypeface = strokePaint?.typeface
                    try {
                        textPaint.typeface = fontFallback.fallbackTypeface
                        strokePaint?.typeface = fontFallback.fallbackTypeface
                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(segment, startX, lineY, strokePaint)
                        }
                        canvas.drawText(segment, startX, lineY, textPaint)
                    } finally {
                        textPaint.typeface = origTextTypeface
                        strokePaint?.typeface = origStrokeTypeface
                    }
                }
                else -> {
                    segmentLineRunsInto(
                        segment,
                        fontFallback.primaryCoverage,
                        fontFallback.fallbackCoverage,
                        scratch.runBuffer,
                        scratch.runTextBuilder
                    )
                    val runs = scratch.runBuffer
                    scratch.ensureRunWidthCapacity(runs.size)
                    val origTextTypeface = textPaint.typeface
                    val origStrokeTypeface = strokePaint?.typeface
                    try {
                        for (ri in 0 until runs.size) {
                            val run = runs[ri]
                            textPaint.typeface = if (run.useFallbackFont) fontFallback.fallbackTypeface else origTextTypeface
                            scratch.runWidths[ri] = textPaint.measureText(run.text)
                        }
                        var curX = startX
                        for (ri in 0 until runs.size) {
                            val run = runs[ri]
                            val tf = if (run.useFallbackFont) fontFallback.fallbackTypeface else origTextTypeface
                            textPaint.typeface = tf
                            strokePaint?.typeface = tf
                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(run.text, curX, lineY, strokePaint)
                            }
                            canvas.drawText(run.text, curX, lineY, textPaint)
                            curX += scratch.runWidths[ri]
                        }
                    } finally {
                        textPaint.typeface = origTextTypeface
                        strokePaint?.typeface = origStrokeTypeface
                    }
                }
            }
        } else if (!segment.contains('♥') && !segment.contains('♡')) {
            if (!disableFontBorder && strokePaint != null) {
                canvas.drawText(segment, startX, lineY, strokePaint)
            }
            canvas.drawText(segment, startX, lineY, textPaint)
        } else {
            val fontSize = textPaint.textSize
            val heartW = fontSize * 0.90f
            val heartH = fontSize * 0.82f
            val heartAdvance = computeHeartAdvance(fontSize, letterSpacing)
            val heartCy = lineY - fontSize * 0.35f

            var curX = startX
            var textStartIndex = -1

            for (i in segment.indices) {
                val c = segment[i]
                if (c == '♥' || c == '♡') {
                    if (textStartIndex != -1) {
                        val chunkW = textPaint.measureText(segment, textStartIndex, i)
                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(segment, textStartIndex, i, curX, lineY, strokePaint)
                        }
                        canvas.drawText(segment, textStartIndex, i, curX, lineY, textPaint)
                        curX += chunkW
                        textStartIndex = -1
                    }

                    val heartCx = curX + heartW / 2f
                    createMangaHeartPath(heartCx, heartCy, heartW * 0.90f, heartH * 0.90f, heartPath)

                    if (!disableFontBorder && strokePaint != null) {
                        canvas.drawPath(heartPath, strokePaint)
                    }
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
                    canvas.drawText(segment, textStartIndex, segment.length, curX, lineY, strokePaint)
                }
                canvas.drawText(segment, textStartIndex, segment.length, curX, lineY, textPaint)
            }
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
        if (layoutResult.flowMode == TextFlowMode.CASCADE) {
            val joined = layoutResult.lines.joinToString("\n")
            val prevTextLetterSpacing = textPaint.letterSpacing
            val prevStrokeLetterSpacing = strokePaint?.letterSpacing
            val baseTextTf = textPaint.typeface
            val baseStrokeTf = strokePaint?.typeface
            try {
                prepareCascadeGlyphs(
                    text = joined,
                    textPaint = textPaint,
                    bounds = bounds,
                    alignment = alignment,
                    maxSpanWidth = bounds.width(),
                    lineSpacingMultiplier = layoutResult.lineSpacingMultiplier,
                    letterSpacing = layoutResult.letterSpacing,
                    jitterAmount = layoutResult.jitterAmount,
                    jitterSeed = layoutResult.jitterSeed,
                    outlineWidthRatio = null,
                    strokeWidthOverride = strokePaint?.strokeWidth,
                    disableFontBorder = disableFontBorder,
                    fontFallback = fontFallback,
                    scratch = s
                )
                if (!disableFontBorder && strokePaint != null) {
                    renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s
                    )
                }
                renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s
                )
            } finally {
                textPaint.typeface = baseTextTf
                textPaint.letterSpacing = prevTextLetterSpacing
                if (strokePaint != null) {
                    strokePaint.typeface = baseStrokeTf
                    if (prevStrokeLetterSpacing != null) {
                        strokePaint.letterSpacing = prevStrokeLetterSpacing
                    }
                }
            }
            return
        }

        if (shouldUseStyledTwoPass(layoutResult)) {
            val prevTextLetterSpacing = textPaint.letterSpacing
            val prevStrokeLetterSpacing = strokePaint?.letterSpacing
            val baseTextTf = textPaint.typeface
            val baseStrokeTf = strokePaint?.typeface
            try {
                prepareHorizontalStyledGlyphs(
                    layoutResult = layoutResult,
                    bounds = bounds,
                    textPaint = textPaint,
                    strokeWidthPx = if (!disableFontBorder && strokePaint != null) strokePaint.strokeWidth else 0f,
                    alignment = alignment,
                    fontFallback = fontFallback,
                    scratch = s
                )
                if (!disableFontBorder && strokePaint != null) {
                    renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s
                    )
                }
                renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s
                )
            } finally {
                textPaint.typeface = baseTextTf
                textPaint.letterSpacing = prevTextLetterSpacing
                if (strokePaint != null) {
                    strokePaint.typeface = baseStrokeTf
                    if (prevStrokeLetterSpacing != null) {
                        strokePaint.letterSpacing = prevStrokeLetterSpacing
                    }
                }
            }
            return
        }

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

            val strokePxForJustify = if (!disableFontBorder && strokePaint != null) strokePaint.strokeWidth else 0f

            for ((index, line) in layoutResult.lines.withIndex()) {
                if (line.isEmpty()) continue
                val lineY = firstLineBaseline + index * lineSpacing
                val lineWidth = measureLineWidth(line, textPaint, fontFallback)
                val extraPerGap = computeJustifyExtraSpacePerGap(
                    alignment = alignment,
                    line = line,
                    lineIndex = index,
                    totalLines = layoutResult.lines.size,
                    lineWidth = lineWidth,
                    boundsWidth = bounds.width(),
                    fontSize = layoutResult.fontSize,
                    paragraphEndIndices = layoutResult.paragraphEndIndices,
                    strokeWidthPx = strokePxForJustify
                )

                if (extraPerGap <= 0f) {
                    val startX = computeStartX(alignment, bounds, lineWidth)
                    drawHorizontalSegment(
                        canvas = canvas,
                        segment = line,
                        startX = startX,
                        lineY = lineY,
                        letterSpacing = layoutResult.letterSpacing,
                        textPaint = textPaint,
                        strokePaint = strokePaint,
                        disableFontBorder = disableFontBorder,
                        fontFallback = fontFallback,
                        scratch = s
                    )
                } else {
                    var tokenCount = 0
                    var i = 0
                    var totalTokensW = 0f
                    while (i < line.length) {
                        while (i < line.length && line[i].isWhitespace()) i++
                        if (i >= line.length) break
                        val start = i
                        while (i < line.length && !line[i].isWhitespace()) i++
                        val end = i
                        val token = line.substring(start, end)
                        val tokenW = measureLineWidth(token, textPaint, fontFallback)
                        s.ensureTokenCapacity(tokenCount + 1)
                        s.tokenStarts[tokenCount] = start
                        s.tokenEnds[tokenCount] = end
                        s.tokenWidths[tokenCount] = tokenW
                        totalTokensW += tokenW
                        tokenCount++
                    }
                    if (tokenCount >= 2) {
                        val targetSpan = computeJustifyTargetSpan(bounds.width(), lineWidth, strokePxForJustify)
                        val stepGap = ((targetSpan - totalTokensW) / (tokenCount - 1)).coerceAtLeast(0f)
                        var curX = bounds.left + 4f
                        for (ti in 0 until tokenCount) {
                            val token = line.substring(s.tokenStarts[ti], s.tokenEnds[ti])
                            drawHorizontalSegment(
                                canvas = canvas,
                                segment = token,
                                startX = curX,
                                lineY = lineY,
                                letterSpacing = layoutResult.letterSpacing,
                                textPaint = textPaint,
                                strokePaint = strokePaint,
                                disableFontBorder = disableFontBorder,
                                fontFallback = fontFallback,
                                scratch = s
                            )
                            curX += s.tokenWidths[ti] + stepGap
                        }
                    } else {
                        drawHorizontalSegment(
                            canvas = canvas,
                            segment = line,
                            startX = bounds.left + 4f,
                            lineY = lineY,
                            letterSpacing = layoutResult.letterSpacing,
                            textPaint = textPaint,
                            strokePaint = strokePaint,
                            disableFontBorder = disableFontBorder,
                            fontFallback = fontFallback,
                            scratch = s
                        )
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
        if (layoutResult.flowMode == TextFlowMode.CASCADE) {
            drawHorizontalText(
                canvas = canvas,
                layoutResult = layoutResult,
                bounds = bounds,
                textPaint = textPaint,
                strokePaint = strokePaint,
                alignment = TextAlignment.CENTER,
                disableFontBorder = disableFontBorder,
                fontFallback = fontFallback,
                scratch = s
            )
            return
        }

        if (shouldUseStyledTwoPass(layoutResult)) {
            val prevTextLetterSpacing = textPaint.letterSpacing
            val prevStrokeLetterSpacing = strokePaint?.letterSpacing
            val baseTextTf = textPaint.typeface
            val baseStrokeTf = strokePaint?.typeface
            try {
                prepareVerticalStyledGlyphs(
                    layoutResult = layoutResult,
                    bounds = bounds,
                    textPaint = textPaint,
                    fontFallback = fontFallback,
                    scratch = s
                )
                if (!disableFontBorder && strokePaint != null) {
                    renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s
                    )
                }
                renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s
                )
            } finally {
                textPaint.typeface = baseTextTf
                textPaint.letterSpacing = prevTextLetterSpacing
                if (strokePaint != null) {
                    strokePaint.typeface = baseStrokeTf
                    if (prevStrokeLetterSpacing != null) {
                        strokePaint.letterSpacing = prevStrokeLetterSpacing
                    }
                }
            }
            return
        }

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
