package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
import com.yuu18id.mangatranslator.data.ml.inpainting.MaskPoint
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.rendering.LayoutResult
import com.yuu18id.mangatranslator.data.rendering.MangaTextDrawHelper
import com.yuu18id.mangatranslator.data.rendering.TextFontFallback
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.Locale

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface EditorDependenciesEntryPoint {
    fun fontManager(): FontManager
    fun textLayoutEngine(): TextLayoutEngine
    fun settingsRepository(): SettingsRepository
}

private data class LayoutCacheKey(
    val blockId: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val language: Language?,
    val isVertical: Boolean,
    val customFontSize: Float?,
    val customAlignment: TextAlignment,
    val customFontStyle: CustomFontStyle,
    val customFontFamily: CustomFontFamily,
    val customImportedFontId: String?,
    val isOutlineEnabled: Boolean
)

private class CachedBlockRenderEntry(
    val rawTranslatedText: String,
    val rawOriginalText: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val rawLanguage: Language?,
    val rawIsVertical: Boolean,
    val customFontSize: Float?,
    val customAlignment: TextAlignment,
    val customFontStyle: CustomFontStyle,
    val customFontFamily: CustomFontFamily,
    val customImportedFontId: String?,
    val isOutlineEnabled: Boolean,
    val textToRender: String,
    val effectiveLang: Language,
    val isEffectiveVertical: Boolean,
    val typeface: android.graphics.Typeface,
    val fontFallback: TextFontFallback?,
    val layoutResult: LayoutResult
) {
    fun matches(block: EditableRenderBlock): Boolean {
        val b = block.bounds
        return rawTranslatedText == block.translatedText &&
            rawOriginalText == block.originalText &&
            left == b.left &&
            top == b.top &&
            right == b.right &&
            bottom == b.bottom &&
            rawLanguage == block.language &&
            rawIsVertical == block.isVertical &&
            customFontSize == block.customFontSize &&
            customAlignment == block.customAlignment &&
            customFontStyle == block.customFontStyle &&
            customFontFamily == block.customFontFamily &&
            customImportedFontId == block.customImportedFontId &&
            isOutlineEnabled == block.isOutlineEnabled
    }
}

private val EDITOR_CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

private enum class CanvasDragMode {
    NONE,
    PAN,
    MOVE_BOX,
    RESIZE_CORNER_0, // Top-Left
    RESIZE_CORNER_1, // Top-Right
    RESIZE_CORNER_2, // Bottom-Right
    RESIZE_CORNER_3, // Bottom-Left
    ROTATE_BOX,
    DRAW_NEW_BOX
}

