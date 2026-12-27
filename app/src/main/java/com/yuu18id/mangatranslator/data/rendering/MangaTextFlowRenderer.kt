package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.CODEPOINT_HEAVY_HEART
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.CODEPOINT_SOLID_HEART
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.CascadeMetrics
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.DrawScratch
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.HEART_SOLID_STR
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.calculateVerticalLineHeight
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.computeGlyphJitterTransform
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.computeHeartAdvance
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.computeJustifyExtraSpacePerGap
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.computeStartX
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.computeVerticalExtraCharGap
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.countWordSpaceGaps
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.createMangaHeartPath
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.forEachFallbackRun
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.forEachGraphemeClusterRange
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.isHeartCodePoint
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.measureLineWidth
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.shouldUseFallbackForCluster
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper.signedUnitFloat
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal object MangaTextFlowRenderer {
    fun prepareCascadeGlyphs(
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
        baseFontSizeOverride: Float? = null,
        fallbackGlyphBoxMeasure: ((unitText: String, fontSize: Float) -> Pair<Float, Float>)? = null
    ): CascadeMetrics {
        val glyphs = scratch.glyphPlan
        glyphs.clear()
        val origPaintTextSize = textPaint.textSize
        val fontSize = if (origPaintTextSize > 0f) origPaintTextSize else (baseFontSizeOverride ?: 0f)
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
                    val effectiveGlyphSize = if (useFallbackFont) {
                        fontFallback.resolveFallbackTextSize(fontSize)
                    } else {
                        fontSize
                    }
                    if (textPaint.typeface !== wantedTf) {
                        textPaint.typeface = wantedTf
                    }
                    if (textPaint.textSize != effectiveGlyphSize) {
                        textPaint.textSize = effectiveGlyphSize
                    }
                    textPaint.getTextBounds(sourceStr, drawStart, drawEnd, scratch.boundsRect)
                    val measuredW = scratch.boundsRect.width().toFloat()
                    val measuredH = scratch.boundsRect.height().toFloat()
                    if (measuredW <= 0f && measuredH <= 0f) {
                        val fallbackBox = fallbackGlyphBoxMeasure?.invoke(sourceStr.substring(drawStart, drawEnd), effectiveGlyphSize)
                        val fbW = fallbackBox?.first ?: (effectiveGlyphSize * 0.62f)
                        val fbH = fallbackBox?.second ?: (effectiveGlyphSize * 0.76f)
                        gW = fbW
                        gH = fbH
                        localDrawX = -fbW * 0.5f
                        localDrawY = fbH * 0.42f
                    } else {
                        gW = max(measuredW, effectiveGlyphSize * 0.22f)
                        gH = max(measuredH, effectiveGlyphSize * 0.30f)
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
            textPaint.textSize = origPaintTextSize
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

    fun prepareHorizontalStyledGlyphs(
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
                    forEachFallbackRun(line, textPaint, null, fontFallback, scratch) { runText, isFallbackRun ->
                        val activeTf = textPaint.typeface
                        val activeTextSize = textPaint.textSize
                        val runLetterSpacing = if (isFallbackRun) {
                            fontFallback.resolveFallbackLetterSpacing(letterSpacing)
                        } else {
                            letterSpacing
                        }
                        var prefixPrevW = 0f
                        forEachGraphemeClusterRange(runText) { start, end, cp ->
                            textPaint.typeface = activeTf
                            textPaint.textSize = activeTextSize
                            textPaint.letterSpacing = runLetterSpacing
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
                                lineY - activeTextSize * 0.35f
                            }
                            val localDrawX = if (hasInkBounds) {
                                -(scratch.boundsRect.left + scratch.boundsRect.right) * 0.5f
                            } else {
                                -adv * 0.5f
                            }
                            val localDrawY = if (hasInkBounds) {
                                -(scratch.boundsRect.top + scratch.boundsRect.bottom) * 0.5f
                            } else {
                                activeTextSize * 0.35f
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

    fun prepareVerticalStyledGlyphs(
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
                    letterSpacing = layoutResult.letterSpacing,
                    baseFontSize = fontSize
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
                    forEachFallbackRun(line, textPaint, null, fontFallback, scratch) { runText, isFallbackRun ->
                        val activeTextSize = textPaint.textSize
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
                                val rawCy = if (hasInkBounds) currentY + (boundsRect.top + boundsRect.bottom) * 0.5f else currentY - activeTextSize * 0.35f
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
                                glyphs.localDrawY[idx] = if (hasInkBounds) -(boundsRect.top + boundsRect.bottom) * 0.5f else activeTextSize * 0.35f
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

    fun renderPreparedGlyphPass(
        canvas: Canvas,
        paint: Paint,
        baseTypeface: Typeface?,
        fallbackTypeface: Typeface?,
        fontSize: Float,
        scratch: DrawScratch,
        fallbackSizeScale: Float = 1.0f
    ) {
        val glyphs = scratch.glyphPlan
        if (glyphs.count <= 0) return
        val heartW = fontSize * 0.90f
        val heartH = fontSize * 0.82f
        val baseTextSize = paint.textSize
        val fallbackTextSize = TextFontFallback.resolveScaledTextSize(baseTextSize, fallbackSizeScale)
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
                    val useFb = glyphs.useFallback[i] && fallbackTypeface != null
                    val wantedTf = if (useFb) fallbackTypeface else baseTypeface
                    val wantedSize = if (useFb) fallbackTextSize else baseTextSize
                    if (paint.typeface !== wantedTf) {
                        paint.typeface = wantedTf
                    }
                    if (paint.textSize != wantedSize) {
                        paint.textSize = wantedSize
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
            paint.textSize = baseTextSize
            paint.letterSpacing = prevLetterSpacing
        }
    }

    fun shouldUseStyledTwoPass(layoutResult: LayoutResult): Boolean {
        return layoutResult.flowMode != TextFlowMode.NORMAL ||
            layoutResult.jitterAmount > 0.001f ||
            layoutResult.letterSpacing < -0.005f
    }
}
