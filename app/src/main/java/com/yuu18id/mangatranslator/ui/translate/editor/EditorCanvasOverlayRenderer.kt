package com.yuu18id.mangatranslator.ui.translate.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
import com.yuu18id.mangatranslator.data.ml.inpainting.MaskPoint
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class RenderBaseLayerScratch {
    val textDrawScratch = MangaTextDrawHelper.DrawScratch()
    val localBoundsScratch = RectF()
    val tileDstRect = RectF()
    val stagedMaskDstRect = RectF()
    val liveStrokePathScratch = Path()
    val liveStrokePaintScratch = Paint(Paint.ANTI_ALIAS_FLAG)
    val singleLiveStrokeBuffer = ArrayList<StagedMaskStroke>(1)
    val opaqueMaskPaint = Paint().apply { alpha = 255 }
    val tileBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = AndroidColor.BLACK
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val bgFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val maskLayerPaint = Paint().apply { alpha = 128 }
    val macroPixelPaint = Paint().apply { isFilterBitmap = false }
}

internal class OverlayDrawScratch {
    var lastGuideDashScale: Float = -1f
    var cachedGuideDashEffect: DashPathEffect? = null
    var lastNewBoxDashScale: Float = -1f
    var cachedNewBoxDashEffect: DashPathEffect? = null
    var lastLoupeColor: Int = 0
    var lastLoupeHexLabel: String = "#000000"
    var lastAnglePillValue: Int = Int.MIN_VALUE
    var lastAnglePillLabel: String = ""

    val borderPaint = Paint().apply {
        style = Paint.Style.STROKE
        color = AndroidColor.argb(255, 255, 152, 0)
    }
    val bgHighlightPaint = Paint().apply {
        style = Paint.Style.FILL
        color = AndroidColor.argb(40, 255, 152, 0)
    }
    val shadowPaint = Paint().apply {
        style = Paint.Style.FILL
        color = AndroidColor.argb(100, 0, 0, 0)
    }
    val handleFillPaint = Paint().apply {
        style = Paint.Style.FILL
        color = AndroidColor.WHITE
    }
    val handleBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        color = AndroidColor.argb(255, 255, 107, 0)
    }
    val newBoxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AndroidColor.argb(0x44, 0x4C, 0xAF, 0x50)
    }
    val newBoxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = AndroidColor.rgb(0x4C, 0xAF, 0x50)
    }
    val brushRingOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = AndroidColor.argb(235, 255, 255, 255)
    }
    val brushRingInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = AndroidColor.argb(210, 20, 20, 20)
    }
    val stemShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(140, 0, 0, 0)
    }
    val stemLinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(255, 109, 0)
        style = Paint.Style.FILL
    }
    val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(160, 255, 171, 0)
    }
    val activeRotateKnobFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AndroidColor.rgb(255, 109, 0)
    }
    val rotateArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    val rotateTipArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val rotateArcRect = RectF()
    val rotateArrowPath = Path()
    val cornerXs = FloatArray(4)
    val cornerYs = FloatArray(4)
    val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC111111.toInt()
    }
    val pillRect = RectF()
    val pillFontMetrics = Paint.FontMetrics()
    val loupeClipPath = Path()
    val bgLoupePaint = Paint().apply {
        style = Paint.Style.FILL
        color = AndroidColor.DKGRAY
    }
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 14f
    }
    val ringBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = AndroidColor.WHITE
    }
    val ringShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = AndroidColor.BLACK
    }
    val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.RED
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    val loupeTextBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(220, 0, 0, 0)
        style = Paint.Style.FILL
    }
    val loupeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = 30f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    val loupeTagRect = RectF()
    val newBoxDrawRect = RectF()
    val paintSourceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = AndroidColor.rgb(0, 188, 212)
    }
    val paintSourceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AndroidColor.argb(30, 0, 188, 212)
    }
    val paintFlashFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    val paintFlashBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
}

