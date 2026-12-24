package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import com.yuu18id.mangatranslator.BuildConfig
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextDirection
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Singleton
class CanvasTextRenderer @Inject constructor(
    private val fontManager: FontManager,
    private val layoutEngine: TextLayoutEngine,
    private val textPostProcessor: TextPostProcessor,
    private val languageDetector: LanguageDetector
) : TextRenderer {
    companion object {
        private const val TAG = "MangaTranslator"
        private val CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

        internal data class RenderTextDecision(
            val rawText: String,
            val isVertical: Boolean,
            val effectiveLanguage: Language
        )

        /**
         * Resolves text content, font script, and vertical orientation safely.
         * Ensures untranslated/rejected CJK source text retains CJK font selection
         * instead of rendering tofu boxes under a Western default typeface.
         */
        internal fun resolveRenderTextAndOrientation(
            block: TextBlock,
            configDirection: TextDirection,
            languageDetector: LanguageDetector
        ): RenderTextDecision {
            val hasTranslation = block.translatedText.isNotBlank()
            val candidateText = if (hasTranslation) block.translatedText.trim() else block.text.trim()
            val effectiveLanguage = if (hasTranslation) {
                block.language ?: languageDetector.detectScript(candidateText) ?: Language.ENG
            } else {
                languageDetector.detectScript(candidateText) ?: block.language ?: Language.ENG
            }
            val isCjk = effectiveLanguage in CJK_LANGUAGES
            val rawText = if (!hasTranslation && !isCjk && block.lines.any { it.isVertical && !it.isBlockLevel }) {
                ""
            } else {
                candidateText
            }
            val isVertical = when (configDirection) {
                TextDirection.HORIZONTAL -> false
                TextDirection.VERTICAL -> true
                TextDirection.AUTO -> isCjk && block.isVertical
            }
            return RenderTextDecision(rawText, isVertical, effectiveLanguage)
        }

        /**
         * Computes unrotated local layout bounds centered on a rotated block's true centroid
         * so [TextLayoutEngine] lays out text using the rotated box's local width and height
         * rather than an inflated axis-aligned bounding rectangle.
         */
        internal fun computeOrientedBounds(block: TextBlock): RectF {
            if (abs(block.angle) <= 0.01f || block.isManualBounds || block.lines.isEmpty()) {
                return block.mergedBoundingBox()
            }
            val (u, v) = com.yuu18id.mangatranslator.domain.model.Quadrilateral.localAxes(block.angle)
            var minU = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (line in block.lines) {
                for (pt in line.pts) {
                    val pu = pt.x * u.x + pt.y * u.y
                    val pv = pt.x * v.x + pt.y * v.y
                    minU = min(minU, pu)
                    maxU = max(maxU, pu)
                    minV = min(minV, pv)
                    maxV = max(maxV, pv)
                }
            }
            if (minU >= maxU || minV >= maxV) {
                return block.mergedBoundingBox()
            }
            val localW = max(8f, maxU - minU)
            val localH = max(8f, maxV - minV)
            val cu = (minU + maxU) * 0.5f
            val cv = (minV + maxV) * 0.5f
            val cx = cu * u.x + cv * v.x
            val cy = cu * u.y + cv * v.y
            return RectF(cx - localW * 0.5f, cy - localH * 0.5f, cx + localW * 0.5f, cy + localH * 0.5f)
        }

        private fun hasAtLeastTwoWords(text: String): Boolean {
            var wordCount = 0
            var inWord = false
            for (i in 0 until text.length) {
                if (text[i].isWhitespace()) {
                    inWord = false
                } else if (!inWord) {
                    inWord = true
                    wordCount++
                    if (wordCount >= 2) return true
                }
            }
            return false
        }

        internal fun isEligibleDialogueForHarmonization(
            block: TextBlock,
            fittedFontSize: Float,
            renderedText: String,
            defaultFontFamily: CustomFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
            defaultImportedFontId: String? = null
        ): Boolean {
            val effectiveImportedId = block.customImportedFontId
                ?: if (block.customFontFamily == null) defaultImportedFontId else null
            val effectiveFontFamily = block.customFontFamily ?: defaultFontFamily
            if (effectiveImportedId.isNullOrBlank() && effectiveFontFamily == CustomFontFamily.MANGO) return false
            if (block.customFontSize != null) return false
            if (block.getEffectiveFlowMode() != TextFlowMode.NORMAL) return false
            if (block.getEffectiveJitterAmount() > 0.001f) return false
            if (fittedFontSize !in 13f..38f) return false
            return hasAtLeastTwoWords(renderedText)
        }

        internal fun canApplyHarmonizedLayout(
            harmonized: LayoutResult,
            targetWidth: Float,
            targetHeight: Float,
            disableFontBorder: Boolean,
            outlineWidthRatio: Float? = null
        ): Boolean {
            if (harmonized.lines.isEmpty()) return false
            val strokeAllowance = TextLayoutEngine.computeStrokeAllowance(
                fontSize = harmonized.fontSize,
                disableFontBorder = disableFontBorder,
                outlineWidthRatio = outlineWidthRatio
            )
            val allowedWidth = max(targetWidth * 0.94f - strokeAllowance, 25f) * 1.05f
            val allowedHeight = max(targetHeight * 0.92f - strokeAllowance, 25f)
            return harmonized.totalWidth <= allowedWidth && harmonized.totalHeight <= allowedHeight
        }

        internal data class BubbleSearchEnvelope(
            val boundLeft: Float,
            val boundRight: Float,
            val boundTop: Float,
            val boundBottom: Float,
            val maxExpandWidth: Float,
            val maxExpandHeight: Float,
            val fallbackLeft: Float?,
            val fallbackRight: Float?,
            val fallbackTop: Float?,
            val fallbackBottom: Float?
        )

        /**
         * Refines neighbor-clamped search limits with an optional detector-provided enclosing [bubbleBounds],
         * preventing ink-raycast overshoot while keeping corners inset from oval bubble outlines.
         */
        internal fun resolveBubbleSearchEnvelope(
            raw: RectF,
            cx: Float,
            cy: Float,
            bubbleBounds: RectF?,
            neighborLeft: Float,
            neighborRight: Float,
            neighborTop: Float,
            neighborBottom: Float,
            baseMaxExpandWidth: Float,
            baseMaxExpandHeight: Float
        ): BubbleSearchEnvelope {
            if (bubbleBounds == null || bubbleBounds.width() <= 0f || bubbleBounds.height() <= 0f) {
                return BubbleSearchEnvelope(
                    boundLeft = neighborLeft,
                    boundRight = neighborRight,
                    boundTop = neighborTop,
                    boundBottom = neighborBottom,
                    maxExpandWidth = baseMaxExpandWidth,
                    maxExpandHeight = baseMaxExpandHeight,
                    fallbackLeft = null,
                    fallbackRight = null,
                    fallbackTop = null,
                    fallbackBottom = null
                )
            }

            val outerLeft = min(raw.left, bubbleBounds.left)
            val outerRight = max(raw.right, bubbleBounds.right)
            val outerTop = min(raw.top, bubbleBounds.top)
            val outerBottom = max(raw.bottom, bubbleBounds.bottom)

            val clampedLeft = max(neighborLeft, outerLeft)
            val clampedRight = min(neighborRight, outerRight)
            val finalLeft = if (clampedRight > clampedLeft + 2f) clampedLeft else neighborLeft
            val finalRight = if (clampedRight > clampedLeft + 2f) clampedRight else neighborRight

            val clampedTop = max(neighborTop, outerTop)
            val clampedBottom = min(neighborBottom, outerBottom)
            val finalTop = if (clampedBottom > clampedTop + 2f) clampedTop else neighborTop
            val finalBottom = if (clampedBottom > clampedTop + 2f) clampedBottom else neighborBottom

            val insetX = min(14f, bubbleBounds.width() * 0.10f)
            val insetY = min(14f, bubbleBounds.height() * 0.10f)
            // Neighbors may intrude slightly past raw edges (e.g. finalTop > raw.top); guard against inverted ranges.
            val fbLeft = max(finalLeft, min(raw.left, bubbleBounds.left + insetX))
            val fbRight = min(finalRight, max(raw.right, bubbleBounds.right - insetX))
            val fbTop = max(finalTop, min(raw.top, bubbleBounds.top + insetY))
            val fbBottom = min(finalBottom, max(raw.bottom, bubbleBounds.bottom - insetY))

            val bubbleSpanW = max(cx - outerLeft, outerRight - cx) * 2f
            val bubbleSpanH = max(cy - outerTop, outerBottom - cy) * 2f

            return BubbleSearchEnvelope(
                boundLeft = finalLeft,
                boundRight = finalRight,
                boundTop = finalTop,
                boundBottom = finalBottom,
                maxExpandWidth = max(baseMaxExpandWidth, bubbleSpanW),
                maxExpandHeight = max(baseMaxExpandHeight, bubbleSpanH),
                fallbackLeft = fbLeft,
                fallbackRight = fbRight,
                fallbackTop = fbTop,
                fallbackBottom = fbBottom
            )
        }

        internal fun clampBubbleBounds(
            raw: RectF,
            cx: Float,
            cy: Float,
            detectedLeft: Float,
            detectedRight: Float,
            detectedTop: Float,
            detectedBottom: Float,
            boundLeft: Float,
            boundRight: Float,
            boundTop: Float,
            boundBottom: Float,
            canvasWidth: Int,
            canvasHeight: Int
        ): RectF {
            val rawW = max(raw.width(), 8f)
            val rawH = max(raw.height(), 8f)
            val baseHalfW = rawW / 2f
            val baseHalfH = rawH / 2f

            val distLeft = (cx - detectedLeft).coerceAtLeast(baseHalfW)
            val distRight = (detectedRight - cx).coerceAtLeast(baseHalfW)
            val symmetricHalfW = max(baseHalfW, min(distLeft, distRight) * 0.85f)

            val distTop = (cy - detectedTop).coerceAtLeast(baseHalfH)
            val distBottom = (detectedBottom - cy).coerceAtLeast(baseHalfH)
            val symmetricHalfH = max(baseHalfH, min(distTop, distBottom) * 0.84f)

            val maxX = max(5f, canvasWidth - 4f)
            val safeBoundWOk = boundRight > boundLeft + 2f
            val effBoundLeft = if (safeBoundWOk) max(4f, boundLeft) else max(4f, raw.left)
            val effBoundRight = if (safeBoundWOk) min(maxX, boundRight) else min(maxX, raw.right)

            var finalLeft = max(effBoundLeft, cx - symmetricHalfW).coerceAtLeast(4f)
            var finalRight = min(effBoundRight, cx + symmetricHalfW).coerceAtMost(maxX)
            if (finalRight <= finalLeft + 1f) {
                finalLeft = raw.left.coerceIn(4f, max(4f, maxX - 2f))
                finalRight = raw.right.coerceIn(finalLeft + 1f, maxX)
            }

            val maxY = max(5f, canvasHeight - 4f)
            val safeBoundHOk = boundBottom > boundTop + 2f
            val effBoundTop = if (safeBoundHOk) max(4f, boundTop) else max(4f, raw.top)
            val effBoundBottom = if (safeBoundHOk) min(maxY, boundBottom) else min(maxY, raw.bottom)

            var finalTop = max(effBoundTop, cy - symmetricHalfH).coerceAtLeast(4f)
            var finalBottom = min(effBoundBottom, cy + symmetricHalfH).coerceAtMost(maxY)
            if (finalBottom <= finalTop + 1f) {
                finalTop = raw.top.coerceIn(4f, max(4f, maxY - 2f))
                finalBottom = raw.bottom.coerceIn(finalTop + 1f, maxY)
            }

            return RectF(finalLeft, finalTop, finalRight, finalBottom)
        }
    }

    override suspend fun render(
        inpaintedImage: Bitmap,
        textBlocks: List<TextBlock>,
        config: RenderConfig
    ): Bitmap {
        return renderWithUpdatedBlocks(inpaintedImage, textBlocks, config).first
    }

    override suspend fun renderWithUpdatedBlocks(
        inpaintedImage: Bitmap,
        textBlocks: List<TextBlock>,
        config: RenderConfig
    ): Pair<Bitmap, List<TextBlock>> = withContext(Dispatchers.Default) {
        val resultBitmap = inpaintedImage.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(resultBitmap)

        Log.i(TAG, "▶ [CANVAS RENDERER] Rendering ${textBlocks.size} text blocks on canvas ${resultBitmap.width}x${resultBitmap.height}")

        val candidates = ArrayList<RenderCandidate>(textBlocks.size)
        val candidatesByIndex = arrayOfNulls<RenderCandidate>(textBlocks.size)
        val mergedBoxesByIndex = Array(textBlocks.size) { textBlocks[it].mergedBoundingBox() }

        for ((i, block) in textBlocks.withIndex()) {
            currentCoroutineContext().ensureActive()
            // Dots-only guard: failed OCR (e.g. ".....") with blank translation must NOT
            // fallback to vertical Japanese dots. Leave inpaint clean instead of giant
            // vertical "....." at 40pt (was: Block 2/6 RENDERING text="....." isVertical=true).
            if (block.translatedText.isBlank() && TextPostProcessor.isDotsOnlyOrEmpty(block.text)) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "   Block $i SKIPPED: dots-only original (\"${block.text}\"), leaving inpaint clean")
                }
                continue
            }
            if (block.translatedText.isNotBlank() && TextPostProcessor.isDotsOnlyOrEmpty(block.translatedText)) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "   Block $i SKIPPED: dots-only translation (\"${block.translatedText}\")")
                }
                continue
            }
            val decision = resolveRenderTextAndOrientation(block, config.direction, languageDetector)
            val textToRender = textPostProcessor.process(decision.rawText, originalText = block.text)
            if (textToRender.isBlank()) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "   Block $i SKIPPED: text is blank (orig=\"${block.text}\", trans=\"${block.translatedText}\")")
                }
                continue
            }

            val rawBounds = if (abs(block.angle) <= 0.5f) {
                mergedBoxesByIndex[i]
            } else {
                computeOrientedBounds(block)
            }
            if (rawBounds.width() <= 0 || rawBounds.height() <= 0) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "   Block $i SKIPPED: invalid bounds $rawBounds")
                }
                continue
            }

            val isVertical = decision.isVertical
            val effectiveLanguage = decision.effectiveLanguage

            // Calculate dynamic speech bubble bounds: preserve rawBounds for manual, custom-sized, or rotated blocks
            val bounds = if (!isVertical) {
                if (block.isManualBounds || block.customFontSize != null || abs(block.angle) > 0.01f) {
                    rawBounds
                } else {
                    calculateDynamicBubbleBounds(i, textBlocks, mergedBoxesByIndex, resultBitmap)
                }
            } else {
                rawBounds
            }

            // Estimate original line height / font size from detected textlines
            val avgLineHeight = if (block.lines.isNotEmpty()) {
                block.lines.map { it.estimateSingleLineThickness() }.average().toFloat()
            } else {
                bounds.height() / 3f
            }

            val effectiveDisableBorder = !block.isOutlineEffective(config.disableFontBorder)
            val customConfig = config.copy(
                alignment = block.customAlignment ?: config.alignment,
                disableFontBorder = effectiveDisableBorder
            )

            val blockFontStyle = block.customFontStyle ?: CustomFontStyle.NORMAL
            val blockFontFamily = block.customFontFamily ?: config.defaultFontFamily
            val blockImportedFontId = block.customImportedFontId ?: if (block.customFontFamily == null) config.defaultImportedFontId else null
            val blockOutlineWidthRatio = block.customOutlineWidthRatio ?: config.defaultOutlineWidthRatio
            val blockLineSpacingMultiplier = block.getEffectiveLineSpacingMultiplier(config.defaultLineSpacingMultiplier)
            val blockLetterSpacing = block.getEffectiveLetterSpacing(config.defaultLetterSpacing)
            val blockHyphenWrap = block.customHyphenWrap ?: config.defaultHyphenWrap
            val blockFlowMode = block.getEffectiveFlowMode()
            val blockJitterAmount = block.getEffectiveJitterAmount()
            val blockJitterSeed = block.resolveJitterSeed()
            val layoutResult = if (block.customFontSize != null) {
                layoutEngine.layoutWithFontSize(
                    text = textToRender,
                    targetWidth = bounds.width(),
                    targetHeight = bounds.height(),
                    fontSize = block.customFontSize,
                    language = effectiveLanguage,
                    config = customConfig,
                    isVertical = isVertical,
                    fontStyle = blockFontStyle,
                    fontFamily = blockFontFamily,
                    importedFontId = blockImportedFontId,
                    outlineWidthRatio = blockOutlineWidthRatio,
                    lineSpacingMultiplier = blockLineSpacingMultiplier,
                    letterSpacing = blockLetterSpacing,
                    useHyphenWrap = blockHyphenWrap,
                    flowMode = blockFlowMode,
                    jitterAmount = blockJitterAmount,
                    jitterSeed = blockJitterSeed
                )
            } else {
                layoutEngine.calculateLayout(
                    text = textToRender,
                    targetWidth = bounds.width(),
                    targetHeight = bounds.height(),
                    estimatedOriginalFontSize = avgLineHeight,
                    language = effectiveLanguage,
                    config = customConfig,
                    isVertical = isVertical,
                    fontStyle = blockFontStyle,
                    fontFamily = blockFontFamily,
                    importedFontId = blockImportedFontId,
                    outlineWidthRatio = blockOutlineWidthRatio,
                    lineSpacingMultiplier = blockLineSpacingMultiplier,
                    letterSpacing = blockLetterSpacing,
                    useHyphenWrap = blockHyphenWrap,
                    flowMode = blockFlowMode,
                    jitterAmount = blockJitterAmount,
                    jitterSeed = blockJitterSeed
                )
            }

            if (layoutResult.lines.isNotEmpty()) {
                val candidate = RenderCandidate(i, block, textToRender, bounds, rawBounds, isVertical, effectiveLanguage, layoutResult)
                candidates.add(candidate)
                candidatesByIndex[i] = candidate
            }
        }

        // Global Page Typography Harmonization:
        // Lift slightly smaller font sizes up towards median, but NEVER downscale spacious bubbles
        val standardDialogues = candidates.filter { c ->
            isEligibleDialogueForHarmonization(
                block = c.block,
                fittedFontSize = c.layoutResult.fontSize,
                renderedText = c.textToRender,
                defaultFontFamily = config.defaultFontFamily,
                defaultImportedFontId = config.defaultImportedFontId
            )
        }

        if (standardDialogues.size >= 2) {
            val medianFontSize = standardDialogues
                .map { it.layoutResult.fontSize }
                .sorted()
                .let { list -> list[list.size / 2] }
                .toInt()
                .toFloat()

            for (c in standardDialogues) {
                val currentSize = c.layoutResult.fontSize
                // Only harmonize upwards if within 4.0pt of median, NEVER downscale
                if (currentSize < medianFontSize && (medianFontSize - currentSize) <= 4.0f) {
                    val candidateDisableBorder = !c.block.isOutlineEffective(config.disableFontBorder)
                    val candidateConfig = config.copy(
                        alignment = c.block.customAlignment ?: config.alignment,
                        disableFontBorder = candidateDisableBorder
                    )
                    val candidateFontFamily = c.block.customFontFamily ?: config.defaultFontFamily
                    val candidateImportedFontId = c.block.customImportedFontId ?: if (c.block.customFontFamily == null) config.defaultImportedFontId else null
                    val candidateOutlineWidthRatio = c.block.customOutlineWidthRatio ?: config.defaultOutlineWidthRatio
                    val harmonized = layoutEngine.layoutWithFontSize(
                        text = c.textToRender,
                        targetWidth = c.bounds.width(),
                        targetHeight = c.bounds.height(),
                        fontSize = medianFontSize,
                        language = c.effectiveLanguage,
                        config = candidateConfig,
                        isVertical = c.isVertical,
                        fontStyle = c.block.customFontStyle ?: CustomFontStyle.NORMAL,
                        fontFamily = candidateFontFamily,
                        importedFontId = candidateImportedFontId,
                        outlineWidthRatio = candidateOutlineWidthRatio,
                        lineSpacingMultiplier = c.block.getEffectiveLineSpacingMultiplier(config.defaultLineSpacingMultiplier),
                        letterSpacing = c.block.getEffectiveLetterSpacing(config.defaultLetterSpacing),
                        useHyphenWrap = c.block.customHyphenWrap ?: config.defaultHyphenWrap,
                        flowMode = c.block.getEffectiveFlowMode(),
                        jitterAmount = c.block.getEffectiveJitterAmount(),
                        jitterSeed = c.block.resolveJitterSeed()
                    )
                    if (canApplyHarmonizedLayout(harmonized, c.bounds.width(), c.bounds.height(), candidateDisableBorder, candidateOutlineWidthRatio)) {
                        if (BuildConfig.DEBUG) {
                            Log.i(TAG, "   Harmonized Block ${c.index} font size from $currentSize -> $medianFontSize")
                        }
                        c.layoutResult = harmonized
                    } else if (BuildConfig.DEBUG) {
                        Log.d(TAG, "   Skipped Harmonization for Block ${c.index}: $medianFontSize would overflow tight bounds ${c.bounds.width()}x${c.bounds.height()}")
                    }
                }
            }
        }

        // Render all harmonized candidates to canvas
        val drawScratch = MangaTextDrawHelper.DrawScratch()
        val bgFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        for (c in candidates) {
            val block = c.block
            val layoutResult = c.layoutResult
            val bounds = c.bounds
            val isVertical = c.isVertical

            val blockFontStyle = block.customFontStyle ?: CustomFontStyle.NORMAL
            val blockFontFamily = block.customFontFamily ?: config.defaultFontFamily
            val blockImportedFontId = block.customImportedFontId ?: if (block.customFontFamily == null) config.defaultImportedFontId else null
            val targetTypeface = fontManager.getTypefaceForLanguage(
                c.effectiveLanguage,
                blockFontStyle,
                blockFontFamily,
                blockImportedFontId
            )
            val fontFallback = fontManager.getFallbackSpec(
                c.effectiveLanguage,
                blockFontStyle,
                blockFontFamily,
                blockImportedFontId
            )

            if (BuildConfig.DEBUG) {
                Log.i(TAG, "   Block ${c.index} RENDERING: text=\"${c.textToRender}\"")
                Log.i(TAG, "      rawBounds=${c.rawBounds}, expandedBounds=$bounds, fontSize=${layoutResult.fontSize}, lines=${layoutResult.lines.size}, isVertical=$isVertical")
                layoutResult.lines.forEachIndexed { lineIdx, lineStr ->
                    Log.d(TAG, "         Line $lineIdx: \"$lineStr\"")
                }
            }

            val effectiveTextColor = block.getEffectiveTextColor()
            val effectiveStrokeColor = block.getEffectiveStrokeColor(effectiveTextColor)

            // Setup Fill Paint (Sharp dynamic text color)
            val paintLetterSpacing = if (isVertical || layoutResult.flowMode == TextFlowMode.CASCADE) 0f else layoutResult.letterSpacing
            textPaint.typeface = targetTypeface
            textPaint.textSize = layoutResult.fontSize
            textPaint.letterSpacing = paintLetterSpacing
            textPaint.color = effectiveTextColor

            // Setup Outline Paint (Bold contrasting stroke for strong readability)
            strokePaint.typeface = targetTypeface
            strokePaint.textSize = layoutResult.fontSize
            strokePaint.letterSpacing = paintLetterSpacing
            strokePaint.strokeWidth = block.getEffectiveOutlineWidth(layoutResult.fontSize, config.defaultOutlineWidthRatio)
            strokePaint.color = effectiveStrokeColor

            canvas.save()

            if (block.angle != 0f) {
                canvas.rotate(block.angle, bounds.centerX(), bounds.centerY())
            }

            if (block.customBgColor != null) {
                MangaTextDrawHelper.drawBlockBackgroundFill(canvas, bounds, block.customBgColor, bgFillPaint)
            }

            val effectiveAlignment = block.customAlignment ?: config.alignment
            val effectiveDisableBorder = !block.isOutlineEffective(config.disableFontBorder)
            if (isVertical && layoutResult.flowMode != TextFlowMode.CASCADE) {
                drawVerticalText(canvas, layoutResult, bounds, textPaint, strokePaint, effectiveDisableBorder, fontFallback, drawScratch)
            } else {
                drawHorizontalText(canvas, layoutResult, bounds, textPaint, strokePaint, effectiveAlignment, effectiveDisableBorder, fontFallback, drawScratch)
            }

            canvas.restore()
        }

        val updatedTextBlocks = textBlocks.mapIndexed { idx, originalBlock ->
            val matchingCandidate = candidatesByIndex[idx]
            if (matchingCandidate != null) {
                originalBlock.copy(
                    translatedText = matchingCandidate.textToRender,
                    boundingBox = matchingCandidate.bounds,
                    customFontSize = matchingCandidate.layoutResult.fontSize,
                    customAlignment = matchingCandidate.block.customAlignment ?: config.alignment,
                    customFontStyle = matchingCandidate.block.customFontStyle ?: CustomFontStyle.NORMAL,
                    customFontFamily = matchingCandidate.block.customFontFamily ?: config.defaultFontFamily,
                    customImportedFontId = matchingCandidate.block.customImportedFontId ?: if (matchingCandidate.block.customFontFamily == null) config.defaultImportedFontId else null,
                    customTextColor = matchingCandidate.block.customTextColor,
                    customBgColor = matchingCandidate.block.customBgColor,
                    customOutlineEnabled = matchingCandidate.block.customOutlineEnabled,
                    customOutlineColor = matchingCandidate.block.customOutlineColor,
                    customOutlineWidthRatio = matchingCandidate.block.customOutlineWidthRatio,
                    customLineSpacingMultiplier = matchingCandidate.block.customLineSpacingMultiplier,
                    customLetterSpacing = matchingCandidate.block.customLetterSpacing,
                    customHyphenWrap = matchingCandidate.block.customHyphenWrap,
                    customJitterAmount = matchingCandidate.block.customJitterAmount,
                    customJitterSeed = matchingCandidate.block.customJitterSeed,
                    customFlowMode = matchingCandidate.block.customFlowMode,
                    isManualBounds = true
                )
            } else {
                originalBlock
            }
        }

        Pair(resultBitmap, updatedTextBlocks)
    }

    private data class RenderCandidate(
        val index: Int,
        val block: TextBlock,
        val textToRender: String,
        val bounds: RectF,
        val rawBounds: RectF,
        val isVertical: Boolean,
        val effectiveLanguage: Language,
        var layoutResult: LayoutResult
    )

    private fun calculateDynamicBubbleBounds(
        blockIndex: Int,
        textBlocks: List<TextBlock>,
        mergedBoxesByIndex: Array<RectF>,
        bitmap: Bitmap
    ): RectF {
        val block = textBlocks[blockIndex]
        val raw = mergedBoxesByIndex[blockIndex]
        val canvasWidth = bitmap.width
        val canvasHeight = bitmap.height

        val rawW = max(raw.width(), 8f)
        val rawH = max(raw.height(), 8f)
        val lineCount = block.lines.size
        val avgLineThickness = if (block.lines.isNotEmpty()) {
            block.lines.map { it.estimateSingleLineThickness() }.average().toFloat()
        } else {
            if (block.isVertical) rawW / max(lineCount, 1) else rawH / max(lineCount, 1)
        }

        // Generous search limits allowing spacious balloons to be discovered in their entirety
        val baseMaxExpandWidth = max(rawW * 3.5f, max(rawH * 1.5f, avgLineThickness * 8.0f))
        val baseMaxExpandHeight = max(rawH * 1.8f, avgLineThickness * 6.0f)

        val cx = raw.centerX()
        val cy = raw.centerY()

        // Neighbor collision boundaries
        var neighborLeft = 6f
        var neighborRight = canvasWidth - 6f
        var neighborTop = 4f
        var neighborBottom = canvasHeight - 4f

        for (j in textBlocks.indices) {
            if (j == blockIndex) continue
            val otherBounds = mergedBoxesByIndex[j]
            val vOverlap = max(0f, min(raw.bottom, otherBounds.bottom) - max(raw.top, otherBounds.top))
            val hOverlap = max(0f, min(raw.right, otherBounds.right) - max(raw.left, otherBounds.left))

            if (vOverlap > 8f) {
                if (otherBounds.centerX() < cx) {
                    neighborLeft = max(neighborLeft, otherBounds.right + 6f)
                } else if (otherBounds.centerX() > cx) {
                    neighborRight = min(neighborRight, otherBounds.left - 6f)
                }
            }
            if (hOverlap > 8f) {
                if (otherBounds.centerY() < cy) {
                    neighborTop = max(neighborTop, otherBounds.bottom + 6f)
                } else if (otherBounds.centerY() > cy) {
                    neighborBottom = min(neighborBottom, otherBounds.top - 6f)
                }
            }
        }

        val envelope = resolveBubbleSearchEnvelope(
            raw = raw,
            cx = cx,
            cy = cy,
            bubbleBounds = block.bubbleBounds,
            neighborLeft = neighborLeft,
            neighborRight = neighborRight,
            neighborTop = neighborTop,
            neighborBottom = neighborBottom,
            baseMaxExpandWidth = baseMaxExpandWidth,
            baseMaxExpandHeight = baseMaxExpandHeight
        )
        val boundLeft = envelope.boundLeft
        val boundRight = envelope.boundRight
        val boundTop = envelope.boundTop
        val boundBottom = envelope.boundBottom

        val searchLeftLimit = max(boundLeft, cx - envelope.maxExpandWidth / 2f).toInt().coerceIn(0, canvasWidth - 1)
        val searchRightLimit = min(boundRight, cx + envelope.maxExpandWidth / 2f).toInt().coerceIn(0, canvasWidth - 1)
        val searchTopLimit = max(boundTop, cy - envelope.maxExpandHeight / 2f).toInt().coerceIn(0, canvasHeight - 1)
        val searchBottomLimit = min(boundBottom, cy + envelope.maxExpandHeight / 2f).toInt().coerceIn(0, canvasHeight - 1)

        val cxInt = cx.toInt().coerceIn(0, canvasWidth - 1)
        val cyInt = cy.toInt().coerceIn(0, canvasHeight - 1)

        // Measure interior luminance
        val centerLum = pixelLuminance(bitmap.getPixel(cxInt, cyInt))

        var detectedLeft = envelope.fallbackLeft?.coerceAtLeast(searchLeftLimit.toFloat()) ?: searchLeftLimit.toFloat()
        var detectedRight = envelope.fallbackRight?.coerceAtMost(searchRightLimit.toFloat()) ?: searchRightLimit.toFloat()
        var detectedTop = envelope.fallbackTop?.coerceAtLeast(searchTopLimit.toFloat()) ?: searchTopLimit.toFloat()
        var detectedBottom = envelope.fallbackBottom?.coerceAtMost(searchBottomLimit.toFloat()) ?: searchBottomLimit.toFloat()

        if (centerLum >= 180) {
            val hStart = min(cxInt, searchLeftLimit)
            val hLen = max(cxInt, searchRightLimit) - hStart + 1
            val rowPixels = IntArray(hLen)
            bitmap.getPixels(rowPixels, 0, hLen, hStart, cyInt, hLen, 1)

            val vStart = min(cyInt, searchTopLimit)
            val vLen = max(cyInt, searchBottomLimit) - vStart + 1
            val colPixels = IntArray(vLen)
            bitmap.getPixels(colPixels, 0, 1, cxInt, vStart, 1, vLen)

            // Precise raycast for solid black bubble ink strokes (lum < 75 for 2px or lum < 45 for 1px)
            raycastDarkStrokeIndex(cxInt downTo searchLeftLimit) { rowPixels[it - hStart] }?.let { x ->
                detectedLeft = (x.toFloat() + 5f).coerceAtLeast(searchLeftLimit.toFloat())
            }
            raycastDarkStrokeIndex(cxInt..searchRightLimit) { rowPixels[it - hStart] }?.let { x ->
                detectedRight = (x.toFloat() - 5f).coerceAtMost(searchRightLimit.toFloat())
            }
            raycastDarkStrokeIndex(cyInt downTo searchTopLimit) { colPixels[it - vStart] }?.let { y ->
                detectedTop = (y.toFloat() + 5f).coerceAtLeast(searchTopLimit.toFloat())
            }
            raycastDarkStrokeIndex(cyInt..searchBottomLimit) { colPixels[it - vStart] }?.let { y ->
                detectedBottom = (y.toFloat() - 5f).coerceAtMost(searchBottomLimit.toFloat())
            }
        }

        return clampBubbleBounds(
            raw = raw,
            cx = cx,
            cy = cy,
            detectedLeft = detectedLeft,
            detectedRight = detectedRight,
            detectedTop = detectedTop,
            detectedBottom = detectedBottom,
            boundLeft = boundLeft,
            boundRight = boundRight,
            boundTop = boundTop,
            boundBottom = boundBottom,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
    }

    private fun pixelLuminance(pixel: Int): Int =
        ((pixel shr 16 and 0xFF) * 299 + (pixel shr 8 and 0xFF) * 587 + (pixel and 0xFF) * 114) / 1000

    private inline fun raycastDarkStrokeIndex(
        range: IntProgression,
        crossinline pixelAt: (Int) -> Int
    ): Int? {
        var consecutiveDark = 0
        for (coord in range) {
            val lum = pixelLuminance(pixelAt(coord))
            if (lum < 75) consecutiveDark++ else consecutiveDark = 0
            if (consecutiveDark >= 2 || lum < 45) {
                return coord
            }
        }
        return null
    }

    private fun drawHorizontalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint,
        alignment: TextAlignment,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null,
        scratch: MangaTextDrawHelper.DrawScratch? = null
    ) {
        MangaTextDrawHelper.drawHorizontalText(
            canvas = canvas,
            layoutResult = layoutResult,
            bounds = bounds,
            textPaint = textPaint,
            strokePaint = strokePaint,
            alignment = alignment,
            disableFontBorder = disableFontBorder,
            fontFallback = fontFallback,
            scratch = scratch
        )
    }

    private fun drawVerticalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null,
        scratch: MangaTextDrawHelper.DrawScratch? = null
    ) {
        MangaTextDrawHelper.drawVerticalText(
            canvas = canvas,
            layoutResult = layoutResult,
            bounds = bounds,
            textPaint = textPaint,
            strokePaint = strokePaint,
            disableFontBorder = disableFontBorder,
            fontFallback = fontFallback,
            scratch = scratch
        )
    }
}
