package com.yuu18id.mangatranslator.data.mask

import android.graphics.Bitmap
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Singleton
class MaskRefinement @Inject constructor() {

    companion object {
        private const val CTD_SOFT_THRESHOLD = 32.0
        private const val CTD_CORE_THRESHOLD = 68.0
        private const val CTD_STRONG_SEED_THRESHOLD = 110.0
        private const val CTD_ABSOLUTE_KEEP_THRESHOLD = 128.0
        private const val MIN_SOFT_PIXELS = 15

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

        internal fun shouldPruneBackgroundHalo(
            bgStd: Double,
            fgMean: Double,
            bgMean: Double
        ): Boolean {
            return bgStd <= 30.0 && abs(fgMean - bgMean) >= 24.0
        }

        internal fun isCleanManualStrokeExtraction(
            bgStd: Double,
            strokeRatio: Double
        ): Boolean {
            return bgStd <= 32.0 && strokeRatio in 0.02..0.68
        }
    }

    suspend fun refine(
        rawMask: Bitmap?,
        textlines: List<Quadrilateral>,
        config: InpaintConfig,
        fallbackWidth: Int = 1024,
        fallbackHeight: Int = 1024,
        sourceImage: Bitmap? = null
    ): Bitmap {
        val imgW = rawMask?.width ?: sourceImage?.width ?: fallbackWidth
        val imgH = rawMask?.height ?: sourceImage?.height ?: fallbackHeight

        if (textlines.isEmpty()) {
            return Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
        }

        val rawGray = Mat()
        val refinedMat = Mat.zeros(imgH, imgW, CvType.CV_8UC1)
        var srcGray: Mat? = null
        val zoneExpandKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
        val ringDilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
        val adaptiveKernels = mutableMapOf<Int, Mat>()

        try {
            decodeGrayscaleMat(rawMask, imgW, imgH, rawGray)
            if (sourceImage != null && !sourceImage.isRecycled && sourceImage.width == imgW && sourceImage.height == imgH) {
                srcGray = Mat()
                decodeGrayscaleMat(sourceImage, imgW, imgH, srcGray)
            }

            val maxDim = max(imgW, imgH)
            for (line in textlines) {
                if (line.pts.size < 3) continue
                val bounds = line.boundingRect()
                if (bounds.width() <= 0f || bounds.height() <= 0f) continue

                val lineThickness = if (line.isVertical) line.localWidth() else line.localHeight()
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
                val rawRoi = rawGray.submat(roiRect)
                val refinedRoi = refinedMat.submat(roiRect)
                val srcRoi = srcGray?.submat(roiRect)

                val polyTight = Mat.zeros(h, w, CvType.CV_8UC1)
                val polyZone = Mat()
                val rawInPoly = Mat()
                val softSupport = Mat()
                val roiPoints = line.pts.map { Point((it.x - x1).toDouble(), (it.y - y1).toDouble()) }
                val matOfPoint = MatOfPoint(*roiPoints.toTypedArray())
                var strokeMask: Mat? = null
                val dilatedMask = Mat()

                try {
                    Imgproc.fillPoly(polyTight, listOf(matOfPoint), Scalar(255.0))
                    Imgproc.dilate(polyTight, polyZone, zoneExpandKernel)
                    Core.bitwise_and(rawRoi, polyZone, rawInPoly)
                    Imgproc.threshold(rawInPoly, softSupport, CTD_SOFT_THRESHOLD, 255.0, Imgproc.THRESH_BINARY)

                    val softCount = Core.countNonZero(softSupport)
                    strokeMask = if (softCount > MIN_SOFT_PIXELS) {
                        buildStrokeMaskFromCtd(rawInPoly, softSupport, polyZone, srcRoi, closeKernel)
                    } else {
                        buildFallbackMask(polyTight, srcRoi, ringDilateKernel, closeKernel)
                    }

                    Imgproc.dilate(strokeMask, dilatedMask, kernel)
                    Core.bitwise_or(refinedRoi, dilatedMask, refinedRoi)
                } finally {
                    matOfPoint.release()
                    polyTight.release()
                    polyZone.release()
                    rawInPoly.release()
                    softSupport.release()
                    strokeMask?.release()
                    dilatedMask.release()
                    rawRoi.release()
                    refinedRoi.release()
                    srcRoi?.release()
                }
            }

            val refinedMaskBitmap = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(refinedMat, refinedMaskBitmap)
            return refinedMaskBitmap
        } finally {
            zoneExpandKernel.release()
            closeKernel.release()
            ringDilateKernel.release()
            adaptiveKernels.values.forEach { it.release() }
            rawGray.release()
            srcGray?.release()
            refinedMat.release()
        }
    }