internal fun drawEditorBaseContentLayer(
    nativeCanvas: Canvas,
    fitLeft: Float,
    fitTop: Float,
    baseScale: Float,
    desiredTileScale: Float,
    imageWidth: Float,
    imageHeight: Float,
    originalBitmap: Bitmap?,
    inpaintedBitmap: Bitmap,
    useMacroPixelBitmap: Boolean,
    blocks: List<EditableRenderBlock>,
    currentShowOriginal: Boolean,
    currentIsEyedropperActive: Boolean,
    currentIsInpaintMode: Boolean,
    currentInpaintTextOverlayMode: InpaintTextOverlayMode,
    currentInpaintOperation: InpaintOperation,
    currentStagedMaskStrokes: List<StagedMaskStroke>,
    currentIsInpaintEraser: Boolean,
    currentBrushRadiusPx: Float,
    liveMaskPoints: List<MaskPoint>,
    activeResizingBlockId: Int?,
    currentLiveEditBlockId: Int?,
    settledHighZoomSpec: SettledHighZoomSpec,
    currentDefaultRenderConfig: RenderConfig,
    blockRenderCache: EditorBlockRenderCache,
    stagedMaskCache: StagedMaskBitmapCache,
    languageDetector: LanguageDetector,
    fontManager: FontManager,
    layoutEngine: TextLayoutEngine,
    scratch: RenderBaseLayerScratch
) {
    nativeCanvas.save()
    nativeCanvas.translate(fitLeft, fitTop)
    nativeCanvas.scale(baseScale, baseScale)

    // 1. Draw Background Bitmap (Original when showOriginal or in eyedropper mode, otherwise Inpainted)
    val nativeBitmap = if (currentShowOriginal || currentIsEyedropperActive) (originalBitmap ?: inpaintedBitmap) else inpaintedBitmap
    val bitmapPaint = if (useMacroPixelBitmap) scratch.macroPixelPaint else null
    nativeCanvas.drawBitmap(nativeBitmap, 0f, 0f, bitmapPaint)

    // 2. Render Text Blocks using cached supersampled tiles during pan/zoom/move/rotate,
    // upgrading to crisp vector draw on settled extreme zoom or live corner resize.
    val hideBlocksForInpaint = currentIsInpaintMode &&
        currentInpaintTextOverlayMode == InpaintTextOverlayMode.HIDDEN
    if ((!currentShowOriginal || currentIsEyedropperActive) && !hideBlocksForInpaint) {
        val overlayAlpha = when {
            currentIsEyedropperActive -> 45
            currentIsInpaintMode && currentInpaintTextOverlayMode == InpaintTextOverlayMode.DIMMED -> 88
            else -> 255
        }
        blockRenderCache.pruneToActiveBlocks(blocks)
        val resizingBlockId = activeResizingBlockId
        val settledSpec = settledHighZoomSpec

        for (block in blocks) {
            val b = block.bounds
            if (b.width() <= 0f || b.height() <= 0f) continue

            val entry = blockRenderCache.getOrComputeLayout(
                block = block,
                languageDetector = languageDetector,
                fontManager = fontManager,
                layoutEngine = layoutEngine,
                defaultRenderConfig = currentDefaultRenderConfig
            )

            val hasText = entry.textToRender.isNotBlank()
            if (!hasText && block.customBgColor == null) continue

            val isResizingThis = resizingBlockId == block.id || currentLiveEditBlockId == block.id
            if (!isResizingThis) {
                blockRenderCache.ensureTileBaked(
                    block = block,
                    entry = entry,
                    desiredTileScale = desiredTileScale,
                    defaultRenderConfig = currentDefaultRenderConfig,
                    fillPaint = scratch.fillPaint,
                    strokePaint = scratch.strokePaint,
                    bgFillPaint = scratch.bgFillPaint,
                    drawScratch = scratch.textDrawScratch,
                    localBoundsScratch = scratch.localBoundsScratch
                )
            }

            val tileBmp = entry.tileBitmap
            val hasValidTile = !isResizingThis &&
                entry.hasBakedTile &&
                tileBmp != null &&
                !tileBmp.isRecycled

            val drawAsVector = shouldDrawBlockAsCrispVector(
                block = block,
                settledSpec = settledSpec,
                tileScale = entry.tileScale,
                hasValidTile = hasValidTile,
                isActivelyResizing = isResizingThis
            )

            if (abs(block.angle) > 0.01f) {
                nativeCanvas.save()
                nativeCanvas.rotate(block.angle, b.centerX(), b.centerY())
            }

            if (!drawAsVector && tileBmp != null) {
                scratch.tileBitmapPaint.alpha = overlayAlpha
                scratch.tileDstRect.set(
                    b.left - entry.tilePadX,
                    b.top - entry.tilePadY,
                    b.left - entry.tilePadX + tileBmp.width / entry.tileScale,
                    b.top - entry.tilePadY + tileBmp.height / entry.tileScale
                )
                nativeCanvas.drawBitmap(tileBmp, null, scratch.tileDstRect, scratch.tileBitmapPaint)
            } else {
                if (block.customBgColor != null) {
                    val effectiveBgColor = if (overlayAlpha < 255) {
                        (block.customBgColor and 0x00FFFFFF) or (overlayAlpha shl 24)
                    } else {
                        block.customBgColor
                    }
                    MangaTextDrawHelper.drawBlockBackgroundFill(nativeCanvas, b, effectiveBgColor, scratch.bgFillPaint)
                }

                if (hasText && entry.layoutResult.lines.isNotEmpty()) {
                    scratch.fillPaint.typeface = entry.typeface
                    scratch.strokePaint.typeface = entry.typeface

                    val blockTextColor = block.getEffectiveTextColor()
                    val blockStrokeColor = block.getEffectiveStrokeColor(blockTextColor)
                    scratch.fillPaint.color = blockTextColor
                    scratch.strokePaint.color = blockStrokeColor

                    scratch.fillPaint.alpha = overlayAlpha
                    scratch.strokePaint.alpha = overlayAlpha

                    val layoutResult = entry.layoutResult
                    val fontSize = layoutResult.fontSize
                    val paintLetterSpacing = if (entry.isEffectiveVertical || entry.customFlowMode == TextFlowMode.CASCADE) 0f else layoutResult.letterSpacing
                    scratch.fillPaint.textSize = fontSize
                    scratch.strokePaint.textSize = fontSize
                    scratch.fillPaint.letterSpacing = paintLetterSpacing
                    scratch.strokePaint.letterSpacing = paintLetterSpacing
                    scratch.strokePaint.strokeWidth = TextBlock.computeEffectiveStrokeWidth(
                        fontSize,
                        block.effectiveOutlineWidthRatio(currentDefaultRenderConfig)
                    )

                    if (entry.isEffectiveVertical) {
                        MangaTextDrawHelper.drawVerticalText(
                            canvas = nativeCanvas,
                            layoutResult = layoutResult,
                            bounds = b,
                            textPaint = scratch.fillPaint,
                            strokePaint = scratch.strokePaint,
                            disableFontBorder = !block.isOutlineEnabled,
                            fontFallback = entry.fontFallback,
                            scratch = scratch.textDrawScratch
                        )
                    } else {
                        MangaTextDrawHelper.drawHorizontalText(
                            canvas = nativeCanvas,
                            layoutResult = layoutResult,
                            bounds = b,
                            textPaint = scratch.fillPaint,
                            strokePaint = scratch.strokePaint,
                            alignment = block.customAlignment,
                            disableFontBorder = !block.isOutlineEnabled,
                            fontFallback = entry.fontFallback,
                            scratch = scratch.textDrawScratch
                        )
                    }
                }
            }

            if (abs(block.angle) > 0.01f) {
                nativeCanvas.restore()
            }
        }
    }

    // 2b. Staged brush mask overlay in Inpaint Mode
    if (currentIsInpaintMode && !currentShowOriginal) {
        val maskTintColor = when (currentInpaintOperation) {
            InpaintOperation.AI_CLEAN -> AndroidColor.rgb(229, 57, 53)
            InpaintOperation.RESTORE_ORIGINAL -> AndroidColor.rgb(0, 172, 193)
        }
        val cachedMaskBmp = stagedMaskCache.getOrRebuild(
            strokes = currentStagedMaskStrokes,
            tintColor = maskTintColor,
            imageWidth = imageWidth.toInt(),
            imageHeight = imageHeight.toInt(),
            scratchPath = scratch.liveStrokePathScratch,
            scratchPaint = scratch.liveStrokePaintScratch
        )

        if (liveMaskPoints.isEmpty()) {
            if (cachedMaskBmp != null && !cachedMaskBmp.isRecycled) {
                scratch.stagedMaskDstRect.set(
                    stagedMaskCache.boundsLeft,
                    stagedMaskCache.boundsTop,
                    stagedMaskCache.boundsRight,
                    stagedMaskCache.boundsBottom
                )
                nativeCanvas.drawBitmap(cachedMaskBmp, null, scratch.stagedMaskDstRect, scratch.maskLayerPaint)
            }
        } else {
            val activeStroke = StagedMaskStroke(
                points = liveMaskPoints.toList(),
                radiusPx = currentBrushRadiusPx,
                isEraser = currentIsInpaintEraser
            )
            scratch.singleLiveStrokeBuffer.clear()
            scratch.singleLiveStrokeBuffer.add(activeStroke)
            val liveBounds = InpaintTouchUpHelper.computeDirtyStrokeBounds(
                strokes = scratch.singleLiveStrokeBuffer,
                imageWidth = imageWidth.toInt(),
                imageHeight = imageHeight.toInt(),
                extraPaddingPx = 8
            )
            val dirtyLeft = when {
                cachedMaskBmp != null && liveBounds != null -> min(stagedMaskCache.boundsLeft, liveBounds.left.toFloat())
                cachedMaskBmp != null -> stagedMaskCache.boundsLeft
                liveBounds != null -> liveBounds.left.toFloat()
                else -> 0f
            }
            val dirtyTop = when {
                cachedMaskBmp != null && liveBounds != null -> min(stagedMaskCache.boundsTop, liveBounds.top.toFloat())
                cachedMaskBmp != null -> stagedMaskCache.boundsTop
                liveBounds != null -> liveBounds.top.toFloat()
                else -> 0f
            }
            val dirtyRight = when {
                cachedMaskBmp != null && liveBounds != null -> max(stagedMaskCache.boundsRight, liveBounds.right.toFloat())
                cachedMaskBmp != null -> stagedMaskCache.boundsRight
                liveBounds != null -> liveBounds.right.toFloat()
                else -> 0f
            }
            val dirtyBottom = when {
                cachedMaskBmp != null && liveBounds != null -> max(stagedMaskCache.boundsBottom, liveBounds.bottom.toFloat())
                cachedMaskBmp != null -> stagedMaskCache.boundsBottom
                liveBounds != null -> liveBounds.bottom.toFloat()
                else -> 0f
            }
            if (dirtyRight > dirtyLeft && dirtyBottom > dirtyTop) {
                val saveCount = nativeCanvas.saveLayer(
                    dirtyLeft,
                    dirtyTop,
                    dirtyRight,
                    dirtyBottom,
                    scratch.maskLayerPaint
                )
                if (cachedMaskBmp != null && !cachedMaskBmp.isRecycled) {
                    scratch.stagedMaskDstRect.set(
                        stagedMaskCache.boundsLeft,
                        stagedMaskCache.boundsTop,
                        stagedMaskCache.boundsRight,
                        stagedMaskCache.boundsBottom
                    )
                    nativeCanvas.drawBitmap(cachedMaskBmp, null, scratch.stagedMaskDstRect, scratch.opaqueMaskPaint)
                }
                InpaintTouchUpHelper.drawStrokesToCanvas(
                    canvas = nativeCanvas,
                    strokes = scratch.singleLiveStrokeBuffer,
                    originX = 0f,
                    originY = 0f,
                    paintColor = maskTintColor,
                    useClearEraser = true,
                    scratchPath = scratch.liveStrokePathScratch,
                    scratchPaint = scratch.liveStrokePaintScratch
                )
                nativeCanvas.restoreToCount(saveCount)
            }
        }
    }

    nativeCanvas.restore()
}

