package com.yuu18id.mangatranslator.data.ml.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Singleton
class OcrPreProcessor @Inject constructor() {

    fun cropBlockForMangaOcr(image: Bitmap, block: TextBlock): Bitmap {
        if (abs(block.angle) > 1.0f) {
            return cropRotatedBlockForMangaOcr(image, block)
        }

        val rect = block.mergedBoundingBox()
        val estFontSize = if (block.lines.isNotEmpty()) {
            block.lines.map { min(it.boundingRect().width(), it.boundingRect().height()) }.average().toFloat()
        } else {
            min(rect.width(), rect.height()) / max(1, block.lines.size)
        }

        // Bounded font-aware padding:
        // - For standard/wide bubbles: generous padding (12-18px or ~35% font size) to prevent edge clipping.
        // - For narrow/small bubbles: bound padding to at most 30% of dimension so text doesn't shrink into a hairline in 224x224.
        val targetPadX = max(6f, max(estFontSize * 0.35f, rect.width() * 0.12f))
        val targetPadY = max(8f, max(estFontSize * 0.35f, rect.height() * 0.10f))
        val padX = min(targetPadX, max(4f, rect.width() * 0.30f)).toInt()
        val padY = min(targetPadY, max(6f, rect.height() * 0.25f)).toInt()

        val minX = max(0, rect.left.toInt() - padX)
        val minY = max(0, rect.top.toInt() - padY)
        val maxX = min(image.width, rect.right.toInt() + padX)
        val maxY = min(image.height, rect.bottom.toInt() + padY)

        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 2 || cropH <= 2) {
            return createWhiteEmptyMangaOcrBitmap()
        }

