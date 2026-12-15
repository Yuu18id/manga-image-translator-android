package com.yuu18id.mangatranslator.data.mask

import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class MaskRefinement @Inject constructor(
    private val roiMaskSegmenter: ComicTextMaskSegmenter
) {

    companion object {
        private const val TAG = "MangaTranslator"

        internal fun computeAdaptiveKernelSize(
            lineThicknessPx: Float,
            imageMaxDim: Int,
            dilationOffset: Int
        ): Int {
            val safeThickness = lineThicknessPx.coerceAtLeast(1f)
            val baseSize = when {
                safeThickness <= 22f -> 3
                safeThickness <= 44f -> 5
                safeThickness <= 78f -> 7
                else -> 9
            }
            val resScale = (imageMaxDim.coerceAtLeast(1) / 1024f).coerceIn(1.0f, 1.8f)
            val scaled = if (resScale >= 1.5f && baseSize < 9) baseSize + 2 else baseSize
            val maxAllowed = if (dilationOffset in 3..9) dilationOffset else 9
            val clamped = scaled.coerceIn(3, maxAllowed)
            return if (clamped % 2 == 0) clamped + 1 else clamped
        }

        internal fun isCleanManualStrokeExtraction(
            bgStd: Double,
            strokeRatio: Double
        ): Boolean {
            return bgStd <= 24.0 && strokeRatio in 0.02..0.68
        }
    }

    suspend fun refine(
        textlines: List<Quadrilateral>,
        config: InpaintConfig,
        fallbackWidth: Int = 1024,
        fallbackHeight: Int = 1024,
        sourceImage: Bitmap? = null
    ): Bitmap {
        val imgW = sourceImage?.width ?: fallbackWidth
        val imgH = sourceImage?.height ?: fallbackHeight

        if (textlines.isEmpty()) {
            return Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
        }

        val refinedMat = Mat.zeros(imgH, imgW, CvType.CV_8UC1)
        var srcGray: Mat? = null
        var srcRgb: Mat? = null
        var lazySegmentCount = 0
        var cleanFallbackCount = 0
        val zoneExpandKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
        val ringDilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
        val adaptiveKernels = mutableMapOf<Int, Mat>()

        fun getOrDecodeSrcRgb(): Mat? {
            if (srcRgb != null) return srcRgb
            if (sourceImage == null || sourceImage.isRecycled || sourceImage.width != imgW || sourceImage.height != imgH) {
                return null
            }
            val rgba = Mat()
            val rgb = Mat()
            return try {
                Utils.bitmapToMat(sourceImage, rgba)
                if (rgba.channels() == 1) {
                    Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_GRAY2RGB)
                } else {
                    Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
                }
                srcRgb = rgb
                rgb
            } catch (t: Throwable) {
                rgb.release()
                null
            } finally {
                rgba.release()
            }
        }

        try {
            if (sourceImage != null && !sourceImage.isRecycled && sourceImage.width == imgW && sourceImage.height == imgH) {
                srcGray = Mat()
                decodeGrayscaleMat(sourceImage, srcGray)
            }

            val maxDim = max(imgW, imgH)
            for (line in textlines) {
                if (line.pts.size < 3) continue
                val bounds = line.boundingRect()
                if (bounds.width() <= 0f || bounds.height() <= 0f) continue

                val lineThickness = line.estimateSingleLineThickness()
                val kernelSize = computeAdaptiveKernelSize(lineThickness, maxDim, config.maskDilationOffset)
                val kernel = adaptiveKernels.getOrPut(kernelSize) {
                    Imgproc.getStructuringElement(
                        Imgproc.MORPH_ELLIPSE,
                        Size(kernelSize.toDouble(), kernelSize.toDouble())
                    )
                }

                val pad = max(8, kernelSize * 2)
                val x1 = max(0, (bounds.left - pad).toInt())
                val y1 = max(0, (bounds.top - pad).toInt())
                val x2 = min(imgW, (bounds.right + pad).toInt())
                val y2 = min(imgH, (bounds.bottom + pad).toInt())
                val w = x2 - x1
                val h = y2 - y1
                if (w <= 0 || h <= 0) continue

                val roiRect = Rect(x1, y1, w, h)
                val refinedRoi = refinedMat.submat(roiRect)
                val srcRoi = srcGray?.submat(roiRect)

                val polyTight = Mat.zeros(h, w, CvType.CV_8UC1)
                val polyZone = Mat()
                val roiPoints = line.pts.map { Point((it.x - x1).toDouble(), (it.y - y1).toDouble()) }
                val matOfPoint = MatOfPoint(*roiPoints.toTypedArray())
                var strokeMask: Mat? = null
                val dilatedMask = Mat()

                try {
                    Imgproc.fillPoly(polyTight, listOf(matOfPoint), Scalar(255.0))
                    Imgproc.dilate(polyTight, polyZone, zoneExpandKernel)

                    val fastCleanMask = extractCleanUniformStrokeMask(polyTight, srcRoi, ringDilateKernel, closeKernel)
                    strokeMask = if (fastCleanMask != null) {
                        cleanFallbackCount++
                        fastCleanMask
                    } else {
                        val neuralMask = getOrDecodeSrcRgb()?.let { rgbMat ->
                            segmentWithLazyRoiModel(
                                srcRgb = rgbMat,
                                bounds = bounds,
                                roiRect = roiRect,
                                polyZone = polyZone,
                                closeKernel = closeKernel
                            )
                        }
                        if (neuralMask != null) {
                            lazySegmentCount++
                            neuralMask
                        } else {
                            polyTight.clone()
                        }
                    }

                    Imgproc.dilate(strokeMask, dilatedMask, kernel)
                    Core.bitwise_or(refinedRoi, dilatedMask, refinedRoi)
                } finally {
                    matOfPoint.release()
                    polyTight.release()
                    polyZone.release()
                    strokeMask?.release()
                    dilatedMask.release()
                    refinedRoi.release()
                    srcRoi?.release()
                }
            }

            if (cleanFallbackCount > 0 || lazySegmentCount > 0) {
                Log.i(TAG, "   MaskRefinement summary: cleanUniform=$cleanFallbackCount, comicTextMaskRoi=$lazySegmentCount")
            }

            val refinedMaskBitmap = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(refinedMat, refinedMaskBitmap)
            return refinedMaskBitmap
        } finally {
            zoneExpandKernel.release()
            closeKernel.release()
            ringDilateKernel.release()
            adaptiveKernels.values.forEach { it.release() }
            srcGray?.release()
            srcRgb?.release()
            refinedMat.release()
        }
    }

    private fun decodeGrayscaleMat(bitmap: Bitmap, dstGray: Mat) {
        val tmpMat = Mat()
        try {
            Utils.bitmapToMat(bitmap, tmpMat)
            if (tmpMat.channels() > 1) {
                Imgproc.cvtColor(tmpMat, dstGray, Imgproc.COLOR_RGBA2GRAY)
            } else {
                tmpMat.copyTo(dstGray)
            }
        } finally {
            tmpMat.release()
        }
    }

    private suspend fun segmentWithLazyRoiModel(
        srcRgb: Mat,
        bounds: RectF,
        roiRect: Rect,
        polyZone: Mat,
        closeKernel: Mat
    ): Mat? {
        val rawNeural = roiMaskSegmenter.segmentMaskInRoi(srcRgb, bounds, roiRect) ?: return null
        val clipped = Mat()
        val closed = Mat()
        return try {
            Core.bitwise_and(rawNeural, polyZone, clipped)
            if (Core.countNonZero(clipped) < 4) {
                null
            } else {
                Imgproc.morphologyEx(clipped, closed, Imgproc.MORPH_CLOSE, closeKernel)
                closed.clone()
            }
        } finally {
            rawNeural.release()
            clipped.release()
            closed.release()
        }
    }

    private fun extractCleanUniformStrokeMask(
        polyTight: Mat,
        srcRoi: Mat?,
        ringDilateKernel: Mat,
        closeKernel: Mat
    ): Mat? {
        if (srcRoi == null) {
            return null
        }
        val polyArea = Core.countNonZero(polyTight)
        if (polyArea <= 0) {
            return null
        }

        val dilatedPoly = Mat()
        val outerRing = Mat()
        val diffMat = Mat()
        val strokeMat = Mat()
        val strokeInBox = Mat()
        val closed = Mat()
        val meanMat = MatOfDouble()
        val stdMat = MatOfDouble()

        try {
            Imgproc.dilate(polyTight, dilatedPoly, ringDilateKernel)
            Core.subtract(dilatedPoly, polyTight, outerRing)
            if (Core.countNonZero(outerRing) >= 16) {
                Core.meanStdDev(srcRoi, meanMat, stdMat, outerRing)
                val bgMean = meanMat.toArray().firstOrNull() ?: 255.0
                val bgStd = stdMat.toArray().firstOrNull() ?: 0.0

                Core.absdiff(srcRoi, Scalar(bgMean), diffMat)
                Imgproc.threshold(diffMat, strokeMat, max(28.0, bgStd * 2.2), 255.0, Imgproc.THRESH_BINARY)
                Core.bitwise_and(strokeMat, polyTight, strokeInBox)

                val strokeRatio = Core.countNonZero(strokeInBox).toDouble() / polyArea.toDouble()
                if (isCleanManualStrokeExtraction(bgStd, strokeRatio)) {
                    Imgproc.morphologyEx(strokeInBox, closed, Imgproc.MORPH_CLOSE, closeKernel)
                    if (Core.countNonZero(closed) > 0) {
                        return closed.clone()
                    }
                }
            }
            return null
        } finally {
            dilatedPoly.release()
            outerRing.release()
            diffMat.release()
            strokeMat.release()
            strokeInBox.release()
            closed.release()
            meanMat.release()
            stdMat.release()
        }
    }
}
