package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.runtime.Immutable
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

@Immutable
data class EditableBox(
    val id: Int,
    val pts: List<PointF>,
    val prob: Float = 1.0f,
    val isVertical: Boolean = false,
    val angle: Float = 0f,
    val isManuallyOriented: Boolean = false,
    val isBlockLevel: Boolean = false,
    val bubbleBounds: RectF? = null
) {
    fun boundingRect(): RectF {
        if (pts.isEmpty()) return RectF()
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (pt in pts) {
            minX = min(minX, pt.x)
            minY = min(minY, pt.y)
            maxX = max(maxX, pt.x)
            maxY = max(maxY, pt.y)
        }
        return RectF(minX, minY, maxX, maxY)
    }

    fun center(): PointF {
        if (pts.isEmpty()) return PointF(0f, 0f)
        var sx = 0f
        var sy = 0f
        for (pt in pts) {
            sx += pt.x
            sy += pt.y
        }
        return PointF(sx / pts.size, sy / pts.size)
    }

    fun containsPoint(x: Float, y: Float): Boolean {
        return Quadrilateral.polygonContainsPoint(pts, x, y)
    }

    fun topEdgeMidpoint(): PointF {
        return PointF((pts[0].x + pts[1].x) * 0.5f, (pts[0].y + pts[1].y) * 0.5f)
    }

    fun rotationHandlePoint(stemDistanceImg: Float): PointF {
        val topMid = topEdgeMidpoint()
        val botMid = PointF((pts[3].x + pts[2].x) * 0.5f, (pts[3].y + pts[2].y) * 0.5f)
        val dx = topMid.x - botMid.x
        val dy = topMid.y - botMid.y
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val (ux, uy) = if (len > 1e-3f) {
            Pair(dx / len, dy / len)
        } else {
            val edx = pts[1].x - pts[0].x
            val edy = pts[1].y - pts[0].y
            val elen = hypot(edx.toDouble(), edy.toDouble()).toFloat()
            if (elen > 1e-3f) Pair(edy / elen, -edx / elen) else Pair(0f, -1f)
        }
        return PointF(topMid.x + ux * stemDistanceImg, topMid.y + uy * stemDistanceImg)
    }

    fun effectiveAngleDegrees(): Float {
        if (isManuallyOriented || abs(angle) > 0.01f) return angle
        return Quadrilateral.inferAngleFromPoints(pts, minThresholdDegrees = 1.0f)
    }

    fun visualTopEdgeAngleDegrees(): Float {
        return Quadrilateral.inferAngleFromPoints(pts, minThresholdDegrees = 0f)
    }

    /**
     * Rotates the box rigidly around its geometric center by [deltaDegrees] clockwise.
     * Infers edge tilt as baseline when rotating an un-angled box for the first time
     * so [angle] stays aligned with the on-screen edge direction.
     */
    fun rotatedBy(deltaDegrees: Float): EditableBox {
        val baseAngle = effectiveAngleDegrees()
        val snappedTarget = Quadrilateral.applyRotationStep(baseAngle, deltaDegrees)
        val appliedDelta = Quadrilateral.normalizeAngleDegrees(snappedTarget - baseAngle)
        val pivot = center()
        val rotatedPts = pts.map { Quadrilateral.rotatePoint(it, pivot, appliedDelta) }
        return copy(
            pts = rotatedPts,
            angle = snappedTarget,
            isManuallyOriented = true
        )
    }

    /**
     * Resets the box rotation back to 0 degrees while preserving its true local dimensions
     * around its rotated centroid (avoiding AABB inflation) and clamping within bounds.
     */
    fun resetRotation(
        boundW: Float = Float.POSITIVE_INFINITY,
        boundH: Float = Float.POSITIVE_INFINITY
    ): EditableBox {
        val currentAngle = effectiveAngleDegrees()
        val (u, v) = Quadrilateral.localAxes(currentAngle)
        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (pt in pts) {
            val pu = pt.x * u.x + pt.y * u.y
            val pv = pt.x * v.x + pt.y * v.y
            minU = min(minU, pu)
            maxU = max(maxU, pu)
            minV = min(minV, pv)
            maxV = max(maxV, pv)
        }
        val localW = max(15f, maxU - minU)
        val localH = max(15f, maxV - minV)
        val cu = (minU + maxU) * 0.5f
        val cv = (minV + maxV) * 0.5f
        val cx = cu * u.x + cv * v.x
        val cy = cu * u.y + cv * v.y

        val w = if (boundW.isFinite()) localW.coerceAtMost(boundW) else localW
        val h = if (boundH.isFinite()) localH.coerceAtMost(boundH) else localH
        val left = if (boundW.isFinite()) (cx - w * 0.5f).coerceIn(0f, (boundW - w).coerceAtLeast(0f)) else cx - w * 0.5f
        val top = if (boundH.isFinite()) (cy - h * 0.5f).coerceIn(0f, (boundH - h).coerceAtLeast(0f)) else cy - h * 0.5f
        val right = left + w
        val bottom = top + h

        val newIsVertical = when {
            h > w * 1.3f -> true
            w > h * 1.3f -> false
            else -> isVertical
        }

        return copy(
            pts = listOf(
                PointF(left, top),
                PointF(right, top),
                PointF(right, bottom),
                PointF(left, bottom)
            ),
            angle = 0f,
            isVertical = newIsVertical,
            isManuallyOriented = false
        )
    }

    fun moveBy(dx: Float, dy: Float, boundW: Float, boundH: Float): EditableBox {
        val r = boundingRect()
        val w = r.width()
        val h = r.height()
        val newLeft = (r.left + dx).coerceIn(0f, (boundW - w).coerceAtLeast(0f))
        val newTop = (r.top + dy).coerceIn(0f, (boundH - h).coerceAtLeast(0f))
        val actualDx = newLeft - r.left
        val actualDy = newTop - r.top

        val newPts = pts.map { PointF((it.x + actualDx).coerceIn(0f, boundW), (it.y + actualDy).coerceIn(0f, boundH)) }
        return copy(pts = newPts)
    }

    fun resizeCornerAnchor(cornerIndex: Int, newPt: PointF, boundW: Float, boundH: Float): EditableBox {
        val r = boundingRect()
        val minSize = 15f
        var l = r.left
        var t = r.top
        var right = r.right
        var b = r.bottom

        when (cornerIndex) {
            0 -> { // Top-Left (Anchor is Bottom-Right)
                l = newPt.x.coerceIn(0f, (right - minSize).coerceAtLeast(0f))
                t = newPt.y.coerceIn(0f, (b - minSize).coerceAtLeast(0f))
            }
            1 -> { // Top-Right (Anchor is Bottom-Left)
                right = newPt.x.coerceIn(min(l + minSize, boundW), boundW)
                t = newPt.y.coerceIn(0f, (b - minSize).coerceAtLeast(0f))
            }
            2 -> { // Bottom-Right (Anchor is Top-Left)
                right = newPt.x.coerceIn(min(l + minSize, boundW), boundW)
                b = newPt.y.coerceIn(min(t + minSize, boundH), boundH)
            }
            3 -> { // Bottom-Left (Anchor is Top-Right)
                l = newPt.x.coerceIn(0f, (right - minSize).coerceAtLeast(0f))
                b = newPt.y.coerceIn(min(t + minSize, boundH), boundH)
            }
        }
        return fromRect(id, RectF(l, t, right, b)).copy(prob = prob, isVertical = isVertical)
    }

    /**
     * Resizes the dragged corner while keeping the opposite corner anchored AND preserving
     * the box's current rotation [angle] along its local (u, v) axes.
     */
    fun resizeCornerOriented(cornerIndex: Int, newPt: PointF, boundW: Float, boundH: Float): EditableBox {
        val activeAngle = effectiveAngleDegrees()
        if (!isManuallyOriented && abs(activeAngle) <= 1.0f) {
            return resizeCornerAnchor(cornerIndex, newPt, boundW, boundH)
        }

        val anchorIdx = (cornerIndex + 2) % 4
        val anchor = pts[anchorIdx]
        val resized = Quadrilateral.computeOrientedResize(
            anchor = anchor,
            newWorldPt = newPt,
            angleDegrees = activeAngle,
            cornerIndex = cornerIndex,
            minSize = 15f,
            boundW = boundW,
            boundH = boundH
        )
        val w = resized.width
        val h = resized.height
        val stepU = resized.stepU
        val stepV = resized.stepV
        val cornerAlongU = PointF(anchor.x + stepU.x, anchor.y + stepU.y)
        val cornerAlongV = PointF(anchor.x + stepV.x, anchor.y + stepV.y)
        val draggedCorner = PointF(anchor.x + stepU.x + stepV.x, anchor.y + stepU.y + stepV.y)

        val newPts = when (cornerIndex) {
            0 -> listOf(draggedCorner, cornerAlongV, anchor, cornerAlongU)
            1 -> listOf(cornerAlongV, draggedCorner, cornerAlongU, anchor)
            2 -> listOf(anchor, cornerAlongU, draggedCorner, cornerAlongV)
            else -> listOf(cornerAlongU, anchor, cornerAlongV, draggedCorner)
        }

        val newIsVertical = when {
            h > w * 1.3f -> true
            w > h * 1.3f -> false
            else -> isVertical
        }

        return copy(
            pts = newPts,
            angle = activeAngle,
            isVertical = newIsVertical,
            isManuallyOriented = true
        )
    }

    fun updateCorner(cornerIndex: Int, newPt: PointF, boundW: Float, boundH: Float): EditableBox {
        val clampedPt = PointF(newPt.x.coerceIn(0f, boundW), newPt.y.coerceIn(0f, boundH))
        val newPts = pts.toMutableList()
        if (cornerIndex in newPts.indices) {
            newPts[cornerIndex] = clampedPt
        }
        return copy(pts = newPts)
    }

    fun toQuadrilateral(): Quadrilateral {
        val activeBubbleBounds = bubbleBounds?.takeIf { bb ->
            val current = boundingRect()
            current.right > bb.left && current.left < bb.right &&
                current.bottom > bb.top && current.top < bb.bottom
        }
        return if (isManuallyOriented || abs(angle) > 0.01f || isBlockLevel) {
            Quadrilateral.fromOrientedPoints(
                pts = pts,
                angle = angle,
                isVertical = isVertical,
                prob = prob,
                isBlockLevel = isBlockLevel,
                bubbleBounds = activeBubbleBounds
            )
        } else {
            Quadrilateral.fromPoints(
                pts,
                prob = prob,
                isBlockLevel = isBlockLevel,
                bubbleBounds = activeBubbleBounds
            )
        }
    }

    companion object {
        fun fromQuadrilateral(id: Int, quad: Quadrilateral): EditableBox {
            return EditableBox(
                id = id,
                pts = quad.pts.map { PointF(it.x, it.y) },
                prob = quad.prob,
                isVertical = quad.isVertical,
                angle = quad.angle,
                isManuallyOriented = abs(quad.angle) > 0.01f,
                isBlockLevel = quad.isBlockLevel,
                bubbleBounds = quad.bubbleBounds?.let { RectF(it.left, it.top, it.right, it.bottom) }
            )
        }

        fun fromRect(id: Int, rect: RectF): EditableBox {
            val pts = listOf(
                PointF(rect.left, rect.top),
                PointF(rect.right, rect.top),
                PointF(rect.right, rect.bottom),
                PointF(rect.left, rect.bottom)
            )
            val isVertical = rect.height() > rect.width() * 1.3f
            return EditableBox(
                id = id,
                pts = pts,
                prob = 1.0f,
                isVertical = isVertical,
                isBlockLevel = true
            )
        }
    }
}

enum class DragMode {
    NONE,
    PAN,
    MOVE_BOX,
    RESIZE_CORNER_0, // Top-Left
    RESIZE_CORNER_1, // Top-Right
    RESIZE_CORNER_2, // Bottom-Right
    RESIZE_CORNER_3, // Bottom-Left
    ROTATE_BOX,
    DRAW_NEW_BOX
}
