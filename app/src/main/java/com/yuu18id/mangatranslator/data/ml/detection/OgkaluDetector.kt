package com.yuu18id.mangatranslator.data.ml.detection

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.RectF
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.OpenCvInitializer
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimmable
import com.yuu18id.mangatranslator.data.ml.TextDetector
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Text & speech-bubble detector powered by `ogkalu/comic-text-and-bubble-detector`
 * (`detector-v4-s_int8.onnx`, RT-DETR-v2 INT8).
 *
 * Emits block-level [Quadrilateral]s for `text_bubble` and `text_free`, attaches matched enclosing
 * `bubble` bounds onto `text_bubble` quads for downstream layout rendering, and performs automatic
 * vertical sliding-window tiling with cross-tile seam deduplication on tall webtoon strips.
 */
@Singleton
class OgkaluDetector @Inject constructor(
    private val modelManager: OnnxModelManager
) : TextDetector, ScratchMemoryTrimmable {

    data class TileWindow(
        val top: Int,
        val height: Int
    ) {
        val bottom: Int get() = top + height
    }

    data class RawBoxDetection(
        val label: Int,
        val score: Float,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val isSeamClipped: Boolean = false
    ) {
        fun width(): Float = max(0f, right - left)
        fun height(): Float = max(0f, bottom - top)
        fun area(): Float = width() * height()
        fun toRectF(): RectF = RectF(left, top, right, bottom)
    }

    companion object {
        const val INPUT_SIZE = 640
        const val CLASS_BUBBLE = 0
        const val CLASS_TEXT_BUBBLE = 1
        const val CLASS_TEXT_FREE = 2

        const val TALL_WEBTOON_ASPECT_THRESHOLD = 2.2f
        private const val TILE_OVERLAP_RATIO = 0.25f
        private const val MAX_TILES = 14
        private const val SEAM_CLIP_MARGIN_PX = 4.0f
        private const val MIN_BOX_DIM_PX = 6.0f

        const val DEFAULT_TEXT_SCORE_THRESHOLD = 0.35f
        const val DEFAULT_BUBBLE_SCORE_THRESHOLD = 0.45f
        private const val SAME_CLASS_IOU_THRESHOLD = 0.45f
        private const val SAME_CLASS_IOM_THRESHOLD = 0.75f
        private const val CROSS_TEXT_IOU_THRESHOLD = 0.55f
        private const val CROSS_TEXT_IOM_THRESHOLD = 0.78f
        private val FLOAT_0_TO_1_LUT = FloatArray(256) { it / 255.0f }

        private fun computeTileOverlap(tileHeight: Int): Int {
            val maxOverlap = max(1, tileHeight / 2)
            val minOverlap = min(64, maxOverlap)
            return (tileHeight * TILE_OVERLAP_RATIO).roundToInt().coerceIn(minOverlap, maxOverlap)
        }

        internal fun computeVerticalTiles(imageWidth: Int, imageHeight: Int): List<TileWindow> {
            if (imageWidth <= 0 || imageHeight <= 0) return emptyList()

            val aspectRatio = imageHeight.toFloat() / imageWidth.toFloat()
            if (aspectRatio <= TALL_WEBTOON_ASPECT_THRESHOLD) {
                return listOf(TileWindow(top = 0, height = imageHeight))
            }

            var tileHeight = (imageWidth * 1.25f).roundToInt().coerceIn(min(imageWidth, imageHeight), imageHeight)
            var overlap = computeTileOverlap(tileHeight)
            var stride = max(1, tileHeight - overlap)

            val estimatedCount = ((imageHeight - overlap) + stride - 1) / stride
            if (estimatedCount > MAX_TILES) {
                tileHeight = ((imageHeight.toFloat() / (1f + (MAX_TILES - 1) * (1f - TILE_OVERLAP_RATIO)))
                    .roundToInt())
                    .coerceIn(min(imageWidth, imageHeight), imageHeight)
                overlap = computeTileOverlap(tileHeight)
                stride = max(1, tileHeight - overlap)
            }

            val windows = mutableListOf<TileWindow>()
            var y = 0
            while (y + tileHeight < imageHeight) {
                windows.add(TileWindow(top = y, height = tileHeight))
                y += stride
            }
            val finalTop = max(0, imageHeight - tileHeight)
            if (windows.isEmpty() || windows.last().top != finalTop) {
                windows.add(TileWindow(top = finalTop, height = min(tileHeight, imageHeight)))
            }
            return windows
        }

        internal fun isNearInternalTileSeam(
            boxTopInTile: Float,
            boxBottomInTile: Float,
            tile: TileWindow,
            imageHeight: Int
        ): Boolean {
            val hasTopSeam = tile.top > 0 && boxTopInTile <= SEAM_CLIP_MARGIN_PX
            val hasBottomSeam = tile.bottom < imageHeight && boxBottomInTile >= tile.height - SEAM_CLIP_MARGIN_PX
            return hasTopSeam || hasBottomSeam
        }

        internal fun computeIoU(a: RawBoxDetection, b: RawBoxDetection): Float {
            val interW = max(0f, min(a.right, b.right) - max(a.left, b.left))
            val interH = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
            val inter = interW * interH
            if (inter <= 0f) return 0f
            val union = a.area() + b.area() - inter
            return if (union > 0f) inter / union else 0f
        }

        internal fun computeIoM(a: RawBoxDetection, b: RawBoxDetection): Float {
            val interW = max(0f, min(a.right, b.right) - max(a.left, b.left))
            val interH = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
            val inter = interW * interH
            if (inter <= 0f) return 0f
            val minArea = min(a.area(), b.area())
            return if (minArea > 0f) inter / minArea else 0f
        }

        internal fun computeContainment(inner: RawBoxDetection, outer: RawBoxDetection): Float {
            val innerArea = inner.area()
            if (innerArea <= 0f) return 0f
            val interW = max(0f, min(inner.right, outer.right) - max(inner.left, outer.left))
            val interH = max(0f, min(inner.bottom, outer.bottom) - max(inner.top, outer.top))
            return (interW * interH) / innerArea
        }

        internal fun deduplicateSameClass(detections: List<RawBoxDetection>): List<RawBoxDetection> {
            if (detections.size <= 1) return detections
            val sorted = detections.sortedWith(
                compareBy<RawBoxDetection> { it.isSeamClipped }
                    .thenByDescending { it.score }
                    .thenByDescending { it.area() }
            )
            val kept = mutableListOf<RawBoxDetection>()
            for (candidate in sorted) {
                val overlapsExisting = kept.any { existing ->
                    computeIoU(candidate, existing) >= SAME_CLASS_IOU_THRESHOLD ||
                        (candidate.isSeamClipped && computeIoM(candidate, existing) >= SAME_CLASS_IOM_THRESHOLD)
                }
                if (!overlapsExisting) {
                    kept.add(candidate)
                }
            }
            return kept
        }

        internal fun deduplicateCrossTextClasses(
            textBubbles: List<RawBoxDetection>,
            textFree: List<RawBoxDetection>
        ): List<RawBoxDetection> {
            val combined = (textBubbles + textFree).sortedByDescending { it.score }
            val kept = mutableListOf<RawBoxDetection>()
            for (candidate in combined) {
                val suppressed = kept.any { existing ->
                    existing.label != candidate.label && (
                        computeIoU(candidate, existing) >= CROSS_TEXT_IOU_THRESHOLD ||
                            computeIoM(candidate, existing) >= CROSS_TEXT_IOM_THRESHOLD
                        )
                }
                if (!suppressed) {
                    kept.add(candidate)
                }
            }
            return kept
        }

        internal fun findBestEnclosingBubble(
            textBox: RawBoxDetection,
            bubbles: List<RawBoxDetection>
        ): RectF? {
            if (bubbles.isEmpty()) return null
            val cx = (textBox.left + textBox.right) * 0.5f
            val cy = (textBox.top + textBox.bottom) * 0.5f

            val qualifying = bubbles.mapNotNull { bubble ->
                val containment = computeContainment(textBox, bubble)
                val centerInside = cx in bubble.left..bubble.right && cy in bubble.top..bubble.bottom
                if (containment >= 0.50f || (containment >= 0.35f && centerInside)) {
                    bubble to containment
                } else {
                    null
                }
            }
            if (qualifying.isEmpty()) return null

            val stronglyContained = qualifying.filter { it.second >= 0.85f }
            val best = if (stronglyContained.isNotEmpty()) {
                stronglyContained.minByOrNull { it.first.area() }?.first
            } else {
                qualifying.maxByOrNull { it.second * 1000f - it.first.area() * 1e-6f }?.first
            }
            return best?.toRectF()
        }

        internal fun buildBlockQuadrilaterals(
            rawDetections: List<RawBoxDetection>,
            imageWidth: Int,
            imageHeight: Int
        ): List<Quadrilateral> {
            if (rawDetections.isEmpty()) return emptyList()

            val maxX = imageWidth.toFloat().coerceAtLeast(1f)
            val maxY = imageHeight.toFloat().coerceAtLeast(1f)
            val clamped = rawDetections.mapNotNull { det ->
                val left = det.left.coerceIn(0f, maxX)
                val top = det.top.coerceIn(0f, maxY)
                val right = det.right.coerceIn(0f, maxX)
                val bottom = det.bottom.coerceIn(0f, maxY)
                if (right - left < MIN_BOX_DIM_PX || bottom - top < MIN_BOX_DIM_PX) {
                    null
                } else {
                    det.copy(left = left, top = top, right = right, bottom = bottom)
                }
            }

            val bubbles = deduplicateSameClass(clamped.filter { it.label == CLASS_BUBBLE })
            val textBubbles = deduplicateSameClass(clamped.filter { it.label == CLASS_TEXT_BUBBLE })
            val textFree = deduplicateSameClass(clamped.filter { it.label == CLASS_TEXT_FREE })
            val mergedTextBoxes = deduplicateCrossTextClasses(textBubbles, textFree)

            return mergedTextBoxes.map { box ->
                val matchedBubble = if (box.label == CLASS_TEXT_BUBBLE) {
                    findBestEnclosingBubble(box, bubbles)
                } else {
                    null
                }
                Quadrilateral.fromBlockBounds(
                    left = box.left,
                    top = box.top,
                    right = box.right,
                    bottom = box.bottom,
                    prob = box.score,
                    bubbleBounds = matchedBubble
                )
            }
        }
    }

    private class DetectorWorkspace {
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val rgbBytes = ByteArray(planeSize * 3)
        val planarFloats = FloatArray(3 * planeSize)
        val imageFloatBuffer: FloatBuffer = ByteBuffer.allocateDirect(3 * planeSize * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        val targetSizeBuffer: LongBuffer = ByteBuffer.allocateDirect(2 * 8)
            .order(ByteOrder.nativeOrder())
            .asLongBuffer()
    }

    private val detectionMutex = Mutex()
    private var workspace: DetectorWorkspace? = null

    init {
        ScratchMemoryTrimRegistry.register(this)
    }

    override fun trimScratchMemory() {
        if (detectionMutex.tryLock()) {
            try {
                workspace = null
            } finally {
                detectionMutex.unlock()
            }
        }
    }

    override suspend fun detect(
        bitmap: Bitmap,
        config: DetectorConfig
    ): TextDetector.DetectionResult = withContext(Dispatchers.Default) {
        val originalW = bitmap.width
        val originalH = bitmap.height
        val tiles = computeVerticalTiles(originalW, originalH)
        if (tiles.isEmpty()) {
            return@withContext TextDetector.DetectionResult(emptyList())
        }
        OpenCvInitializer.ensureLoaded()

        val env = modelManager.ortEnvironment
        val allRawDetections = mutableListOf<RawBoxDetection>()

        modelManager.acquireSession(OnnxModelManager.ModelType.OGKALU_DETECTOR, useNnapi = false).use { sessionLease ->
            val session = sessionLease.session
            var rgbaMat: Mat? = null
            var tileRgbMat: Mat? = null
            var resizedRgbMat: Mat? = null
            try {
                rgbaMat = Mat()
                tileRgbMat = Mat()
                resizedRgbMat = Mat()
                Utils.bitmapToMat(bitmap, rgbaMat)
                val needsColorConvert = rgbaMat.channels() > 1

                val inputNames = session.inputNames.toList()
                val imagesInputName = inputNames.firstOrNull { it == "images" } ?: inputNames.first()
                val sizesInputName = inputNames.firstOrNull { it == "orig_target_sizes" }
                    ?: inputNames.getOrElse(1) { "orig_target_sizes" }

                detectionMutex.withLock {
                    val ws = workspace ?: DetectorWorkspace().also { workspace = it }
                    val lut = FLOAT_0_TO_1_LUT
                    val planeSize = ws.planeSize
                    val rgbBytes = ws.rgbBytes
                    val planarFloats = ws.planarFloats
                    val imageFloatBuffer = ws.imageFloatBuffer
                    val targetSizeBuffer = ws.targetSizeBuffer
                    val planeG = planeSize
                    val planeB = 2 * planeSize

                    for (tile in tiles) {
                        currentCoroutineContext().ensureActive()
                        val tileSubmat = rgbaMat.submat(tile.top, tile.bottom, 0, originalW)
                        var imagesTensor: OnnxTensor? = null
                        var sizesTensor: OnnxTensor? = null
                        var result: OrtSession.Result? = null
                        try {
                            // Convert per-tile RGBA -> RGB before 640x640 resize to preserve exact detection box fidelity
                            // without allocating a full-page RGB Mat on multi-tile webtoon strips
                            if (needsColorConvert) {
                                Imgproc.cvtColor(tileSubmat, tileRgbMat, Imgproc.COLOR_RGBA2RGB)
                            } else {
                                Imgproc.cvtColor(tileSubmat, tileRgbMat, Imgproc.COLOR_GRAY2RGB)
                            }
                            Imgproc.resize(
                                tileRgbMat,
                                resizedRgbMat,
                                Size(INPUT_SIZE.toDouble(), INPUT_SIZE.toDouble()),
                                0.0,
                                0.0,
                                Imgproc.INTER_LINEAR
                            )
                            resizedRgbMat.get(0, 0, rgbBytes)

                            for (pixelIdx in 0 until planeSize) {
                                val baseIdx = pixelIdx * 3
                                planarFloats[pixelIdx] = lut[rgbBytes[baseIdx].toInt() and 0xFF]
                                planarFloats[planeG + pixelIdx] = lut[rgbBytes[baseIdx + 1].toInt() and 0xFF]
                                planarFloats[planeB + pixelIdx] = lut[rgbBytes[baseIdx + 2].toInt() and 0xFF]
                            }
                            imageFloatBuffer.clear()
                            imageFloatBuffer.put(planarFloats)
                            imageFloatBuffer.position(0)

                            // Empirically verified: ogkalu ONNX expects orig_target_sizes = [width, height]
                            targetSizeBuffer.clear()
                            targetSizeBuffer.put(0, originalW.toLong())
                            targetSizeBuffer.put(1, tile.height.toLong())
                            targetSizeBuffer.position(0)

                            imagesTensor = OnnxTensor.createTensor(
                                env,
                                imageFloatBuffer,
                                longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
                            )
                            sizesTensor = OnnxTensor.createTensor(
                                env,
                                targetSizeBuffer,
                                longArrayOf(1L, 2L)
                            )

                            result = session.run(
                                mapOf(
                                    imagesInputName to imagesTensor,
                                    sizesInputName to sizesTensor
                                )
                            )

                            collectTileDetections(
                                result = result,
                                tile = tile,
                                imageHeight = originalH,
                                multiTileMode = tiles.size > 1,
                                textScoreThreshold = config.textScoreThreshold,
                                bubbleScoreThreshold = config.bubbleScoreThreshold,
                                out = allRawDetections
                            )
                        } finally {
                            tileSubmat.release()
                            imagesTensor?.close()
                            sizesTensor?.close()
                            result?.close()
                        }
                    }
                }

                val quadrilaterals = buildBlockQuadrilaterals(
                    rawDetections = allRawDetections,
                    imageWidth = originalW,
                    imageHeight = originalH
                )
                return@withContext TextDetector.DetectionResult(
                    textlines = quadrilaterals
                )
            } finally {
                rgbaMat?.release()
                tileRgbMat?.release()
                resizedRgbMat?.release()
            }
        }
    }

    private fun collectTileDetections(
        result: OrtSession.Result,
        tile: TileWindow,
        imageHeight: Int,
        multiTileMode: Boolean,
        textScoreThreshold: Float,
        bubbleScoreThreshold: Float,
        out: MutableList<RawBoxDetection>
    ) {
        val labelsTensor = (result.get("labels").orElse(result[0])) as OnnxTensor
        val boxesTensor = (result.get("boxes").orElse(result[1])) as OnnxTensor
        val scoresTensor = (result.get("scores").orElse(result[2])) as OnnxTensor

        val labelsBuf: LongBuffer = labelsTensor.longBuffer
        val boxesBuf = boxesTensor.floatBuffer
        val scoresBuf = scoresTensor.floatBuffer

        val numQueries = scoresBuf.remaining()
        val labels = LongArray(numQueries)
        val boxes = FloatArray(numQueries * 4)
        val scores = FloatArray(numQueries)
        labelsBuf.get(labels)
        boxesBuf.get(boxes)
        scoresBuf.get(scores)

        val tileOffsetY = tile.top.toFloat()
        for (q in 0 until numQueries) {
            val label = labels[q].toInt()
            val score = scores[q]
            val threshold = when (label) {
                CLASS_BUBBLE -> bubbleScoreThreshold
                CLASS_TEXT_BUBBLE, CLASS_TEXT_FREE -> textScoreThreshold
                else -> continue
            }
            if (!score.isFinite() || score < threshold) continue

            val bIdx = q * 4
            val x1 = boxes[bIdx]
            val y1 = boxes[bIdx + 1]
            val x2 = boxes[bIdx + 2]
            val y2 = boxes[bIdx + 3]
            if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) continue
            if (x2 - x1 < MIN_BOX_DIM_PX || y2 - y1 < MIN_BOX_DIM_PX) continue

            val seamClipped = multiTileMode && isNearInternalTileSeam(
                boxTopInTile = y1,
                boxBottomInTile = y2,
                tile = tile,
                imageHeight = imageHeight
            )
            out.add(
                RawBoxDetection(
                    label = label,
                    score = score,
                    left = x1,
                    top = y1 + tileOffsetY,
                    right = x2,
                    bottom = y2 + tileOffsetY,
                    isSeamClipped = seamClipped
                )
            )
        }
    }
}
