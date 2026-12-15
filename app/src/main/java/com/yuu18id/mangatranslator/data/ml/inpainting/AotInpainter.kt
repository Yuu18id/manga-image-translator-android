package com.yuu18id.mangatranslator.data.ml.inpainting

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import kotlinx.coroutines.Dispatchers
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AotInpainter @Inject constructor(
    private val onnxModelManager: OnnxModelManager
) : Inpainter {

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

    companion object {
        private const val MASK_PIXEL_THRESHOLD = 16
        internal const val MIN_AOT_DIM = 72
        private const val DEFAULT_MAX_CROP_DIM = 512
        private const val MAX_CLUSTER_CORE_DIM = 420
        private const val CLUSTER_MERGE_GAP_PX = 24
        private const val MAX_PATCH_COUNT = 12
        private const val FULL_PAGE_FALLBACK_MAX_DIM = 768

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

    @Suppress("UNCHECKED_CAST")
    override suspend fun inpaint(image: Bitmap, mask: Bitmap, config: InpaintConfig): Bitmap = withContext(Dispatchers.Default) {
        val origW = image.width
        val origH = image.height
        if (origW <= 0 || origH <= 0) {
            return@withContext image.copy(Bitmap.Config.ARGB_8888, false)
        }

        val origRgbMat = Mat()
        val resultRgbMat = Mat()
        val maskMat = Mat()
        val maskGray = Mat()
        val binaryMask = Mat()

        try {
            Utils.bitmapToMat(image, origRgbMat)
            Imgproc.cvtColor(origRgbMat, origRgbMat, Imgproc.COLOR_RGBA2RGB)
            origRgbMat.copyTo(resultRgbMat)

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

            if (Core.countNonZero(binaryMask) == 0) {
                return@withContext image.copy(Bitmap.Config.ARGB_8888, false)
            }

            val clusters = extractMaskClusters(binaryMask, origW, origH)
            val env = onnxModelManager.ortEnvironment
            var cachedSession: OrtSession? = null
            fun getOrOpenSession(): OrtSession {
                return cachedSession ?: onnxModelManager
                    .createSession(OnnxModelManager.ModelType.AOT_INPAINTER, useNnapi = false)
                    .also { cachedSession = it }
            }

            if (clusters.isEmpty()) {
                val targetMaxDim = max(config.inpaintingSize, FULL_PAGE_FALLBACK_MAX_DIM).coerceIn(512, 1024)
                val fullBounds = PixelBounds(0, 0, origW, origH)
                inpaintPatchWithAot(
                    session = getOrOpenSession(),
                    env = env,
                    srcImage = image,
                    binaryMask = binaryMask,
                    coreBounds = fullBounds,
                    contextBounds = fullBounds,
                    maxDim = targetMaxDim,
                    resultRgbMat = resultRgbMat
                )
            } else {
                val pendingAotPatches = mutableListOf<Pair<PixelBounds, PixelBounds>>()
                for (coreBounds in clusters) {
                    val contextBounds = computeContextRect(coreBounds, origW, origH)
                    val filledSolid = tryFillSolidBackground(
                        origRgbMat = origRgbMat,
                        binaryMask = binaryMask,
                        coreBounds = coreBounds,
                        contextBounds = contextBounds,
                        resultRgbMat = resultRgbMat
                    )
                    if (!filledSolid) {
                        pendingAotPatches.add(coreBounds to contextBounds)
                    }
                }

                if (pendingAotPatches.isNotEmpty()) {
                    val singleHugePatch = pendingAotPatches.size == 1 &&
                        pendingAotPatches.first().first.area > origW.toLong() * origH.toLong() * 70L / 100L
                    if (pendingAotPatches.size > MAX_PATCH_COUNT || singleHugePatch) {
                        // Erase remaining non-solid mask pixels in one high-res pass
                        val remainingMask = buildMaskFromClusters(
                            binaryMask = binaryMask,
                            clusters = pendingAotPatches.map { it.first },
                            imgW = origW,
                            imgH = origH
                        )
                        try {
                            val targetMaxDim = max(config.inpaintingSize, FULL_PAGE_FALLBACK_MAX_DIM).coerceIn(512, 1024)
                            val fullBounds = PixelBounds(0, 0, origW, origH)
                            inpaintPatchWithAot(
                                session = getOrOpenSession(),
                                env = env,
                                srcImage = image,
                                binaryMask = remainingMask,
                                coreBounds = fullBounds,
                                contextBounds = fullBounds,
                                maxDim = targetMaxDim,
                                resultRgbMat = resultRgbMat
                            )
                        } finally {
                            remainingMask.release()
                        }
                    } else {
                        val maxCropDim = max(config.inpaintingSize, DEFAULT_MAX_CROP_DIM).coerceIn(256, 1024)
                        for ((coreBounds, contextBounds) in pendingAotPatches) {
                            inpaintPatchWithAot(
                                session = getOrOpenSession(),
                                env = env,
                                srcImage = image,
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

            val finalBitmap = Bitmap.createBitmap(origW, origH, Bitmap.Config.ARGB_8888)
            val resultRgba = Mat()
            try {
                Imgproc.cvtColor(resultRgbMat, resultRgba, Imgproc.COLOR_RGB2RGBA)
                Utils.matToBitmap(resultRgba, finalBitmap)
            } finally {
                resultRgba.release()
            }
            return@withContext finalBitmap
        } finally {
            origRgbMat.release()
            resultRgbMat.release()
            maskMat.release()
            maskGray.release()
            binaryMask.release()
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
                try {
                    val r = Imgproc.boundingRect(contour)
                    val left = r.x.coerceIn(0, imgW)
                    val top = r.y.coerceIn(0, imgH)
                    val right = (r.x + r.width).coerceIn(0, imgW)
                    val bottom = (r.y + r.height).coerceIn(0, imgH)
                    if (right > left && bottom > top) PixelBounds(left, top, right, bottom) else null
                } finally {
                    contour.release()
                }
            }
            return mergeOverlappingBoxes(rawBoxes)
        } finally {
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
        resultRgbMat: Mat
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

        val ringKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
        val dilatedCore = Mat()
        val ringMask = Mat()
        val notCtxMask = Mat()
        val meanMat = MatOfDouble()
        val stdMat = MatOfDouble()
        val inTolMask = Mat()
        val inTolRing = Mat()
        val resultCoreSub = resultRgbMat.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))

        try {
            coreMaskSub.copyTo(coreSubDst)
            Imgproc.dilate(coreOnlyMaskInCtx, dilatedCore, ringKernel)
            Core.bitwise_not(ctxMask, notCtxMask)
            Core.bitwise_and(dilatedCore, notCtxMask, ringMask)

            val ringCount = Core.countNonZero(ringMask)
            if (ringCount < 24) return false

            Core.meanStdDev(ctxImg, meanMat, stdMat, ringMask)
            val stdArr = stdMat.toArray()
            val meanArr = meanMat.toArray()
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
            Core.inRange(ctxImg, lower, upper, inTolMask)
            Core.bitwise_and(inTolMask, ringMask, inTolRing)
            val inTolRatio = Core.countNonZero(inTolRing).toDouble() / ringCount.toDouble()
            if (inTolRatio < 0.98) return false

            val fillScalar = Scalar(
                meanArr[0].roundToInt().coerceIn(0, 255).toDouble(),
                meanArr[1].roundToInt().coerceIn(0, 255).toDouble(),
                meanArr[2].roundToInt().coerceIn(0, 255).toDouble()
            )
            resultCoreSub.setTo(fillScalar, coreMaskSub)
            return true
        } finally {
            ringKernel.release()
            coreSubDst.release()
            coreOnlyMaskInCtx.release()
            coreMaskSub.release()
            dilatedCore.release()
            ringMask.release()
            notCtxMask.release()
            meanMat.release()
            stdMat.release()
            inTolMask.release()
            inTolRing.release()
            resultCoreSub.release()
            ctxImg.release()
            ctxMask.release()
        }
    }

    private fun inpaintPatchWithAot(
        session: OrtSession,
        env: OrtEnvironment,
        srcImage: Bitmap,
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

        val ctxImage = if (contextBounds.left == 0 && contextBounds.top == 0 && ctxW == srcImage.width && ctxH == srcImage.height) {
            srcImage
        } else {
            Bitmap.createBitmap(srcImage, contextBounds.left, contextBounds.top, ctxW, ctxH)
        }

        val ctxMaskRect = Rect(contextBounds.left, contextBounds.top, ctxW, ctxH)
        val ctxMaskMat = binaryMask.submat(ctxMaskRect)
        val ctxMaskBitmap = Bitmap.createBitmap(ctxW, ctxH, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(ctxMaskMat, ctxMaskBitmap)

        val scaledImage = if (scaledW == ctxW && scaledH == ctxH) {
            ctxImage
        } else {
            Bitmap.createScaledBitmap(ctxImage, scaledW, scaledH, true)
        }
        val scaledMask = if (scaledW == ctxW && scaledH == ctxH) {
            ctxMaskBitmap
        } else {
            Bitmap.createScaledBitmap(ctxMaskBitmap, scaledW, scaledH, true)
        }

        val paddedImage = Bitmap.createBitmap(inferW, inferH, Bitmap.Config.ARGB_8888)
        val paddedMask = Bitmap.createBitmap(inferW, inferH, Bitmap.Config.ARGB_8888)

        // Replicate edge pixels across any padding margins via CLAMP shader instead of black
        // zero-padding so AOT convolutions near right/bottom edges don't bleed dark borders.
        val clampPaint = Paint().apply {
            shader = BitmapShader(scaledImage, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(paddedImage).drawRect(0f, 0f, inferW.toFloat(), inferH.toFloat(), clampPaint)
        Canvas(paddedMask).drawBitmap(scaledMask, 0f, 0f, null)

        var inputTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        var inpaintedFull: Bitmap? = null
        var inpaintedCropped: Bitmap? = null
        var inpaintedCtxSize: Bitmap? = null

        val outRgbaMat = Mat()
        val outRgbMat = Mat()
        val coreMaskSub = binaryMask.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))
        val resultCoreSub = resultRgbMat.submat(Rect(coreBounds.left, coreBounds.top, coreBounds.width, coreBounds.height))
        var outCoreSub: Mat? = null

        try {
            inputTensor = prepareInputTensor(paddedImage, paddedMask, env)
            val inputName = session.inputNames.iterator().next()
            result = session.run(mapOf(inputName to inputTensor))

            val outputTensor = result.get(0) as OnnxTensor
            val floatBuffer = outputTensor.floatBuffer
            val outputFloatArray = FloatArray(floatBuffer.remaining())
            floatBuffer.get(outputFloatArray)

            inpaintedFull = denormalizeOutput(outputFloatArray, inferW, inferH)
            inpaintedCropped = if (scaledW == inferW && scaledH == inferH) {
                inpaintedFull
            } else {
                Bitmap.createBitmap(inpaintedFull, 0, 0, scaledW, scaledH)
            }
            inpaintedCtxSize = if (scaledW == ctxW && scaledH == ctxH) {
                inpaintedCropped
            } else {
                Bitmap.createScaledBitmap(inpaintedCropped, ctxW, ctxH, true)
            }

            Utils.bitmapToMat(inpaintedCtxSize, outRgbaMat)
            Imgproc.cvtColor(outRgbaMat, outRgbMat, Imgproc.COLOR_RGBA2RGB)

            val localCoreRect = Rect(
                coreBounds.left - contextBounds.left,
                coreBounds.top - contextBounds.top,
                coreBounds.width,
                coreBounds.height
            )
            outCoreSub = outRgbMat.submat(localCoreRect)
            outCoreSub.copyTo(resultCoreSub, coreMaskSub)
        } finally {
            outCoreSub?.release()
            outRgbaMat.release()
            outRgbMat.release()
            coreMaskSub.release()
            resultCoreSub.release()
            ctxMaskMat.release()
            if (ctxImage !== srcImage) ctxImage.recycle()
            if (scaledImage !== ctxImage) scaledImage.recycle()
            if (scaledMask !== ctxMaskBitmap) scaledMask.recycle()
            ctxMaskBitmap.recycle()
            paddedImage.recycle()
            paddedMask.recycle()
            if (inpaintedCtxSize != null && inpaintedCtxSize !== inpaintedCropped && inpaintedCtxSize !== inpaintedFull) {
                inpaintedCtxSize.recycle()
            }
            if (inpaintedCropped != null && inpaintedCropped !== inpaintedFull) {
                inpaintedCropped.recycle()
            }
            inpaintedFull?.recycle()
            inputTensor?.close()
            result?.close()
        }
    }

    private fun prepareInputTensor(image: Bitmap, mask: Bitmap, env: OrtEnvironment): OnnxTensor {
        val w = image.width
        val h = image.height
        val totalPixels = w * h
        val byteBuffer = ByteBuffer.allocateDirect(1 * 4 * h * w * 4)
            .order(ByteOrder.nativeOrder())
        val floatBuffer = byteBuffer.asFloatBuffer()

        val imagePixels = IntArray(totalPixels)
        image.getPixels(imagePixels, 0, w, 0, 0, w, h)

        val maskPixels = IntArray(totalPixels)
        mask.getPixels(maskPixels, 0, w, 0, 0, w, h)

        val inv127 = 1.0f / 127.5f
        val tensorData = FloatArray(4 * totalPixels)
        val planeR = totalPixels
        val planeG = 2 * totalPixels
        val planeB = 3 * totalPixels

        // Single pass filling Channel 0 (Mask) + Channels 1..3 (Normalized RGB * (1 - Mask))
        for (i in 0 until totalPixels) {
            if (isMaskedInputPixel(maskPixels[i])) {
                tensorData[i] = 1.0f
                tensorData[planeR + i] = 0.0f
                tensorData[planeG + i] = 0.0f
                tensorData[planeB + i] = 0.0f
            } else {
                val pixel = imagePixels[i]
                tensorData[i] = 0.0f
                tensorData[planeR + i] = (((pixel shr 16) and 0xFF) * inv127) - 1.0f
                tensorData[planeG + i] = (((pixel shr 8) and 0xFF) * inv127) - 1.0f
                tensorData[planeB + i] = ((pixel and 0xFF) * inv127) - 1.0f
            }
        }

        floatBuffer.put(tensorData)
        floatBuffer.position(0)
        return OnnxTensor.createTensor(env, floatBuffer, longArrayOf(1, 4, h.toLong(), w.toLong()))
    }

    private fun denormalizeOutput(floatArray: FloatArray, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val totalPixels = w * h
        val pixels = IntArray(totalPixels)

        val planeG = totalPixels
        val planeB = 2 * totalPixels
        for (i in 0 until totalPixels) {
            val r = ((floatArray[i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val g = ((floatArray[planeG + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)
            val b = ((floatArray[planeB + i] + 1.0f) * 127.5f).toInt().coerceIn(0, 255)

            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        return bitmap
    }
}
