package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextDirection
import kotlinx.coroutines.Dispatchers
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
            val rawText = if (!hasTranslation && !isCjk && block.lines.any { it.isVertical }) {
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

        internal fun canApplyHarmonizedLayout(
            harmonized: LayoutResult,
            targetWidth: Float,
            targetHeight: Float,
            disableFontBorder: Boolean
        ): Boolean {
            if (harmonized.lines.isEmpty()) return false
            val strokeAllowance = if (disableFontBorder) 0f else max(3.5f, harmonized.fontSize * 0.20f)
            val allowedWidth = max(targetWidth * 0.94f - strokeAllowance, 25f) * 1.05f
            val allowedHeight = max(targetHeight * 0.92f - strokeAllowance, 25f)
            return harmonized.totalWidth <= allowedWidth && harmonized.totalHeight <= allowedHeight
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

        val candidates = mutableListOf<RenderCandidate>()

        for ((i, block) in textBlocks.withIndex()) {
            // Dots-only guard: failed OCR (e.g. ".....") with blank translation must NOT
            // fallback to vertical Japanese dots. Leave inpaint clean instead of giant
            // vertical "....." at 40pt (was: Block 2/6 RENDERING text="....." isVertical=true).
            if (block.translatedText.isBlank() && TextPostProcessor.isDotsOnlyOrEmpty(block.text)) {
                Log.w(TAG, "   Block $i SKIPPED: dots-only original (\"${block.text}\"), leaving inpaint clean")
                continue
            }
            if (block.translatedText.isNotBlank() && TextPostProcessor.isDotsOnlyOrEmpty(block.translatedText)) {
                Log.w(TAG, "   Block $i SKIPPED: dots-only translation (\"${block.translatedText}\")")
                continue
            }
            val decision = resolveRenderTextAndOrientation(block, config.direction, languageDetector)
            val textToRender = textPostProcessor.process(decision.rawText, originalText = block.text)
            if (textToRender.isBlank()) {
                Log.w(TAG, "   Block $i SKIPPED: text is blank (orig=\"${block.text}\", trans=\"${block.translatedText}\")")
                continue
            }

            val rawBounds = computeOrientedBounds(block)
            if (rawBounds.width() <= 0 || rawBounds.height() <= 0) {
                Log.w(TAG, "   Block $i SKIPPED: invalid bounds $rawBounds")
                continue
            }

            val isVertical = decision.isVertical
            val effectiveLanguage = decision.effectiveLanguage

            // Calculate dynamic speech bubble bounds: preserve rawBounds for manual, custom-sized, or rotated blocks
            val bounds = if (!isVertical) {
                if (block.isManualBounds || block.customFontSize != null || abs(block.angle) > 0.01f) {
                    rawBounds
                } else {
                    calculateDynamicBubbleBounds(i, textBlocks, resultBitmap)
                }
            } else {
                rawBounds
            }

            // Estimate original line height / font size from detected textlines
            val avgLineHeight = if (block.lines.isNotEmpty()) {
                block.lines.map { if (it.isVertical) it.localWidth() else it.localHeight() }.average().toFloat()
            } else {
                bounds.height() / 3f
            }

            val effectiveDisableBorder = !block.isOutlineEffective(config.disableFontBorder)
            val customConfig = config.copy(
                alignment = block.customAlignment ?: config.alignment,
                disableFontBorder = effectiveDisableBorder
            )

            val blockFontStyle = block.customFontStyle ?: CustomFontStyle.NORMAL
            val blockFontFamily = block.customFontFamily ?: com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS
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
                    fontFamily = blockFontFamily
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
                    fontFamily = blockFontFamily
                )
            }

            if (layoutResult.lines.isNotEmpty()) {
                candidates.add(RenderCandidate(i, block, textToRender, bounds, rawBounds, isVertical, effectiveLanguage, layoutResult))
            }
        }

        // Global Page Typography Harmonization:
        // Lift slightly smaller font sizes up towards median, but NEVER downscale spacious bubbles
        val standardDialogues = candidates.filter { c ->
            c.block.customFontSize == null &&
            c.layoutResult.fontSize in 13f..38f &&
            c.textToRender.split(Regex("\\s+")).filter { it.isNotBlank() }.size >= 2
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
                    val harmonized = layoutEngine.layoutWithFontSize(
                        text = c.textToRender,
                        targetWidth = c.bounds.width(),
                        targetHeight = c.bounds.height(),
                        fontSize = medianFontSize,
                        language = c.effectiveLanguage,
                        config = candidateConfig,
                        isVertical = c.isVertical,
                        fontStyle = c.block.customFontStyle ?: CustomFontStyle.NORMAL,
                        fontFamily = c.block.customFontFamily ?: com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS
                    )
                    if (canApplyHarmonizedLayout(harmonized, c.bounds.width(), c.bounds.height(), candidateDisableBorder)) {
                        Log.i(TAG, "   Harmonized Block ${c.index} font size from $currentSize -> $medianFontSize")
                        c.layoutResult = harmonized
                    } else {
                        Log.d(TAG, "   Skipped Harmonization for Block ${c.index}: $medianFontSize would overflow tight bounds ${c.bounds.width()}x${c.bounds.height()}")
                    }
                }
            }
        }

        // Render all harmonized candidates to canvas
        val bgFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (c in candidates) {
            val block = c.block
            val layoutResult = c.layoutResult
            val bounds = c.bounds
            val isVertical = c.isVertical

            val blockFontStyle = block.customFontStyle ?: CustomFontStyle.NORMAL
            val blockFontFamily = block.customFontFamily ?: com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS
            val targetTypeface = fontManager.getTypefaceForLanguage(
                c.effectiveLanguage,
                blockFontStyle,
                blockFontFamily
            )
            val fontFallback = fontManager.getFallbackSpec(
                c.effectiveLanguage,
                blockFontStyle,
                blockFontFamily
            )

            Log.i(TAG, "   Block ${c.index} RENDERING: text=\"${c.textToRender}\"")
            Log.i(TAG, "      rawBounds=${c.rawBounds}, expandedBounds=$bounds, fontSize=${layoutResult.fontSize}, lines=${layoutResult.lines.size}, isVertical=$isVertical")
            layoutResult.lines.forEachIndexed { lineIdx, lineStr ->
                Log.d(TAG, "         Line $lineIdx: \"$lineStr\"")
            }

            val effectiveTextColor = block.getEffectiveTextColor()
            val effectiveStrokeColor = block.getEffectiveStrokeColor(effectiveTextColor)

            // Setup Fill Paint (Sharp dynamic text color)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = targetTypeface
                textSize = layoutResult.fontSize
                style = Paint.Style.FILL
                color = effectiveTextColor
            }

            // Setup Outline Paint (Bold contrasting stroke for strong readability)
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = targetTypeface
                textSize = layoutResult.fontSize
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = max(5.0f, layoutResult.fontSize * 0.28f)
                color = effectiveStrokeColor
            }

            canvas.save()

            if (block.angle != 0f) {
                canvas.rotate(block.angle, bounds.centerX(), bounds.centerY())
            }

            if (block.customBgColor != null) {
                MangaTextDrawHelper.drawBlockBackgroundFill(canvas, bounds, block.customBgColor, bgFillPaint)
            }

            val effectiveAlignment = block.customAlignment ?: config.alignment
            val effectiveDisableBorder = !block.isOutlineEffective(config.disableFontBorder)
            if (isVertical) {
                drawVerticalText(canvas, layoutResult, bounds, textPaint, strokePaint, effectiveDisableBorder, fontFallback)
            } else {
                drawHorizontalText(canvas, layoutResult, bounds, textPaint, strokePaint, effectiveAlignment, effectiveDisableBorder, fontFallback)
            }

            canvas.restore()
        }

        val updatedTextBlocks = textBlocks.mapIndexed { idx, originalBlock ->
            val matchingCandidate = candidates.find { it.index == idx }
            if (matchingCandidate != null) {
                originalBlock.copy(
                    translatedText = matchingCandidate.textToRender,
                    boundingBox = matchingCandidate.bounds,
                    customFontSize = matchingCandidate.layoutResult.fontSize,
                    customAlignment = matchingCandidate.block.customAlignment ?: config.alignment,
                    customFontStyle = matchingCandidate.block.customFontStyle ?: CustomFontStyle.NORMAL,
                    customFontFamily = matchingCandidate.block.customFontFamily ?: com.yuu18id.mangatranslator.domain.model.CustomFontFamily.WILD_WORDS,
                    customTextColor = matchingCandidate.block.customTextColor,
                    customOutlineEnabled = matchingCandidate.block.customOutlineEnabled,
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
        bitmap: Bitmap
    ): RectF {
        val block = textBlocks[blockIndex]
        val raw = block.mergedBoundingBox()
        val canvasWidth = bitmap.width
        val canvasHeight = bitmap.height

        val rawW = max(raw.width(), 8f)
        val rawH = max(raw.height(), 8f)
        val lineCount = block.lines.size
        val avgLineThickness = if (block.lines.isNotEmpty()) {
            block.lines.map { if (it.isVertical) it.width() else it.height() }.average().toFloat()
        } else {
            if (block.isVertical) rawW / max(lineCount, 1) else rawH / max(lineCount, 1)
        }

        // Generous search limits allowing spacious balloons to be discovered in their entirety
        val maxExpandWidth = max(rawW * 3.5f, max(rawH * 1.5f, avgLineThickness * 8.0f))
        val maxExpandHeight = max(rawH * 1.8f, avgLineThickness * 6.0f)

        val cx = raw.centerX()
        val cy = raw.centerY()

        // Neighbor collision boundaries
        var boundLeft = 6f
        var boundRight = canvasWidth - 6f
        var boundTop = 4f
        var boundBottom = canvasHeight - 4f

        for ((j, other) in textBlocks.withIndex()) {
            if (j == blockIndex) continue
            val otherBounds = other.mergedBoundingBox()
            val vOverlap = max(0f, min(raw.bottom, otherBounds.bottom) - max(raw.top, otherBounds.top))
            val hOverlap = max(0f, min(raw.right, otherBounds.right) - max(raw.left, otherBounds.left))

            if (vOverlap > 8f) {
                if (otherBounds.centerX() < cx) {
                    boundLeft = max(boundLeft, otherBounds.right + 6f)
                } else if (otherBounds.centerX() > cx) {
                    boundRight = min(boundRight, otherBounds.left - 6f)
                }
            }
            if (hOverlap > 8f) {
                if (otherBounds.centerY() < cy) {
                    boundTop = max(boundTop, otherBounds.bottom + 6f)
                } else if (otherBounds.centerY() > cy) {
                    boundBottom = min(boundBottom, otherBounds.top - 6f)
                }
            }
        }

        val searchLeftLimit = max(boundLeft, cx - maxExpandWidth / 2f).toInt().coerceIn(0, canvasWidth - 1)
        val searchRightLimit = min(boundRight, cx + maxExpandWidth / 2f).toInt().coerceIn(0, canvasWidth - 1)
        val searchTopLimit = max(boundTop, cy - maxExpandHeight / 2f).toInt().coerceIn(0, canvasHeight - 1)
        val searchBottomLimit = min(boundBottom, cy + maxExpandHeight / 2f).toInt().coerceIn(0, canvasHeight - 1)

        val cxInt = cx.toInt().coerceIn(0, canvasWidth - 1)
        val cyInt = cy.toInt().coerceIn(0, canvasHeight - 1)

        // Measure interior luminance
        val centerPixel = bitmap.getPixel(cxInt, cyInt)
        val centerLum = ((centerPixel shr 16 and 0xFF) * 299 + (centerPixel shr 8 and 0xFF) * 587 + (centerPixel and 0xFF) * 114) / 1000

        var detectedLeft = searchLeftLimit.toFloat()
        var detectedRight = searchRightLimit.toFloat()
        var detectedTop = searchTopLimit.toFloat()
        var detectedBottom = searchBottomLimit.toFloat()

        if (centerLum >= 180) {
            // Precise raycast for solid black bubble ink strokes (lum < 75 for 2px or lum < 45 for 1px)
            // Left Raycast
            var consecutiveDark = 0
            for (x in cxInt downTo searchLeftLimit) {
                val p = bitmap.getPixel(x, cyInt)
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (lum < 75) consecutiveDark++ else consecutiveDark = 0
                if (consecutiveDark >= 2 || lum < 45) {
                    detectedLeft = (x.toFloat() + 5f).coerceAtLeast(searchLeftLimit.toFloat())
                    break
                }
            }

            // Right Raycast
            consecutiveDark = 0
            for (x in cxInt..searchRightLimit) {
                val p = bitmap.getPixel(x, cyInt)
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (lum < 75) consecutiveDark++ else consecutiveDark = 0
                if (consecutiveDark >= 2 || lum < 45) {
                    detectedRight = (x.toFloat() - 5f).coerceAtMost(searchRightLimit.toFloat())
                    break
                }
            }

            // Top Raycast
            consecutiveDark = 0
            for (y in cyInt downTo searchTopLimit) {
                val p = bitmap.getPixel(cxInt, y)
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (lum < 75) consecutiveDark++ else consecutiveDark = 0
                if (consecutiveDark >= 2 || lum < 45) {
                    detectedTop = (y.toFloat() + 5f).coerceAtLeast(searchTopLimit.toFloat())
                    break
                }
            }

            // Bottom Raycast
            consecutiveDark = 0
            for (y in cyInt..searchBottomLimit) {
                val p = bitmap.getPixel(cxInt, y)
                val lum = ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                if (lum < 75) consecutiveDark++ else consecutiveDark = 0
                if (consecutiveDark >= 2 || lum < 45) {
                    detectedBottom = (y.toFloat() - 5f).coerceAtMost(searchBottomLimit.toFloat())
                    break
                }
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

    private fun drawHorizontalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint,
        alignment: TextAlignment,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null
    ) {
        MangaTextDrawHelper.drawHorizontalText(
            canvas = canvas,
            layoutResult = layoutResult,
            bounds = bounds,
            textPaint = textPaint,
            strokePaint = strokePaint,
            alignment = alignment,
            disableFontBorder = disableFontBorder,
            fontFallback = fontFallback
        )
    }

    private fun drawVerticalText(
        canvas: Canvas,
        layoutResult: LayoutResult,
        bounds: RectF,
        textPaint: Paint,
        strokePaint: Paint,
        disableFontBorder: Boolean = false,
        fontFallback: TextFontFallback? = null
    ) {
        MangaTextDrawHelper.drawVerticalText(
            canvas = canvas,
            layoutResult = layoutResult,
            bounds = bounds,
            textPaint = textPaint,
            strokePaint = strokePaint,
            disableFontBorder = disableFontBorder,
            fontFallback = fontFallback
        )
    }
}
