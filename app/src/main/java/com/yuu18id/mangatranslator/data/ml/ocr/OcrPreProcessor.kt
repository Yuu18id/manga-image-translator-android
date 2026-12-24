package com.yuu18id.mangatranslator.data.ml.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.yuu18id.mangatranslator.data.ml.OpenCvInitializer
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Singleton
class OcrPreProcessor @Inject constructor() {

    internal data class BoxF(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = max(0f, right - left)
        val height: Float get() = max(0f, bottom - top)
        val area: Float get() = width * height
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    internal data class IntBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = max(0, right - left)
        val height: Int get() = max(0, bottom - top)
    }

    internal data class OverlapSplitCandidate(
        val neighborInCrop: IntBox,
        val overlapInCrop: IntBox,
        val splitVertically: Boolean,
        val neighborOnHighSide: Boolean,
        val trimCropEdge: Boolean
    )

    internal data class NeighborCropPlan(
        val cropBox: IntBox,
        val targetCoreInCrop: IntBox,
        val staticMasksInCrop: List<IntBox>,
        val overlapSplits: List<OverlapSplitCandidate>
    ) {
        val hasNeighborInteractions: Boolean
            get() = staticMasksInCrop.isNotEmpty() || overlapSplits.isNotEmpty()
    }

    companion object {
        private const val MAX_BLOCK_PAD = 24f

        internal fun buildNeighborCropPlan(
            target: BoxF,
            targetLines: List<BoxF>,
            neighborRegions: List<BoxF>,
            padX: Int,
            padY: Int,
            imageWidth: Int,
            imageHeight: Int
        ): NeighborCropPlan = OcrCropPlanner.buildNeighborCropPlan(
            target = target,
            targetLines = targetLines,
            neighborRegions = neighborRegions,
            padX = padX,
            padY = padY,
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )

        internal fun applyNeighborMasksAndTrim(
            pixels: IntArray,
            cropW: Int,
            cropH: Int,
            plan: NeighborCropPlan
        ): IntBox = OcrCropPlanner.applyNeighborMasksAndTrim(
            pixels = pixels,
            cropW = cropW,
            cropH = cropH,
            plan = plan
        )
    }

    internal data class BlockCropResult(
        val bitmap: Bitmap,
        val cropRectInPage: IntBox?,
        val isMaskCacheEligible: Boolean
    )

    private fun collectNeighborLeafBoxes(
        neighborBlocks: List<TextBlock>,
        excludeIndex: Int = -1
    ): List<BoxF> {
        if (neighborBlocks.isEmpty()) return emptyList()
        val out = ArrayList<BoxF>(neighborBlocks.size)
        for (idx in neighborBlocks.indices) {
            if (idx == excludeIndex) continue
            val nb = neighborBlocks[idx]
            if (nb.isManualBounds || nb.lines.size <= 1 || nb.lines.all { it.isBlockLevel }) {
                val r = nb.mergedBoundingBox()
                out.add(BoxF(r.left, r.top, r.right, r.bottom))
            } else {
                for (line in nb.lines) {
                    val r = line.boundingRect()
                    out.add(BoxF(r.left, r.top, r.right, r.bottom))
                }
            }
        }
        return out
    }

    private fun collectTargetLeafBoxes(block: TextBlock, mergedRect: android.graphics.RectF): List<BoxF> {
        if (block.isManualBounds || block.lines.size <= 1 || block.lines.all { it.isBlockLevel }) {
            return listOf(BoxF(mergedRect.left, mergedRect.top, mergedRect.right, mergedRect.bottom))
        }
        return block.lines.map { line ->
            val r = line.boundingRect()
            BoxF(r.left, r.top, r.right, r.bottom)
        }
    }

    private fun applyNeighborPlanToBitmap(bitmap: Bitmap, plan: NeighborCropPlan): Bitmap {
        if (!plan.hasNeighborInteractions || bitmap.width <= 2 || bitmap.height <= 2) {
            return bitmap
        }
        val w = bitmap.width
        val h = bitmap.height
        val mutable = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, true).also {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }

