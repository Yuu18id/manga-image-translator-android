package com.yuu18id.mangatranslator.data.ml.inpainting

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.OpenCvInitializer
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimmable
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AotInpainter @Inject constructor(
    private val onnxModelManager: OnnxModelManager
) : Inpainter, ScratchMemoryTrimmable {

    internal data class PixelBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
        val area: Long get() = width.toLong() * height.toLong()
    }

    private class AotWorkspace {
        var rgbBytes: ByteArray = ByteArray(0)
        var maskBytes: ByteArray = ByteArray(0)
        var tensorData: FloatArray = FloatArray(0)
        var inputFloatBuffer: FloatBuffer? = null
        var outputFloats: FloatArray = FloatArray(0)
        var outRgbBytes: ByteArray = ByteArray(0)

        fun ensureRgbBytes(size: Int): ByteArray =
            if (rgbBytes.size >= size) rgbBytes else ByteArray(size).also { rgbBytes = it }

        fun ensureMaskBytes(size: Int): ByteArray =
            if (maskBytes.size >= size) maskBytes else ByteArray(size).also { maskBytes = it }

        fun ensureTensorData(size: Int): FloatArray =
            if (tensorData.size >= size) tensorData else FloatArray(size).also { tensorData = it }

        fun ensureInputFloatBuffer(size: Int): FloatBuffer {
            val existing = inputFloatBuffer
            if (existing != null && existing.capacity() >= size) return existing
            return ByteBuffer.allocateDirect(size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also { inputFloatBuffer = it }
        }

        fun ensureOutputFloats(size: Int): FloatArray =
            if (outputFloats.size >= size) outputFloats else FloatArray(size).also { outputFloats = it }

        fun ensureOutRgbBytes(size: Int): ByteArray =
            if (outRgbBytes.size >= size) outRgbBytes else ByteArray(size).also { outRgbBytes = it }

        fun clear() {
            rgbBytes = ByteArray(0)
            maskBytes = ByteArray(0)
            tensorData = FloatArray(0)
            inputFloatBuffer = null
            outputFloats = FloatArray(0)
            outRgbBytes = ByteArray(0)
        }
    }

    private class SolidFillScratch {
        val ringKernel: Mat = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
        val dilatedCore = Mat()
        val ringMask = Mat()
        val notCtxMask = Mat()
        val meanMat = MatOfDouble()
        val stdMat = MatOfDouble()
        val inTolMask = Mat()
        val inTolRing = Mat()

        fun release() {
            ringKernel.release()
            dilatedCore.release()
            ringMask.release()
            notCtxMask.release()
            meanMat.release()
            stdMat.release()
            inTolMask.release()
            inTolRing.release()
        }
    }

    private val inpaintMutex = Mutex()
    private val workspace = AotWorkspace()

    init {
        ScratchMemoryTrimRegistry.register(this)
    }

    override fun trimScratchMemory() {
        if (inpaintMutex.tryLock()) {
            try {
                workspace.clear()
            } finally {
                inpaintMutex.unlock()
            }
        }
    }

    companion object {
        private const val MASK_PIXEL_THRESHOLD = 16
        internal const val MIN_AOT_DIM = 72
        private const val DEFAULT_MAX_CROP_DIM = 512
        private const val MAX_CLUSTER_CORE_DIM = 420
        private const val CLUSTER_MERGE_GAP_PX = 24
        private const val MAX_PATCH_COUNT = 12
        private const val FULL_PAGE_FALLBACK_MAX_DIM = 768
        private val NORM_LUT = FloatArray(256) { it * (1.0f / 127.5f) - 1.0f }

        /**
         * Treats anti-aliased bilinear-downscaled mask pixels (>= 16) as masked so subtle
         * glyph edges are erased instead of leaving halftone outlines after inpainting.
         */
        internal fun isMaskedInputPixel(pixel: Int): Boolean = (pixel and 0xFF) >= MASK_PIXEL_THRESHOLD

        internal fun alignToMultipleOf8(value: Int, minVal: Int = MIN_AOT_DIM): Int {
            val clamped = value.coerceAtLeast(minVal)
            return ((clamped + 7) / 8) * 8
        }

        internal fun mergeOverlappingBoxes(
            boxes: List<PixelBounds>,
            mergeGapPx: Int = CLUSTER_MERGE_GAP_PX,
            maxClusterDim: Int = MAX_CLUSTER_CORE_DIM
        ): List<PixelBounds> {
            if (boxes.size <= 1) return boxes

            val pending = boxes.toMutableList()
            var mergedAny = true
            while (mergedAny) {
                mergedAny = false
                var i = 0
                while (i < pending.size) {
                    var current = pending[i]
                    var j = i + 1
                    while (j < pending.size) {
                        val other = pending[j]
                        val overlapsOrNear =
                            current.left - mergeGapPx <= other.right &&
                                current.right + mergeGapPx >= other.left &&
                                current.top - mergeGapPx <= other.bottom &&
                                current.bottom + mergeGapPx >= other.top

                        if (overlapsOrNear) {
                            val union = PixelBounds(
                                left = min(current.left, other.left),
                                top = min(current.top, other.top),
                                right = max(current.right, other.right),
                                bottom = max(current.bottom, other.bottom)
                            )
                            if (union.width <= maxClusterDim && union.height <= maxClusterDim) {
                                current = union
                                pending[i] = current
                                pending.removeAt(j)
                                mergedAny = true
                                continue
                            }
                        }
                        j++
                    }
                    i++
                }
            }
            return pending
        }

        internal fun computeContextRect(core: PixelBounds, imgW: Int, imgH: Int): PixelBounds {
            val pad = max(32, (max(core.width, core.height) * 0.30f).toInt().coerceAtMost(80))
            return PixelBounds(
                left = (core.left - pad).coerceAtLeast(0),
                top = (core.top - pad).coerceAtLeast(0),
                right = (core.right + pad).coerceAtMost(imgW),
                bottom = (core.bottom + pad).coerceAtMost(imgH)
            )
        }
    }

    override suspend fun inpaint(image: Bitmap, mask: Bitmap, config: InpaintConfig): Bitmap = withContext(Dispatchers.Default) {
        val origW = image.width
        val origH = image.height
        if (origW <= 0 || origH <= 0) {
            return@withContext image.copy(Bitmap.Config.ARGB_8888, false)
        }
        OpenCvInitializer.ensureLoaded()

        val maskMat = Mat()
        val maskGray = Mat()
        val binaryMask = Mat()
        try {
            Utils.bitmapToMat(mask, maskMat)
            if (maskMat.channels() > 1) {
                Imgproc.cvtColor(maskMat, maskGray, Imgproc.COLOR_RGBA2GRAY)
            } else {
                maskMat.copyTo(maskGray)
            }
            if (maskGray.cols() != origW || maskGray.rows() != origH) {
                Imgproc.resize(maskGray, maskGray, Size(origW.toDouble(), origH.toDouble()))
            }
            Imgproc.threshold(
                maskGray,
                binaryMask,
                (MASK_PIXEL_THRESHOLD - 1).toDouble(),
                255.0,
                Imgproc.THRESH_BINARY
            )
            inpaintInternal(image, binaryMask, config)
        } finally {
            maskMat.release()
            maskGray.release()
            binaryMask.release()
        }
    }

    /**
     * Direct `CV_8UC1` binary mask entry point used by [TranslateImageUseCase], skipping the
     * intermediate full-page `ARGB_8888` Bitmap allocation and RGBA-to-Gray conversion.
     */
    suspend fun inpaintWithMat(image: Bitmap, binaryMask: Mat, config: InpaintConfig): Bitmap = withContext(Dispatchers.Default) {
        val origW = image.width
        val origH = image.height
        if (origW <= 0 || origH <= 0 || binaryMask.empty()) {
            return@withContext image.copy(Bitmap.Config.ARGB_8888, false)
        }
        OpenCvInitializer.ensureLoaded()
        if (binaryMask.cols() != origW || binaryMask.rows() != origH) {
            val resizedMask = Mat()
            try {
                Imgproc.resize(binaryMask, resizedMask, Size(origW.toDouble(), origH.toDouble()), 0.0, 0.0, Imgproc.INTER_NEAREST)
                inpaintInternal(image, resizedMask, config)
            } finally {
                resizedMask.release()
            }
        } else {
            inpaintInternal(image, binaryMask, config)
        }
    }

    private suspend fun inpaintInternal(image: Bitmap, binaryMask: Mat, config: InpaintConfig): Bitmap {
        val origW = image.width
        val origH = image.height

        if (Core.countNonZero(binaryMask) == 0) {
            return image.copy(Bitmap.Config.ARGB_8888, false)
        }

        var origRgbMat: Mat? = null
        var resultRgbMat: Mat? = null
        var solidScratch: SolidFillScratch? = null

        try {
            origRgbMat = Mat()
            resultRgbMat = Mat()
            solidScratch = SolidFillScratch()
            Utils.bitmapToMat(image, origRgbMat)
            if (origRgbMat.channels() == 1) {
                Imgproc.cvtColor(origRgbMat, origRgbMat, Imgproc.COLOR_GRAY2RGB)
            } else {
                Imgproc.cvtColor(origRgbMat, origRgbMat, Imgproc.COLOR_RGBA2RGB)
            }
            origRgbMat.copyTo(resultRgbMat)

            val clusters = extractMaskClusters(binaryMask, origW, origH)
            val env = onnxModelManager.ortEnvironment
            var cachedLease: OnnxModelManager.SessionLease? = null
            fun getOrOpenSession(): OrtSession {
                return (cachedLease ?: onnxModelManager
                    .acquireSession(OnnxModelManager.ModelType.AOT_INPAINTER, useNnapi = false)
                    .also { cachedLease = it })
                    .session
            }

            try {
                if (clusters.isEmpty()) {
                    val targetMaxDim = max(config.inpaintingSize, FULL_PAGE_FALLBACK_MAX_DIM).coerceIn(512, 1024)
                    val fullBounds = PixelBounds(0, 0, origW, origH)
                    inpaintMutex.withLock {
                        inpaintPatchWithAot(
                            session = getOrOpenSession(),
                            env = env,
                            origRgbMat = origRgbMat,
                            binaryMask = binaryMask,
                            coreBounds = fullBounds,
                            contextBounds = fullBounds,
                            maxDim = targetMaxDim,
                            resultRgbMat = resultRgbMat
                        )
                    }
                } else {
                    val pendingAotPatches = mutableListOf<Pair<PixelBounds, PixelBounds>>()
                    for (coreBounds in clusters) {
                        currentCoroutineContext().ensureActive()
                        val contextBounds = computeContextRect(coreBounds, origW, origH)
                        val filledSolid = tryFillSolidBackground(
                            origRgbMat = origRgbMat,
                            binaryMask = binaryMask,
                            coreBounds = coreBounds,
                            contextBounds = contextBounds,
                            resultRgbMat = resultRgbMat,
                            scratch = solidScratch
                        )
                        if (!filledSolid) {
                            pendingAotPatches.add(coreBounds to contextBounds)
                        }
                    }

                    if (pendingAotPatches.isNotEmpty()) {
                        val singleHugePatch = pendingAotPatches.size == 1 &&
                            pendingAotPatches.first().first.area > origW.toLong() * origH.toLong() * 70L / 100L
                        if (pendingAotPatches.size > MAX_PATCH_COUNT || singleHugePatch) {
                            val remainingMask = buildMaskFromClusters(
                                binaryMask = binaryMask,
                                clusters = pendingAotPatches.map { it.first },
                                imgW = origW,
                                imgH = origH
                            )
                            try {
                                val targetMaxDim = max(config.inpaintingSize, FULL_PAGE_FALLBACK_MAX_DIM).coerceIn(512, 1024)
                                val fullBounds = PixelBounds(0, 0, origW, origH)
                                inpaintMutex.withLock {
                                    inpaintPatchWithAot(
                                        session = getOrOpenSession(),
                                        env = env,
                                        origRgbMat = origRgbMat,
                                        binaryMask = remainingMask,
                                        coreBounds = fullBounds,
                                        contextBounds = fullBounds,
                                        maxDim = targetMaxDim,
                                        resultRgbMat = resultRgbMat
                                    )
                                }
                            } finally {
                                remainingMask.release()
                            }
                        } else {
                            val maxCropDim = max(config.inpaintingSize, DEFAULT_MAX_CROP_DIM).coerceIn(256, 1024)
                            inpaintMutex.withLock {
                                for ((coreBounds, contextBounds) in pendingAotPatches) {
                                    currentCoroutineContext().ensureActive()
                                    inpaintPatchWithAot(
                                        session = getOrOpenSession(),
                                        env = env,
                                        origRgbMat = origRgbMat,
                                        binaryMask = binaryMask,
                                        coreBounds = coreBounds,
                                        contextBounds = contextBounds,
                                        maxDim = maxCropDim,
                                        resultRgbMat = resultRgbMat
                                    )
                                }
                            }
                        }
                    }
                }

                val finalBitmap = Bitmap.createBitmap(origW, origH, Bitmap.Config.ARGB_8888)
                val resultRgba = Mat()
                try {
                    Imgproc.cvtColor(resultRgbMat, resultRgba, Imgproc.COLOR_RGB2RGBA)
                    Utils.matToBitmap(resultRgba, finalBitmap)
                } catch (t: Throwable) {
                    if (!finalBitmap.isRecycled) finalBitmap.recycle()
                    throw t
                } finally {
                    resultRgba.release()
                }
                return finalBitmap
            } finally {
                cachedLease?.close()
            }
        } finally {
            solidScratch?.release()
            origRgbMat?.release()
            resultRgbMat?.release()
        }
    }

    private fun extractMaskClusters(binaryMask: Mat, imgW: Int, imgH: Int): List<PixelBounds> {
        val groupKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(13.0, 13.0))
        val grouped = Mat()
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Imgproc.dilate(binaryMask, grouped, groupKernel)
            Imgproc.findContours(grouped, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            val rawBoxes = contours.mapNotNull { contour ->
                val r = Imgproc.boundingRect(contour)
                val left = r.x.coerceIn(0, imgW)
                val top = r.y.coerceIn(0, imgH)
                val right = (r.x + r.width).coerceIn(0, imgW)
                val bottom = (r.y + r.height).coerceIn(0, imgH)
                if (right > left && bottom > top) PixelBounds(left, top, right, bottom) else null
            }
            return mergeOverlappingBoxes(rawBoxes)
        } finally {
            contours.forEach { it.release() }
            groupKernel.release()
            grouped.release()
            hierarchy.release()
        }
    }

    private fun buildMaskFromClusters(
        binaryMask: Mat,
        clusters: List<PixelBounds>,
        imgW: Int,
        imgH: Int
    ): Mat {
        val outMask = Mat.zeros(imgH, imgW, CvType.CV_8UC1)
        for (bounds in clusters) {
            val rect = Rect(bounds.left, bounds.top, bounds.width, bounds.height)
            val srcSub = binaryMask.submat(rect)
            val dstSub = outMask.submat(rect)
            try {
                Core.bitwise_or(dstSub, srcSub, dstSub)
            } finally {
                srcSub.release()
                dstSub.release()
            }
        }
        return outMask
    }

    private fun tryFillSolidBackground(
        origRgbMat: Mat,
        binaryMask: Mat,
        coreBounds: PixelBounds,
        contextBounds: PixelBounds,
        resultRgbMat: Mat,
        scratch: SolidFillScratch
    ): Boolean {
        val ctxRect = Rect(contextBounds.left, contextBounds.top, contextBounds.width, contextBounds.height)
        val ctxImg = origRgbMat.submat(ctxRect)
        val ctxMask = binaryMask.submat(ctxRect)

        val localCoreX = coreBounds.left - contextBounds.left
        val localCoreY = coreBounds.top - contextBounds.top
        val localCoreRect = Rect(localCoreX, localCoreY, coreBounds.width, coreBounds.height)
        val coreOnlyMaskInCtx = Mat.zeros(contextBounds.height, contextBounds.width, CvType.CV_8UC1)
        val coreSubDst = coreOnlyMaskInCtx.submat(localCoreRect)
        val coreMaskSub = binaryMask.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))
        val resultCoreSub = resultRgbMat.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))

        try {
            coreMaskSub.copyTo(coreSubDst)
            Imgproc.dilate(coreOnlyMaskInCtx, scratch.dilatedCore, scratch.ringKernel)
            Core.bitwise_not(ctxMask, scratch.notCtxMask)
            Core.bitwise_and(scratch.dilatedCore, scratch.notCtxMask, scratch.ringMask)

            val ringCount = Core.countNonZero(scratch.ringMask)
            if (ringCount < 24) return false

            Core.meanStdDev(ctxImg, scratch.meanMat, scratch.stdMat, scratch.ringMask)
            val stdArr = scratch.stdMat.toArray()
            val meanArr = scratch.meanMat.toArray()
            if (stdArr.size < 3 || meanArr.size < 3) return false

            val maxStd = max(stdArr[0], max(stdArr[1], stdArr[2]))
            if (maxStd > 4.5) return false

            val lower = Scalar(
                (meanArr[0] - 16.0).coerceAtLeast(0.0),
                (meanArr[1] - 16.0).coerceAtLeast(0.0),
                (meanArr[2] - 16.0).coerceAtLeast(0.0)
            )
            val upper = Scalar(
                (meanArr[0] + 16.0).coerceAtMost(255.0),
                (meanArr[1] + 16.0).coerceAtMost(255.0),
                (meanArr[2] + 16.0).coerceAtMost(255.0)
            )
            Core.inRange(ctxImg, lower, upper, scratch.inTolMask)
            Core.bitwise_and(scratch.inTolMask, scratch.ringMask, scratch.inTolRing)
            val inTolRatio = Core.countNonZero(scratch.inTolRing).toDouble() / ringCount.toDouble()
            if (inTolRatio < 0.98) return false

            val fillScalar = Scalar(
                meanArr[0].roundToInt().coerceIn(0, 255).toDouble(),
                meanArr[1].roundToInt().coerceIn(0, 255).toDouble(),
                meanArr[2].roundToInt().coerceIn(0, 255).toDouble()
            )
            resultCoreSub.setTo(fillScalar, coreMaskSub)
            return true
        } finally {
            coreSubDst.release()
            coreOnlyMaskInCtx.release()
            coreMaskSub.release()
            resultCoreSub.release()
            ctxImg.release()
            ctxMask.release()
        }
    }

    private fun inpaintPatchWithAot(
        session: OrtSession,
        env: OrtEnvironment,
        origRgbMat: Mat,
        binaryMask: Mat,
        coreBounds: PixelBounds,
        contextBounds: PixelBounds,
        maxDim: Int,
        resultRgbMat: Mat
    ) {
        val ctxW = contextBounds.width
        val ctxH = contextBounds.height
        if (ctxW <= 0 || ctxH <= 0) return

        val scale = min(1.0f, maxDim.toFloat() / max(ctxW, ctxH).toFloat())
        val scaledW = (ctxW * scale).roundToInt().coerceIn(1, maxDim)
        val scaledH = (ctxH * scale).roundToInt().coerceIn(1, maxDim)
        val inferW = alignToMultipleOf8(scaledW, MIN_AOT_DIM)
        val inferH = alignToMultipleOf8(scaledH, MIN_AOT_DIM)

        val ctxRect = Rect(contextBounds.left, contextBounds.top, ctxW, ctxH)
        val ctxImgSub = origRgbMat.submat(ctxRect)
        val ctxMaskSub = binaryMask.submat(ctxRect)
        val scaledImgMat = Mat()
        val scaledMaskMat = Mat()
        val paddedImgMat = Mat()
        val paddedMaskMat = Mat()
        val outInferMat = Mat(inferH, inferW, CvType.CV_8UC3)
        var outScaledSub: Mat? = null
        val outCtxMat = Mat()
        var outCoreSub: Mat? = null

        val coreMaskSub = binaryMask.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))
        val resultCoreSub = resultRgbMat.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))

        var inputTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null

        try {
            val needResize = (scaledW != ctxW || scaledH != ctxH)
            if (needResize) {
                val imgInterp = if (scaledW < ctxW || scaledH < ctxH) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
                Imgproc.resize(ctxImgSub, scaledImgMat, Size(scaledW.toDouble(), scaledH.toDouble()), 0.0, 0.0, imgInterp)
                Imgproc.resize(ctxMaskSub, scaledMaskMat, Size(scaledW.toDouble(), scaledH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            } else {
                ctxImgSub.copyTo(scaledImgMat)
                ctxMaskSub.copyTo(scaledMaskMat)
            }

            val padRight = inferW - scaledW
            val padBottom = inferH - scaledH
            if (padRight > 0 || padBottom > 0) {
                Core.copyMakeBorder(scaledImgMat, paddedImgMat, 0, padBottom, 0, padRight, Core.BORDER_REPLICATE)
                Core.copyMakeBorder(scaledMaskMat, paddedMaskMat, 0, padBottom, 0, padRight, Core.BORDER_CONSTANT, Scalar(0.0))
            } else {
                scaledImgMat.copyTo(paddedImgMat)
                scaledMaskMat.copyTo(paddedMaskMat)
            }

            inputTensor = prepareInputTensorFromMats(paddedImgMat, paddedMaskMat, inferW, inferH, env)
            val inputName = session.inputNames.iterator().next()
            result = session.run(mapOf(inputName to inputTensor))

            val outputTensor = result.get(0) as OnnxTensor
            val floatBuffer = outputTensor.floatBuffer
            val outCount = floatBuffer.remaining()
            val outputFloatArray = workspace.ensureOutputFloats(outCount)
            floatBuffer.get(outputFloatArray, 0, outCount)

            val outRgbBytes = workspace.ensureOutRgbBytes(inferW * inferH * 3)
            denormalizeOutputToRgbBytes(outputFloatArray, inferW, inferH, outRgbBytes)
            outInferMat.put(0, 0, outRgbBytes)

            outScaledSub = if (scaledW == inferW && scaledH == inferH) {
                outInferMat.submat(0, inferH, 0, inferW)
            } else {
                outInferMat.submat(0, scaledH, 0, scaledW)
            }

            if (needResize) {
                Imgproc.resize(outScaledSub!!, outCtxMat, Size(ctxW.toDouble(), ctxH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
            } else {
                outScaledSub!!.copyTo(outCtxMat)
            }

            val localCoreRect = Rect(
                coreBounds.left - contextBounds.left,
                coreBounds.top - contextBounds.top,
                coreBounds.width,
                coreBounds.height
            )
            outCoreSub = outCtxMat.submat(localCoreRect)
            outCoreSub!!.copyTo(resultCoreSub, coreMaskSub)
        } finally {
            outCoreSub?.release()
            outCtxMat.release()
            outScaledSub?.release()
            outInferMat.release()
            paddedImgMat.release()
            paddedMaskMat.release()
            scaledImgMat.release()
            scaledMaskMat.release()
            ctxImgSub.release()
            ctxMaskSub.release()
            coreMaskSub.release()
            resultCoreSub.release()
            inputTensor?.close()
            result?.close()
        }
    }

    private fun prepareInputTensorFromMats(
        paddedRgb: Mat,
        paddedMask: Mat,
        w: Int,
        h: Int,
        env: OrtEnvironment
    ): OnnxTensor {
        val totalPixels = w * h
        val rgbLen = totalPixels * 3
        val rgbBytes = workspace.ensureRgbBytes(rgbLen)
        val maskBytes = workspace.ensureMaskBytes(totalPixels)
        paddedRgb.get(0, 0, rgbBytes)
        paddedMask.get(0, 0, maskBytes)

        val tensorLen = 4 * totalPixels
        val tensorData = workspace.ensureTensorData(tensorLen)
        val floatBuffer = workspace.ensureInputFloatBuffer(tensorLen)

        val lut = NORM_LUT
        val planeR = totalPixels
        val planeG = 2 * totalPixels
        val planeB = 3 * totalPixels

        for (i in 0 until totalPixels) {
            if ((maskBytes[i].toInt() and 0xFF) >= MASK_PIXEL_THRESHOLD) {
                tensorData[i] = 1.0f
                tensorData[planeR + i] = 0.0f
                tensorData[planeG + i] = 0.0f
                tensorData[planeB + i] = 0.0f
            } else {
                val base = i * 3
                tensorData[i] = 0.0f
                tensorData[planeR + i] = lut[rgbBytes[base].toInt() and 0xFF]
                tensorData[planeG + i] = lut[rgbBytes[base + 1].toInt() and 0xFF]
                tensorData[planeB + i] = lut[rgbBytes[base + 2].toInt() and 0xFF]
            }
        }

        floatBuffer.clear()
        floatBuffer.put(tensorData, 0, tensorLen)
        floatBuffer.flip()
        return OnnxTensor.createTensor(env, floatBuffer, longArrayOf(1, 4, h.toLong(), w.toLong()))
    }

    private fun denormalizeOutputToRgbBytes(
        floatArray: FloatArray,
        w: Int,
        h: Int,
        outRgbBytes: ByteArray
    ) {
        val totalPixels = w * h
        val planeG = totalPixels
        val planeB = 2 * totalPixels
        for (i in 0 until totalPixels) {
            val r = ((floatArray[i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val g = ((floatArray[planeG + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val b = ((floatArray[planeB + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val base = i * 3
            outRgbBytes[base] = r.toByte()
            outRgbBytes[base + 1] = g.toByte()
            outRgbBytes[base + 2] = b.toByte()
        }
    }
}
