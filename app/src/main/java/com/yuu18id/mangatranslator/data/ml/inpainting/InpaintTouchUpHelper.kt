package com.yuu18id.mangatranslator.data.ml.inpainting

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class InpaintOperation {
    AI_CLEAN,
    RESTORE_ORIGINAL
}

enum class InpaintTextOverlayMode {
    DIMMED,
    HIDDEN,
    FULL
}

data class MaskPoint(
    val x: Float,
    val y: Float
)

data class MaskBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

data class StagedMaskStroke(
    val points: List<MaskPoint>,
    val radiusPx: Float,
    val isEraser: Boolean
)

data class InpaintPatchHistoryEntry(
    val dirtyRect: MaskBounds,
    val patchBitmap: Bitmap
)

data class PatchApplyResult(
    val updatedBitmap: Bitmap,
    val dirtyRect: MaskBounds,
    val beforePatch: Bitmap
)

/**
 * Pure geometry, mask rasterization, feathered patch compositing, and patch-undo helpers
 * for interactive brush touch-up inside the Render Editor.
 */
object InpaintTouchUpHelper {

    private const val FEATHER_MARGIN_PX = 3
    private const val FEATHER_PASSES = 2
    private const val AOT_STROKE_DILATION_PX = 2.0f
    private const val MIN_CONTEXT_PAD_PX = 96
    private const val MAX_CONTEXT_PAD_PX = 140
    const val MAX_PATCH_HISTORY_STEPS = 10