internal fun DrawScope.drawEditorInteractiveOverlay(
    nativeCanvas: Canvas,
    context: Context,
    canvasW: Float,
    imgLeft: Float,
    imgTop: Float,
    currentDisplayScale: Float,
    selectedBlock: EditableRenderBlock?,
    paintSourceOverlayBlock: EditableRenderBlock?,
    paintedFlashBlock: EditableRenderBlock?,
    currentFlashAlpha: Float,
    activeDragModeUi: CanvasDragMode,
    rotatingBlockId: Int?,
    showNewBoxPreview: Boolean,
    liveDrawingStartPt: PointF?,
    liveDrawingCurrentPt: PointF?,
    showBrushCursor: Boolean,
    brushCursorImgPt: MaskPoint?,
    currentBrushRadiusPx: Float,
    showLoupe: Boolean,
    eyedropperScreenPos: Offset?,
    eyedropperImgPt: PointF?,
    sampledColorInt: Int?,
    sampleSourceBitmap: Bitmap,
    overlayScratch: OverlayDrawScratch
) {
    nativeCanvas.save()
    nativeCanvas.translate(imgLeft, imgTop)
    nativeCanvas.scale(currentDisplayScale, currentDisplayScale)

    // 3. Selection Box & High-Visibility Handles (only for the 1 selected block)
    if (selectedBlock != null && selectedBlock.bounds.width() > 0f && selectedBlock.bounds.height() > 0f) {
        val b = selectedBlock.bounds
        if (abs(selectedBlock.angle) > 0.01f) {
            nativeCanvas.save()
            nativeCanvas.rotate(selectedBlock.angle, b.centerX(), b.centerY())
        }

        val strokeWInImg = 2.5.dp.toPx() / currentDisplayScale
        overlayScratch.borderPaint.strokeWidth = strokeWInImg

        nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, overlayScratch.bgHighlightPaint)
        nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, overlayScratch.borderPaint)

        val handleRadius = 8.dp.toPx() / currentDisplayScale
        overlayScratch.handleBorderPaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale

        overlayScratch.cornerXs[0] = b.left; overlayScratch.cornerYs[0] = b.top
        overlayScratch.cornerXs[1] = b.right; overlayScratch.cornerYs[1] = b.top
        overlayScratch.cornerXs[2] = b.right; overlayScratch.cornerYs[2] = b.bottom
        overlayScratch.cornerXs[3] = b.left; overlayScratch.cornerYs[3] = b.bottom
        val shadowOffset = 1.5f / currentDisplayScale
        val shadowRadius = handleRadius + 1f / currentDisplayScale
        for (ci in 0 until 4) {
            val cxCorner = overlayScratch.cornerXs[ci]
            val cyCorner = overlayScratch.cornerYs[ci]
            nativeCanvas.drawCircle(cxCorner, cyCorner + shadowOffset, shadowRadius, overlayScratch.shadowPaint)
            nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, overlayScratch.handleFillPaint)
            nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, overlayScratch.handleBorderPaint)
        }

        val stemImg = 32.dp.toPx() / currentDisplayScale
        val knobRadiusImg = 12.dp.toPx() / currentDisplayScale
        val topMidX = b.centerX()
        val topY = b.top
        val knobY = topY - stemImg
        val isRotatingThis = activeDragModeUi == CanvasDragMode.ROTATE_BOX && selectedBlock.id == rotatingBlockId

        overlayScratch.stemShadowPaint.strokeWidth = 4.dp.toPx() / currentDisplayScale
        overlayScratch.stemLinePaint.color = if (isRotatingThis) AndroidColor.rgb(255, 171, 0) else AndroidColor.rgb(255, 152, 0)
        overlayScratch.stemLinePaint.strokeWidth = 2.dp.toPx() / currentDisplayScale
        nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, overlayScratch.stemShadowPaint)
        nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, overlayScratch.stemLinePaint)

        if (isRotatingThis) {
            overlayScratch.guidePaint.strokeWidth = 1.5.dp.toPx() / currentDisplayScale
            if (abs(overlayScratch.lastGuideDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedGuideDashEffect == null) {
                overlayScratch.lastGuideDashScale = currentDisplayScale
                overlayScratch.cachedGuideDashEffect = DashPathEffect(
                    floatArrayOf(8f / currentDisplayScale, 6f / currentDisplayScale),
                    0f
                )
            }
            overlayScratch.guidePaint.pathEffect = overlayScratch.cachedGuideDashEffect
            nativeCanvas.drawCircle(b.centerX(), b.centerY(), 4.dp.toPx() / currentDisplayScale, overlayScratch.centerDotPaint)
            nativeCanvas.drawLine(b.centerX(), b.centerY(), topMidX, topY, overlayScratch.guidePaint)
        }

        nativeCanvas.drawCircle(topMidX, knobY + 1.5f / currentDisplayScale, knobRadiusImg + 1.5f / currentDisplayScale, overlayScratch.shadowPaint)
        val activeKnobFillPaint = if (isRotatingThis) overlayScratch.activeRotateKnobFillPaint else overlayScratch.handleFillPaint
        nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, activeKnobFillPaint)
        nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, overlayScratch.handleBorderPaint)

        val glyphR = 5.5.dp.toPx() / currentDisplayScale
        val glyphColorInt = if (isRotatingThis) AndroidColor.WHITE else AndroidColor.rgb(230, 81, 0)
        overlayScratch.rotateArcPaint.color = glyphColorInt
        overlayScratch.rotateArcPaint.strokeWidth = 1.8.dp.toPx() / currentDisplayScale
        overlayScratch.rotateArcRect.set(topMidX - glyphR, knobY - glyphR, topMidX + glyphR, knobY + glyphR)
        nativeCanvas.drawArc(
            overlayScratch.rotateArcRect,
            -55f,
            265f,
            false,
            overlayScratch.rotateArcPaint
        )
        val tipRad = (-55.0) * PI / 180.0
        val tipX = topMidX + (glyphR * cos(tipRad)).toFloat()
        val tipY = knobY + (glyphR * sin(tipRad)).toFloat()
        val pxUnit = 1f / currentDisplayScale
        overlayScratch.rotateTipArrowPaint.color = glyphColorInt
        val dp = context.resources.displayMetrics.density * pxUnit
        overlayScratch.rotateArrowPath.reset()
        overlayScratch.rotateArrowPath.moveTo(tipX + 2.5f * dp, tipY + 1f * dp)
        overlayScratch.rotateArrowPath.lineTo(tipX - 2.5f * dp, tipY + 2f * dp)
        overlayScratch.rotateArrowPath.lineTo(tipX + 0.5f * dp, tipY - 3f * dp)
        overlayScratch.rotateArrowPath.close()
        nativeCanvas.drawPath(overlayScratch.rotateArrowPath, overlayScratch.rotateTipArrowPaint)

        if (abs(selectedBlock.angle) > 0.01f) {
            nativeCanvas.restore()
        }
    }

    // 3b. Paint Style source indicator (dashed cyan outline, no resize/rotate handles)
    if (paintSourceOverlayBlock != null &&
        paintSourceOverlayBlock.bounds.width() > 0f &&
        paintSourceOverlayBlock.bounds.height() > 0f
    ) {
        val sb = paintSourceOverlayBlock.bounds
        if (abs(paintSourceOverlayBlock.angle) > 0.01f) {
            nativeCanvas.save()
            nativeCanvas.rotate(paintSourceOverlayBlock.angle, sb.centerX(), sb.centerY())
        }
        overlayScratch.paintSourceBorderPaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale
        if (abs(overlayScratch.lastNewBoxDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedNewBoxDashEffect == null) {
            overlayScratch.lastNewBoxDashScale = currentDisplayScale
            overlayScratch.cachedNewBoxDashEffect = DashPathEffect(
                floatArrayOf(15f / currentDisplayScale, 10f / currentDisplayScale),
                0f
            )
        }
        overlayScratch.paintSourceBorderPaint.pathEffect = overlayScratch.cachedNewBoxDashEffect
        nativeCanvas.drawRect(sb.left, sb.top, sb.right, sb.bottom, overlayScratch.paintSourceFillPaint)
        nativeCanvas.drawRect(sb.left, sb.top, sb.right, sb.bottom, overlayScratch.paintSourceBorderPaint)
        if (abs(paintSourceOverlayBlock.angle) > 0.01f) {
            nativeCanvas.restore()
        }
    }

    // 3c. Paint Style target flash highlight fading out smoothly after apply
    if (paintedFlashBlock != null &&
        paintedFlashBlock.bounds.width() > 0f &&
        paintedFlashBlock.bounds.height() > 0f
    ) {
        val pb = paintedFlashBlock.bounds
        if (abs(paintedFlashBlock.angle) > 0.01f) {
            nativeCanvas.save()
            nativeCanvas.rotate(paintedFlashBlock.angle, pb.centerX(), pb.centerY())
        }
        val fillA = (currentFlashAlpha * 95f).toInt().coerceIn(0, 255)
        val borderA = (currentFlashAlpha * 240f).toInt().coerceIn(0, 255)
        overlayScratch.paintFlashFillPaint.color = AndroidColor.argb(fillA, 76, 175, 80)
        overlayScratch.paintFlashBorderPaint.color = AndroidColor.argb(borderA, 76, 175, 80)
        overlayScratch.paintFlashBorderPaint.strokeWidth = 3.dp.toPx() / currentDisplayScale
        nativeCanvas.drawRect(pb.left, pb.top, pb.right, pb.bottom, overlayScratch.paintFlashFillPaint)
        nativeCanvas.drawRect(pb.left, pb.top, pb.right, pb.bottom, overlayScratch.paintFlashBorderPaint)
        if (abs(paintedFlashBlock.angle) > 0.01f) {
            nativeCanvas.restore()
        }
    }

    // Live dashed preview rectangle while drawing a new manual text box
    if (showNewBoxPreview) {
        val p1 = liveDrawingStartPt!!
        val p2 = liveDrawingCurrentPt!!
        overlayScratch.newBoxDrawRect.set(min(p1.x, p2.x), min(p1.y, p2.y), max(p1.x, p2.x), max(p1.y, p2.y))
        overlayScratch.newBoxStrokePaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale
        if (abs(overlayScratch.lastNewBoxDashScale - currentDisplayScale) > 0.001f || overlayScratch.cachedNewBoxDashEffect == null) {
            overlayScratch.lastNewBoxDashScale = currentDisplayScale
            overlayScratch.cachedNewBoxDashEffect = DashPathEffect(
                floatArrayOf(15f / currentDisplayScale, 10f / currentDisplayScale),
                0f
            )
        }
        overlayScratch.newBoxStrokePaint.pathEffect = overlayScratch.cachedNewBoxDashEffect
        nativeCanvas.drawRect(overlayScratch.newBoxDrawRect, overlayScratch.newBoxFillPaint)
        nativeCanvas.drawRect(overlayScratch.newBoxDrawRect, overlayScratch.newBoxStrokePaint)
    }

    // Live brush cursor ring for Inpaint Mode
    if (showBrushCursor) {
        val cursorPt = brushCursorImgPt!!
        val strokePx = 2.dp.toPx() / currentDisplayScale
        overlayScratch.brushRingInnerPaint.strokeWidth = strokePx * 1.8f
        overlayScratch.brushRingOuterPaint.strokeWidth = strokePx
        nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, overlayScratch.brushRingInnerPaint)
        nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, overlayScratch.brushRingOuterPaint)
    }

    nativeCanvas.restore()

    // Upright screen-space degree pill above rotation knob while dragging ROTATE_BOX
    if (selectedBlock != null && activeDragModeUi == CanvasDragMode.ROTATE_BOX && rotatingBlockId == selectedBlock.id) {
        val stemImg = 32.dp.toPx() / currentDisplayScale
        val knobImg = selectedBlock.rotationHandlePoint(stemImg)
        val knobScrX = imgLeft + knobImg.x * currentDisplayScale
        val knobScrY = imgTop + knobImg.y * currentDisplayScale
        val angleInt = selectedBlock.angle.roundToInt()
        if (angleInt != overlayScratch.lastAnglePillValue) {
            overlayScratch.lastAnglePillValue = angleInt
            overlayScratch.lastAnglePillLabel = "${angleInt}°"
        }
        val label = overlayScratch.lastAnglePillLabel
        overlayScratch.pillTextPaint.textSize = 12.dp.toPx()
        val padX = 8.dp.toPx()
        val padY = 4.dp.toPx()
        val textW = overlayScratch.pillTextPaint.measureText(label)
        overlayScratch.pillTextPaint.getFontMetrics(overlayScratch.pillFontMetrics)
        val textH = overlayScratch.pillFontMetrics.descent - overlayScratch.pillFontMetrics.ascent
        val knobRadPx = 12.dp.toPx()
        val pillCy = (knobScrY - knobRadPx - 18.dp.toPx()).coerceAtLeast(textH)
        overlayScratch.pillRect.set(
            knobScrX - textW / 2f - padX,
            pillCy - textH / 2f - padY,
            knobScrX + textW / 2f + padX,
            pillCy + textH / 2f + padY
        )
        nativeCanvas.drawRoundRect(overlayScratch.pillRect, 8.dp.toPx(), 8.dp.toPx(), overlayScratch.pillBgPaint)
        val baseline = pillCy - (overlayScratch.pillFontMetrics.ascent + overlayScratch.pillFontMetrics.descent) / 2f
        nativeCanvas.drawText(label, knobScrX, baseline, overlayScratch.pillTextPaint)
    }

    // 4. Magnifier Loupe when Eyedropper mode is active
    if (showLoupe) {
        val scrPos = eyedropperScreenPos!!
        val imgPt = eyedropperImgPt!!
        val sampleCol = sampledColorInt!!

        val loupeRadius = min(48.dp.toPx(), max(24.dp.toPx(), canvasW * 0.25f))
        val loupeOffsetY = loupeRadius * 1.55f
        val loupeMargin = 12.dp.toPx()
        val loupeY = if (scrPos.y - loupeOffsetY < loupeRadius + loupeMargin) {
            scrPos.y + loupeOffsetY
        } else {
            scrPos.y - loupeOffsetY
        }
        val minLoupeX = loupeRadius + loupeMargin
        val maxLoupeX = canvasW - loupeRadius - loupeMargin
        val loupeX = if (minLoupeX <= maxLoupeX) {
            scrPos.x.coerceIn(minLoupeX, maxLoupeX)
        } else {
            canvasW * 0.5f
        }
        val loupeCenter = Offset(loupeX, loupeY)

        nativeCanvas.save()
        overlayScratch.loupeClipPath.reset()
        overlayScratch.loupeClipPath.addCircle(loupeCenter.x, loupeCenter.y, loupeRadius, Path.Direction.CW)
        nativeCanvas.clipPath(overlayScratch.loupeClipPath)

        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, overlayScratch.bgLoupePaint)

        val zoomFactor = 6.0f
        nativeCanvas.translate(loupeCenter.x, loupeCenter.y)
        nativeCanvas.scale(zoomFactor, zoomFactor)
        nativeCanvas.translate(-imgPt.x, -imgPt.y)

        nativeCanvas.drawBitmap(sampleSourceBitmap, 0f, 0f, null)
        nativeCanvas.restore()

        overlayScratch.ringPaint.color = sampleCol
        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, overlayScratch.ringPaint)
        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 7f, overlayScratch.ringBorderPaint)
        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius - 7f, overlayScratch.ringBorderPaint)
        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 9f, overlayScratch.ringShadowPaint)

        val chSize = 18f
        nativeCanvas.drawLine(loupeCenter.x - chSize, loupeCenter.y, loupeCenter.x + chSize, loupeCenter.y, overlayScratch.crossPaint)
        nativeCanvas.drawLine(loupeCenter.x, loupeCenter.y - chSize, loupeCenter.x, loupeCenter.y + chSize, overlayScratch.crossPaint)
        nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, 4f, overlayScratch.crossPaint)

        val maskedColor = 0xFFFFFF and sampleCol
        if (maskedColor != overlayScratch.lastLoupeColor) {
            overlayScratch.lastLoupeColor = maskedColor
            overlayScratch.lastLoupeHexLabel = String.format(Locale.US, "#%06X", maskedColor)
        }
        overlayScratch.loupeTagRect.set(loupeCenter.x - 75f, loupeCenter.y + loupeRadius + 10f, loupeCenter.x + 75f, loupeCenter.y + loupeRadius + 52f)
        nativeCanvas.drawRoundRect(overlayScratch.loupeTagRect, 16f, 16f, overlayScratch.loupeTextBgPaint)
        nativeCanvas.drawText(overlayScratch.lastLoupeHexLabel, loupeCenter.x, loupeCenter.y + loupeRadius + 41f, overlayScratch.loupeTextPaint)
    }
}
