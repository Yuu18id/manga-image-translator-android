package com.yuu18id.mangatranslator.data.mask

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lazy ROI pixel-level stroke segmenter backed by `comic_text_mask.onnx`
 * (`DeWoke/comic-text-mask-onnx`, exported from `TareHimself/comic-text-mask`, MIT).
 *
 * Used only when a detector does not emit a pixel mask (e.g. `ogkalu` or manual boxes) and
 * uniform-background stroke extraction cannot cleanly isolate strokes (e.g. screentones, shaded
 * bubbles, or full-color CG artwork).
 */
@Singleton
class ComicTextMaskSegmenter @Inject constructor(
    private val modelManager: OnnxModelManager
) {

    data class CropWindow(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = max(0, right - left)
        val height: Int get() = max(0, bottom - top)
    }

    data class LetterboxSpec(
        val scaledWidth: Int,
        val scaledHeight: Int
    )

    companion object {
        private const val TAG = "MangaTranslator"
        const val INPUT_SIZE = 384
        const val DEFAULT_PROB_THRESHOLD = 0.50f
        const val SOFT_FALLBACK_PROB_THRESHOLD = 0.35f
        private const val MIN_MASK_PIXELS = 8

        /**
         * Computes a context-padded crop window around [boxBounds] inside the source image so
         * edge characters keep clean spatial context during segmentation.
         */
        internal fun computeContextCropWindow(
            boxBounds: RectF,
            roiRect: Rect,
            imageWidth: Int,
            imageHeight: Int
        ): CropWindow {
            val minSide = min(boxBounds.width(), boxBounds.height()).coerceAtLeast(1f)
            val contextPad = (minSide * 0.16f).roundToInt().coerceIn(16, 28)

            val rawLeft = floorToInt(boxBounds.left) - contextPad
            val rawTop = floorToInt(boxBounds.top) - contextPad
            val rawRight = kotlin.math.ceil(boxBounds.right.toDouble()).toInt() + contextPad
            val rawBottom = kotlin.math.ceil(boxBounds.bottom.toDouble()).toInt() + contextPad

            val left = min(roiRect.x, rawLeft).coerceIn(0, max(0, imageWidth - 1))
            val top = min(roiRect.y, rawTop).coerceIn(0, max(0, imageHeight - 1))
            val right = max(roiRect.x + roiRect.width, rawRight).coerceIn(left + 1, max(1, imageWidth))
            val bottom = max(roiRect.y + roiRect.height, rawBottom).coerceIn(top + 1, max(1, imageHeight))

            return CropWindow(left = left, top = top, right = right, bottom = bottom)
        }

        private fun floorToInt(value: Float): Int = kotlin.math.floor(value.toDouble()).toInt()

        /**
         * Matches `tm_meta.json`: aspect-preserving scale into `384x384` pinned at top-left `(0, 0)`.
         */
        internal fun computeTopLeftLetterbox(
            cropWidth: Int,
            cropHeight: Int,
            targetSize: Int = INPUT_SIZE
        ): LetterboxSpec {
            val safeW = cropWidth.coerceAtLeast(1)
            val safeH = cropHeight.coerceAtLeast(1)
            val scale = min(targetSize.toFloat() / safeW.toFloat(), targetSize.toFloat() / safeH.toFloat())
            val scaledW = (safeW * scale).roundToInt().coerceIn(1, targetSize)
            val scaledH = (safeH * scale).roundToInt().coerceIn(1, targetSize)
            return LetterboxSpec(scaledWidth = scaledW, scaledHeight = scaledH)
        }

        /**
         * Extracts the valid top-left letterbox sub-matrix `(scaledHeight x scaledWidth)` from a flat
         * row-major `targetSize x targetSize` probability array.
         */
        internal fun extractTopLeftProbPatch(
            fullProbMap: FloatArray,
            scaledWidth: Int,
            scaledHeight: Int,
            targetSize: Int = INPUT_SIZE
        ): FloatArray {
            val out = FloatArray(scaledWidth * scaledHeight)
            for (y in 0 until scaledHeight) {
                val srcOffset = y * targetSize
                val dstOffset = y * scaledWidth
                System.arraycopy(fullProbMap, srcOffset, out, dstOffset, scaledWidth)
            }
            return out
        }

        internal fun binarizeProbPatch(
            probPatch: FloatArray,
            threshold: Float = DEFAULT_PROB_THRESHOLD
        ): ByteArray {
            val mask = ByteArray(probPatch.size)
            for (i in probPatch.indices) {
                mask[i] = if (probPatch[i] > threshold) 0xFF.toByte() else 0
            }
            return mask
        }

        internal fun countNonZeroBytes(mask: ByteArray): Int {
            var count = 0
            for (b in mask) {
                if (b.toInt() != 0) count++
            }
            return count
        }
    }

    private val inferenceMutex = Mutex()
    private val planeSize = INPUT_SIZE * INPUT_SIZE
    private val inputUint8Buffer = ByteBuffer.allocateDirect(3 * planeSize).order(ByteOrder.nativeOrder())
    private val planarInputBytes = ByteArray(3 * planeSize)
    private val fullProbOutput = FloatArray(planeSize)

    /**
     * Segments text stroke pixels across an entire RGB crop [bitmap], returning a `CV_8UC1` binary mask
     * of identical dimensions (`0` or `255`), or `null` if the model is unavailable or finds no strokes.
     */
    suspend fun segmentBitmapMask(bitmap: Bitmap): Mat? {
        if (bitmap.isRecycled || bitmap.width <= 1 || bitmap.height <= 1) return null
        if (!modelManager.isModelAvailable(OnnxModelManager.ModelType.COMIC_TEXT_MASK)) {
            return null
        }
        val rgba = Mat()
        val rgb = Mat()
        return try {
            Utils.bitmapToMat(bitmap, rgba)
            if (rgba.channels() == 1) {
                Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_GRAY2RGB)
            } else {
                Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            }
            val fullRect = Rect(0, 0, bitmap.width, bitmap.height)
            val fullBounds = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            segmentMaskInRoi(rgb, fullBounds, fullRect)
        } finally {
            rgba.release()
            rgb.release()
        }
    }

    /**
     * Predicts a `CV_8UC1` binary text-stroke mask aligned to [roiRect] inside [srcRgb], or returns
     * `null` if the model is unavailable or produces no foreground strokes.
     */
    suspend fun segmentMaskInRoi(
        srcRgb: Mat,
        boxBounds: RectF,
        roiRect: Rect
    ): Mat? {
        if (srcRgb.empty() || roiRect.width <= 0 || roiRect.height <= 0) return null
        if (!modelManager.isModelAvailable(OnnxModelManager.ModelType.COMIC_TEXT_MASK)) {
            return null
        }

        val imgW = srcRgb.cols()
        val imgH = srcRgb.rows()
        val cropWindow = computeContextCropWindow(boxBounds, roiRect, imgW, imgH)
        if (cropWindow.width <= 1 || cropWindow.height <= 1) return null

        val letterbox = computeTopLeftLetterbox(cropWindow.width, cropWindow.height, INPUT_SIZE)
        val cropSub = srcRgb.submat(Rect(cropWindow.left, cropWindow.top, cropWindow.width, cropWindow.height))
        val resizedCrop = Mat()
        val probSmallMat = Mat(letterbox.scaledHeight, letterbox.scaledWidth, CvType.CV_32FC1)
        val probCropMat = Mat()
        var cropBinaryMask: Mat? = null

        try {
            val interp = if (letterbox.scaledWidth < cropWindow.width || letterbox.scaledHeight < cropWindow.height) {
                Imgproc.INTER_AREA
            } else {
                Imgproc.INTER_LINEAR
            }
            Imgproc.resize(
                cropSub,
                resizedCrop,
                Size(letterbox.scaledWidth.toDouble(), letterbox.scaledHeight.toDouble()),
                0.0,
                0.0,
                interp
            )

            val scaledRgbBytes = ByteArray(letterbox.scaledWidth * letterbox.scaledHeight * 3)
            resizedCrop.get(0, 0, scaledRgbBytes)

            val probPatch = inferenceMutex.withLock {
                packTopLeftLetterboxNchw(
                    scaledRgbBytes = scaledRgbBytes,
                    scaledW = letterbox.scaledWidth,
                    scaledH = letterbox.scaledHeight
                )
                runSegmentationOnnx()
                extractTopLeftProbPatch(
                    fullProbMap = fullProbOutput,
                    scaledWidth = letterbox.scaledWidth,
                    scaledHeight = letterbox.scaledHeight,
                    targetSize = INPUT_SIZE
                )
            }

            probSmallMat.put(0, 0, probPatch)
            Imgproc.resize(
                probSmallMat,
                probCropMat,
                Size(cropWindow.width.toDouble(), cropWindow.height.toDouble()),
                0.0,
                0.0,
                Imgproc.INTER_LINEAR
            )

            val localRoiX = (roiRect.x - cropWindow.left).coerceIn(0, max(0, cropWindow.width - 1))
            val localRoiY = (roiRect.y - cropWindow.top).coerceIn(0, max(0, cropWindow.height - 1))
            val localRoiW = min(roiRect.width, cropWindow.width - localRoiX)
            val localRoiH = min(roiRect.height, cropWindow.height - localRoiY)
            if (localRoiW <= 0 || localRoiH <= 0) return null

            val probRoiMat = probCropMat.submat(Rect(localRoiX, localRoiY, localRoiW, localRoiH))
            try {
                val roiFloats = FloatArray(localRoiW * localRoiH)
                probRoiMat.get(0, 0, roiFloats)

                var binaryBytes = binarizeProbPatch(roiFloats, DEFAULT_PROB_THRESHOLD)
                if (countNonZeroBytes(binaryBytes) < MIN_MASK_PIXELS) {
                    val softBytes = binarizeProbPatch(roiFloats, SOFT_FALLBACK_PROB_THRESHOLD)
                    if (countNonZeroBytes(softBytes) >= MIN_MASK_PIXELS) {
                        binaryBytes = softBytes
                    } else {
                        return null
                    }
                }

                cropBinaryMask = Mat(roiRect.height, roiRect.width, CvType.CV_8UC1)
                cropBinaryMask.setTo(org.opencv.core.Scalar(0.0))
                val targetSub = cropBinaryMask.submat(Rect(0, 0, localRoiW, localRoiH))
                try {
                    targetSub.put(0, 0, binaryBytes)
                } finally {
                    targetSub.release()
                }
                return cropBinaryMask.also { cropBinaryMask = null }
            } finally {
                probRoiMat.release()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "ComicTextMaskSegmenter fallback due to inference error: ${t.message}")
            return null
        } finally {
            cropSub.release()
            resizedCrop.release()
            probSmallMat.release()
            probCropMat.release()
            cropBinaryMask?.release()
        }
    }

    private fun packTopLeftLetterboxNchw(
        scaledRgbBytes: ByteArray,
        scaledW: Int,
        scaledH: Int
    ) {
        planarInputBytes.fill(0)
        val planeG = planeSize
        val planeB = 2 * planeSize
        for (y in 0 until scaledH) {
            val rowSrc = y * scaledW * 3
            val rowDst = y * INPUT_SIZE
            for (x in 0 until scaledW) {
                val srcIdx = rowSrc + x * 3
                val dstIdx = rowDst + x
                planarInputBytes[dstIdx] = scaledRgbBytes[srcIdx]
                planarInputBytes[planeG + dstIdx] = scaledRgbBytes[srcIdx + 1]
                planarInputBytes[planeB + dstIdx] = scaledRgbBytes[srcIdx + 2]
            }
        }
        inputUint8Buffer.clear()
        inputUint8Buffer.put(planarInputBytes)
        inputUint8Buffer.position(0)
    }

    private fun runSegmentationOnnx() {
        val session = modelManager.createSession(OnnxModelManager.ModelType.COMIC_TEXT_MASK, useNnapi = false)
        val env = modelManager.ortEnvironment
        val inputName = session.inputNames.firstOrNull() ?: "image"

        var inputTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        try {
            inputTensor = OnnxTensor.createTensor(
                env,
                inputUint8Buffer,
                longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
                OnnxJavaType.UINT8
            )
            result = session.run(mapOf(inputName to inputTensor))
            val probTensor = (result.get("prob").orElse(result[0])) as OnnxTensor
            probTensor.floatBuffer.get(fullProbOutput)
        } finally {
            result?.close()
            inputTensor?.close()
        }
    }
}
