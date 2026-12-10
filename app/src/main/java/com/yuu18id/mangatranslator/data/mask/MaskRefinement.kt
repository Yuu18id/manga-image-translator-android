package com.yuu18id.mangatranslator.data.mask

import android.graphics.Bitmap
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class MaskRefinement @Inject constructor() {

    suspend fun refine(rawMask: Bitmap?, textlines: List<Quadrilateral>, config: InpaintConfig, fallbackWidth: Int = 1024, fallbackHeight: Int = 1024): Bitmap {
        val imgW = rawMask?.width ?: fallbackWidth
        val imgH = rawMask?.height ?: fallbackHeight

        if (textlines.isEmpty()) {
            return Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
        }

        val rawGray = Mat()
        val refinedMat = Mat.zeros(imgH, imgW, CvType.CV_8UC1)
        val kSize = (config.maskDilationOffset.coerceIn(3, 9)).toDouble()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(kSize, kSize))

        try {
            if (rawMask != null && !rawMask.isRecycled) {
                val rawMat = Mat()
                try {
                    Utils.bitmapToMat(rawMask, rawMat)
                    if (rawMat.channels() > 1) {
                        Imgproc.cvtColor(rawMat, rawGray, Imgproc.COLOR_RGBA2GRAY)
                    } else {
                        rawMat.copyTo(rawGray)
                    }
                } finally {
                    rawMat.release()
                }
            } else {
                rawGray.create(imgH, imgW, CvType.CV_8UC1)
                rawGray.setTo(org.opencv.core.Scalar(0.0))
            }

            // Only refine and keep masks INSIDE the detected/curated text lines
            for (line in textlines) {
                val bounds = line.boundingRect()

                // Expand window by 15% to ensure full stroke coverage
                val padX = max(6, (bounds.width() * 0.15f).toInt())
                val padY = max(6, (bounds.height() * 0.15f).toInt())

                val x1 = max(0, (bounds.left - padX).toInt())
                val y1 = max(0, (bounds.top - padY).toInt())
                val x2 = min(imgW, (bounds.right + padX).toInt())
                val y2 = min(imgH, (bounds.bottom + padY).toInt())

                val w = x2 - x1
                val h = y2 - y1
                if (w <= 0 || h <= 0) continue

                val roiRect = Rect(x1, y1, w, h)
                val rawRoi = rawGray.submat(roiRect)
                val refinedRoi = refinedMat.submat(roiRect)
                try {
                    val nonZero = Core.countNonZero(rawRoi)
                    if (nonZero > 15) {
                        val threshRoi = Mat()
                        val dilatedRoi = Mat()
                        try {
                            Imgproc.threshold(rawRoi, threshRoi, 30.0, 255.0, Imgproc.THRESH_BINARY)
                            Imgproc.dilate(threshRoi, dilatedRoi, kernel)
                            Core.bitwise_or(refinedRoi, dilatedRoi, refinedRoi)
                        } finally {
                            threshRoi.release()
                            dilatedRoi.release()
                        }
                    } else {
                        // User-added box or unsegmented text: fill general polygon and dilate edges
                        val roiPts = line.pts.map { org.opencv.core.Point((it.x - x1).toDouble(), (it.y - y1).toDouble()) }
                        val matOfPoint = org.opencv.core.MatOfPoint(*roiPts.toTypedArray())
                        val polyMask = Mat.zeros(h, w, CvType.CV_8UC1)
                        val dilatedPoly = Mat()
                        try {
                            Imgproc.fillPoly(polyMask, listOf(matOfPoint), org.opencv.core.Scalar(255.0))
                            Imgproc.dilate(polyMask, dilatedPoly, kernel)
                            Core.bitwise_or(refinedRoi, dilatedPoly, refinedRoi)
                        } finally {
                            matOfPoint.release()
                            polyMask.release()
                            dilatedPoly.release()
                        }
                    }
                } finally {
                    rawRoi.release()
                    refinedRoi.release()
                }
            }

            val refinedMaskBitmap = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(refinedMat, refinedMaskBitmap)
            return refinedMaskBitmap
        } finally {
            kernel.release()
            rawGray.release()
            refinedMat.release()
        }
    }
}