        val pixels = IntArray(w * h)
        mutable.getPixels(pixels, 0, w, 0, 0, w, h)
        val trimmed = applyNeighborMasksAndTrim(pixels, w, h, plan)
        mutable.setPixels(pixels, 0, w, 0, 0, w, h)

        if (trimmed.left == 0 && trimmed.top == 0 && trimmed.right == w && trimmed.bottom == h) {
            return mutable
        }

        val finalBmp = Bitmap.createBitmap(mutable, trimmed.left, trimmed.top, trimmed.width, trimmed.height)
        if (finalBmp !== mutable && !mutable.isRecycled) {
            mutable.recycle()
        }
        return finalBmp
    }

    private fun computeBlockPadding(width: Float, height: Float, estFontSize: Float): Pair<Int, Int> {
        val fontPad = (estFontSize * 0.35f).coerceAtMost(MAX_BLOCK_PAD)
        val relPadX = (width * 0.12f).coerceAtMost(MAX_BLOCK_PAD)
        val relPadY = (height * 0.10f).coerceAtMost(MAX_BLOCK_PAD)
        val targetPadX = max(6f, max(fontPad, relPadX))
        val targetPadY = max(8f, max(fontPad, relPadY))
        val padX = min(targetPadX, max(4f, width * 0.30f)).toInt()
        val padY = min(targetPadY, max(6f, height * 0.25f)).toInt()
        return padX to padY
    }

    fun cropBlock(
        image: Bitmap,
        block: TextBlock,
        neighborBlocks: List<TextBlock> = emptyList()
    ): Bitmap = cropBlockWithMeta(image, block, neighborBlocks, excludeIndex = -1).bitmap

    internal fun cropBlockWithMeta(
        image: Bitmap,
        block: TextBlock,
        allBlocks: List<TextBlock>,
        excludeIndex: Int
    ): BlockCropResult {
        if (abs(block.angle) > 1.0f) {
            val rotated = cropRotatedBlock(
                image,
                block,
                if (excludeIndex in allBlocks.indices) allBlocks.filterIndexed { idx, _ -> idx != excludeIndex } else allBlocks
            )
            return BlockCropResult(rotated, cropRectInPage = null, isMaskCacheEligible = false)
        }

        val rect = block.mergedBoundingBox()
        val estFontSize = if (block.lines.isNotEmpty()) {
            var sum = 0f
            for (line in block.lines) sum += line.estimateSingleLineThickness()
            sum / block.lines.size
        } else {
            min(rect.width(), rect.height()) / max(1, block.lines.size)
        }

        val (padX, padY) = computeBlockPadding(rect.width(), rect.height(), estFontSize)

        val targetBox = BoxF(rect.left, rect.top, rect.right, rect.bottom)
        val targetLines = collectTargetLeafBoxes(block, rect)
        val neighborBoxes = collectNeighborLeafBoxes(allBlocks, excludeIndex)

        val plan = buildNeighborCropPlan(
            target = targetBox,
            targetLines = targetLines,
            neighborRegions = neighborBoxes,
            padX = padX,
            padY = padY,
            imageWidth = image.width,
            imageHeight = image.height
        )

        val cropW = plan.cropBox.width
        val cropH = plan.cropBox.height
        if (cropW <= 2 || cropH <= 2) {
            return BlockCropResult(createWhiteEmptyCropBitmap(), cropRectInPage = null, isMaskCacheEligible = false)
        }

        if (!plan.hasNeighborInteractions) {
            val rawCrop = Bitmap.createBitmap(image, plan.cropBox.left, plan.cropBox.top, cropW, cropH)
            return BlockCropResult(
                bitmap = rawCrop,
                cropRectInPage = plan.cropBox,
                isMaskCacheEligible = true
            )
        }

        // Fast single-allocation neighbor mask & trim directly from source image pixels
        val pixels = IntArray(cropW * cropH)
        image.getPixels(pixels, 0, cropW, plan.cropBox.left, plan.cropBox.top, cropW, cropH)
        val trimmed = applyNeighborMasksAndTrim(pixels, cropW, cropH, plan)
        val offset = trimmed.top * cropW + trimmed.left
        val finalBmp = Bitmap.createBitmap(pixels, offset, cropW, trimmed.width, trimmed.height, Bitmap.Config.ARGB_8888)
        return BlockCropResult(
            bitmap = finalBmp,
            cropRectInPage = null,
            isMaskCacheEligible = false
        )
    }

    fun cropLine(image: Bitmap, quad: Quadrilateral): Bitmap {
        if (abs(quad.angle) > 1.0f) {
            return cropRotatedLine(image, quad)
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
            return createWhiteEmptyCropBitmap()
        }

        return Bitmap.createBitmap(image, minX, minY, cropW, cropH)
    }

    private fun cropRotatedBlock(
        image: Bitmap,
        block: TextBlock,
        neighborBlocks: List<TextBlock> = emptyList()
    ): Bitmap {
        val (u, v) = Quadrilateral.localAxes(block.angle)
        fun projectPts(pts: List<android.graphics.PointF>): BoxF {
            var pMinU = Float.MAX_VALUE
            var pMaxU = -Float.MAX_VALUE
            var pMinV = Float.MAX_VALUE
            var pMaxV = -Float.MAX_VALUE
            for (pt in pts) {
                val pu = pt.x * u.x + pt.y * u.y
                val pv = pt.x * v.x + pt.y * v.y
                pMinU = min(pMinU, pu)
                pMaxU = max(pMaxU, pu)
                pMinV = min(pMinV, pv)
                pMaxV = max(pMaxV, pv)
            }
            return BoxF(pMinU, pMinV, pMaxU, pMaxV)
        }

        fun boxCorners(b: android.graphics.RectF): List<android.graphics.PointF> {
            return listOf(
                android.graphics.PointF(b.left, b.top),
                android.graphics.PointF(b.right, b.top),
                android.graphics.PointF(b.right, b.bottom),
                android.graphics.PointF(b.left, b.bottom)
            )
        }

        val targetUv = if (!block.isManualBounds && block.lines.isNotEmpty()) {
            projectPts(block.lines.flatMap { it.pts })
        } else {
            val b = block.boundingBox
            val cx = b.centerX()
            val cy = b.centerY()
            val hw = b.width() * 0.5f
            val hh = b.height() * 0.5f
            projectPts(
                listOf(
                    android.graphics.PointF(cx - hw * u.x - hh * v.x, cy - hw * u.y - hh * v.y),
                    android.graphics.PointF(cx + hw * u.x - hh * v.x, cy + hw * u.y - hh * v.y),
                    android.graphics.PointF(cx + hw * u.x + hh * v.x, cy + hw * u.y + hh * v.y),
                    android.graphics.PointF(cx - hw * u.x + hh * v.x, cy - hw * u.y + hh * v.y)
                )
            )
        }

        val wLocal = max(1f, targetUv.width)
        val hLocal = max(1f, targetUv.height)
        val estFontSize = if (block.lines.isNotEmpty()) {
            block.lines.map { it.estimateSingleLineThickness() }.average().toFloat()
        } else {
            min(wLocal, hLocal) / max(1, block.lines.size)
        }

        val (padX, padY) = computeBlockPadding(wLocal, hLocal, estFontSize)
        val originU = targetUv.left - padX.toFloat()
        val originV = targetUv.top - padY.toFloat()
        val canvasW = max(1, ceil((wLocal + 2f * padX).toDouble()).toInt())
        val canvasH = max(1, ceil((hLocal + 2f * padY).toDouble()).toInt())

        fun shiftBox(b: BoxF): BoxF = BoxF(b.left - originU, b.top - originV, b.right - originU, b.bottom - originV)

        val shiftedTarget = shiftBox(targetUv)
        val shiftedLines = if (block.isManualBounds || block.lines.size <= 1 || block.lines.all { it.isBlockLevel }) {
            listOf(shiftedTarget)
        } else {
            block.lines.map { shiftBox(projectPts(it.pts)) }
        }
        val shiftedNeighbors = ArrayList<BoxF>(neighborBlocks.size)
        for (nb in neighborBlocks) {
            if (nb.isManualBounds || nb.lines.size <= 1 || nb.lines.all { it.isBlockLevel }) {
                val pts = if (nb.lines.isNotEmpty() && !nb.isManualBounds) {
                    nb.lines.flatMap { it.pts }
                } else {
                    boxCorners(nb.boundingBox)
                }
                shiftedNeighbors.add(shiftBox(projectPts(pts)))
            } else {
                for (line in nb.lines) {
                    shiftedNeighbors.add(shiftBox(projectPts(line.pts)))
                }
            }
        }

        val plan = buildNeighborCropPlan(
            target = shiftedTarget,
            targetLines = shiftedLines,
            neighborRegions = shiftedNeighbors,
            padX = padX,
            padY = padY,
            imageWidth = canvasW,
            imageHeight = canvasH
        )

        val u0 = originU + plan.cropBox.left
        val u1 = originU + plan.cropBox.right
        val v0 = originV + plan.cropBox.top
        val v1 = originV + plan.cropBox.bottom

        val outW = (u1 - u0).roundToInt()
        val outH = (v1 - v0).roundToInt()
        if (outW <= 2 || outH <= 2) {
            return createWhiteEmptyCropBitmap()
        }

        fun toWorld(coordU: Float, coordV: Float): Point {
            return Point(
                (coordU * u.x + coordV * v.x).toDouble(),
                (coordU * u.y + coordV * v.y).toDouble()
            )
        }

        val quadPts = listOf(
            toWorld(u0, v0),
            toWorld(u1, v0),
            toWorld(u1, v1),
            toWorld(u0, v1)
        )
        val warped = warpQuadToWhitePaddedBitmap(image, quadPts, outW, outH)
        if (!plan.hasNeighborInteractions) return warped

        val scaleX = warped.width.toFloat() / max(1, plan.cropBox.width).toFloat()
        val scaleY = warped.height.toFloat() / max(1, plan.cropBox.height).toFloat()
        val scaledPlan = if (abs(scaleX - 1f) < 1e-3f && abs(scaleY - 1f) < 1e-3f) {
            plan
        } else {
            fun scaleBox(b: IntBox) = IntBox(
                (b.left * scaleX).roundToInt(),
                (b.top * scaleY).roundToInt(),
                (b.right * scaleX).roundToInt(),
                (b.bottom * scaleY).roundToInt()
            )
            NeighborCropPlan(
                cropBox = IntBox(0, 0, warped.width, warped.height),
                targetCoreInCrop = scaleBox(plan.targetCoreInCrop),
                staticMasksInCrop = plan.staticMasksInCrop.map(::scaleBox),
                overlapSplits = plan.overlapSplits.map { s ->
                    s.copy(
                        neighborInCrop = scaleBox(s.neighborInCrop),
                        overlapInCrop = scaleBox(s.overlapInCrop)
                    )
                }
            )
        }
        return applyNeighborPlanToBitmap(warped, scaledPlan)
    }

    private fun cropRotatedLine(image: Bitmap, quad: Quadrilateral): Bitmap {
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
            return createWhiteEmptyCropBitmap()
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
            return createWhiteEmptyCropBitmap()
        }
        OpenCvInitializer.ensureLoaded()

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
            roiBmp?.takeIf { it !== image && !it.isRecycled }?.recycle()
            cropRoi?.release()
            srcMat?.release()
            dstMat?.release()
            transform?.release()
            rgbaMat?.release()
            warpedRgb.release()
        }
    }

    private fun createWhiteEmptyCropBitmap(): Bitmap {
        // Keep below HayaiOcrEngine's 8px minimum guard so degenerate/empty crops skip inference.
        val emptyBmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        Canvas(emptyBmp).drawColor(Color.WHITE)
        return emptyBmp
    }
}