    /**
     * Computes the conservative image-space bounding box enclosing all non-eraser strokes.
     * Returns `null` when no painting strokes exist.
     */
    fun computeDirtyStrokeBounds(
        strokes: List<StagedMaskStroke>,
        imageWidth: Int,
        imageHeight: Int,
        extraPaddingPx: Int = 6
    ): MaskBounds? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (stroke in strokes) {
            if (stroke.isEraser || stroke.points.isEmpty()) continue
            val radius = stroke.radiusPx
            if (!radius.isFinite()) continue
            val r = radius.coerceAtLeast(1f) + extraPaddingPx
            for (pt in stroke.points) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                minX = min(minX, pt.x - r)
                minY = min(minY, pt.y - r)
                maxX = max(maxX, pt.x + r)
                maxY = max(maxY, pt.y + r)
            }
        }
        if (!minX.isFinite()) return null

        val l = floor(minX.toDouble()).toInt().coerceIn(0, imageWidth - 1)
        val t = floor(minY.toDouble()).toInt().coerceIn(0, imageHeight - 1)
        val r = ceil(maxX.toDouble()).toInt().coerceIn(l + 1, imageWidth)
        val b = ceil(maxY.toDouble()).toInt().coerceIn(t + 1, imageHeight)
        return MaskBounds(l, t, r, b)
    }

    /**
     * Expands [dirtyRect] with generous surrounding context so AOT-GAN sees clean texture
     * without allocating or inferring over an entire high-resolution manga page.
     */
    fun computeContextRoiBounds(dirtyRect: MaskBounds, imageWidth: Int, imageHeight: Int): MaskBounds {
        val majorDim = max(dirtyRect.width, dirtyRect.height)
        val pad = max(MIN_CONTEXT_PAD_PX, (majorDim * 0.45f).roundToInt().coerceAtMost(MAX_CONTEXT_PAD_PX))
        return MaskBounds(
            (dirtyRect.left - pad).coerceAtLeast(0),
            (dirtyRect.top - pad).coerceAtLeast(0),
            (dirtyRect.right + pad).coerceAtMost(imageWidth),
            (dirtyRect.bottom + pad).coerceAtMost(imageHeight)
        )
    }

    /**
     * Tightens [alpha] (`0..255` over `width x height`) to the minimal rectangle covering all
     * non-zero pixels plus [padPx] margin, or `null` if all pixels are zero.
     */
    internal fun tightenNonZeroBounds(
        alpha: IntArray,
        width: Int,
        height: Int,
        padPx: Int = FEATHER_MARGIN_PX
    ): MaskBounds? {
        if (width <= 0 || height <= 0 || alpha.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (alpha[row + x] > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null

        return MaskBounds(
            (minX - padPx).coerceAtLeast(0),
            (minY - padPx).coerceAtLeast(0),
            (maxX + 1 + padPx).coerceAtMost(width),
            (maxY + 1 + padPx).coerceAtMost(height)
        )
    }

    /**
     * Separable `[1, 2, 1] / 4` smoothing over an alpha array (`0..255`). Leaves deep opaque stroke
     * interiors at `255` while creating a smooth 1-2px feather along stroke boundaries.
     */
    internal fun featherMaskAlpha3x3(alpha: IntArray, width: Int, height: Int, passes: Int = FEATHER_PASSES): IntArray {
        if (width <= 0 || height <= 0 || alpha.isEmpty() || passes <= 0) return alpha.copyOf()
        var src = alpha.copyOf()
        var temp = IntArray(width * height)
        var dst = IntArray(width * height)

        repeat(passes) {
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    val l = src[row + max(0, x - 1)]
                    val c = src[row + x]
                    val r = src[row + min(width - 1, x + 1)]
                    temp[row + x] = (l + (c shl 1) + r + 2) ushr 2
                }
            }
            for (y in 0 until height) {
                val rowUp = max(0, y - 1) * width
                val row = y * width
                val rowDown = min(height - 1, y + 1) * width
                for (x in 0 until width) {
                    val u = temp[rowUp + x]
                    val c = temp[row + x]
                    val d = temp[rowDown + x]
                    dst[row + x] = ((u + (c shl 1) + d + 2) ushr 2).coerceIn(0, 255)
                }
            }
            val swap = src
            src = dst
            dst = swap
        }
        return src
    }

    internal fun blendArgbArrays(
        baseArgb: IntArray,
        replacementArgb: IntArray,
        alpha0To255: IntArray,
        outArgb: IntArray
    ) {
        val len = min(baseArgb.size, min(replacementArgb.size, min(alpha0To255.size, outArgb.size)))
        for (i in 0 until len) {
            val a = alpha0To255[i].coerceIn(0, 255)
            when (a) {
                0 -> outArgb[i] = baseArgb[i]
                255 -> outArgb[i] = replacementArgb[i]
                else -> {
                    val invA = 255 - a
                    val base = baseArgb[i]
                    val rep = replacementArgb[i]
                    val outR = (((rep ushr 16 and 0xFF) * a + (base ushr 16 and 0xFF) * invA + 127) / 255)
                    val outG = (((rep ushr 8 and 0xFF) * a + (base ushr 8 and 0xFF) * invA + 127) / 255)
                    val outB = (((rep and 0xFF) * a + (base and 0xFF) * invA + 127) / 255)
                    outArgb[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
    }

    /**
     * Builds a smooth quadratic-midpoint [Path] matching both on-screen brush preview and
     * offscreen mask rasterization.
     */
    fun buildStrokePath(
        points: List<MaskPoint>,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        outPath: Path = Path()
    ): Path {
        outPath.reset()
        if (points.isEmpty()) return outPath
        val p0 = points[0]
        outPath.moveTo(p0.x - offsetX, p0.y - offsetY)
        if (points.size == 1) {
            outPath.lineTo(p0.x - offsetX + 0.01f, p0.y - offsetY)
            return outPath
        }
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = (prev.x + curr.x) * 0.5f - offsetX
            val midY = (prev.y + curr.y) * 0.5f - offsetY
            outPath.quadTo(prev.x - offsetX, prev.y - offsetY, midX, midY)
        }
        val last = points.last()
        outPath.lineTo(last.x - offsetX, last.y - offsetY)
        return outPath
    }

    /**
     * Draws [strokes] onto [canvas] shifted by `(-originX, -originY)`. Eraser strokes either clear
     * transparent alpha layers (`useClearEraser = true`) or overwrite with opaque black (`false`).
     */
    fun drawStrokesToCanvas(
        canvas: Canvas,
        strokes: List<StagedMaskStroke>,
        originX: Float,
        originY: Float,
        paintColor: Int,
        useClearEraser: Boolean,
        radiusExpansionPx: Float = 0f,
        scratchPath: Path? = null,
        scratchPaint: Paint? = null
    ) {
        val paint = (scratchPaint ?: Paint(Paint.ANTI_ALIAS_FLAG)).apply {
            isAntiAlias = true
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val strokePath = scratchPath ?: Path()
        val clearXfermode = if (useClearEraser && strokes.any { it.isEraser }) {
            PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        } else null

        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            val effectiveRadius = if (stroke.isEraser) {
                (stroke.radiusPx - radiusExpansionPx * 0.5f).coerceAtLeast(1f)
            } else {
                (stroke.radiusPx + radiusExpansionPx).coerceAtLeast(1f)
            }
            paint.strokeWidth = effectiveRadius * 2f
            if (stroke.isEraser) {
                paint.xfermode = clearXfermode
                paint.color = if (useClearEraser) Color.TRANSPARENT else Color.BLACK
            } else {
                paint.xfermode = null
                paint.color = paintColor
            }

            if (stroke.points.size == 1) {
                val p = stroke.points[0]
                paint.style = Paint.Style.FILL
                canvas.drawCircle(p.x - originX, p.y - originY, effectiveRadius, paint)
                paint.style = Paint.Style.STROKE
            } else {
                canvas.drawPath(buildStrokePath(stroke.points, originX, originY, strokePath), paint)
            }
        }
        paint.xfermode = null
    }

    private data class TightMaskSpec(
        val tightRect: MaskBounds,
        val featheredAlpha: IntArray
    )

    private fun extractTightFeatheredMask(
        strokes: List<StagedMaskStroke>,
        imgW: Int,
        imgH: Int
    ): TightMaskSpec? {
        val broadRect = computeDirtyStrokeBounds(strokes, imgW, imgH, extraPaddingPx = FEATHER_MARGIN_PX + 2)
            ?: return null
        val broadW = broadRect.width
        val broadH = broadRect.height

        val maskBmp = Bitmap.createBitmap(broadW, broadH, Bitmap.Config.ARGB_8888)
        val broadArgb = IntArray(broadW * broadH)
        try {
            val canvas = Canvas(maskBmp)
            drawStrokesToCanvas(
                canvas = canvas,
                strokes = strokes,
                originX = broadRect.left.toFloat(),
                originY = broadRect.top.toFloat(),
                paintColor = Color.WHITE,
                useClearEraser = true
            )
            maskBmp.getPixels(broadArgb, 0, broadW, 0, 0, broadW, broadH)
        } finally {
            maskBmp.recycle()
        }

        val broadAlpha = IntArray(broadArgb.size) { idx -> (broadArgb[idx] ushr 24) and 0xFF }
        val localTight = tightenNonZeroBounds(broadAlpha, broadW, broadH, padPx = FEATHER_MARGIN_PX)
            ?: return null

        val tightW = localTight.width
        val tightH = localTight.height
        val tightAlpha = IntArray(tightW * tightH)
        for (y in 0 until tightH) {
            val srcOffset = (localTight.top + y) * broadW + localTight.left
            System.arraycopy(broadAlpha, srcOffset, tightAlpha, y * tightW, tightW)
        }

        val feathered = featherMaskAlpha3x3(tightAlpha, tightW, tightH, passes = FEATHER_PASSES)
        val globalTight = MaskBounds(
            broadRect.left + localTight.left,
            broadRect.top + localTight.top,
            broadRect.left + localTight.right,
            broadRect.top + localTight.bottom
        )
        return TightMaskSpec(tightRect = globalTight, featheredAlpha = feathered)
    }

    private fun compositeReplacementIntoBitmap(
        baseBitmap: Bitmap,
        tightRect: MaskBounds,
        replacementArgb: IntArray,
        featheredAlpha: IntArray
    ): PatchApplyResult {
        val tightW = tightRect.width
        val tightH = tightRect.height
        val basePixels = IntArray(tightW * tightH)
        baseBitmap.getPixels(basePixels, 0, tightW, tightRect.left, tightRect.top, tightW, tightH)

        val beforePatch = Bitmap.createBitmap(basePixels, tightW, tightH, Bitmap.Config.ARGB_8888)
        val blendedPixels = IntArray(tightW * tightH)
        blendArgbArrays(basePixels, replacementArgb, featheredAlpha, blendedPixels)

        val updatedBitmap = baseBitmap.copy(Bitmap.Config.ARGB_8888, true)
        updatedBitmap.setPixels(blendedPixels, 0, tightW, tightRect.left, tightRect.top, tightW, tightH)
        return PatchApplyResult(
            updatedBitmap = updatedBitmap,
            dirtyRect = tightRect,
            beforePatch = beforePatch
        )
    }

    /**
     * Runs [runAiInpaint] on a tight context crop around the user's brush strokes, then composites
     * the inpainted region back onto a copy of [baseBitmap] with feathered stroke edges.
     */
    suspend fun applyAiCleanStrokes(
        baseBitmap: Bitmap,
        strokes: List<StagedMaskStroke>,
        runAiInpaint: suspend (roiImage: Bitmap, roiMask: Bitmap) -> Bitmap
    ): PatchApplyResult? {
        val imgW = baseBitmap.width
        val imgH = baseBitmap.height
        val maskSpec = extractTightFeatheredMask(strokes, imgW, imgH) ?: return null
        val tightRect = maskSpec.tightRect
        val ctxRect = computeContextRoiBounds(tightRect, imgW, imgH)
        val ctxW = ctxRect.width
        val ctxH = ctxRect.height

        var roiImage: Bitmap? = null
        var roiAotMask: Bitmap? = null
        var inpaintedRoi: Bitmap? = null
        try {
            roiImage = Bitmap.createBitmap(baseBitmap, ctxRect.left, ctxRect.top, ctxW, ctxH)
            roiAotMask = Bitmap.createBitmap(ctxW, ctxH, Bitmap.Config.ARGB_8888)
            val maskCanvas = Canvas(roiAotMask)
            maskCanvas.drawColor(Color.BLACK)
            drawStrokesToCanvas(
                canvas = maskCanvas,
                strokes = strokes,
                originX = ctxRect.left.toFloat(),
                originY = ctxRect.top.toFloat(),
                paintColor = Color.WHITE,
                useClearEraser = false,
                radiusExpansionPx = AOT_STROKE_DILATION_PX
            )

            inpaintedRoi = runAiInpaint(roiImage, roiAotMask)
            val replacementPixels = IntArray(tightRect.width * tightRect.height)
            inpaintedRoi.getPixels(
                replacementPixels,
                0,
                tightRect.width,
                tightRect.left - ctxRect.left,
                tightRect.top - ctxRect.top,
                tightRect.width,
                tightRect.height
            )
            return compositeReplacementIntoBitmap(
                baseBitmap = baseBitmap,
                tightRect = tightRect,
                replacementArgb = replacementPixels,
                featheredAlpha = maskSpec.featheredAlpha
            )
        } finally {
            if (roiImage != null && roiImage !== baseBitmap && !roiImage.isRecycled) {
                roiImage.recycle()
            }
            if (roiAotMask != null && !roiAotMask.isRecycled) {
                roiAotMask.recycle()
            }
            if (inpaintedRoi != null && inpaintedRoi !== roiImage && !inpaintedRoi.isRecycled) {
                inpaintedRoi.recycle()
            }
        }
    }

    /**
     * Restores original artwork pixels from [originalBitmap] inside the brushed mask region,
     * smoothly feathered along stroke edges.
     */
    fun applyRestoreOriginalStrokes(
        baseBitmap: Bitmap,
        originalBitmap: Bitmap,
        strokes: List<StagedMaskStroke>
    ): PatchApplyResult? {
        val imgW = baseBitmap.width
        val imgH = baseBitmap.height
        if (originalBitmap.width != imgW || originalBitmap.height != imgH) return null

        val maskSpec = extractTightFeatheredMask(strokes, imgW, imgH) ?: return null
        val tightRect = maskSpec.tightRect
        val replacementPixels = IntArray(tightRect.width * tightRect.height)
        originalBitmap.getPixels(
            replacementPixels,
            0,
            tightRect.width,
            tightRect.left,
            tightRect.top,
            tightRect.width,
            tightRect.height
        )
        return compositeReplacementIntoBitmap(
            baseBitmap = baseBitmap,
            tightRect = tightRect,
            replacementArgb = replacementPixels,
            featheredAlpha = maskSpec.featheredAlpha
        )
    }

    /**
     * Creates a new mutable copy of [baseBitmap] with [patchBitmap] pasted at [rect]
     * and captures the displaced region as an inverse undo/redo patch.
     */
    fun applyPatchToBitmap(
        baseBitmap: Bitmap,
        rect: MaskBounds,
        patchBitmap: Bitmap
    ): PatchApplyResult {
        val displaced = Bitmap.createBitmap(baseBitmap, rect.left, rect.top, rect.width, rect.height)
        val updated = baseBitmap.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(updated).drawBitmap(patchBitmap, rect.left.toFloat(), rect.top.toFloat(), null)
        return PatchApplyResult(
            updatedBitmap = updated,
            dirtyRect = rect,
            beforePatch = displaced
        )
    }
}
