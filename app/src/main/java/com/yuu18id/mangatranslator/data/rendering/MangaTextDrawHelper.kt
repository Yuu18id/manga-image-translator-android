package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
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

    data class FallbackRunPaintSpec(
        val text: String,
        val useFallbackFont: Boolean,
        val effectiveFontSize: Float,
        val effectiveLetterSpacing: Float
    )

    fun buildFallbackRunPaintSpecs(
        line: String,
        baseFontSize: Float,
        baseLetterSpacing: Float,
        primaryCoverage: FontGlyphCoverage,
        fallbackCoverage: FontGlyphCoverage,
        fallbackSizeScale: Float
    ): List<FallbackRunPaintSpec> {
        val runs = segmentLineRuns(line, primaryCoverage, fallbackCoverage)
        return runs.map { run ->
            val effectiveSize = if (run.useFallbackFont) {
                TextFontFallback.resolveScaledTextSize(baseFontSize, fallbackSizeScale)
            } else {
                baseFontSize
            }
            val effectiveSpacing = if (run.useFallbackFont) {
                TextFontFallback.resolveCompensatedLetterSpacing(baseLetterSpacing, fallbackSizeScale)
            } else {
                baseLetterSpacing
            }
            FallbackRunPaintSpec(
                text = run.text,
                useFallbackFont = run.useFallbackFont,
                effectiveFontSize = effectiveSize,
                effectiveLetterSpacing = effectiveSpacing
            )
        }
    }

    internal const val CODEPOINT_HEAVY_HEART = 0x2764 // ❤
    internal const val CODEPOINT_SOLID_HEART = 0x2665 // ♥
    private const val CODEPOINT_WHITE_HEART = 0x2661 // ♡
    private const val CODEPOINT_VS15 = 0xFE0E
    private const val CODEPOINT_VS16 = 0xFE0F
    internal const val HEART_SOLID_STR = "\u2665"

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

    @PublishedApi internal fun segmentLineRunsInto(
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

    @PublishedApi internal fun isCombiningMark(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    @PublishedApi internal const val SINGLE_RUN_PRIMARY = 0
    @PublishedApi internal const val SINGLE_RUN_FALLBACK = 1
    @PublishedApi internal const val NEEDS_SEGMENTATION = 2

    @PublishedApi internal fun classifySingleFallbackState(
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

    internal inline fun forEachFallbackRun(
        line: String,
        textPaint: Paint,
        strokePaint: Paint?,
        fontFallback: TextFontFallback,
        scratch: DrawScratch? = null,
        onRun: (runText: String, isFallback: Boolean) -> Unit
    ) {
        if (line.isEmpty()) return

        when (classifySingleFallbackState(line, fontFallback.primaryCoverage, fontFallback.fallbackCoverage)) {
            SINGLE_RUN_PRIMARY -> {
                onRun(line, false)
                return
            }
            SINGLE_RUN_FALLBACK -> {
                val origTextTypeface = textPaint.typeface
                val origStrokeTypeface = strokePaint?.typeface
                val origTextSize = textPaint.textSize
                val origStrokeSize = strokePaint?.textSize
                val origTextLetterSpacing = textPaint.letterSpacing
                val origStrokeLetterSpacing = strokePaint?.letterSpacing
                val scaledTextSize = fontFallback.resolveFallbackTextSize(origTextSize)
                val scaledStrokeSize = origStrokeSize?.let(fontFallback::resolveFallbackTextSize)
                val scaledTextSpacing = fontFallback.resolveFallbackLetterSpacing(origTextLetterSpacing)
                val scaledStrokeSpacing = origStrokeLetterSpacing?.let(fontFallback::resolveFallbackLetterSpacing)
                try {
                    textPaint.typeface = fontFallback.fallbackTypeface
                    textPaint.textSize = scaledTextSize
                    textPaint.letterSpacing = scaledTextSpacing
                    if (strokePaint != null) {
                        strokePaint.typeface = fontFallback.fallbackTypeface
                        if (scaledStrokeSize != null) strokePaint.textSize = scaledStrokeSize
                        if (scaledStrokeSpacing != null) strokePaint.letterSpacing = scaledStrokeSpacing
                    }
                    onRun(line, true)
                } finally {
                    textPaint.typeface = origTextTypeface
                    textPaint.textSize = origTextSize
                    textPaint.letterSpacing = origTextLetterSpacing
                    if (strokePaint != null) {
                        strokePaint.typeface = origStrokeTypeface
                        if (origStrokeSize != null) strokePaint.textSize = origStrokeSize
                        if (origStrokeLetterSpacing != null) strokePaint.letterSpacing = origStrokeLetterSpacing
                    }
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
        val origTextSize = textPaint.textSize
        val origStrokeSize = strokePaint?.textSize
        val origTextLetterSpacing = textPaint.letterSpacing
        val origStrokeLetterSpacing = strokePaint?.letterSpacing
        val scaledTextSize = fontFallback.resolveFallbackTextSize(origTextSize)
        val scaledStrokeSize = origStrokeSize?.let(fontFallback::resolveFallbackTextSize)
        val scaledTextSpacing = fontFallback.resolveFallbackLetterSpacing(origTextLetterSpacing)
        val scaledStrokeSpacing = origStrokeLetterSpacing?.let(fontFallback::resolveFallbackLetterSpacing)
        try {
            for (run in runs) {
                val useFb = run.useFallbackFont
                textPaint.typeface = if (useFb) fontFallback.fallbackTypeface else origTextTypeface
                textPaint.textSize = if (useFb) scaledTextSize else origTextSize
                textPaint.letterSpacing = if (useFb) scaledTextSpacing else origTextLetterSpacing
                if (strokePaint != null) {
                    strokePaint.typeface = if (useFb) fontFallback.fallbackTypeface else origStrokeTypeface
                    strokePaint.textSize = if (useFb && scaledStrokeSize != null) scaledStrokeSize else (origStrokeSize ?: origTextSize)
                    strokePaint.letterSpacing = if (useFb && scaledStrokeSpacing != null) scaledStrokeSpacing else (origStrokeLetterSpacing ?: origTextLetterSpacing)
                }
                onRun(run.text, useFb)
            }
        } finally {
            textPaint.typeface = origTextTypeface
            textPaint.textSize = origTextSize
            textPaint.letterSpacing = origTextLetterSpacing
            if (strokePaint != null) {
                strokePaint.typeface = origStrokeTypeface
                if (origStrokeSize != null) strokePaint.textSize = origStrokeSize
                if (origStrokeLetterSpacing != null) strokePaint.letterSpacing = origStrokeLetterSpacing
            }
        }
    }

    internal inline fun forEachCodePointRange(text: String, onCodePoint: (start: Int, end: Int) -> Unit) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            onCodePoint(i, i + count)
            i += count
        }
    }

    internal inline fun forEachGraphemeClusterRange(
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

    internal fun isHeartCodePoint(cp: Int): Boolean =
        cp == CODEPOINT_HEAVY_HEART || cp == CODEPOINT_SOLID_HEART || cp == CODEPOINT_WHITE_HEART

    internal fun shouldUseFallbackForCluster(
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
        baseFontSizeOverride: Float? = null,
        fallbackGlyphBoxMeasure: ((unitText: String, fontSize: Float) -> Pair<Float, Float>)? = null
    ): CascadeMetrics {
        return MangaTextFlowRenderer.prepareCascadeGlyphs(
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
            baseFontSizeOverride = baseFontSizeOverride,
            fallbackGlyphBoxMeasure = fallbackGlyphBoxMeasure
        )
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
            forEachFallbackRun(line, textPaint, null, fontFallback) { runText, _ ->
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
            forEachFallbackRun(line, textPaint, null, fontFallback) { runText, _ ->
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
                    val origTextSize = textPaint.textSize
                    val origStrokeSize = strokePaint?.textSize
                    val origTextLetterSpacing = textPaint.letterSpacing
                    val origStrokeLetterSpacing = strokePaint?.letterSpacing
                    try {
                        textPaint.typeface = fontFallback.fallbackTypeface
                        textPaint.textSize = fontFallback.resolveFallbackTextSize(origTextSize)
                        textPaint.letterSpacing = fontFallback.resolveFallbackLetterSpacing(origTextLetterSpacing)
                        if (strokePaint != null) {
                            strokePaint.typeface = fontFallback.fallbackTypeface
                            if (origStrokeSize != null) strokePaint.textSize = fontFallback.resolveFallbackTextSize(origStrokeSize)
                            if (origStrokeLetterSpacing != null) strokePaint.letterSpacing = fontFallback.resolveFallbackLetterSpacing(origStrokeLetterSpacing)
                        }
                        if (!disableFontBorder && strokePaint != null) {
                            canvas.drawText(segment, startX, lineY, strokePaint)
                        }
                        canvas.drawText(segment, startX, lineY, textPaint)
                    } finally {
                        textPaint.typeface = origTextTypeface
                        textPaint.textSize = origTextSize
                        textPaint.letterSpacing = origTextLetterSpacing
                        if (strokePaint != null) {
                            strokePaint.typeface = origStrokeTypeface
                            if (origStrokeSize != null) strokePaint.textSize = origStrokeSize
                            if (origStrokeLetterSpacing != null) strokePaint.letterSpacing = origStrokeLetterSpacing
                        }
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
                    val origTextSize = textPaint.textSize
                    val origStrokeSize = strokePaint?.textSize
                    val origTextLetterSpacing = textPaint.letterSpacing
                    val origStrokeLetterSpacing = strokePaint?.letterSpacing
                    val scaledTextSize = fontFallback.resolveFallbackTextSize(origTextSize)
                    val scaledStrokeSize = origStrokeSize?.let(fontFallback::resolveFallbackTextSize)
                    val scaledTextSpacing = fontFallback.resolveFallbackLetterSpacing(origTextLetterSpacing)
                    val scaledStrokeSpacing = origStrokeLetterSpacing?.let(fontFallback::resolveFallbackLetterSpacing)
                    try {
                        for (ri in 0 until runs.size) {
                            val run = runs[ri]
                            val useFb = run.useFallbackFont
                            textPaint.typeface = if (useFb) fontFallback.fallbackTypeface else origTextTypeface
                            textPaint.textSize = if (useFb) scaledTextSize else origTextSize
                            textPaint.letterSpacing = if (useFb) scaledTextSpacing else origTextLetterSpacing
                            scratch.runWidths[ri] = textPaint.measureText(run.text)
                        }
                        var curX = startX
                        for (ri in 0 until runs.size) {
                            val run = runs[ri]
                            val useFb = run.useFallbackFont
                            val tf = if (useFb) fontFallback.fallbackTypeface else origTextTypeface
                            textPaint.typeface = tf
                            textPaint.textSize = if (useFb) scaledTextSize else origTextSize
                            textPaint.letterSpacing = if (useFb) scaledTextSpacing else origTextLetterSpacing
                            if (strokePaint != null) {
                                strokePaint.typeface = if (useFb) fontFallback.fallbackTypeface else origStrokeTypeface
                                strokePaint.textSize = if (useFb && scaledStrokeSize != null) scaledStrokeSize else (origStrokeSize ?: origTextSize)
                                strokePaint.letterSpacing = if (useFb && scaledStrokeSpacing != null) scaledStrokeSpacing else (origStrokeLetterSpacing ?: origTextLetterSpacing)
                            }
                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(run.text, curX, lineY, strokePaint)
                            }
                            canvas.drawText(run.text, curX, lineY, textPaint)
                            curX += scratch.runWidths[ri]
                        }
                    } finally {
                        textPaint.typeface = origTextTypeface
                        textPaint.textSize = origTextSize
                        textPaint.letterSpacing = origTextLetterSpacing
                        if (strokePaint != null) {
                            strokePaint.typeface = origStrokeTypeface
                            if (origStrokeSize != null) strokePaint.textSize = origStrokeSize
                            if (origStrokeLetterSpacing != null) strokePaint.letterSpacing = origStrokeLetterSpacing
                        }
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
                MangaTextFlowRenderer.prepareCascadeGlyphs(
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
                    MangaTextFlowRenderer.renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s,
                        fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
                    )
                }
                MangaTextFlowRenderer.renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s,
                    fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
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

        if (MangaTextFlowRenderer.shouldUseStyledTwoPass(layoutResult)) {
            val prevTextLetterSpacing = textPaint.letterSpacing
            val prevStrokeLetterSpacing = strokePaint?.letterSpacing
            val baseTextTf = textPaint.typeface
            val baseStrokeTf = strokePaint?.typeface
            try {
                MangaTextFlowRenderer.prepareHorizontalStyledGlyphs(
                    layoutResult = layoutResult,
                    bounds = bounds,
                    textPaint = textPaint,
                    strokeWidthPx = if (!disableFontBorder && strokePaint != null) strokePaint.strokeWidth else 0f,
                    alignment = alignment,
                    fontFallback = fontFallback,
                    scratch = s
                )
                if (!disableFontBorder && strokePaint != null) {
                    MangaTextFlowRenderer.renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s,
                        fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
                    )
                }
                MangaTextFlowRenderer.renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s,
                    fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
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

        if (MangaTextFlowRenderer.shouldUseStyledTwoPass(layoutResult)) {
            val prevTextLetterSpacing = textPaint.letterSpacing
            val prevStrokeLetterSpacing = strokePaint?.letterSpacing
            val baseTextTf = textPaint.typeface
            val baseStrokeTf = strokePaint?.typeface
            try {
                MangaTextFlowRenderer.prepareVerticalStyledGlyphs(
                    layoutResult = layoutResult,
                    bounds = bounds,
                    textPaint = textPaint,
                    fontFallback = fontFallback,
                    scratch = s
                )
                if (!disableFontBorder && strokePaint != null) {
                    MangaTextFlowRenderer.renderPreparedGlyphPass(
                        canvas = canvas,
                        paint = strokePaint,
                        baseTypeface = baseStrokeTf,
                        fallbackTypeface = fontFallback?.fallbackTypeface,
                        fontSize = layoutResult.fontSize,
                        scratch = s,
                        fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
                    )
                }
                MangaTextFlowRenderer.renderPreparedGlyphPass(
                    canvas = canvas,
                    paint = textPaint,
                    baseTypeface = baseTextTf,
                    fallbackTypeface = fontFallback?.fallbackTypeface,
                    fontSize = layoutResult.fontSize,
                    scratch = s,
                    fallbackSizeScale = fontFallback?.fallbackSizeScale ?: 1.0f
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
                    letterSpacing = layoutResult.letterSpacing,
                    baseFontSize = layoutResult.fontSize
                )) / 2f

                if (fontFallback != null) {
                    forEachFallbackRun(line, textPaint, strokePaint, fontFallback, s) { runText, _ ->
                        textPaint.getFontMetrics(fontMetrics)
                        val extraGap = computeVerticalExtraCharGap(fontMetrics.descent, layoutResult.fontSize, layoutResult.letterSpacing)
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
                    forEachCodePointRange(line) { start, end ->
                        val cp = Character.codePointAt(line, start)
                        if (isHeartCodePoint(cp)) {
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
                            val charWidth = textPaint.measureText(line, start, end)
                            textPaint.getTextBounds(line, start, end, boundsRect)

                            val charX = currentX - charWidth / 2f
                            currentY += boundsRect.height()

                            if (!disableFontBorder && strokePaint != null) {
                                canvas.drawText(line, start, end, charX, currentY, strokePaint)
                            }
                            canvas.drawText(line, start, end, charX, currentY, textPaint)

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

    internal fun calculateVerticalLineHeight(
        line: String,
        paint: Paint,
        fontFallback: TextFontFallback? = null,
        bounds: Rect = Rect(),
        fontMetrics: Paint.FontMetrics = Paint.FontMetrics(),
        scratch: DrawScratch? = null,
        letterSpacing: Float = 0f,
        baseFontSize: Float = paint.textSize
    ): Float {
        var height = 0f
        if (fontFallback != null) {
            forEachFallbackRun(line, paint, null, fontFallback, scratch) { runText, _ ->
                paint.getFontMetrics(fontMetrics)
                val charStepDescent = fontMetrics.descent + computeVerticalExtraCharGap(
                    fontMetrics.descent,
                    baseFontSize,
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
        forEachCodePointRange(line) { start, end ->
            val cp = Character.codePointAt(line, start)
            if (isHeartCodePoint(cp)) {
                height += heartH + charStepDescent
            } else {
                paint.getTextBounds(line, start, end, bounds)
                height += bounds.height() + charStepDescent
            }
        }
        return height
    }
}
