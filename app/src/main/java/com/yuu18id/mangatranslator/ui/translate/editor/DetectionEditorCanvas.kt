package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.ui.theme.EditorCanvasBackground
import com.yuu18id.mangatranslator.ui.theme.EditorHandleActiveOrange
import com.yuu18id.mangatranslator.ui.theme.EditorHandleGlyphDarkOrange
import com.yuu18id.mangatranslator.ui.theme.EditorHandleIdleCyan
import com.yuu18id.mangatranslator.ui.theme.EditorHandleOrange
import com.yuu18id.mangatranslator.ui.theme.EditorHandleRotateAmber
import com.yuu18id.mangatranslator.ui.theme.EditorNewBoxGreen
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun DetectionEditorCanvas(
    imageBitmap: ImageBitmap,
    boxes: List<EditableBox>,
    selectedBoxId: Int?,
    isAddBoxMode: Boolean,
    onSelectBox: (Int?) -> Unit,
    onUpdateBox: (EditableBox) -> Unit,
    onAddNewBox: (RectF) -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var liveDrawingStartPt by remember { mutableStateOf<PointF?>(null) }
    var liveDrawingCurrentPt by remember { mutableStateOf<PointF?>(null) }

    val imageWidth = imageBitmap.width.toFloat()
    val imageHeight = imageBitmap.height.toFloat()

    val currentBoxes by rememberUpdatedState(boxes)
    val currentSelectedBoxId by rememberUpdatedState(selectedBoxId)
    val currentIsAddBoxMode by rememberUpdatedState(isAddBoxMode)
    val currentOnSelectBox by rememberUpdatedState(onSelectBox)
    val currentOnUpdateBox by rememberUpdatedState(onUpdateBox)
    val currentOnAddNewBox by rememberUpdatedState(onAddNewBox)
    // Local draw-phase drag buffer: avoids 60-120Hz full-dialog recomposition while dragging/resizing/rotating.
    var liveDraggedBox by remember { mutableStateOf<EditableBox?>(null) }

    val boxPath = remember { Path() }
    val arrowHeadPath = remember { Path() }
    val guideDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) }
    val newBoxDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(15f, 10f)) }
    val degreeTextPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val degreeBgPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC111111.toInt()
        }
    }
    val degreeFontMetrics = remember { android.graphics.Paint.FontMetrics() }
    val degreeRect = remember { RectF() }
    val degreePillScratch = remember {
        object {
            var lastAngle: Int = Int.MIN_VALUE
            var lastLabel: String = ""
        }
    }

    val density = LocalDensity.current
    val viewConfiguration = LocalViewConfiguration.current
    val nativeImageBitmap = remember(imageBitmap) { imageBitmap.asAndroidBitmap() }
    val selectedStrokeStyle = remember(density) { Stroke(width = with(density) { 3.5.dp.toPx() }) }
    val normalStrokeStyle = remember(density) { Stroke(width = with(density) { 2.0.dp.toPx() }) }
    val cornerStrokeStyle = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() }) }
    val arcStrokeStyle = remember(density) { Stroke(width = with(density) { 1.8.dp.toPx() }, cap = StrokeCap.Round) }
    val newBoxStrokeStyle = remember(density) { Stroke(width = with(density) { 2.5.dp.toPx() }, pathEffect = newBoxDashEffect) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(EditorCanvasBackground)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)

                    val activeBoxes = currentBoxes
                    val activeSelectedId = currentSelectedBoxId
                    val activeIsAddMode = currentIsAddBoxMode

                    val viewWidth = size.width.toFloat()
                    val viewHeight = size.height.toFloat()
                    if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@awaitEachGesture

                    val baseScale = min(viewWidth / imageWidth, viewHeight / imageHeight)
                    val fitWidth = imageWidth * baseScale
                    val fitHeight = imageHeight * baseScale
                    val boxDragSlopPx = max(12f, viewConfiguration.touchSlop * 0.55f)
                    val handleDragSlopPx = max(4f, viewConfiguration.touchSlop * 0.25f)

                    fun screenToImageUnclamped(pos: Offset, s: Float, off: Offset): PointF {
                        val cX = viewWidth / 2f + off.x
                        val cY = viewHeight / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        val ix = (pos.x - iLeft) / dScale
                        val iy = (pos.y - iTop) / dScale
                        return PointF(ix, iy)
                    }

                    fun screenToImage(pos: Offset, s: Float, off: Offset): PointF {
                        val unclamped = screenToImageUnclamped(pos, s, off)
                        return PointF(unclamped.x.coerceIn(0f, imageWidth), unclamped.y.coerceIn(0f, imageHeight))
                    }

                    fun imageToScreenPtr(pt: PointF, s: Float, off: Offset): Offset {
                        val cX = viewWidth / 2f + off.x
                        val cY = viewHeight / 2f + off.y
                        val iLeft = cX - (fitWidth * s) / 2f
                        val iTop = cY - (fitHeight * s) / 2f
                        val dScale = baseScale * s
                        return Offset(iLeft + pt.x * dScale, iTop + pt.y * dScale)
                    }

                    val downImgPt = screenToImage(down.position, scale, offset)
                    val downImgPtUnclamped = screenToImageUnclamped(down.position, scale, offset)
                    val selectedBox = activeBoxes.find { it.id == activeSelectedId }
                    val currentDisplayScale = baseScale * scale
                    val stemDistancePx = 32.dp.toPx()

                    var activeDragMode = DragMode.NONE
                    var initialBox: EditableBox? = null
                    var dragTargetBoxId: Int? = null
                    var pendingSelectBoxId: Int? = null
                    var rotatePivotScreen = Offset.Zero
                    var rotateStartAngleRad = 0.0

                    // 1. Check handles of currently selected box (rotation knob first, then 4 corner handles)
                    if (selectedBox != null && !activeIsAddMode) {
                        val stemImg = stemDistancePx / currentDisplayScale
                        val rotHandleScreen = imageToScreenPtr(selectedBox.rotationHandlePoint(stemImg), scale, offset)
                        if ((down.position - rotHandleScreen).getDistance() <= 28.dp.toPx()) {
                            activeDragMode = DragMode.ROTATE_BOX
                            initialBox = selectedBox
                            dragTargetBoxId = selectedBox.id
                            rotatePivotScreen = imageToScreenPtr(selectedBox.center(), scale, offset)
                            rotateStartAngleRad = atan2(
                                (down.position.y - rotatePivotScreen.y).toDouble(),
                                (down.position.x - rotatePivotScreen.x).toDouble()
                            )
                        } else {
                            val cornerHitRadiusPx = 26.dp.toPx()
                            for (ci in 0 until 4) {
                                val cornerScreen = imageToScreenPtr(selectedBox.pts[ci], scale, offset)
                                if ((down.position - cornerScreen).getDistance() <= cornerHitRadiusPx) {
                                    activeDragMode = when (ci) {
                                        0 -> DragMode.RESIZE_CORNER_0
                                        1 -> DragMode.RESIZE_CORNER_1
                                        2 -> DragMode.RESIZE_CORNER_2
                                        else -> DragMode.RESIZE_CORNER_3
                                    }
                                    initialBox = selectedBox
                                    dragTargetBoxId = selectedBox.id
                                    break
                                }
                            }
                        }
                    }

                    // 2. Add Box mode vs Box selection (polygon hit-test) vs Pan
                    if (activeDragMode == DragMode.NONE) {
                        if (activeIsAddMode) {
                            activeDragMode = DragMode.DRAW_NEW_BOX
                            liveDrawingStartPt = downImgPt
                            liveDrawingCurrentPt = downImgPt
                        } else {
                            val hitBox = activeBoxes.reversed().find { it.containsPoint(downImgPtUnclamped.x, downImgPtUnclamped.y) }
                            if (hitBox != null) {
                                if (hitBox.id != activeSelectedId) {
                                    pendingSelectBoxId = hitBox.id
                                }
                                activeDragMode = DragMode.MOVE_BOX
                                initialBox = hitBox
                                dragTargetBoxId = hitBox.id
                            } else {
                                activeDragMode = DragMode.PAN
                            }
                        }
                    }

                    dragMode = activeDragMode
                    var isMoved = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val activePointers = event.changes.filter { it.pressed }
                        if (activePointers.isEmpty()) break

                        if (activePointers.size >= 2) {
                            // Two-finger gesture: Centroid Focal Zoom & Pan canvas
                            val (newScale, newOffset) = computePinchZoomPan(
                                currentScale = scale,
                                currentOffset = offset,
                                zoom = event.calculateZoom(),
                                pan = event.calculatePan(),
                                centroid = event.calculateCentroid(useCurrent = false),
                                canvasW = viewWidth,
                                canvasH = viewHeight,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight,
                                maxScale = 5.0f
                            )
                            scale = newScale
                            offset = newOffset

                            event.changes.forEach { it.consume() }
                            liveDraggedBox?.let { committed ->
                                liveDraggedBox = null
                                currentOnUpdateBox(committed)
                            }
                            activeDragMode = DragMode.NONE
                            dragMode = DragMode.NONE
                            pendingSelectBoxId = null
                            liveDrawingStartPt = null
                            liveDrawingCurrentPt = null
                            isMoved = true
                        } else if (activePointers.size == 1) {
                            val change = activePointers.first()
                            val distFromDown = (change.position - down.position).getDistance()
                            val activeSlop = when (activeDragMode) {
                                DragMode.ROTATE_BOX,
                                DragMode.RESIZE_CORNER_0,
                                DragMode.RESIZE_CORNER_1,
                                DragMode.RESIZE_CORNER_2,
                                DragMode.RESIZE_CORNER_3 -> handleDragSlopPx
                                DragMode.MOVE_BOX -> boxDragSlopPx
                                else -> 6f
                            }

                            if (!isMoved && distFromDown > activeSlop) {
                                isMoved = true
                                val deferredSelectId = pendingSelectBoxId
                                if (deferredSelectId != null) {
                                    currentOnSelectBox(deferredSelectId)
                                    pendingSelectBoxId = null
                                }
                            }

                            if (isMoved) {
                                change.consume()
                                val curImgPt = screenToImage(change.position, scale, offset)
                                val curImgPtUnclamped = screenToImageUnclamped(change.position, scale, offset)
                                val capturedInit = initialBox

                                if (activeDragMode == DragMode.PAN) {
                                    if (scale > 1.0f) {
                                        val unClamped = offset + (change.position - change.previousPosition)
                                        offset = clampCanvasOffset(unClamped, scale, viewWidth, viewHeight, fitWidth, fitHeight)
                                    }
                                } else if (activeDragMode == DragMode.DRAW_NEW_BOX) {
                                    liveDrawingCurrentPt = curImgPt
                                } else if (activeDragMode == DragMode.ROTATE_BOX && capturedInit != null) {
                                    val curAngleRad = atan2(
                                        (change.position.y - rotatePivotScreen.y).toDouble(),
                                        (change.position.x - rotatePivotScreen.x).toDouble()
                                    )
                                    val deltaDeg = ((curAngleRad - rotateStartAngleRad) * 180.0 / PI).toFloat()
                                    liveDraggedBox = capturedInit.rotatedBy(deltaDeg)
                                } else if (capturedInit != null && dragTargetBoxId != null) {
                                    val totalDx = curImgPt.x - downImgPt.x
                                    val totalDy = curImgPt.y - downImgPt.y

                                    if (activeDragMode == DragMode.MOVE_BOX) {
                                        liveDraggedBox = capturedInit.moveBy(totalDx, totalDy, imageWidth, imageHeight)
                                    } else {
                                        val cornerIndex = when (activeDragMode) {
                                            DragMode.RESIZE_CORNER_0 -> 0
                                            DragMode.RESIZE_CORNER_1 -> 1
                                            DragMode.RESIZE_CORNER_2 -> 2
                                            DragMode.RESIZE_CORNER_3 -> 3
                                            else -> null
                                        }
                                        if (cornerIndex != null) {
                                            liveDraggedBox = capturedInit.resizeCornerOriented(
                                                cornerIndex = cornerIndex,
                                                newPt = curImgPtUnclamped,
                                                boundW = imageWidth,
                                                boundH = imageHeight
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Commit any live drag/resize/rotate edit once at pointer-up
                    liveDraggedBox?.let { committed ->
                        liveDraggedBox = null
                        currentOnUpdateBox(committed)
                    }

                    // Handle Drag End for new box creation or Tap selection / Double tap to zoom
                    val tappedHandleWithoutDrag = activeDragMode == DragMode.ROTATE_BOX ||
                        activeDragMode == DragMode.RESIZE_CORNER_0 ||
                        activeDragMode == DragMode.RESIZE_CORNER_1 ||
                        activeDragMode == DragMode.RESIZE_CORNER_2 ||
                        activeDragMode == DragMode.RESIZE_CORNER_3

                    if (activeDragMode == DragMode.DRAW_NEW_BOX && isMoved) {
                        val p1 = liveDrawingStartPt
                        val p2 = liveDrawingCurrentPt
                        if (p1 != null && p2 != null) {
                            val l = min(p1.x, p2.x)
                            val t = min(p1.y, p2.y)
                            val r = max(p1.x, p2.x)
                            val b = max(p1.y, p2.y)
                            if (r - l > 15f && b - t > 15f) {
                                currentOnAddNewBox(RectF(l, t, r, b))
                            }
                        }
                    } else if (!isMoved && !activeIsAddMode && !tappedHandleWithoutDrag) {
                        val hit = currentBoxes.reversed().find { it.containsPoint(downImgPtUnclamped.x, downImgPtUnclamped.y) }
                        val now = System.currentTimeMillis()
                        if (hit == null && (now - lastTapTime) < 300L && (down.position - lastTapPos).getDistance() < 40f) {
                            val (targetScale, targetOffset) = computeDoubleTapZoom(
                                currentScale = scale,
                                tapPosition = down.position,
                                canvasW = viewWidth,
                                canvasH = viewHeight,
                                fitWidth = fitWidth,
                                fitHeight = fitHeight
                            )
                            scale = targetScale
                            offset = targetOffset
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            lastTapPos = down.position
                            currentOnSelectBox(hit?.id)
                        }
                    }

                    dragMode = DragMode.NONE
                    liveDrawingStartPt = null
                    liveDrawingCurrentPt = null
                }
            }
    ) {
        // Layer 1: GPU-transformed base manga image (never reads `scale` or `offset` in DrawScope)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        ) {
            val viewWidth = size.width
            val viewHeight = size.height
            if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas
            if (nativeImageBitmap.isRecycled) return@Canvas

            val baseScale = min(viewWidth / imageWidth, viewHeight / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val fitLeft = (viewWidth - fitWidth) / 2f
            val fitTop = (viewHeight - fitHeight) / 2f

            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                nativeCanvas.save()
                nativeCanvas.translate(fitLeft, fitTop)
                nativeCanvas.scale(baseScale, baseScale)
                nativeCanvas.drawBitmap(nativeImageBitmap, 0f, 0f, null)
                nativeCanvas.restore()
            }
        }

        // Layer 2: Lightweight vector bounding boxes & handles in screen-space dp
        Canvas(modifier = Modifier.fillMaxSize()) {
            val viewWidth = size.width
            val viewHeight = size.height
            if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@Canvas
            if (nativeImageBitmap.isRecycled) return@Canvas

            val baseScale = min(viewWidth / imageWidth, viewHeight / imageHeight)
            val fitWidth = imageWidth * baseScale
            val fitHeight = imageHeight * baseScale
            val centerX = viewWidth / 2f + offset.x
            val centerY = viewHeight / 2f + offset.y
            val imgLeft = centerX - (fitWidth * scale) / 2f
            val imgTop = centerY - (fitHeight * scale) / 2f
            val currentDisplayScale = baseScale * scale

            fun imageToScreen(imgX: Float, imgY: Float): Offset {
                return Offset(imgLeft + imgX * currentDisplayScale, imgTop + imgY * currentDisplayScale)
            }

            // 2. Draw all bounding boxes (stroke styles cached per density)
            val dragged = liveDraggedBox

            for (rawBox in boxes) {
                val box = if (dragged != null && rawBox.id == dragged.id) dragged else rawBox
                if (box.pts.size < 4) continue
                val isSelected = box.id == selectedBoxId
                boxPath.reset()
                val p0 = imageToScreen(box.pts[0].x, box.pts[0].y)
                boxPath.moveTo(p0.x, p0.y)
                for (i in 1 until box.pts.size) {
                    val pi = imageToScreen(box.pts[i].x, box.pts[i].y)
                    boxPath.lineTo(pi.x, pi.y)
                }
                boxPath.close()

                // Fill color
                val fillColor = if (isSelected) EditorHandleOrange.copy(alpha = 0.33f) else EditorHandleIdleCyan.copy(alpha = 0.2f)
                drawPath(boxPath, color = fillColor)

                // Outline stroke
                val strokeColor = if (isSelected) EditorHandleOrange else EditorHandleIdleCyan
                drawPath(boxPath, color = strokeColor, style = if (isSelected) selectedStrokeStyle else normalStrokeStyle)

                // Corner & rotation control handles for selected box
                if (isSelected && !isAddBoxMode) {
                    val handleRadius = 8.dp.toPx()
                    for (pt in box.pts) {
                        val screenPt = imageToScreen(pt.x, pt.y)
                        drawCircle(
                            color = Color(0x66000000),
                            radius = handleRadius + 1.5.dp.toPx(),
                            center = screenPt
                        )
                        drawCircle(
                            color = Color.White,
                            radius = handleRadius,
                            center = screenPt
                        )
                        drawCircle(
                            color = EditorHandleActiveOrange,
                            radius = handleRadius,
                            center = screenPt,
                            style = cornerStrokeStyle
                        )
                    }

                    // Rotation stem + knob perpendicular to the local top edge
                    val stemImg = 32.dp.toPx() / currentDisplayScale
                    val topMidImg = box.topEdgeMidpoint()
                    val topMidScreen = imageToScreen(topMidImg.x, topMidImg.y)
                    val rotHandleImg = box.rotationHandlePoint(stemImg)
                    val rotHandleScreen = imageToScreen(rotHandleImg.x, rotHandleImg.y)
                    val isRotatingThis = dragMode == DragMode.ROTATE_BOX

                    drawLine(
                        color = Color(0x88000000),
                        start = topMidScreen,
                        end = rotHandleScreen,
                        strokeWidth = 4.dp.toPx()
                    )
                    drawLine(
                        color = if (isRotatingThis) EditorHandleRotateAmber else EditorHandleOrange,
                        start = topMidScreen,
                        end = rotHandleScreen,
                        strokeWidth = 2.dp.toPx()
                    )

                    val knobRadius = 12.dp.toPx()
                    drawCircle(
                        color = Color(0x66000000),
                        radius = knobRadius + 1.5.dp.toPx(),
                        center = rotHandleScreen
                    )
                    drawCircle(
                        color = if (isRotatingThis) EditorHandleActiveOrange else Color.White,
                        radius = knobRadius,
                        center = rotHandleScreen
                    )
                    drawCircle(
                        color = EditorHandleActiveOrange,
                        radius = knobRadius,
                        center = rotHandleScreen,
                        style = cornerStrokeStyle
                    )

                    // Circular rotate glyph inside knob
                    val glyphRadius = 5.5.dp.toPx()
                    val glyphColor = if (isRotatingThis) Color.White else EditorHandleGlyphDarkOrange
                    drawArc(
                        color = glyphColor,
                        startAngle = -55f,
                        sweepAngle = 265f,
                        useCenter = false,
                        topLeft = Offset(rotHandleScreen.x - glyphRadius, rotHandleScreen.y - glyphRadius),
                        size = Size(glyphRadius * 2f, glyphRadius * 2f),
                        style = arcStrokeStyle
                    )
                    val tipRad = (-55.0) * PI / 180.0
                    val tipX = rotHandleScreen.x + (glyphRadius * cos(tipRad)).toFloat()
                    val tipY = rotHandleScreen.y + (glyphRadius * sin(tipRad)).toFloat()
                    arrowHeadPath.reset()
                    arrowHeadPath.moveTo(tipX + 2.5.dp.toPx(), tipY + 1.dp.toPx())
                    arrowHeadPath.lineTo(tipX - 2.5.dp.toPx(), tipY + 2.dp.toPx())
                    arrowHeadPath.lineTo(tipX + 0.5.dp.toPx(), tipY - 3.dp.toPx())
                    arrowHeadPath.close()
                    drawPath(arrowHeadPath, color = glyphColor)

                    if (isRotatingThis) {
                        val centerImg = box.center()
                        val centerScreen = imageToScreen(centerImg.x, centerImg.y)
                        drawCircle(
                            color = EditorHandleActiveOrange,
                            radius = 4.dp.toPx(),
                            center = centerScreen
                        )
                        drawLine(
                            color = EditorHandleRotateAmber.copy(alpha = 0.6f),
                            start = centerScreen,
                            end = topMidScreen,
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = guideDashEffect
                        )

                        // Live degree pill above rotation knob
                        val angleInt = box.angle.roundToInt()
                        if (angleInt != degreePillScratch.lastAngle) {
                            degreePillScratch.lastAngle = angleInt
                            degreePillScratch.lastLabel = "${angleInt}°"
                        }
                        val label = degreePillScratch.lastLabel
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            degreeTextPaint.textSize = 12.dp.toPx()
                            val padX = 8.dp.toPx()
                            val padY = 4.dp.toPx()
                            val textW = degreeTextPaint.measureText(label)
                            degreeTextPaint.getFontMetrics(degreeFontMetrics)
                            val textH = degreeFontMetrics.descent - degreeFontMetrics.ascent
                            val pillCx = rotHandleScreen.x
                            val pillCy = (rotHandleScreen.y - knobRadius - 18.dp.toPx()).coerceAtLeast(textH)
                            degreeRect.set(
                                pillCx - textW / 2f - padX,
                                pillCy - textH / 2f - padY,
                                pillCx + textW / 2f + padX,
                                pillCy + textH / 2f + padY
                            )
                            nc.drawRoundRect(degreeRect, 8.dp.toPx(), 8.dp.toPx(), degreeBgPaint)
                            val baseline = pillCy - (degreeFontMetrics.ascent + degreeFontMetrics.descent) / 2f
                            nc.drawText(label, pillCx, baseline, degreeTextPaint)
                        }
                    }
                }
            }

            // 3. Draw live rectangle when drawing new box
            if (dragMode == DragMode.DRAW_NEW_BOX && liveDrawingStartPt != null && liveDrawingCurrentPt != null) {
                val p1 = liveDrawingStartPt!!
                val p2 = liveDrawingCurrentPt!!
                val s1 = imageToScreen(p1.x, p1.y)
                val s2 = imageToScreen(p2.x, p2.y)

                val rectLeft = min(s1.x, s2.x)
                val rectTop = min(s1.y, s2.y)
                val rectW = max(s1.x, s2.x) - rectLeft
                val rectH = max(s1.y, s2.y) - rectTop

                drawRect(
                    color = EditorNewBoxGreen.copy(alpha = 0.27f),
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectW, rectH)
                )
                drawRect(
                    color = EditorNewBoxGreen,
                    topLeft = Offset(rectLeft, rectTop),
                    size = Size(rectW, rectH),
                    style = newBoxStrokeStyle
                )
            }
        }
    }
}
