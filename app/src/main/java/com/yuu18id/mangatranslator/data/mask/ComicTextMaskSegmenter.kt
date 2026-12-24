package com.yuu18id.mangatranslator.data.mask

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.OpenCvInitializer
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimmable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.floor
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
) : ScratchMemoryTrimmable {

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

        internal fun canReuseCachedMaskForRoi(
            cachedCropRect: Rect,
            boxBounds: RectF,
            imageWidth: Int,
            imageHeight: Int
        ): Boolean {
            if (cachedCropRect.width <= 0 || cachedCropRect.height <= 0 || imageWidth <= 0 || imageHeight <= 0) {
                return false
            }
            val needLeft = (floor(boxBounds.left.toDouble()).toInt() - 2).coerceIn(0, imageWidth - 1)
            val needTop = (floor(boxBounds.top.toDouble()).toInt() - 2).coerceIn(0, imageHeight - 1)
            val needRight = (ceil(boxBounds.right.toDouble()).toInt() + 2).coerceIn(needLeft + 1, imageWidth)
            val needBottom = (ceil(boxBounds.bottom.toDouble()).toInt() + 2).coerceIn(needTop + 1, imageHeight)

            return cachedCropRect.x <= needLeft &&
                cachedCropRect.y <= needTop &&
                (cachedCropRect.x + cachedCropRect.width) >= needRight &&
                (cachedCropRect.y + cachedCropRect.height) >= needBottom
        }
    }

    private data class CachedPageMask(
        val cropRect: Rect,
        val maskMat: Mat
    )

    private class PageMaskBucket(
        val pageRef: WeakReference<Bitmap>,
        val masks: ArrayList<CachedPageMask> = ArrayList()
    ) {
        fun releaseAll() {
            for (entry in masks) {
                runCatching { entry.maskMat.release() }
            }
            masks.clear()
        }
    }

    private val cacheLock = Any()
    private val cachedPageBuckets = ArrayList<PageMaskBucket>(2)

    private val inferenceMutex = Mutex()
    private val planeSize = INPUT_SIZE * INPUT_SIZE
    private var inputUint8Buffer: ByteBuffer? = null
    private var planarInputBytes: ByteArray? = null
    private var scaledRgbScratch = ByteArray(0)
    private var fullProbOutput: FloatArray? = null
    private var fullProbMat: Mat? = null

    private fun ensureInputUint8Buffer(): ByteBuffer {
        return inputUint8Buffer ?: ByteBuffer.allocateDirect(3 * planeSize)
            .order(ByteOrder.nativeOrder())
            .also { inputUint8Buffer = it }
    }

    private fun ensurePlanarInputBytes(): ByteArray {
        return planarInputBytes ?: ByteArray(3 * planeSize).also { planarInputBytes = it }
    }

    private fun ensureFullProbOutput(): FloatArray {
        return fullProbOutput ?: FloatArray(planeSize).also { fullProbOutput = it }
    }

    private fun pruneBucketsLocked(maxPages: Int = 2) {
        for (idx in cachedPageBuckets.size - 1 downTo 0) {
            if (cachedPageBuckets[idx].pageRef.get() == null) {
                cachedPageBuckets[idx].releaseAll()
                cachedPageBuckets.removeAt(idx)
            }
        }
        while (cachedPageBuckets.size > maxPages) {
            val evicted = cachedPageBuckets.removeAt(0)
            evicted.releaseAll()
        }
    }

    fun clearPageMaskCache(pageBitmap: Bitmap? = null) {
        synchronized(cacheLock) {
            if (pageBitmap == null) {
                for (bucket in cachedPageBuckets) {
                    bucket.releaseAll()
                }
                cachedPageBuckets.clear()
            } else {
                for (idx in cachedPageBuckets.size - 1 downTo 0) {
                    val b = cachedPageBuckets[idx]
                    val target = b.pageRef.get()
                    if (target == null || target === pageBitmap) {
                        b.releaseAll()
                        cachedPageBuckets.removeAt(idx)
                    }
                }
            }
        }
    }

    init {
        ScratchMemoryTrimRegistry.register(this)
    }

    override fun trimScratchMemory() {
        clearPageMaskCache()
        if (inferenceMutex.tryLock()) {
            try {
                inputUint8Buffer = null
                planarInputBytes = null
                scaledRgbScratch = ByteArray(0)
                fullProbOutput = null
                fullProbMat?.release()
                fullProbMat = null
            } finally {
                inferenceMutex.unlock()
            }
        }
    }

    /**
     * Segments text stroke pixels across an entire RGB crop [bitmap], returning a `CV_8UC1` binary mask
     * of identical dimensions (`0` or `255`), or `null` if the model is unavailable or finds no strokes.
     *
     * When [pageBitmap] and [cropRectInPage] are supplied, stores a cloned mask in the per-page cache so
     * [MaskRefinement] can reuse it without running `comic_text_mask.onnx` a second time.
     */
    suspend fun segmentBitmapMask(
        bitmap: Bitmap,
        pageBitmap: Bitmap? = null,
        cropRectInPage: Rect? = null
    ): Mat? {
        if (bitmap.isRecycled || bitmap.width <= 1 || bitmap.height <= 1) return null
        if (!modelManager.isModelAvailable(OnnxModelManager.ModelType.COMIC_TEXT_MASK)) {
            return null
        }
        if (!OpenCvInitializer.ensureLoaded()) return null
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
            val resultMask = segmentMaskInRoi(rgb, fullBounds, fullRect)
            if (resultMask != null && pageBitmap != null && cropRectInPage != null &&
                cropRectInPage.width == resultMask.cols() && cropRectInPage.height == resultMask.rows()
            ) {
                storeCachedMask(pageBitmap, cropRectInPage, resultMask)
            }
            resultMask
        } finally {
            rgba.release()
            rgb.release()
        }
    }

    private fun storeCachedMask(pageBitmap: Bitmap, cropRect: Rect, maskMat: Mat) {
        val cloned = maskMat.clone()
        synchronized(cacheLock) {
            pruneBucketsLocked(maxPages = 2)
            var bucket = cachedPageBuckets.firstOrNull { it.pageRef.get() === pageBitmap }
            if (bucket == null) {
                pruneBucketsLocked(maxPages = 1)
                bucket = PageMaskBucket(WeakReference(pageBitmap))
                cachedPageBuckets.add(bucket)
            }
            bucket.masks.add(CachedPageMask(Rect(cropRect.x, cropRect.y, cropRect.width, cropRect.height), cloned))
        }
    }

    fun getCachedMaskInRoi(
        pageBitmap: Bitmap?,
        boxBounds: RectF,
        roiRect: Rect,
        imageWidth: Int,
        imageHeight: Int
    ): Mat? {
        if (pageBitmap == null || roiRect.width <= 0 || roiRect.height <= 0) return null
        synchronized(cacheLock) {
            pruneBucketsLocked(maxPages = 2)
            val bucket = cachedPageBuckets.firstOrNull { it.pageRef.get() === pageBitmap } ?: return null
            val match = bucket.masks.firstOrNull { entry ->
                canReuseCachedMaskForRoi(entry.cropRect, boxBounds, imageWidth, imageHeight)
            } ?: return null

            val interLeft = max(roiRect.x, match.cropRect.x)
            val interTop = max(roiRect.y, match.cropRect.y)
            val interRight = min(roiRect.x + roiRect.width, match.cropRect.x + match.cropRect.width)
            val interBottom = min(roiRect.y + roiRect.height, match.cropRect.y + match.cropRect.height)
            val interW = interRight - interLeft
            val interH = interBottom - interTop
            if (interW <= 0 || interH <= 0) return null

            val outMask = Mat.zeros(roiRect.height, roiRect.width, CvType.CV_8UC1)
            val srcSub = match.maskMat.submat(
                Rect(interLeft - match.cropRect.x, interTop - match.cropRect.y, interW, interH)
            )
            val dstSub = outMask.submat(
                Rect(interLeft - roiRect.x, interTop - roiRect.y, interW, interH)
            )
            return try {
                srcSub.copyTo(dstSub)
                outMask
            } catch (t: Throwable) {
                outMask.release()
                null
            } finally {
                srcSub.release()
                dstSub.release()
            }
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
        if (!OpenCvInitializer.ensureLoaded()) return null

        val imgW = srcRgb.cols()
        val imgH = srcRgb.rows()
        val cropWindow = computeContextCropWindow(boxBounds, roiRect, imgW, imgH)
        if (cropWindow.width <= 1 || cropWindow.height <= 1) return null

        val letterbox = computeTopLeftLetterbox(cropWindow.width, cropWindow.height, INPUT_SIZE)
        val cropSub = srcRgb.submat(Rect(cropWindow.left, cropWindow.top, cropWindow.width, cropWindow.height))
        val resizedCrop = Mat()
        val probCropMat = Mat()
        var probSmallSub: Mat? = null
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

            inferenceMutex.withLock {
                val neededRgbBytes = letterbox.scaledWidth * letterbox.scaledHeight * 3
                if (scaledRgbScratch.size < neededRgbBytes) {
                    scaledRgbScratch = ByteArray(neededRgbBytes)
                }
                resizedCrop.get(0, 0, scaledRgbScratch)
                packTopLeftLetterboxNchw(
                    scaledRgbBytes = scaledRgbScratch,
                    scaledW = letterbox.scaledWidth,
                    scaledH = letterbox.scaledHeight
                )
                val probOut = runSegmentationOnnx()

                val baseProbMat = fullProbMat ?: Mat(INPUT_SIZE, INPUT_SIZE, CvType.CV_32FC1).also {
                    fullProbMat = it
                }
                baseProbMat.put(0, 0, probOut)
                probSmallSub = baseProbMat.submat(0, letterbox.scaledHeight, 0, letterbox.scaledWidth)
                Imgproc.resize(
                    probSmallSub!!,
                    probCropMat,
                    Size(cropWindow.width.toDouble(), cropWindow.height.toDouble()),
                    0.0,
                    0.0,
                    Imgproc.INTER_LINEAR
                )
            }

            val localRoiX = (roiRect.x - cropWindow.left).coerceIn(0, max(0, cropWindow.width - 1))
            val localRoiY = (roiRect.y - cropWindow.top).coerceIn(0, max(0, cropWindow.height - 1))
            val localRoiW = min(roiRect.width, cropWindow.width - localRoiX)
            val localRoiH = min(roiRect.height, cropWindow.height - localRoiY)
            if (localRoiW <= 0 || localRoiH <= 0) return null

            val probRoiMat = probCropMat.submat(Rect(localRoiX, localRoiY, localRoiW, localRoiH))
            val binaryRoi = Mat()
            try {
                Core.compare(probRoiMat, Scalar(DEFAULT_PROB_THRESHOLD.toDouble()), binaryRoi, Core.CMP_GT)
                if (Core.countNonZero(binaryRoi) < MIN_MASK_PIXELS) {
                    Core.compare(probRoiMat, Scalar(SOFT_FALLBACK_PROB_THRESHOLD.toDouble()), binaryRoi, Core.CMP_GT)
                    if (Core.countNonZero(binaryRoi) < MIN_MASK_PIXELS) {
                        return null
                    }
                }

                if (localRoiW == roiRect.width && localRoiH == roiRect.height) {
                    cropBinaryMask = binaryRoi.clone()
                } else {
                    cropBinaryMask = Mat.zeros(roiRect.height, roiRect.width, CvType.CV_8UC1)
                    val targetSub = cropBinaryMask!!.submat(Rect(0, 0, localRoiW, localRoiH))
                    try {
                        binaryRoi.copyTo(targetSub)
                    } finally {
                        targetSub.release()
                    }
                }
                return cropBinaryMask.also { cropBinaryMask = null }
            } finally {
                binaryRoi.release()
                probRoiMat.release()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "ComicTextMaskSegmenter fallback due to inference error: ${t.message}")
            return null
        } finally {
            cropSub.release()
            resizedCrop.release()
            probSmallSub?.release()
            probCropMat.release()
            cropBinaryMask?.release()
        }
    }

    private fun packTopLeftLetterboxNchw(
        scaledRgbBytes: ByteArray,
        scaledW: Int,
        scaledH: Int
    ) {
        val planar = ensurePlanarInputBytes()
        planar.fill(0)
        val planeG = planeSize
        val planeB = 2 * planeSize
        for (y in 0 until scaledH) {
            val rowSrc = y * scaledW * 3
            val rowDst = y * INPUT_SIZE
            for (x in 0 until scaledW) {
                val srcIdx = rowSrc + x * 3
                val dstIdx = rowDst + x
                planar[dstIdx] = scaledRgbBytes[srcIdx]
                planar[planeG + dstIdx] = scaledRgbBytes[srcIdx + 1]
                planar[planeB + dstIdx] = scaledRgbBytes[srcIdx + 2]
            }
        }
        val buf = ensureInputUint8Buffer()
        buf.clear()
        buf.put(planar)
        buf.position(0)
    }

    private fun runSegmentationOnnx(): FloatArray {
        val probOut = ensureFullProbOutput()
        val buf = ensureInputUint8Buffer()
        modelManager.acquireSession(OnnxModelManager.ModelType.COMIC_TEXT_MASK, useNnapi = false).use { sessionLease ->
            val session = sessionLease.session
            val env = modelManager.ortEnvironment
            val inputName = session.inputNames.firstOrNull() ?: "image"

            var inputTensor: OnnxTensor? = null
            var result: OrtSession.Result? = null
            try {
                inputTensor = OnnxTensor.createTensor(
                    env,
                    buf,
                    longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
                    OnnxJavaType.UINT8
                )
                result = session.run(mapOf(inputName to inputTensor))
                val probTensor = (result.get("prob").orElse(result[0])) as OnnxTensor
                probTensor.floatBuffer.get(probOut)
            } finally {
                result?.close()
                inputTensor?.close()
            }
        }
        return probOut
    }
}