    private fun decodeGrayscaleMat(bitmap: Bitmap?, imgW: Int, imgH: Int, dstGray: Mat) {
        if (bitmap != null && !bitmap.isRecycled) {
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
        } else {
            dstGray.create(imgH, imgW, CvType.CV_8UC1)
            dstGray.setTo(Scalar(0.0))
        }
    }

    private fun buildStrokeMaskFromCtd(
        rawInPoly: Mat,
        softSupport: Mat,
        polyZone: Mat,
        srcRoi: Mat?,
        closeKernel: Mat
    ): Mat {
        val ctdCore = Mat()
        val strongSeed = Mat()
        val expandedSoft = Mat()
        val bgRing = Mat()
        val diffMat = Mat()
        val fgDiffMask = Mat()
        val verifiedSoft = Mat()
        val veryStrong = Mat()
        val combined = Mat()
        val closed = Mat()
        val meanMat = MatOfDouble()
        val stdMat = MatOfDouble()

        try {
            Imgproc.threshold(rawInPoly, ctdCore, CTD_CORE_THRESHOLD, 255.0, Imgproc.THRESH_BINARY)
            val ctdCoreCount = Core.countNonZero(ctdCore)

            var usedColorVerified = false
            if (srcRoi != null && ctdCoreCount > 0) {
                Imgproc.threshold(rawInPoly, strongSeed, CTD_STRONG_SEED_THRESHOLD, 255.0, Imgproc.THRESH_BINARY)
                val seedMask = if (Core.countNonZero(strongSeed) >= 10) strongSeed else ctdCore

                Imgproc.dilate(softSupport, expandedSoft, closeKernel)
                Core.bitwise_and(expandedSoft, polyZone, expandedSoft)
                Core.subtract(expandedSoft, softSupport, bgRing)
                if (Core.countNonZero(bgRing) < 16) {
                    Core.subtract(polyZone, softSupport, bgRing)
                }

                if (Core.countNonZero(seedMask) >= 8 && Core.countNonZero(bgRing) >= 16) {
                    Core.meanStdDev(srcRoi, meanMat, stdMat, seedMask)
                    val fgMean = meanMat.toArray().firstOrNull() ?: 0.0

                    Core.meanStdDev(srcRoi, meanMat, stdMat, bgRing)
                    val bgMean = meanMat.toArray().firstOrNull() ?: 255.0
                    val bgStd = stdMat.toArray().firstOrNull() ?: 0.0

                    if (shouldPruneBackgroundHalo(bgStd, fgMean, bgMean)) {
                        val minDiff = max(18.0, abs(fgMean - bgMean) * 0.35)
                        Core.absdiff(srcRoi, Scalar(bgMean), diffMat)
                        Imgproc.threshold(diffMat, fgDiffMask, minDiff, 255.0, Imgproc.THRESH_BINARY)
                        Core.bitwise_and(softSupport, fgDiffMask, verifiedSoft)

                        Imgproc.threshold(rawInPoly, veryStrong, CTD_ABSOLUTE_KEEP_THRESHOLD, 255.0, Imgproc.THRESH_BINARY)
                        Core.bitwise_or(verifiedSoft, veryStrong, combined)

                        if (Core.countNonZero(combined) >= max(4, ctdCoreCount / 4)) {
                            usedColorVerified = true
                        }
                    }
                }
            }

            val baseMask = if (usedColorVerified) combined else ctdCore
            Imgproc.morphologyEx(baseMask, closed, Imgproc.MORPH_CLOSE, closeKernel)
            return closed.clone()
        } finally {
            ctdCore.release()
            strongSeed.release()
            expandedSoft.release()
            bgRing.release()
            diffMat.release()
            fgDiffMask.release()
            verifiedSoft.release()
            veryStrong.release()
            combined.release()
            closed.release()
            meanMat.release()
            stdMat.release()
        }
    }

    private fun buildFallbackMask(
        polyTight: Mat,
        srcRoi: Mat?,
        ringDilateKernel: Mat,
        closeKernel: Mat
    ): Mat {
        if (srcRoi == null) {
            return polyTight.clone()
        }
        val polyArea = Core.countNonZero(polyTight)
        if (polyArea <= 0) {
            return polyTight.clone()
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
                    return closed.clone()
                }
            }
            return polyTight.clone()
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