@Composable
fun RenderEditorCanvas(
    inpaintedBitmap: ImageBitmap,
    blocks: List<EditableRenderBlock>,
    selectedBlockId: Int?,
    onSelectBlock: (Int?) -> Unit,
    onUpdateBlock: (EditableRenderBlock) -> Unit,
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val (fontManager, layoutEngine) = remember(context) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            EditorDependenciesEntryPoint::class.java
        )
        Pair(entryPoint.fontManager(), entryPoint.textLayoutEngine())
    }
    val languageDetector = remember { LanguageDetector() }
    val layoutCache = remember { mutableMapOf<Int, CachedBlockRenderEntry>() }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var activeDragModeUi by remember { mutableStateOf(CanvasDragMode.NONE) }
    var rotatingBlockId by remember { mutableStateOf<Int?>(null) }
    var liveDrawingStartPt by remember { mutableStateOf<PointF?>(null) }
    var liveDrawingCurrentPt by remember { mutableStateOf<PointF?>(null) }

    val imageWidth = inpaintedBitmap.width.toFloat()
    val imageHeight = inpaintedBitmap.height.toFloat()

    val currentBlocks by rememberUpdatedState(blocks)
    val currentSelectedBlockId by rememberUpdatedState(selectedBlockId)
    val currentOnSelectBlock by rememberUpdatedState(onSelectBlock)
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

    val sampleSourceBitmap = (originalBitmap ?: inpaintedBitmap).asAndroidBitmap()

    // Remembered Paint objects for zero-allocation 60 FPS rendering
    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = android.graphics.Color.BLACK
        }
    }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    }
    val borderPaint = remember {
        Paint().apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(255, 255, 152, 0)
        }
    }
    val bgHighlightPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(40, 255, 152, 0)
        }
    }
    val shadowPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(100, 0, 0, 0)
        }
    }
    val handleFillPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.WHITE
        }
    }
    val handleBorderPaint = remember {
        Paint().apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(255, 255, 107, 0)
        }
    }
    val bgFillPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val newBoxFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(0x44, 0x4C, 0xAF, 0x50)
        }
    }
    val newBoxStrokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.rgb(0x4C, 0xAF, 0x50)
        }
    }
    val maskLayerPaint = remember {
        Paint().apply { alpha = 128 }
    }
    val brushRingOuterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(235, 255, 255, 255)
        }
    }
    val brushRingInnerPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(210, 20, 20, 20)
        }
    }
    val macroPixelPaint = remember {
        Paint().apply {
            isFilterBitmap = false
        }
    }
    val stemShadowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(140, 0, 0, 0)
        }
    }
    val stemLinePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val centerDotPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 109, 0)
            style = Paint.Style.FILL
        }
    }
    val guidePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(160, 255, 171, 0)
        }
    }
    val activeRotateKnobFillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.rgb(255, 109, 0)
        }
    }
    val rotateArcPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
    }
    val rotateTipArrowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    }
    val rotateArcRect = remember { RectF() }
    val rotateArrowPath = remember { android.graphics.Path() }
    val cornerXs = remember { FloatArray(4) }
    val cornerYs = remember { FloatArray(4) }
    val pillTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
    }
    val pillBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC111111.toInt()
        }
    }
    val pillRect = remember { RectF() }
    val pillFontMetrics = remember { Paint.FontMetrics() }
    val loupeClipPath = remember { android.graphics.Path() }
    val bgLoupePaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.DKGRAY
        }
    }
    val ringPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 14f
        }
    }
    val ringBorderPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = android.graphics.Color.WHITE
        }
    }
    val ringShadowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = android.graphics.Color.BLACK
        }
    }
    val crossPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.RED
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
    }
    val loupeTextBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(220, 0, 0, 0)
            style = Paint.Style.FILL
        }
    }
    val loupeTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 30f
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val loupeTagRect = remember { RectF() }
    val newBoxDrawRect = remember { RectF() }
    var lastGuideDashScale by remember { mutableFloatStateOf(-1f) }
    var cachedGuideDashEffect by remember { mutableStateOf<android.graphics.DashPathEffect?>(null) }
    var lastNewBoxDashScale by remember { mutableFloatStateOf(-1f) }
    var cachedNewBoxDashEffect by remember { mutableStateOf<android.graphics.DashPathEffect?>(null) }
    var lastLoupeColor by remember { mutableIntStateOf(0) }
    var lastLoupeHexLabel by remember { mutableStateOf("#000000") }
    var lastAnglePillValue by remember { mutableIntStateOf(Int.MIN_VALUE) }
    var lastAnglePillLabel by remember { mutableStateOf("") }

    fun clampOffset(off: Offset, s: Float, viewW: Float, viewH: Float, fitW: Float, fitH: Float): Offset =
        clampCanvasOffset(off, s, viewW, viewH, fitW, fitH)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF181818))
            .pointerInput(imageWidth, imageHeight, isEyedropperActive, isInpaintMode) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val canvasW = size.width.toFloat()
                    val canvasH = size.height.toFloat()

                    if (canvasW <= 0f || canvasH <= 0f || imageWidth <= 0f || imageHeight <= 0f) return@awaitEachGesture

                    val baseScale = min(canvasW / imageWidth, canvasH / imageHeight)
                    val fitWidth = imageWidth * baseScale
                    val fitHeight = imageHeight * baseScale
                    val maxZoomScale = maxEditorZoomScale(baseScale)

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
                        val startPos = firstDown.position
                        val startImgPt = screenToImage(startPos, scale, offset)
                        val px = startImgPt.x.toInt().coerceIn(0, sampleSourceBitmap.width - 1)
                        val py = startImgPt.y.toInt().coerceIn(0, sampleSourceBitmap.height - 1)
                        val col = sampleSourceBitmap.getPixel(px, py)
                        eyedropperScreenPos = startPos
                        eyedropperImgPt = PointF(px.toFloat(), py.toFloat())
                        sampledColorInt = col
                        currentOnColorSampled?.invoke(col)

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

                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1) {
                                val curPos = downPointers[0].position
                                val curImgPt = screenToImage(curPos, scale, offset)
                                val curPx = curImgPt.x.toInt().coerceIn(0, sampleSourceBitmap.width - 1)
                                val curPy = curImgPt.y.toInt().coerceIn(0, sampleSourceBitmap.height - 1)
                                val curCol = sampleSourceBitmap.getPixel(curPx, curPy)
                                eyedropperScreenPos = curPos
                                eyedropperImgPt = PointF(curPx.toFloat(), curPy.toFloat())
                                sampledColorInt = curCol
                                currentOnColorSampled?.invoke(curCol)
                                downPointers[0].consume()
                            }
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
                                event.changes.forEach { it.consume() }
                            } else if (downPointers.size == 1 && !cancelledForZoom) {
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
                        return@awaitEachGesture
                    }

                    val startPos = firstDown.position
                    val startImgPt = screenToImage(startPos, scale, offset)
                    val startImgPtUnclamped = screenToImageUnclamped(startPos, scale, offset)
                    val currentDisplayScale = baseScale * scale
                    val stemDistancePx = 32.dp.toPx()

                    var dragMode = CanvasDragMode.NONE
                    var initialBlock = currentBlocks.find { it.id == currentSelectedBlockId }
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
                                currentOnSelectBlock(clickedBlock.id)
                                initialBlock = clickedBlock
                                dragMode = CanvasDragMode.MOVE_BOX
                            } else {
                                dragMode = CanvasDragMode.PAN
                            }
                        }
                    }

                    activeDragModeUi = dragMode
                    var hasDragged = false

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
                            dragMode = CanvasDragMode.NONE
                            activeDragModeUi = CanvasDragMode.NONE
                            rotatingBlockId = null
                            liveDrawingStartPt = null
                            liveDrawingCurrentPt = null
                            hasDragged = true
                        } else if (downPointers.size == 1) {
                            val change = downPointers.first()
                            val distFromDown = (change.position - startPos).getDistance()

                            if (distFromDown > 4f) {
                                hasDragged = true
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
                                            offset = clampOffset(unClamped, scale, canvasW, canvasH, fitWidth, fitHeight)
                                        }
                                    }
                                    CanvasDragMode.ROTATE_BOX -> {
                                        if (capturedInit != null) {
                                            val curAngleRad = atan2(
                                                (change.position.y - rotatePivotScreen.y).toDouble(),
                                                (change.position.x - rotatePivotScreen.x).toDouble()
                                            )
                                            val deltaDeg = ((curAngleRad - rotateStartAngleRad) * 180.0 / PI).toFloat()
                                            currentOnUpdateBlock(capturedInit.rotatedBy(deltaDeg))
                                        }
                                    }
                                    CanvasDragMode.MOVE_BOX -> {
                                        if (capturedInit != null) {
                                            val totalDx = curImgPt.x - startImgPt.x
                                            val totalDy = curImgPt.y - startImgPt.y
                                            currentOnUpdateBlock(capturedInit.moveBy(totalDx, totalDy, imageWidth, imageHeight))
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
                                            currentOnUpdateBlock(
                                                capturedInit.resizeCornerOriented(
                                                    cornerIndex = cornerIdx,
                                                    newWorldPt = curImgPtUnclamped,
                                                    boundW = imageWidth,
                                                    boundH = imageHeight
                                                )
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

                    activeDragModeUi = CanvasDragMode.NONE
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
                        if (hitBlock == null && (now - lastTapTime) < 300L && (firstDown.position - lastTapPos).getDistance() < 40f) {
                            // Double tap: toggle zoom 2.5x to focal point or reset to 1.0x
                            if (scale > 1.05f) {
                                scale = 1.0f
                                offset = Offset.Zero
                            } else {
                                val targetScale = 2.5f
                                val center = Offset(canvasW / 2f, canvasH / 2f)
                                val tapFromCenter = firstDown.position - center
                                val targetOffset = -tapFromCenter * (targetScale - 1f)
                                scale = targetScale
                                offset = clampOffset(targetOffset, targetScale, canvasW, canvasH, fitWidth, fitHeight)
                            }
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            lastTapPos = firstDown.position
                            currentOnSelectBlock(hitBlock?.id)
                        }
                    }
                }
            }
    ) {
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

            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                nativeCanvas.save()

                // Translate & Scale native canvas so all drawing is in 1:1 image pixel space!
                nativeCanvas.translate(imgLeft, imgTop)
                nativeCanvas.scale(currentDisplayScale, currentDisplayScale)

                // 1. Draw Background Bitmap (Original when showOriginal or in eyedropper mode, otherwise Inpainted)
                val sourceImageBitmap = if (currentShowOriginal || currentIsEyedropperActive) (originalBitmap ?: inpaintedBitmap) else inpaintedBitmap
                val nativeBitmap = sourceImageBitmap.asAndroidBitmap()
                val bitmapPaint = if (currentIsInpaintMode && currentDisplayScale >= 4.0f) macroPixelPaint else null
                nativeCanvas.drawBitmap(nativeBitmap, 0f, 0f, bitmapPaint)

                // 2. Render Text Blocks using the Unified Layout Engine (100% WYSIWYG match to final render)
                val hideBlocksForInpaint = currentIsInpaintMode &&
                    currentInpaintTextOverlayMode == InpaintTextOverlayMode.HIDDEN
                if ((!currentShowOriginal || currentIsEyedropperActive) && !hideBlocksForInpaint) {
                    val overlayAlpha = when {
                        currentIsEyedropperActive -> 45
                        currentIsInpaintMode && currentInpaintTextOverlayMode == InpaintTextOverlayMode.DIMMED -> 88
                        else -> 255
                    }
                    if (layoutCache.size > blocks.size * 2) {
                        val currentIds = HashSet<Int>(blocks.size)
                        for (blk in blocks) currentIds.add(blk.id)
                        layoutCache.keys.retainAll(currentIds)
                    }
                    for (block in blocks) {
                        val isSelected = block.id == selectedBlockId
                        val b = block.bounds
                        if (b.width() <= 0 || b.height() <= 0) continue

                        val cached = layoutCache[block.id]
                        val entry = if (cached != null && cached.matches(block)) {
                            cached
                        } else {
                            val textToRender = TextPostProcessor.processText(block.translatedText, block.originalText)
                            val effectiveLang = block.language ?: languageDetector.detectScript(textToRender) ?: Language.ENG
                            val blockTypeface = fontManager.getTypefaceForLanguage(
                                language = effectiveLang,
                                fontStyle = block.customFontStyle,
                                fontFamily = block.customFontFamily,
                                importedFontId = block.customImportedFontId
                            )
                            val blockFallback = fontManager.getFallbackSpec(
                                language = effectiveLang,
                                fontStyle = block.customFontStyle,
                                fontFamily = block.customFontFamily,
                                importedFontId = block.customImportedFontId
                            )
                            val isCJK = effectiveLang in EDITOR_CJK_LANGUAGES
                            val isEffectiveVertical = isCJK && block.isVertical
                            val computedLayout = if (textToRender.isBlank()) {
                                LayoutResult(emptyList(), 16f, 0f, 0f, emptyList())
                            } else {
                                val renderConfig = RenderConfig(
                                    alignment = block.customAlignment,
                                    direction = if (isEffectiveVertical) com.yuu18id.mangatranslator.domain.model.TextDirection.VERTICAL else com.yuu18id.mangatranslator.domain.model.TextDirection.HORIZONTAL,
                                    disableFontBorder = !block.isOutlineEnabled
                                )
                                if (block.customFontSize != null) {
                                    layoutEngine.layoutWithFontSize(
                                        text = textToRender,
                                        targetWidth = b.width(),
                                        targetHeight = b.height(),
                                        fontSize = block.customFontSize,
                                        language = effectiveLang,
                                        config = renderConfig,
                                        isVertical = isEffectiveVertical,
                                        fontStyle = block.customFontStyle,
                                        fontFamily = block.customFontFamily,
                                        importedFontId = block.customImportedFontId
                                    )
                                } else {
                                    layoutEngine.calculateLayout(
                                        text = textToRender,
                                        targetWidth = b.width(),
                                        targetHeight = b.height(),
                                        estimatedOriginalFontSize = b.height() / 3f,
                                        language = effectiveLang,
                                        config = renderConfig,
                                        isVertical = isEffectiveVertical,
                                        fontStyle = block.customFontStyle,
                                        fontFamily = block.customFontFamily,
                                        importedFontId = block.customImportedFontId
                                    )
                                }
                            }
                            CachedBlockRenderEntry(
                                rawTranslatedText = block.translatedText,
                                rawOriginalText = block.originalText,
                                left = b.left,
                                top = b.top,
                                right = b.right,
                                bottom = b.bottom,
                                rawLanguage = block.language,
                                rawIsVertical = block.isVertical,
                                customFontSize = block.customFontSize,
                                customAlignment = block.customAlignment,
                                customFontStyle = block.customFontStyle,
                                customFontFamily = block.customFontFamily,
                                customImportedFontId = block.customImportedFontId,
                                isOutlineEnabled = block.isOutlineEnabled,
                                textToRender = textToRender,
                                effectiveLang = effectiveLang,
                                isEffectiveVertical = isEffectiveVertical,
                                typeface = blockTypeface,
                                fontFallback = blockFallback,
                                layoutResult = computedLayout
                            ).also { layoutCache[block.id] = it }
                        }

                        val textToRender = entry.textToRender
                        val hasText = textToRender.isNotBlank()
                        if (!hasText && block.customBgColor == null && !isSelected) continue

                        if (abs(block.angle) > 0.01f) {
                            nativeCanvas.save()
                            nativeCanvas.rotate(block.angle, b.centerX(), b.centerY())
                        }

                        if (block.customBgColor != null) {
                            val effectiveBgColor = if (overlayAlpha < 255) {
                                (block.customBgColor and 0x00FFFFFF) or (overlayAlpha shl 24)
                            } else {
                                block.customBgColor
                            }
                            MangaTextDrawHelper.drawBlockBackgroundFill(nativeCanvas, b, effectiveBgColor, bgFillPaint)
                        }

                        if (hasText) {
                            fillPaint.typeface = entry.typeface
                            strokePaint.typeface = entry.typeface

                            val blockTextColor = block.getEffectiveTextColor()
                            val blockStrokeColor = block.getEffectiveStrokeColor(blockTextColor)
                            fillPaint.color = blockTextColor
                            strokePaint.color = blockStrokeColor

                            fillPaint.alpha = overlayAlpha
                            strokePaint.alpha = overlayAlpha

                            val layoutResult = entry.layoutResult
                            if (layoutResult.lines.isNotEmpty()) {
                                val fontSize = layoutResult.fontSize
                                fillPaint.textSize = fontSize
                                strokePaint.textSize = fontSize
                                strokePaint.strokeWidth = max(5.0f, fontSize * 0.28f)

                                if (entry.isEffectiveVertical) {
                                    drawVerticalTextOnCanvas(
                                        canvas = nativeCanvas,
                                        layoutResult = layoutResult,
                                        bounds = b,
                                        textPaint = fillPaint,
                                        strokePaint = strokePaint,
                                        disableFontBorder = !block.isOutlineEnabled,
                                        fontFallback = entry.fontFallback
                                    )
                                } else {
                                    drawHorizontalTextOnCanvas(
                                        canvas = nativeCanvas,
                                        layoutResult = layoutResult,
                                        bounds = b,
                                        textPaint = fillPaint,
                                        strokePaint = strokePaint,
                                        alignment = block.customAlignment,
                                        disableFontBorder = !block.isOutlineEnabled,
                                        fontFallback = entry.fontFallback
                                    )
                                }
                            }
                        }

                        // 3. Selection Box & High-Visibility Handles
                        if (isSelected) {
                        val strokeWInImg = 2.5.dp.toPx() / currentDisplayScale
                        borderPaint.strokeWidth = strokeWInImg

                        nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, bgHighlightPaint)
                        nativeCanvas.drawRect(b.left, b.top, b.right, b.bottom, borderPaint)

                        // 4 corner handles
                        val handleRadius = (8.dp.toPx()) / currentDisplayScale
                        handleBorderPaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale

                        cornerXs[0] = b.left; cornerYs[0] = b.top
                        cornerXs[1] = b.right; cornerYs[1] = b.top
                        cornerXs[2] = b.right; cornerYs[2] = b.bottom
                        cornerXs[3] = b.left; cornerYs[3] = b.bottom
                        val shadowOffset = 1.5f / currentDisplayScale
                        val shadowRadius = handleRadius + 1f / currentDisplayScale
                        for (ci in 0 until 4) {
                            val cxCorner = cornerXs[ci]
                            val cyCorner = cornerYs[ci]
                            nativeCanvas.drawCircle(cxCorner, cyCorner + shadowOffset, shadowRadius, shadowPaint)
                            nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, handleFillPaint)
                            nativeCanvas.drawCircle(cxCorner, cyCorner, handleRadius, handleBorderPaint)
                        }

                        // Rotation stem & top handle (drawn in block's local rotated frame above top edge)
                        val stemImg = 32.dp.toPx() / currentDisplayScale
                        val knobRadiusImg = 12.dp.toPx() / currentDisplayScale
                        val topMidX = b.centerX()
                        val topY = b.top
                        val knobY = topY - stemImg
                        val isRotatingThis = activeDragModeUi == CanvasDragMode.ROTATE_BOX && block.id == rotatingBlockId

                        stemShadowPaint.strokeWidth = 4.dp.toPx() / currentDisplayScale
                        stemLinePaint.color = if (isRotatingThis) android.graphics.Color.rgb(255, 171, 0) else android.graphics.Color.rgb(255, 152, 0)
                        stemLinePaint.strokeWidth = 2.dp.toPx() / currentDisplayScale
                        nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, stemShadowPaint)
                        nativeCanvas.drawLine(topMidX, topY, topMidX, knobY, stemLinePaint)

                        if (isRotatingThis) {
                            guidePaint.strokeWidth = 1.5.dp.toPx() / currentDisplayScale
                            if (abs(lastGuideDashScale - currentDisplayScale) > 0.001f || cachedGuideDashEffect == null) {
                                lastGuideDashScale = currentDisplayScale
                                cachedGuideDashEffect = android.graphics.DashPathEffect(
                                    floatArrayOf(8f / currentDisplayScale, 6f / currentDisplayScale),
                                    0f
                                )
                            }
                            guidePaint.pathEffect = cachedGuideDashEffect
                            nativeCanvas.drawCircle(b.centerX(), b.centerY(), 4.dp.toPx() / currentDisplayScale, centerDotPaint)
                            nativeCanvas.drawLine(b.centerX(), b.centerY(), topMidX, topY, guidePaint)
                        }

                        nativeCanvas.drawCircle(topMidX, knobY + 1.5f / currentDisplayScale, knobRadiusImg + 1.5f / currentDisplayScale, shadowPaint)
                        val activeKnobFillPaint = if (isRotatingThis) activeRotateKnobFillPaint else handleFillPaint
                        nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, activeKnobFillPaint)
                        nativeCanvas.drawCircle(topMidX, knobY, knobRadiusImg, handleBorderPaint)

                        // Circular rotate glyph inside knob
                        val glyphR = 5.5.dp.toPx() / currentDisplayScale
                        val glyphColorInt = if (isRotatingThis) android.graphics.Color.WHITE else android.graphics.Color.rgb(230, 81, 0)
                        rotateArcPaint.color = glyphColorInt
                        rotateArcPaint.strokeWidth = 1.8.dp.toPx() / currentDisplayScale
                        rotateArcRect.set(topMidX - glyphR, knobY - glyphR, topMidX + glyphR, knobY + glyphR)
                        nativeCanvas.drawArc(
                            rotateArcRect,
                            -55f,
                            265f,
                            false,
                            rotateArcPaint
                        )
                        val tipRad = (-55.0) * PI / 180.0
                        val tipX = topMidX + (glyphR * cos(tipRad)).toFloat()
                        val tipY = knobY + (glyphR * sin(tipRad)).toFloat()
                        val pxUnit = 1f / currentDisplayScale
                        rotateTipArrowPaint.color = glyphColorInt
                        val dp = context.resources.displayMetrics.density * pxUnit
                        rotateArrowPath.reset()
                        rotateArrowPath.moveTo(tipX + 2.5f * dp, tipY + 1f * dp)
                        rotateArrowPath.lineTo(tipX - 2.5f * dp, tipY + 2f * dp)
                        rotateArrowPath.lineTo(tipX + 0.5f * dp, tipY - 3f * dp)
                        rotateArrowPath.close()
                        nativeCanvas.drawPath(rotateArrowPath, rotateTipArrowPaint)
                        }

                        if (abs(block.angle) > 0.01f) {
                            nativeCanvas.restore()
                        }
                    }
                }

                // Live dashed preview rectangle while drawing a new manual text box
                if (activeDragModeUi == CanvasDragMode.DRAW_NEW_BOX && liveDrawingStartPt != null && liveDrawingCurrentPt != null) {
                    val p1 = liveDrawingStartPt!!
                    val p2 = liveDrawingCurrentPt!!
                    newBoxDrawRect.set(min(p1.x, p2.x), min(p1.y, p2.y), max(p1.x, p2.x), max(p1.y, p2.y))
                    newBoxStrokePaint.strokeWidth = 2.5.dp.toPx() / currentDisplayScale
                    if (abs(lastNewBoxDashScale - currentDisplayScale) > 0.001f || cachedNewBoxDashEffect == null) {
                        lastNewBoxDashScale = currentDisplayScale
                        cachedNewBoxDashEffect = android.graphics.DashPathEffect(
                            floatArrayOf(15f / currentDisplayScale, 10f / currentDisplayScale),
                            0f
                        )
                    }
                    newBoxStrokePaint.pathEffect = cachedNewBoxDashEffect
                    nativeCanvas.drawRect(newBoxDrawRect, newBoxFillPaint)
                    nativeCanvas.drawRect(newBoxDrawRect, newBoxStrokePaint)
                }

                // 2b. Staged brush mask overlay + live brush cursor for Inpaint Mode
                if (currentIsInpaintMode && !currentShowOriginal) {
                    val activeStroke = if (liveMaskPoints.isNotEmpty()) {
                        StagedMaskStroke(
                            points = liveMaskPoints.toList(),
                            radiusPx = currentBrushRadiusPx,
                            isEraser = currentIsInpaintEraser
                        )
                    } else null

                    val allMaskStrokes = if (activeStroke != null) {
                        currentStagedMaskStrokes + activeStroke
                    } else {
                        currentStagedMaskStrokes
                    }

                    val strokeBounds = InpaintTouchUpHelper.computeDirtyStrokeBounds(
                        strokes = allMaskStrokes,
                        imageWidth = imageWidth.toInt(),
                        imageHeight = imageHeight.toInt(),
                        extraPaddingPx = 8
                    )
                    if (strokeBounds != null) {
                        val maskTintColor = when (currentInpaintOperation) {
                            InpaintOperation.AI_CLEAN -> android.graphics.Color.rgb(229, 57, 53)
                            InpaintOperation.RESTORE_ORIGINAL -> android.graphics.Color.rgb(0, 172, 193)
                        }
                        val saveCount = nativeCanvas.saveLayer(
                            strokeBounds.left.toFloat(),
                            strokeBounds.top.toFloat(),
                            strokeBounds.right.toFloat(),
                            strokeBounds.bottom.toFloat(),
                            maskLayerPaint
                        )
                        InpaintTouchUpHelper.drawStrokesToCanvas(
                            canvas = nativeCanvas,
                            strokes = allMaskStrokes,
                            originX = 0f,
                            originY = 0f,
                            paintColor = maskTintColor,
                            useClearEraser = true
                        )
                        nativeCanvas.restoreToCount(saveCount)
                    }

                    brushCursorImgPt?.let { cursorPt ->
                        val strokePx = 2.dp.toPx() / currentDisplayScale
                        brushRingInnerPaint.strokeWidth = strokePx * 1.8f
                        brushRingOuterPaint.strokeWidth = strokePx
                        nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, brushRingInnerPaint)
                        nativeCanvas.drawCircle(cursorPt.x, cursorPt.y, currentBrushRadiusPx, brushRingOuterPaint)
                    }
                }

                nativeCanvas.restore()

                // Upright screen-space degree pill above rotation knob while dragging ROTATE_BOX
                if (activeDragModeUi == CanvasDragMode.ROTATE_BOX && rotatingBlockId != null) {
                    val rotatingBlk = blocks.find { it.id == rotatingBlockId }
                    if (rotatingBlk != null) {
                        val stemImg = 32.dp.toPx() / currentDisplayScale
                        val knobImg = rotatingBlk.rotationHandlePoint(stemImg)
                        val knobScrX = imgLeft + knobImg.x * currentDisplayScale
                        val knobScrY = imgTop + knobImg.y * currentDisplayScale
                        val angleInt = rotatingBlk.angle.roundToInt()
                        if (angleInt != lastAnglePillValue) {
                            lastAnglePillValue = angleInt
                            lastAnglePillLabel = "${angleInt}°"
                        }
                        val label = lastAnglePillLabel
                        pillTextPaint.textSize = 12.dp.toPx()
                        val padX = 8.dp.toPx()
                        val padY = 4.dp.toPx()
                        val textW = pillTextPaint.measureText(label)
                        pillTextPaint.getFontMetrics(pillFontMetrics)
                        val textH = pillFontMetrics.descent - pillFontMetrics.ascent
                        val knobRadPx = 12.dp.toPx()
                        val pillCy = (knobScrY - knobRadPx - 18.dp.toPx()).coerceAtLeast(textH)
                        pillRect.set(
                            knobScrX - textW / 2f - padX,
                            pillCy - textH / 2f - padY,
                            knobScrX + textW / 2f + padX,
                            pillCy + textH / 2f + padY
                        )
                        nativeCanvas.drawRoundRect(pillRect, 8.dp.toPx(), 8.dp.toPx(), pillBgPaint)
                        val baseline = pillCy - (pillFontMetrics.ascent + pillFontMetrics.descent) / 2f
                        nativeCanvas.drawText(label, knobScrX, baseline, pillTextPaint)
                    }
                }

                // 4. Magnifier Loupe when Eyedropper mode is active
                if (currentIsEyedropperActive && eyedropperScreenPos != null && eyedropperImgPt != null && sampledColorInt != null) {
                    val scrPos = eyedropperScreenPos!!
                    val imgPt = eyedropperImgPt!!
                    val sampleCol = sampledColorInt!!

                    val loupeRadius = 135f
                    val loupeY = if (scrPos.y - 210f < loupeRadius + 30f) {
                        scrPos.y + 210f
                    } else {
                        scrPos.y - 210f
                    }
                    val loupeCenter = Offset(scrPos.x.coerceIn(loupeRadius + 24f, canvasW - loupeRadius - 24f), loupeY)

                    // Draw magnified image circular clip
                    nativeCanvas.save()
                    loupeClipPath.reset()
                    loupeClipPath.addCircle(loupeCenter.x, loupeCenter.y, loupeRadius, android.graphics.Path.Direction.CW)
                    nativeCanvas.clipPath(loupeClipPath)

                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, bgLoupePaint)

                    val zoomFactor = 6.0f
                    nativeCanvas.translate(loupeCenter.x, loupeCenter.y)
                    nativeCanvas.scale(zoomFactor, zoomFactor)
                    nativeCanvas.translate(-imgPt.x, -imgPt.y)

                    nativeCanvas.drawBitmap(sampleSourceBitmap, 0f, 0f, null)
                    nativeCanvas.restore()

                    // Draw outer color ring and borders
                    ringPaint.color = sampleCol

                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius, ringPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 7f, ringBorderPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius - 7f, ringBorderPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, loupeRadius + 9f, ringShadowPaint)

                    // Draw center crosshairs
                    val chSize = 18f
                    nativeCanvas.drawLine(loupeCenter.x - chSize, loupeCenter.y, loupeCenter.x + chSize, loupeCenter.y, crossPaint)
                    nativeCanvas.drawLine(loupeCenter.x, loupeCenter.y - chSize, loupeCenter.x, loupeCenter.y + chSize, crossPaint)
                    nativeCanvas.drawCircle(loupeCenter.x, loupeCenter.y, 4f, crossPaint)

                    // Hex code badge below the loupe
                    val maskedColor = 0xFFFFFF and sampleCol
                    if (maskedColor != lastLoupeColor) {
                        lastLoupeColor = maskedColor
                        lastLoupeHexLabel = String.format("#%06X", maskedColor)
                    }
                    loupeTagRect.set(loupeCenter.x - 75f, loupeCenter.y + loupeRadius + 10f, loupeCenter.x + 75f, loupeCenter.y + loupeRadius + 52f)
                    nativeCanvas.drawRoundRect(loupeTagRect, 16f, 16f, loupeTextBgPaint)
                    nativeCanvas.drawText(lastLoupeHexLabel, loupeCenter.x, loupeCenter.y + loupeRadius + 41f, loupeTextPaint)
                }
            }
        }

        if (scale > 1.05f && !isEyedropperActive) {
            Surface(
                onClick = {
                    scale = 1f
                    offset = Offset.Zero
                },
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC1C1C1E),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${String.format(Locale.US, "%.1f", scale)}×",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

internal fun maxEditorZoomScale(baseScale: Float): Float {
    // Target ~24 screen px per image px for precise brushwork across small crops and tall webtoons.
    return (24f / baseScale.coerceAtLeast(0.05f)).coerceIn(16.0f, 64.0f)
}

private fun clampCanvasOffset(
    off: Offset,
    scale: Float,
    viewW: Float,
    viewH: Float,
    fitW: Float,
    fitH: Float
): Offset {
    val maxOffsetX = max(0f, (fitW * scale - viewW) / 2f)
    val maxOffsetY = max(0f, (fitH * scale - viewH) / 2f)
    return Offset(
        x = off.x.coerceIn(-maxOffsetX, maxOffsetX),
        y = off.y.coerceIn(-maxOffsetY, maxOffsetY)
    )
}

internal fun computePinchZoomPan(
    currentScale: Float,
    currentOffset: Offset,
    zoom: Float,
    pan: Offset,
    centroid: Offset,
    canvasW: Float,
    canvasH: Float,
    fitWidth: Float,
    fitHeight: Float,
    maxScale: Float
): Pair<Float, Offset> {
    val newScale = (currentScale * zoom).coerceIn(1.0f, maxScale)
    val center = Offset(canvasW / 2f, canvasH / 2f)
    val centroidFromCenter = centroid - center
    val scaleFactor = newScale / currentScale
    val unclamped = (currentOffset - centroidFromCenter) * scaleFactor + centroidFromCenter + pan
    return newScale to clampCanvasOffset(unclamped, newScale, canvasW, canvasH, fitWidth, fitHeight)
}

private fun drawHorizontalTextOnCanvas(
    canvas: android.graphics.Canvas,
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

private fun drawVerticalTextOnCanvas(
    canvas: android.graphics.Canvas,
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