        return Bitmap.createBitmap(image, minX, minY, cropW, cropH)
    }

    fun cropForMangaOcr(image: Bitmap, quad: Quadrilateral): Bitmap {
        if (abs(quad.angle) > 1.0f) {
            return cropRotatedQuadForMangaOcr(image, quad)
        }

        val rect = quad.boundingRect()
        val isVertical = quad.isVertical || (rect.height() > rect.width())
        val fontSize = min(rect.width(), rect.height())

        // Direction-aware padding:
        // - Along text flow (Y for vertical, X for horizontal): generous padding (at least 16px or 35% font size)
        //   so edge characters and punctuation marks are never clipped.
        // - Perpendicular to flow (X for vertical, Y for horizontal): tight padding (2-4px max)
        //   so adjacent columns or lines are NEVER captured into the crop.
        val padX: Int
        val padY: Int
        if (isVertical) {
            padX = max(2, min(4, (fontSize * 0.08f).toInt()))
            padY = max(16, (fontSize * 0.35f).toInt())
        } else {
            padX = max(16, (fontSize * 0.35f).toInt())
            padY = max(2, min(4, (fontSize * 0.08f).toInt()))
        }

        val minX = max(0, rect.left.toInt() - padX)
        val minY = max(0, rect.top.toInt() - padY)
        val maxX = min(image.width, rect.right.toInt() + padX)
        val maxY = min(image.height, rect.bottom.toInt() + padY)

        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 2 || cropH <= 2) {
            return createWhiteEmptyMangaOcrBitmap()
        }

        return Bitmap.createBitmap(image, minX, minY, cropW, cropH)
    }

    private fun cropRotatedBlockForMangaOcr(image: Bitmap, block: TextBlock): Bitmap {
        val (u, v) = Quadrilateral.localAxes(block.angle)
        val cornerSource = if (block.lines.isNotEmpty()) {
            block.lines.flatMap { it.pts }
        } else {
            val b = block.boundingBox
            val cx = b.centerX()
            val cy = b.centerY()
            val hw = b.width() * 0.5f
            val hh = b.height() * 0.5f
            listOf(
                android.graphics.PointF(cx - hw * u.x - hh * v.x, cy - hw * u.y - hh * v.y),
                android.graphics.PointF(cx + hw * u.x - hh * v.x, cy + hw * u.y - hh * v.y),
                android.graphics.PointF(cx + hw * u.x + hh * v.x, cy + hw * u.y + hh * v.y),
                android.graphics.PointF(cx - hw * u.x + hh * v.x, cy - hw * u.y + hh * v.y)
            )
        }

        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (pt in cornerSource) {
            val pu = pt.x * u.x + pt.y * u.y
            val pv = pt.x * v.x + pt.y * v.y
            minU = min(minU, pu)
            maxU = max(maxU, pu)
            minV = min(minV, pv)
            maxV = max(maxV, pv)
        }

        val wLocal = max(1f, maxU - minU)
        val hLocal = max(1f, maxV - minV)
        val estFontSize = if (block.lines.isNotEmpty()) {
            block.lines.map { min(it.localWidth(), it.localHeight()) }.average().toFloat()
        } else {
            min(wLocal, hLocal) / max(1, block.lines.size)
        }

        val targetPadX = max(6f, max(estFontSize * 0.35f, wLocal * 0.12f))
        val targetPadY = max(8f, max(estFontSize * 0.35f, hLocal * 0.10f))
        val padX = min(targetPadX, max(4f, wLocal * 0.30f))
        val padY = min(targetPadY, max(6f, hLocal * 0.25f))

        fun toWorld(coordU: Float, coordV: Float): Point {
            return Point(
                (coordU * u.x + coordV * v.x).toDouble(),
                (coordU * u.y + coordV * v.y).toDouble()
            )
        }

        val u0 = minU - padX
        val u1 = maxU + padX
        val v0 = minV - padY
        val v1 = maxV + padY

        val outW = (u1 - u0).roundToInt()
        val outH = (v1 - v0).roundToInt()
        if (outW <= 2 || outH <= 2) {
            return createWhiteEmptyMangaOcrBitmap()
        }

        val quadPts = listOf(
            toWorld(u0, v0),
            toWorld(u1, v0),
            toWorld(u1, v1),
            toWorld(u0, v1)
        )
        return warpQuadToWhitePaddedBitmap(image, quadPts, outW, outH)
    }

    private fun cropRotatedQuadForMangaOcr(image: Bitmap, quad: Quadrilateral): Bitmap {
        val pts = quad.pts
        val (fallbackU, fallbackV) = Quadrilateral.localAxes(quad.angle)
        val uxRaw = pts[1].x - pts[0].x
        val uyRaw = pts[1].y - pts[0].y
        val uLen = hypot(uxRaw.toDouble(), uyRaw.toDouble()).toFloat()
        val u = if (uLen > 1e-3f) android.graphics.PointF(uxRaw / uLen, uyRaw / uLen) else fallbackU

        val vxRaw = pts[3].x - pts[0].x
        val vyRaw = pts[3].y - pts[0].y
        val vLen = hypot(vxRaw.toDouble(), vyRaw.toDouble()).toFloat()
        val v = if (vLen > 1e-3f) android.graphics.PointF(vxRaw / vLen, vyRaw / vLen) else fallbackV

        val wLocal = max(1f, quad.localWidth())
        val hLocal = max(1f, quad.localHeight())
        val isVertical = quad.isVertical || (hLocal > wLocal)
        val fontSize = min(wLocal, hLocal)

        val padU: Float
        val padV: Float
        if (isVertical) {
            padU = max(2, min(4, (fontSize * 0.08f).toInt())).toFloat()
            padV = max(16, (fontSize * 0.35f).toInt()).toFloat()
        } else {
            padU = max(16, (fontSize * 0.35f).toInt()).toFloat()
            padV = max(2, min(4, (fontSize * 0.08f).toInt())).toFloat()
        }

        val outW = (wLocal + 2f * padU).roundToInt()
        val outH = (hLocal + 2f * padV).roundToInt()
        if (outW <= 2 || outH <= 2) {
            return createWhiteEmptyMangaOcrBitmap()
        }

        val p0 = Point((pts[0].x - u.x * padU - v.x * padV).toDouble(), (pts[0].y - u.y * padU - v.y * padV).toDouble())
        val p1 = Point((pts[1].x + u.x * padU - v.x * padV).toDouble(), (pts[1].y + u.y * padU - v.y * padV).toDouble())
        val p2 = Point((pts[2].x + u.x * padU + v.x * padV).toDouble(), (pts[2].y + u.y * padU + v.y * padV).toDouble())
        val p3 = Point((pts[3].x - u.x * padU + v.x * padV).toDouble(), (pts[3].y - u.y * padU + v.y * padV).toDouble())

        return warpQuadToWhitePaddedBitmap(image, listOf(p0, p1, p2, p3), outW, outH)
    }

    private fun warpQuadToWhitePaddedBitmap(
        image: Bitmap,
        quadPts: List<Point>,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap {
        val maxSide = 1536
        val downscale = if (max(targetWidth, targetHeight) > maxSide) {
            maxSide.toFloat() / max(targetWidth, targetHeight)
        } else 1f
        val outW = max(1, (targetWidth * downscale).roundToInt())
        val outH = max(1, (targetHeight * downscale).roundToInt())

        val minX = max(0, quadPts.minOf { it.x }.toInt())
        val minY = max(0, quadPts.minOf { it.y }.toInt())
        val maxX = min(image.width, quadPts.maxOf { it.x }.toInt() + 1)
        val maxY = min(image.height, quadPts.maxOf { it.y }.toInt() + 1)
        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 0 || cropH <= 0) {
            return createWhiteEmptyMangaOcrBitmap()
        }

        var roiBmp: Bitmap? = null
        var cropRoi: Mat? = null
        var srcMat: MatOfPoint2f? = null
        var dstMat: MatOfPoint2f? = null
        var transform: Mat? = null
        val warpedRgb = Mat()
        var rgbaMat: Mat? = null

        try {
            roiBmp = Bitmap.createBitmap(image, minX, minY, cropW, cropH)
            cropRoi = Mat().also {
                Utils.bitmapToMat(roiBmp, it)
                Imgproc.cvtColor(it, it, Imgproc.COLOR_RGBA2RGB)
            }

            val srcPoints = arrayOf(
                Point(quadPts[0].x - minX, quadPts[0].y - minY),
                Point(quadPts[1].x - minX, quadPts[1].y - minY),
                Point(quadPts[2].x - minX, quadPts[2].y - minY),
                Point(quadPts[3].x - minX, quadPts[3].y - minY)
            )
            val dstPoints = arrayOf(
                Point(0.0, 0.0),
                Point((outW - 1).toDouble(), 0.0),
                Point((outW - 1).toDouble(), (outH - 1).toDouble()),
                Point(0.0, (outH - 1).toDouble())
            )
            srcMat = MatOfPoint2f(*srcPoints)
            dstMat = MatOfPoint2f(*dstPoints)
            transform = Imgproc.getPerspectiveTransform(srcMat, dstMat)

            val interpolation = if (cropW > outW || cropH > outH) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR
            Imgproc.warpPerspective(
                cropRoi,
                warpedRgb,
                transform,
                Size(outW.toDouble(), outH.toDouble()),
                interpolation,
                Core.BORDER_CONSTANT,
                Scalar(255.0, 255.0, 255.0)
            )

            val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            rgbaMat = Mat()
            Imgproc.cvtColor(warpedRgb, rgbaMat, Imgproc.COLOR_RGB2RGBA)
            Utils.matToBitmap(rgbaMat, outBmp)
            return outBmp
        } finally {
            roiBmp?.takeIf { !it.isRecycled }?.recycle()
            cropRoi?.release()
            srcMat?.release()
            dstMat?.release()
            transform?.release()
            rgbaMat?.release()
            warpedRgb.release()
        }
    }

    private fun createWhiteEmptyMangaOcrBitmap(): Bitmap {
        val emptyBmp = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
        Canvas(emptyBmp).drawColor(Color.WHITE)
        return emptyBmp
    }

    fun cropTextRegion(
        image: Bitmap,
        quad: Quadrilateral,
        textHeight: Int = 48,
        forceVertical: Boolean? = null,
        sharedRgbMat: Mat? = null
    ): Bitmap {
        val (pts, naturalIsVertical) = if (abs(quad.angle) > 0.01f) {
            Pair(quad.pts, quad.isVertical)
        } else {
            Quadrilateral.sortPnts(quad.pts)
        }
        val isVertical = forceVertical ?: quad.isVertical.takeIf { it || abs(quad.angle) > 0.01f } ?: naturalIsVertical

        val p1x = (pts[0].x + pts[1].x) / 2.0
        val p1y = (pts[0].y + pts[1].y) / 2.0
        val p2x = (pts[2].x + pts[3].x) / 2.0
        val p2y = (pts[2].y + pts[3].y) / 2.0
        val p3x = (pts[1].x + pts[2].x) / 2.0
        val p3y = (pts[1].y + pts[2].y) / 2.0
        val p4x = (pts[3].x + pts[0].x) / 2.0
        val p4y = (pts[3].y + pts[0].y) / 2.0

        val vNorm = hypot(p2x - p1x, p2y - p1y)
        val hNorm = hypot(p3x - p4x, p3y - p4y)
        if (vNorm <= 1.0 || hNorm <= 1.0) {
            return Bitmap.createBitmap(textHeight, textHeight, Bitmap.Config.ARGB_8888)
        }

        val ratio = vNorm / hNorm

        val maxAllowedLength = 1024
        val targetW: Int
        val targetH: Int
        if (!isVertical) {
            targetH = max(textHeight, 2)
            targetW = max((textHeight / ratio).roundToInt(), 2).coerceAtMost(maxAllowedLength)
        } else {
            targetW = max(textHeight, 2)
            targetH = max((textHeight * ratio).roundToInt(), 2).coerceAtMost(maxAllowedLength)
        }

        val minX = max(0, pts.minOf { it.x }.toInt())
        val minY = max(0, pts.minOf { it.y }.toInt())
        val maxX = min(image.width, pts.maxOf { it.x }.toInt() + 1)
        val maxY = min(image.height, pts.maxOf { it.y }.toInt() + 1)

        val cropW = maxX - minX
        val cropH = maxY - minY
        if (cropW <= 0 || cropH <= 0) {
            return Bitmap.createBitmap(textHeight, textHeight, Bitmap.Config.ARGB_8888)
        }

        val srcPoints = arrayOf(
            Point((pts[0].x - minX).toDouble(), (pts[0].y - minY).toDouble()),
            Point((pts[1].x - minX).toDouble(), (pts[1].y - minY).toDouble()),
            Point((pts[2].x - minX).toDouble(), (pts[2].y - minY).toDouble()),
            Point((pts[3].x - minX).toDouble(), (pts[3].y - minY).toDouble())
        )

        val dstPoints = arrayOf(
            Point(0.0, 0.0),
            Point((targetW - 1).toDouble(), 0.0),
            Point((targetW - 1).toDouble(), (targetH - 1).toDouble()),
            Point(0.0, (targetH - 1).toDouble())
        )

        var roiBmp: Bitmap? = null
        var cropRoi: Mat? = null
        var srcMat: MatOfPoint2f? = null
        var dstMat: MatOfPoint2f? = null
        var transform: Mat? = null
        var regionMat = Mat()
        var blurred: Mat? = null
        var rgbaMat: Mat? = null

        try {
            cropRoi = if (sharedRgbMat != null) {
                sharedRgbMat.submat(Rect(minX, minY, cropW, cropH))
            } else {
                // Convert only the cropped bounding ROI when no shared page Mat was provided
                roiBmp = Bitmap.createBitmap(image, minX, minY, cropW, cropH)
                Mat().also {
                    Utils.bitmapToMat(roiBmp, it)
                    Imgproc.cvtColor(it, it, Imgproc.COLOR_RGBA2RGB)
                }
            }

            srcMat = MatOfPoint2f(*srcPoints)
            dstMat = MatOfPoint2f(*dstPoints)
            transform = Imgproc.getPerspectiveTransform(srcMat, dstMat)

            val isDownsampling = cropW > targetW || cropH > targetH
            val interpolation = if (isDownsampling) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR

            Imgproc.warpPerspective(cropRoi, regionMat, transform, Size(targetW.toDouble(), targetH.toDouble()), interpolation)

            if (isVertical) {
                val rotatedMat = Mat()
                Core.rotate(regionMat, rotatedMat, Core.ROTATE_90_COUNTERCLOCKWISE)
                regionMat.release()
                regionMat = rotatedMat
            }

            // Mild unsharp mask to crispen fine kanji strokes at 48px height
            blurred = Mat()
            Imgproc.GaussianBlur(regionMat, blurred, Size(0.0, 0.0), 1.0)
            Core.addWeighted(regionMat, 1.2, blurred, -0.2, 0.0, regionMat)

            val outBmp = Bitmap.createBitmap(regionMat.cols(), regionMat.rows(), Bitmap.Config.ARGB_8888)
            rgbaMat = Mat()
            Imgproc.cvtColor(regionMat, rgbaMat, Imgproc.COLOR_RGB2RGBA)
            Utils.matToBitmap(rgbaMat, outBmp)
            return outBmp
        } finally {
            roiBmp?.takeIf { !it.isRecycled }?.recycle()
            cropRoi?.release()
            srcMat?.release()
            dstMat?.release()
            transform?.release()
            blurred?.release()
            rgbaMat?.release()
            regionMat.release()
        }
    }
    
    fun batchCrops(crops: List<Bitmap>): Pair<FloatArray, IntArray> {
        if (crops.isEmpty()) return Pair(FloatArray(0), IntArray(0))
        val maxWidth = crops.maxOf { it.width }.coerceAtMost(1024)
        val paddedMaxWidth = (((maxWidth + 3) / 4) * 4).coerceAtLeast(32)
        val batchSize = crops.size
        val tensor = FloatArray(batchSize * 3 * 48 * paddedMaxWidth)
        tensor.fill(-1.0f) // Fill with -1.0f matching Python np.zeros(..., dtype=np.uint8) normalized via (0 - 127.5) / 127.5 = -1.0f
        val widths = IntArray(batchSize)
        
        for (i in 0 until batchSize) {
            val bmp = crops[i]
            val w = bmp.width
            val h = bmp.height
            widths[i] = w
            
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            
            val targetH = minOf(h, 48)
            for (y in 0 until targetH) {
                for (x in 0 until w) {
                    val color = pixels[y * w + x]
                    val r = ((color shr 16) and 0xFF)
                    val g = ((color shr 8) and 0xFF)
                    val b = (color and 0xFF)
                    
                    val rf = (r - 127.5f) / 127.5f
                    val gf = (g - 127.5f) / 127.5f
                    val bf = (b - 127.5f) / 127.5f
                    
                    val baseIdx = i * (3 * 48 * paddedMaxWidth) + y * paddedMaxWidth + x
                    tensor[baseIdx] = rf
                    tensor[baseIdx + 48 * paddedMaxWidth] = gf
                    tensor[baseIdx + 2 * 48 * paddedMaxWidth] = bf
                }
            }
        }
        
        return Pair(tensor, widths)
    }
}
