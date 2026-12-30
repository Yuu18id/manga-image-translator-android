package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.MaskPoint
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.ui.theme.EditorCanvasBackground
import dagger.hilt.android.EntryPointAccessors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

@Composable
fun RenderEditorCanvas(
    inpaintedBitmap: ImageBitmap,
    blocks: List<EditableRenderBlock>,
    selectedBlockId: Int?,
    onSelectBlock: (Int?) -> Unit,
    onDoubleTapBlock: (Int) -> Unit = {},
    onUpdateBlock: (EditableRenderBlock) -> Unit,
    modifier: Modifier = Modifier,
    isAddBoxMode: Boolean = false,
    onAddNewBox: (RectF) -> Unit = {},
    originalBitmap: ImageBitmap? = null,
    showOriginal: Boolean = false,
    isEyedropperActive: Boolean = false,
    onColorSampled: ((Int) -> Unit)? = null,
    isInpaintMode: Boolean = false,
    inpaintOperation: InpaintOperation = InpaintOperation.AI_CLEAN,
    isInpaintEraser: Boolean = false,
    inpaintBrushRadiusPx: Float = 24f,
    stagedMaskStrokes: List<StagedMaskStroke> = emptyList(),
    onAddMaskStroke: (StagedMaskStroke) -> Unit = {},
    inpaintTextOverlayMode: InpaintTextOverlayMode = InpaintTextOverlayMode.DIMMED,
    activeLiveEditBlockId: Int? = null,
    defaultRenderConfig: RenderConfig = RenderConfig(),
    isPaintStyleMode: Boolean = false,
    paintSourceBlockId: Int? = null,
    lastPaintedBlockId: Int? = null,
    lastPaintedEventToken: Int = 0,
    visibleImageViewportOut: RectF? = null
) {
    val context = LocalContext.current
    val viewConfiguration = LocalViewConfiguration.current
    val (fontManager, layoutEngine) = remember(context) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            EditorDependenciesEntryPoint::class.java
        )
        Pair(entryPoint.fontManager(), entryPoint.textLayoutEngine())
    }
    val languageDetector = remember { LanguageDetector() }
    val blockRenderCache = remember { EditorBlockRenderCache() }
    val stagedMaskCache = remember { StagedMaskBitmapCache() }

    DisposableEffect(blockRenderCache, stagedMaskCache) {
        onDispose {
            val allCleared = blockRenderCache.clear() + stagedMaskCache.clear()
            recycleBitmapsAfterTwoFrames(allCleared)
        }
    }
    val baseLayerScratch = remember { RenderBaseLayerScratch() }
    val overlayScratch = remember { OverlayDrawScratch() }
    val nativeInpaintedBitmap = remember(inpaintedBitmap) { inpaintedBitmap.asAndroidBitmap() }
    val nativeOriginalBitmap = remember(originalBitmap) { originalBitmap?.asAndroidBitmap() }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var settledHighZoomSpec by remember { mutableStateOf(SettledHighZoomSpec()) }
    var activeResizingBlockId by remember { mutableStateOf<Int?>(null) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var lastTappedBlockId by remember { mutableStateOf<Int?>(null) }
    var activeDragModeUi by remember { mutableStateOf(CanvasDragMode.NONE) }
    var rotatingBlockId by remember { mutableStateOf<Int?>(null) }
    var liveDrawingStartPt by remember { mutableStateOf<PointF?>(null) }
    var liveDrawingCurrentPt by remember { mutableStateOf<PointF?>(null) }
    // Local draw-phase drag buffer: updated at 60-120Hz during move/resize/rotate without
    // recomposing RenderEditorDialog or TypesetBlockInspectorCard, then committed once on pointer-up.
    var liveDraggedBlock by remember { mutableStateOf<EditableRenderBlock?>(null) }

    val imageWidth = inpaintedBitmap.width.toFloat()
    val imageHeight = inpaintedBitmap.height.toFloat()

    val currentBlocks by rememberUpdatedState(blocks)
    val currentSelectedBlockId by rememberUpdatedState(selectedBlockId)
    val currentOnSelectBlock by rememberUpdatedState(onSelectBlock)
    val currentOnDoubleTapBlock by rememberUpdatedState(onDoubleTapBlock)
    val currentOnUpdateBlock by rememberUpdatedState(onUpdateBlock)
    val currentIsAddBoxMode by rememberUpdatedState(isAddBoxMode)
    val currentOnAddNewBox by rememberUpdatedState(onAddNewBox)
    val currentIsEyedropperActive by rememberUpdatedState(isEyedropperActive)
    val currentOnColorSampled by rememberUpdatedState(onColorSampled)
    val currentShowOriginal by rememberUpdatedState(showOriginal)
    val currentIsInpaintMode by rememberUpdatedState(isInpaintMode)
    val currentInpaintOperation by rememberUpdatedState(inpaintOperation)
    val currentIsInpaintEraser by rememberUpdatedState(isInpaintEraser)
    val currentBrushRadiusPx by rememberUpdatedState(inpaintBrushRadiusPx)
    val currentStagedMaskStrokes by rememberUpdatedState(stagedMaskStrokes)
    val currentOnAddMaskStroke by rememberUpdatedState(onAddMaskStroke)
    val currentInpaintTextOverlayMode by rememberUpdatedState(inpaintTextOverlayMode)
    val currentLiveEditBlockId by rememberUpdatedState(activeLiveEditBlockId)
    val currentDefaultRenderConfig by rememberUpdatedState(defaultRenderConfig)
    val currentIsPaintStyleMode by rememberUpdatedState(isPaintStyleMode)
    val currentPaintSourceBlockId by rememberUpdatedState(paintSourceBlockId)
    val paintFlashAlpha = remember { Animatable(0f) }

    LaunchedEffect(lastPaintedEventToken) {
        if (lastPaintedEventToken > 0 && lastPaintedBlockId != null) {
            paintFlashAlpha.snapTo(1f)
            paintFlashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 420))
        }
    }

    var eyedropperScreenPos by remember { mutableStateOf<Offset?>(null) }
    var eyedropperImgPt by remember { mutableStateOf<PointF?>(null) }
    var sampledColorInt by remember { mutableStateOf<Int?>(null) }
    val liveMaskPoints = remember { mutableStateListOf<MaskPoint>() }
    var brushCursorImgPt by remember { mutableStateOf<MaskPoint?>(null) }

    DisposableEffect(isInpaintMode) {
        onDispose {
            liveMaskPoints.clear()
            brushCursorImgPt = null
        }
    }

    DisposableEffect(isEyedropperActive) {
        if (!isEyedropperActive) {
            eyedropperScreenPos = null
            eyedropperImgPt = null
            sampledColorInt = null
        }
        onDispose {
            eyedropperScreenPos = null
            eyedropperImgPt = null
            sampledColorInt = null
        }
    }

    val sampleSourceBitmap = remember(originalBitmap, inpaintedBitmap) {
        (originalBitmap ?: inpaintedBitmap).asAndroidBitmap()
    }
    val useMacroPixelBitmap by remember(imageWidth, imageHeight) {
        derivedStateOf {
            if (!currentIsInpaintMode || viewportSize.width <= 0 || viewportSize.height <= 0 || imageWidth <= 0f || imageHeight <= 0f) {
                false
            } else {
                val baseScale = min(viewportSize.width / imageWidth, viewportSize.height / imageHeight)
                baseScale * scale >= 4.0f
            }
        }
    }

    fun updateVisibleImageViewport(s: Float, off: Offset, canvasW: Float, canvasH: Float) {
        val out = visibleImageViewportOut ?: return
        if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return
        val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
        val fitWidth = imageWidth * baseScale
        val fitHeight = imageHeight * baseScale
        val displayScale = baseScale * s
        if (displayScale <= 0f) return
        val centerX = canvasW / 2f + off.x
        val centerY = canvasH / 2f + off.y
        val imgLeft = centerX - (fitWidth * s) / 2f
        val imgTop = centerY - (fitHeight * s) / 2f
        out.left = ((0f - imgLeft) / displayScale).coerceIn(0f, imageWidth)
        out.top = ((0f - imgTop) / displayScale).coerceIn(0f, imageHeight)
        out.right = ((canvasW - imgLeft) / displayScale).coerceIn(out.left, imageWidth)
        out.bottom = ((canvasH - imgTop) / displayScale).coerceIn(out.top, imageHeight)
    }

    fun refreshSettledHighZoom(
        s: Float,
        off: Offset,
        canvasW: Float,
        canvasH: Float,
        baseScale: Float,
        fitWidth: Float,
        fitHeight: Float
    ) {
        val displayScale = baseScale * s
        if (displayScale <= 2.8f || canvasW <= 0f || canvasH <= 0f) {
            if (settledHighZoomSpec.displayScale != 0f) {
                settledHighZoomSpec = SettledHighZoomSpec()
            }
            return
        }
        val centerX = canvasW / 2f + off.x
        val centerY = canvasH / 2f + off.y
        val imgLeft = centerX - (fitWidth * s) / 2f
        val imgTop = centerY - (fitHeight * s) / 2f
        val padW = canvasW * 0.5f
        val padH = canvasH * 0.5f
        settledHighZoomSpec = SettledHighZoomSpec(
            displayScale = displayScale,
            visLeft = (-padW - imgLeft) / displayScale,
            visTop = (-padH - imgTop) / displayScale,
            visRight = (canvasW + padW - imgLeft) / displayScale,
            visBottom = (canvasH + padH - imgTop) / displayScale
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(EditorCanvasBackground)
            .onSizeChanged { newSize ->
                val prevSize = viewportSize
                if (prevSize != newSize) {
                    if (prevSize.width > 0 && prevSize.height > 0 &&
                        newSize.width > 0 && newSize.height > 0 &&
                        imageWidth > 0f && imageHeight > 0f
                    ) {
                        val (adjustedScale, adjustedOffset) = adjustZoomPanForViewportResize(
                            currentScale = scale,
                            currentOffset = offset,
                            oldCanvasW = prevSize.width.toFloat(),
                            oldCanvasH = prevSize.height.toFloat(),
                            newCanvasW = newSize.width.toFloat(),
                            newCanvasH = newSize.height.toFloat(),
                            imageWidth = imageWidth,
                            imageHeight = imageHeight
                        )
                        scale = adjustedScale
                        offset = adjustedOffset
                        val newBaseScale = min(newSize.width / imageWidth, newSize.height / imageHeight)
                        refreshSettledHighZoom(
                            s = adjustedScale,
                            off = adjustedOffset,
                            canvasW = newSize.width.toFloat(),
                            canvasH = newSize.height.toFloat(),
                            baseScale = newBaseScale,
                            fitWidth = imageWidth * newBaseScale,
                            fitHeight = imageHeight * newBaseScale
                        )
                    }
                    viewportSize = newSize
                }
            }
            .pointerInput(imageWidth, imageHeight, isEyedropperActive, isInpaintMode, isPaintStyleMode) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val canvasW = size.width.toFloat()
                    val canvasH = size.height.toFloat()

                    if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@awaitEachGesture

                    val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
                    val fitWidth = imageWidth * baseScale
                    val fitHeight = imageHeight * baseScale
                    val maxZoomScale = maxEditorZoomScale(baseScale)
                    val boxDragSlopPx = max(12f, viewConfiguration.touchSlop * 0.55f)
                    val handleDragSlopPx = max(4f, viewConfiguration.touchSlop * 0.25f)

                    fun screenToImageUnclamped(pos: Offset, s: Float, off: Offset): PointF {
                        val cX = canvasW / 2f + off.x
                        val cY = canvasH / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        val ix = (pos.x - iLeft) / dScale
                        val iy = (pos.y - iTop) / dScale
                        return PointF(ix, iy)
                    }

                    fun screenToImage(pos: Offset, s: Float, off: Offset): PointF {
                        val u = screenToImageUnclamped(pos, s, off)
                        return PointF(u.x.coerceIn(0f, imageWidth), u.y.coerceIn(0f, imageHeight))
                    }

                    fun imageToScreenPtr(pt: PointF, s: Float, off: Offset): Offset {
                        val cX = canvasW / 2f + off.x
                        val cY = canvasH / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        return Offset(iLeft + pt.x * dScale, iTop + pt.y * dScale)
                    }

                    if (currentIsEyedropperActive) {
                        fun sampleEyedropperAt(screenPos: Offset, notifyCallback: Boolean): Int {
                            val imgPt = screenToImage(screenPos, scale, offset)
                            val px = imgPt.x.toInt().coerceIn(0, sampleSourceBitmap.width - 1)
                            val py = imgPt.y.toInt().coerceIn(0, sampleSourceBitmap.height - 1)
                            val col = sampleSourceBitmap.getPixel(px, py)
                            eyedropperScreenPos = screenPos
                            eyedropperImgPt = PointF(px.toFloat(), py.toFloat())
                            sampledColorInt = col
                            if (notifyCallback) {
                                currentOnColorSampled?.invoke(col)
                            }
                            return col
                        }

                        val priorSampledColor = sampledColorInt
                        val startPos = firstDown.position
                        val initialColor = sampleEyedropperAt(startPos, notifyCallback = false)
                        var didPinchZoom = false
                        var didDragSample = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                // Hide loupe during 2-finger zoom/pan so it never freezes out-of-sync with the viewport.
                                eyedropperScreenPos = null
                                eyedropperImgPt = null
                                if (!didDragSample) {
                                    sampledColorInt = priorSampledColor
                                }
                                didPinchZoom = true

                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1 && !didPinchZoom) {
                                didDragSample = true
                                sampleEyedropperAt(downPointers[0].position, notifyCallback = true)
                                downPointers[0].consume()
                            }
                        }
                        if (!didPinchZoom && !didDragSample) {
                            currentOnColorSampled?.invoke(initialColor)
                        }
                        if (didPinchZoom) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        }
                        return@awaitEachGesture
                    }

                    if (currentIsInpaintMode) {
                        val startPos = firstDown.position
                        val startImgPt = screenToImage(startPos, scale, offset)
                        val startMaskPt = MaskPoint(startImgPt.x, startImgPt.y)
                        val gestureStartMs = System.currentTimeMillis()
                        var strokeDistancePx = 0f
                        var lastScreenPos = startPos
                        var cancelledForZoom = false
                        var didPinchZoom = false

                        liveMaskPoints.clear()
                        liveMaskPoints.add(startMaskPt)
                        brushCursorImgPt = startMaskPt

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                if (!cancelledForZoom &&
                                    (strokeDistancePx < 16f || (System.currentTimeMillis() - gestureStartMs) < 140L)
                                ) {
                                    liveMaskPoints.clear()
                                    cancelledForZoom = true
                                }
                                brushCursorImgPt = null

                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                didPinchZoom = true
                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1 && !cancelledForZoom && !didPinchZoom) {
                                val change = downPointers[0]
                                val delta = (change.position - lastScreenPos).getDistance()
                                if (delta >= 2.0f) {
                                    strokeDistancePx += delta
                                    lastScreenPos = change.position
                                    val pt = screenToImage(change.position, scale, offset)
                                    val maskPt = MaskPoint(pt.x, pt.y)
                                    liveMaskPoints.add(maskPt)
                                    brushCursorImgPt = maskPt
                                }
                                change.consume()
                            }
                        }

                        if (!cancelledForZoom && liveMaskPoints.isNotEmpty()) {
                            currentOnAddMaskStroke(
                                StagedMaskStroke(
                                    points = liveMaskPoints.toList(),
                                    radiusPx = currentBrushRadiusPx,
                                    isEraser = currentIsInpaintEraser
                                )
                            )
                        }
                        liveMaskPoints.clear()
                        brushCursorImgPt = null
                        if (didPinchZoom) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        }
                        return@awaitEachGesture
                    }

                    if (currentIsPaintStyleMode) {
                        val startPos = firstDown.position
                        var movedPastSlop = false
                        var didPinchZoom = false
                        var didPanViewport = false
                        var lastPanPos = startPos
                        val touchSlopPx = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val downPointers = event.changes.filter { it.pressed }
                            if (downPointers.isEmpty()) break

                            if (downPointers.size >= 2) {
                                movedPastSlop = true
                                didPinchZoom = true
                                val (newScale, newOffset) = computePinchZoomPan(
                                    currentScale = scale,
                                    currentOffset = offset,
                                    zoom = event.calculateZoom(),
                                    pan = event.calculatePan(),
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    canvasW = canvasW,
                                    canvasH = canvasH,
                                    fitWidth = fitWidth,
                                    fitHeight = fitHeight,
                                    maxScale = maxZoomScale
                                )
                                scale = newScale
                                offset = newOffset
                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1) {
                                val change = downPointers[0]
                                if (scale > 1.01f && (change.position - startPos).getDistance() > touchSlopPx) {
                                    movedPastSlop = true
                                }
                                if (movedPastSlop && scale > 1.01f) {
                                    val delta = change.position - lastPanPos
                                    val maxOffX = max(0f, (fitWidth * scale - canvasW) / 2f)
                                    val maxOffY = max(0f, (fitHeight * scale - canvasH) / 2f)
                                    offset = Offset(
                                        x = (offset.x + delta.x).coerceIn(-maxOffX, maxOffX),
                                        y = (offset.y + delta.y).coerceIn(-maxOffY, maxOffY)
                                    )
                                    didPanViewport = true
                                }
                                lastPanPos = change.position
                                change.consume()
                            }
                        }

                        if (didPinchZoom || didPanViewport) {
                            refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                        } else if (!movedPastSlop) {
                            val tapImgPt = screenToImageUnclamped(startPos, scale, offset)
                            val hitBlock = currentBlocks.asReversed().firstOrNull {
                                it.containsPoint(tapImgPt.x, tapImgPt.y)
                            }
                            if (hitBlock != null && hitBlock.id != currentPaintSourceBlockId) {
                                currentOnSelectBlock(hitBlock.id)
                            }
                        }
                        return@awaitEachGesture
                    }

                    val startPos = firstDown.position
                    val startImgPt = screenToImage(startPos, scale, offset)
                    val startImgPtUnclamped = screenToImageUnclamped(startPos, scale, offset)
                    val currentDisplayScale = baseScale * scale
                    val stemDistancePx = 32.dp.toPx()

                    var dragMode = CanvasDragMode.NONE
                    var initialBlock = currentBlocks.find { it.id == currentSelectedBlockId }
                    var pendingSelectBlockId: Int? = null
                    var rotatePivotScreen = Offset.Zero
                    var rotateStartAngleRad = 0.0

                    if (currentIsAddBoxMode) {
                        dragMode = CanvasDragMode.DRAW_NEW_BOX
                        liveDrawingStartPt = startImgPt
                        liveDrawingCurrentPt = startImgPt
                    } else {
                        if (initialBlock != null) {
                            val stemImg = stemDistancePx / currentDisplayScale
                            val rotHandleScreen = imageToScreenPtr(initialBlock.rotationHandlePoint(stemImg), scale, offset)
                            if ((startPos - rotHandleScreen).getDistance() <= 28.dp.toPx()) {
                                dragMode = CanvasDragMode.ROTATE_BOX
                                rotatePivotScreen = imageToScreenPtr(initialBlock.center(), scale, offset)
                                rotateStartAngleRad = atan2(
                                    (startPos.y - rotatePivotScreen.y).toDouble(),
                                    (startPos.x - rotatePivotScreen.x).toDouble()
                                )
                                rotatingBlockId = initialBlock.id
                            } else {
                                val cornerHitPx = 26.dp.toPx()
                                val corners = initialBlock.worldCorners()
                                for (i in corners.indices) {
                                    val cornerScreen = imageToScreenPtr(corners[i], scale, offset)
                                    if ((startPos - cornerScreen).getDistance() <= cornerHitPx) {
                                        dragMode = when (i) {
                                            0 -> CanvasDragMode.RESIZE_CORNER_0
                                            1 -> CanvasDragMode.RESIZE_CORNER_1
                                            2 -> CanvasDragMode.RESIZE_CORNER_2
                                            else -> CanvasDragMode.RESIZE_CORNER_3
                                        }
                                        break
                                    }
                                }
                            }

                            if (dragMode == CanvasDragMode.NONE && initialBlock.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y)) {
                                dragMode = CanvasDragMode.MOVE_BOX
                            }
                        }

                        if (dragMode == CanvasDragMode.NONE) {
                            val clickedBlock = currentBlocks.findLast { it.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y) }
                            if (clickedBlock != null) {
                                // Defer selection until single-finger drag or tap-up so a 2-finger pinch
                                // starting over a bubble doesn't pop open the bottom Inspector Card mid-pinch.
                                pendingSelectBlockId = clickedBlock.id
                                initialBlock = clickedBlock
                                dragMode = CanvasDragMode.MOVE_BOX
                            } else {
                                dragMode = CanvasDragMode.PAN
                            }
                        }
                    }

                    activeDragModeUi = dragMode
                    var hasDragged = false
                    var didViewportTransform = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val downPointers = event.changes.filter { it.pressed }
                        if (downPointers.isEmpty()) break

                        if (downPointers.size >= 2) {
                            // Two-finger gesture: Focal Centroid Zoom & Pan
                            val (newScale, newOffset) = computePinchZoomPan(
                                currentScale = scale,
                                currentOffset = offset,
                                zoom = event.calculateZoom(),
                                pan = event.calculatePan(),
                                centroid = event.calculateCentroid(useCurrent = false),
                                canvasW = canvasW,
                                canvasH = canvasH,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight,
                                maxScale = maxZoomScale
                            )
                            scale = newScale
                            offset = newOffset

                            event.changes.forEach { it.consume() }
                            liveDraggedBlock?.let { committed ->
                                liveDraggedBlock = null
                                currentOnUpdateBlock(committed)
                            }
                            dragMode = CanvasDragMode.NONE
                            pendingSelectBlockId = null
                            activeDragModeUi = CanvasDragMode.NONE
                            activeResizingBlockId = null
                            rotatingBlockId = null
                            liveDrawingStartPt = null
                            liveDrawingCurrentPt = null
                            hasDragged = true
                            didViewportTransform = true
                        } else if (downPointers.size == 1) {
                            val change = downPointers.first()
                            val distFromDown = (change.position - startPos).getDistance()
                            val activeSlop = when (dragMode) {
                                CanvasDragMode.ROTATE_BOX,
                                CanvasDragMode.RESIZE_CORNER_0,
                                CanvasDragMode.RESIZE_CORNER_1,
                                CanvasDragMode.RESIZE_CORNER_2,
                                CanvasDragMode.RESIZE_CORNER_3 -> handleDragSlopPx
                                CanvasDragMode.MOVE_BOX -> boxDragSlopPx
                                else -> 6f
                            }

                            if (!hasDragged && distFromDown > activeSlop) {
                                hasDragged = true
                                val deferredSelectId = pendingSelectBlockId
                                if (deferredSelectId != null) {
                                    currentOnSelectBlock(deferredSelectId)
                                    pendingSelectBlockId = null
                                }
                                if (dragMode == CanvasDragMode.RESIZE_CORNER_0 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_1 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_2 ||
                                    dragMode == CanvasDragMode.RESIZE_CORNER_3
                                ) {
                                    activeResizingBlockId = initialBlock?.id
                                }
                            }

                            if (hasDragged) {
                                change.consume()
                                val curImgPt = screenToImage(change.position, scale, offset)
                                val curImgPtUnclamped = screenToImageUnclamped(change.position, scale, offset)
                                val capturedInit = initialBlock

                                when (dragMode) {
                                    CanvasDragMode.PAN -> {
                                        if (scale > 1.0f) {
                                            val unClamped = offset + (change.position - change.previousPosition)
                                            offset = clampCanvasOffset(unClamped, scale, canvasW, canvasH, fitWidth, fitHeight)
                                            didViewportTransform = true
                                        }
                                    }
                                    CanvasDragMode.ROTATE_BOX -> {
                                        if (capturedInit != null) {
                                            val curAngleRad = atan2(
                                                (change.position.y - rotatePivotScreen.y).toDouble(),
                                                (change.position.x - rotatePivotScreen.x).toDouble()
                                            )
                                            val deltaDeg = ((curAngleRad - rotateStartAngleRad) * 180.0 / PI).toFloat()
                                            liveDraggedBlock = capturedInit.rotatedBy(deltaDeg)
                                        }
                                    }
                                    CanvasDragMode.MOVE_BOX -> {
                                        if (capturedInit != null) {
                                            val totalDx = curImgPt.x - startImgPt.x
                                            val totalDy = curImgPt.y - startImgPt.y
                                            liveDraggedBlock = capturedInit.moveBy(totalDx, totalDy, imageWidth, imageHeight)
                                        }
                                    }
                                    CanvasDragMode.RESIZE_CORNER_0,
                                    CanvasDragMode.RESIZE_CORNER_1,
                                    CanvasDragMode.RESIZE_CORNER_2,
                                    CanvasDragMode.RESIZE_CORNER_3 -> {
                                        if (capturedInit != null) {
                                            val cornerIdx = when (dragMode) {
                                                CanvasDragMode.RESIZE_CORNER_0 -> 0
                                                CanvasDragMode.RESIZE_CORNER_1 -> 1
                                                CanvasDragMode.RESIZE_CORNER_2 -> 2
                                                else -> 3
                                            }
                                            liveDraggedBlock = capturedInit.resizeCornerOriented(
                                                cornerIndex = cornerIdx,
                                                newWorldPt = curImgPtUnclamped,
                                                boundW = imageWidth,
                                                boundH = imageHeight
                                            )
                                        }
                                    }
                                    CanvasDragMode.DRAW_NEW_BOX -> {
                                        liveDrawingCurrentPt = curImgPt
                                    }
                                    CanvasDragMode.NONE -> {}
                                }
                            }
                        }
                    }

                    val endedInAddMode = dragMode == CanvasDragMode.DRAW_NEW_BOX
                    val drawStart = liveDrawingStartPt
                    val drawEnd = liveDrawingCurrentPt

                    liveDraggedBlock?.let { committed ->
                        liveDraggedBlock = null
                        currentOnUpdateBlock(committed)
                    }

                    activeDragModeUi = CanvasDragMode.NONE
                    activeResizingBlockId = null
                    rotatingBlockId = null
                    liveDrawingStartPt = null
                    liveDrawingCurrentPt = null

                    val tappedHandleWithoutDrag = dragMode == CanvasDragMode.ROTATE_BOX ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_0 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_1 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_2 ||
                        dragMode == CanvasDragMode.RESIZE_CORNER_3

                    if (endedInAddMode) {
                        val rect = if (hasDragged && drawStart != null && drawEnd != null) {
                            val l = min(drawStart.x, drawEnd.x)
                            val t = min(drawStart.y, drawEnd.y)
                            val r = max(drawStart.x, drawEnd.x)
                            val b = max(drawStart.y, drawEnd.y)
                            if (r - l > 20f && b - t > 20f) RectF(l, t, r, b) else null
                        } else {
                            null
                        }
                        if (rect != null) {
                            currentOnAddNewBox(rect)
                        } else {
                            val defaultW = min(imageWidth * 0.30f, 220f).coerceAtLeast(80f).coerceAtMost(imageWidth)
                            val defaultH = min(imageHeight * 0.14f, 110f).coerceAtLeast(50f).coerceAtMost(imageHeight)
                            val l = (startImgPt.x - defaultW / 2f).coerceIn(0f, (imageWidth - defaultW).coerceAtLeast(0f))
                            val t = (startImgPt.y - defaultH / 2f).coerceIn(0f, (imageHeight - defaultH).coerceAtLeast(0f))
                            currentOnAddNewBox(RectF(l, t, l + defaultW, t + defaultH))
                        }
                    } else if (!hasDragged && !tappedHandleWithoutDrag) {
                        val hitBlock = currentBlocks.findLast { it.containsPoint(startImgPtUnclamped.x, startImgPtUnclamped.y) }
                        val now = System.currentTimeMillis()
                        val isQuickSecondTap = (now - lastTapTime) < 320L &&
                            (firstDown.position - lastTapPos).getDistance() < 48f
                        if (hitBlock == null && isQuickSecondTap) {
                            // Double tap empty canvas: toggle zoom 2.5x to focal point or reset to 1.0x
                            val (targetScale, targetOffset) = computeDoubleTapZoom(
                                currentScale = scale,
                                tapPosition = firstDown.position,
                                canvasW = canvasW,
                                canvasH = canvasH,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight
                            )
                            scale = targetScale
                            offset = targetOffset
                            didViewportTransform = true
                            lastTapTime = 0L
                            lastTappedBlockId = null
                        } else if (hitBlock != null &&
                            !currentIsPaintStyleMode &&
                            lastTappedBlockId == hitBlock.id &&
                            isQuickSecondTap
                        ) {
                            // Double tap bubble: open text edit dialog directly
                            lastTapTime = 0L
                            lastTappedBlockId = null
                            currentOnDoubleTapBlock(hitBlock.id)
                        } else {
                            lastTapTime = now
                            lastTapPos = firstDown.position
                            lastTappedBlockId = hitBlock?.id
                            currentOnSelectBlock(hitBlock?.id)
                        }
                    }

                    if (didViewportTransform) {
                        refreshSettledHighZoom(scale, offset, canvasW, canvasH, baseScale, fitWidth, fitHeight)
                    }
                }
            }
    ) {
        // Layer 1: GPU-transformed base content (image + cached text tiles + staged inpaint mask).
        // Never reads `scale` or `offset` directly inside DrawScope, so pinch-zoom and pan skip
        // both Composition and Canvas Draw recording!
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                    updateVisibleImageViewport(scale, offset, size.width, size.height)
                }
        ) {
            val canvasW = size.width
            val canvasH = size.height
            if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas
            if (nativeInpaintedBitmap.isRecycled) return@Canvas
            val safeOriginalBitmap = nativeOriginalBitmap?.takeUnless { it.isRecycled }

            val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val fitLeft = (canvasW - fitWidth) / 2f
            val fitTop = (canvasH - fitHeight) / 2f
            val desiredTileScale = max(2.2f, baseScale * 1.5f).coerceAtMost(3.0f)
            val dragged = liveDraggedBlock
            val effectiveBlocks = if (dragged == null) {
                blocks
            } else {
                blocks.map { if (it.id == dragged.id) dragged else it }
            }

            drawIntoCanvas { canvas ->
                drawEditorBaseContentLayer(
                    nativeCanvas = canvas.nativeCanvas,
                    fitLeft = fitLeft,
                    fitTop = fitTop,
                    baseScale = baseScale,
                    desiredTileScale = desiredTileScale,
                    imageWidth = imageWidth,
                    imageHeight = imageHeight,
                    originalBitmap = safeOriginalBitmap,
                    inpaintedBitmap = nativeInpaintedBitmap,
                    useMacroPixelBitmap = useMacroPixelBitmap,
                    blocks = effectiveBlocks,
                    currentShowOriginal = currentShowOriginal,
                    currentIsEyedropperActive = currentIsEyedropperActive,
                    currentIsInpaintMode = currentIsInpaintMode,
                    currentInpaintTextOverlayMode = currentInpaintTextOverlayMode,
                    currentInpaintOperation = currentInpaintOperation,
                    currentStagedMaskStrokes = currentStagedMaskStrokes,
                    currentIsInpaintEraser = currentIsInpaintEraser,
                    currentBrushRadiusPx = currentBrushRadiusPx,
                    liveMaskPoints = liveMaskPoints,
                    activeResizingBlockId = activeResizingBlockId,
                    currentLiveEditBlockId = currentLiveEditBlockId,
                    settledHighZoomSpec = settledHighZoomSpec,
                    currentDefaultRenderConfig = currentDefaultRenderConfig,
                    blockRenderCache = blockRenderCache,
                    stagedMaskCache = stagedMaskCache,
                    languageDetector = languageDetector,
                    fontManager = fontManager,
                    layoutEngine = layoutEngine,
                    scratch = baseLayerScratch
                )
            }
            val retiredTiles = blockRenderCache.drainRetiredBitmaps()
            val retiredMasks = stagedMaskCache.drainRetiredBitmaps()
            if (retiredTiles.isNotEmpty() || retiredMasks.isNotEmpty()) {
                recycleBitmapsAfterTwoFrames(retiredTiles + retiredMasks)
            }
        }

        // Layer 2: Lightweight interactive overlay (at most 1 selected block's handles,
        // live new box preview, brush cursor ring, eyedropper loupe) in screen-space dp.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasW = size.width
            val canvasH = size.height
            if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas

            val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val currentDisplayScale = baseScale * scale

            val centerX = canvasW / 2f + offset.x
            val centerY = canvasH / 2f + offset.y
            val imgLeft = centerX - (fitWidth * scale) / 2f
            val imgTop = centerY - (fitHeight * scale) / 2f

            val hideBlocksForInpaint = currentIsInpaintMode &&
                currentInpaintTextOverlayMode == InpaintTextOverlayMode.HIDDEN
            val dragged = liveDraggedBlock
            val selectedBlock = if (!currentIsPaintStyleMode &&
                selectedBlockId != null &&
                (!currentShowOriginal || currentIsEyedropperActive) &&
                !hideBlocksForInpaint
            ) {
                if (dragged != null && dragged.id == selectedBlockId) {
                    dragged
                } else {
                    blocks.find { it.id == selectedBlockId }
                }
            } else {
                null
            }
            val paintSourceOverlayBlock = if (currentIsPaintStyleMode &&
                currentPaintSourceBlockId != null &&
                !currentShowOriginal
            ) {
                blocks.find { it.id == currentPaintSourceBlockId }
            } else {
                null
            }
            val currentFlashAlpha = paintFlashAlpha.value
            val paintedFlashBlock = if (currentIsPaintStyleMode &&
                lastPaintedBlockId != null &&
                currentFlashAlpha > 0.01f &&
                !currentShowOriginal
            ) {
                blocks.find { it.id == lastPaintedBlockId }
            } else {
                null
            }
            val showNewBoxPreview = activeDragModeUi == CanvasDragMode.DRAW_NEW_BOX &&
                liveDrawingStartPt != null && liveDrawingCurrentPt != null
            val showBrushCursor = currentIsInpaintMode && !currentShowOriginal && brushCursorImgPt != null
            val showLoupe = currentIsEyedropperActive &&
                eyedropperScreenPos != null && eyedropperImgPt != null && sampledColorInt != null

            if (selectedBlock == null &&
                paintSourceOverlayBlock == null &&
                paintedFlashBlock == null &&
                !showNewBoxPreview &&
                !showBrushCursor &&
                !showLoupe
            ) {
                return@Canvas
            }

            drawIntoCanvas { canvas ->
                drawEditorInteractiveOverlay(
                    nativeCanvas = canvas.nativeCanvas,
                    context = context,
                    canvasW = canvasW,
                    imgLeft = imgLeft,
                    imgTop = imgTop,
                    currentDisplayScale = currentDisplayScale,
                    selectedBlock = selectedBlock,
                    paintSourceOverlayBlock = paintSourceOverlayBlock,
                    paintedFlashBlock = paintedFlashBlock,
                    currentFlashAlpha = currentFlashAlpha,
                    activeDragModeUi = activeDragModeUi,
                    rotatingBlockId = rotatingBlockId,
                    showNewBoxPreview = showNewBoxPreview,
                    liveDrawingStartPt = liveDrawingStartPt,
                    liveDrawingCurrentPt = liveDrawingCurrentPt,
                    showBrushCursor = showBrushCursor,
                    brushCursorImgPt = brushCursorImgPt,
                    currentBrushRadiusPx = currentBrushRadiusPx,
                    showLoupe = showLoupe,
                    eyedropperScreenPos = eyedropperScreenPos,
                    eyedropperImgPt = eyedropperImgPt,
                    sampledColorInt = sampledColorInt,
                    sampleSourceBitmap = sampleSourceBitmap,
                    overlayScratch = overlayScratch
                )
            }
        }

        EditorZoomBadge(
            scaleProvider = { scale },
            visibleProvider = { !isEyedropperActive },
            onResetZoom = {
                scale = 1f
                offset = Offset.Zero
                settledHighZoomSpec = SettledHighZoomSpec()
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
        )
    }
}

