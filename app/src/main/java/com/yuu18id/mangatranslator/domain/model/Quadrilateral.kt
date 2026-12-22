package com.yuu18id.mangatranslator.domain.model

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@Immutable
data class Quadrilateral(
    val pts: List<PointF>,
    val text: String = "",
    val prob: Float = 0f,
    val fgColor: IntArray = intArrayOf(0, 0, 0),
    val bgColor: IntArray = intArrayOf(255, 255, 255),
    val angle: Float = 0f,
    val isVertical: Boolean = false,
    val isBlockLevel: Boolean = false,
    val bubbleBounds: RectF? = null
) {
    init {
        require(pts.size == 4) { "Quadrilateral must have exactly 4 points" }
    }

    companion object {
        const val DEFAULT_DETECTION_ANGLE_THRESHOLD_DEGREES = 5.0f

        /**
         * Infers the clockwise rotation angle in degrees of a sorted `[TL, TR, BR, BL]` quad
         * via length-weighted edge consensus, staying resilient to border-clipped edges and short-edge quantization.
         */
        fun inferAngleFromPoints(pts: List<PointF>, minThresholdDegrees: Float = 1.0f): Float {
            if (pts.size != 4) return 0f
            val ex = floatArrayOf(
                pts[1].x - pts[0].x,
                pts[2].x - pts[3].x,
                pts[3].y - pts[0].y,
                pts[2].y - pts[1].y
            )
            val ey = floatArrayOf(
                pts[1].y - pts[0].y,
                pts[2].y - pts[3].y,
                -(pts[3].x - pts[0].x),
                -(pts[2].x - pts[1].x)
            )
            val len = FloatArray(4) { i -> hypot(ex[i].toDouble(), ey[i].toDouble()).toFloat() }

            var bestScore = -1f
            var bestRefIdx = -1
            for (i in 0 until 4) {
                if (len[i] <= 1e-3f) continue
                val ux = ex[i] / len[i]
                val uy = ey[i] / len[i]
                var score = 0f
                for (j in 0 until 4) {
                    if (len[j] <= 1e-3f) continue
                    val cosSim = (ex[j] * ux + ey[j] * uy) / len[j]
                    if (cosSim >= 0.985f) {
                        score += len[j]
                    }
                }
                if (score > bestScore || (score == bestScore && bestRefIdx >= 0 && len[i] > len[bestRefIdx])) {
                    bestScore = score
                    bestRefIdx = i
                }
            }
            if (bestRefIdx < 0) return 0f

            val refUx = ex[bestRefIdx] / len[bestRefIdx]
            val refUy = ey[bestRefIdx] / len[bestRefIdx]
            var sumX = 0.0
            var sumY = 0.0
            for (j in 0 until 4) {
                if (len[j] <= 1e-3f) continue
                val cosSim = (ex[j] * refUx + ey[j] * refUy) / len[j]
                if (cosSim >= 0.985f) {
                    sumX += ex[j]
                    sumY += ey[j]
                }
            }
            if (hypot(sumX, sumY) <= 1e-3) return 0f
            val deg = normalizeAngleDegrees((atan2(sumY, sumX) * 180.0 / PI).toFloat())
            return if (abs(deg) < minThresholdDegrees) 0f else deg
        }

        fun fromPoints(
            rawPts: List<PointF>,
            text: String = "",
            prob: Float = 0f,
            minAngleThresholdDegrees: Float = DEFAULT_DETECTION_ANGLE_THRESHOLD_DEGREES,
            isBlockLevel: Boolean = false,
            bubbleBounds: RectF? = null
        ): Quadrilateral {
            val (sortedPts, isVertical) = sortPnts(rawPts)
            val inferredAngle = inferAngleFromPoints(sortedPts, minThresholdDegrees = minAngleThresholdDegrees)
            return Quadrilateral(
                pts = sortedPts,
                text = text,
                prob = prob,
                angle = inferredAngle,
                isVertical = isVertical,
                isBlockLevel = isBlockLevel,
                bubbleBounds = bubbleBounds?.let { RectF(it.left, it.top, it.right, it.bottom) }
            )
        }

        /**
         * Creates an axis-aligned block-level [Quadrilateral] with explicit [isVertical]
         * classification (used by whole-block detectors such as ogkalu RT-DETR).
         */
        fun fromBlockBounds(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            prob: Float = 0f,
            isVertical: Boolean = (bottom - top) > (right - left) * 1.3f,
            bubbleBounds: RectF? = null
        ): Quadrilateral {
            val pts = listOf(
                PointF(left, top),
                PointF(right, top),
                PointF(right, bottom),
                PointF(left, bottom)
            )
            return Quadrilateral(
                pts = pts,
                text = "",
                prob = prob,
                angle = 0f,
                isVertical = isVertical,
                isBlockLevel = true,
                bubbleBounds = bubbleBounds?.let { RectF(it.left, it.top, it.right, it.bottom) }
            )
        }

        /**
         * Preserves caller-supplied corner ordering [TL, TR, BR, BL], rotation [angle],
         * and local [isVertical] direction without axis-aligned re-sorting across +-45 deg.
         */
        fun fromOrientedPoints(
            pts: List<PointF>,
            angle: Float,
            isVertical: Boolean,
            text: String = "",
            prob: Float = 0f,
            isBlockLevel: Boolean = false,
            bubbleBounds: RectF? = null
        ): Quadrilateral {
            require(pts.size == 4) { "Quadrilateral must have exactly 4 points" }
            return Quadrilateral(
                pts = pts.map { PointF(it.x, it.y) },
                text = text,
                prob = prob,
                angle = normalizeAngleDegrees(angle),
                isVertical = isVertical,
                isBlockLevel = isBlockLevel,
                bubbleBounds = bubbleBounds?.let { RectF(it.left, it.top, it.right, it.bottom) }
            )
        }

        fun normalizeAngleDegrees(deg: Float): Float {
            var a = deg % 360f
            if (a > 180f) a -= 360f
            if (a <= -180f) a += 360f
            return if (abs(a) < 1e-4f) 0f else a
        }

        /**
         * Accumulates [deltaDegrees] onto [baseAngle] with wraparound normalization and
         * a gentle ±1.0° snap back to 0° so straightened boxes align crisply.
         */
        fun applyRotationStep(baseAngle: Float, deltaDegrees: Float): Float {
            val rawTarget = normalizeAngleDegrees(baseAngle + deltaDegrees)
            return if (abs(rawTarget) < 1.0f) 0f else rawTarget
        }

        data class OrientedResizeResult(
            val width: Float,
            val height: Float,
            val stepU: PointF,
            val stepV: PointF
        )

        fun cornerSigns(cornerIndex: Int): Pair<Float, Float> {
            return when (cornerIndex) {
                0 -> Pair(-1f, -1f)
                1 -> Pair(1f, -1f)
                2 -> Pair(1f, 1f)
                else -> Pair(-1f, 1f)
            }
        }

        fun maxRayExtentInBounds(
            origin: PointF,
            dirX: Float,
            dirY: Float,
            boundW: Float,
            boundH: Float
        ): Float {
            var maxT = Float.POSITIVE_INFINITY
            if (dirX > 1e-5f) {
                maxT = min(maxT, (boundW - origin.x) / dirX)
            } else if (dirX < -1e-5f) {
                maxT = min(maxT, origin.x / -dirX)
            }
            if (dirY > 1e-5f) {
                maxT = min(maxT, (boundH - origin.y) / dirY)
            } else if (dirY < -1e-5f) {
                maxT = min(maxT, origin.y / -dirY)
            }
            return max(0f, maxT)
        }

        /**
         * Computes oriented width, height, and displacement vectors from a pinned opposite corner [anchor]
         * while preserving rectangular orthogonality and clamping within `[0..boundW, 0..boundH]`.
         */
        fun computeOrientedResize(
            anchor: PointF,
            newWorldPt: PointF,
            angleDegrees: Float,
            cornerIndex: Int,
            minSize: Float,
            boundW: Float,
            boundH: Float
        ): OrientedResizeResult {
            val (u, v) = localAxes(angleDegrees)
            val (su, sv) = cornerSigns(cornerIndex)
            val dx = newWorldPt.x - anchor.x
            val dy = newWorldPt.y - anchor.y
            val rawW = (dx * u.x + dy * u.y) * su
            val rawH = (dx * v.x + dy * v.y) * sv

            val anchorInBounds = anchor.x in 0f..boundW && anchor.y in 0f..boundH
            val w = if (anchorInBounds) {
                val maxW = maxRayExtentInBounds(anchor, su * u.x, su * u.y, boundW, boundH)
                rawW.coerceIn(min(minSize, maxW), max(minSize, maxW))
            } else {
                rawW.coerceAtLeast(minSize)
            }

            val stepU = PointF(su * w * u.x, su * w * u.y)
            val cornerAlongU = PointF(anchor.x + stepU.x, anchor.y + stepU.y)

            val h = if (anchorInBounds && cornerAlongU.x in 0f..boundW && cornerAlongU.y in 0f..boundH) {
                val maxHAnchor = maxRayExtentInBounds(anchor, sv * v.x, sv * v.y, boundW, boundH)
                val maxHOther = maxRayExtentInBounds(cornerAlongU, sv * v.x, sv * v.y, boundW, boundH)
                val maxH = min(maxHAnchor, maxHOther)
                rawH.coerceIn(min(minSize, maxH), max(minSize, maxH))
            } else {
                rawH.coerceAtLeast(minSize)
            }

            val stepV = PointF(sv * h * v.x, sv * h * v.y)
            return OrientedResizeResult(width = w, height = h, stepU = stepU, stepV = stepV)
        }

        fun angularDiffDegrees(a: Float, b: Float): Float {
            return abs(normalizeAngleDegrees(a - b))
        }

        fun circularMeanDegrees(angles: List<Float>): Float {
            if (angles.isEmpty()) return 0f
            var sumSin = 0.0
            var sumCos = 0.0
            for (deg in angles) {
                val rad = deg * PI / 180.0
                sumSin += sin(rad)
                sumCos += cos(rad)
            }
            if (hypot(sumCos, sumSin) < 1e-6) return normalizeAngleDegrees(angles.first())
            val meanDeg = (atan2(sumSin, sumCos) * 180.0 / PI).toFloat()
            return normalizeAngleDegrees(meanDeg)
        }

        /** Returns local (+x, +y) unit axis vectors rotated clockwise by [angleDegrees]. */
        fun localAxes(angleDegrees: Float): Pair<PointF, PointF> {
            val rad = angleDegrees * PI / 180.0
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            return Pair(PointF(c, s), PointF(-s, c))
        }

        fun rotatePoint(pt: PointF, center: PointF, deltaDegrees: Float): PointF {
            val rad = deltaDegrees * PI / 180.0
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val dx = pt.x - center.x
            val dy = pt.y - center.y
            return PointF(
                center.x + dx * c - dy * s,
                center.y + dx * s + dy * c
            )
        }

        fun polygonContainsPoint(pts: List<PointF>, x: Float, y: Float): Boolean {
            if (pts.size < 3) return false
            var inside = false
            var j = pts.size - 1
            for (i in pts.indices) {
                val xi = pts[i].x
                val yi = pts[i].y
                val xj = pts[j].x
                val yj = pts[j].y
                val intersects = ((yi > y) != (yj > y)) &&
                    (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { abs(it) > 1e-6f } ?: 1e-6f) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }

        fun sortPnts(pts: List<PointF>): Pair<List<PointF>, Boolean> {
            require(pts.size == 4)
            val vectors = mutableListOf<Pair<PointF, Float>>()
            for (i in 0 until 4) {
                for (j in 0 until 4) {
                    val dx = pts[i].x - pts[j].x
                    val dy = pts[i].y - pts[j].y
                    val norm = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    vectors.add(Pair(PointF(dx, dy), norm))
                }
            }
            val sortedByNorm = vectors.sortedBy { it.second }
            var vec1 = sortedByNorm[8].first
            val vec2 = sortedByNorm[10].first
            val dot = vec1.x * vec2.x + vec1.y * vec2.y
            if (dot < 0) {
                vec1 = PointF(-vec1.x, -vec1.y)
            }
            val strucVecX = abs((vec1.x + vec2.x) / 2f)
            val strucVecY = abs((vec1.y + vec2.y) / 2f)
            val isVertical = strucVecX <= strucVecY

            return if (isVertical) {
                val sortedByY = pts.sortedBy { it.y }
                val topTwo = sortedByY.take(2).sortedBy { it.x }
                val bottomTwo = sortedByY.takeLast(2).sortedByDescending { it.x }
                Pair(listOf(topTwo[0], topTwo[1], bottomTwo[0], bottomTwo[1]), true)
            } else {
                val sortedByX = pts.sortedBy { it.x }
                val leftTwo = sortedByX.take(2).sortedBy { it.y }
                val rightTwo = sortedByX.takeLast(2).sortedBy { it.y }
                Pair(listOf(leftTwo[0], rightTwo[0], rightTwo[1], leftTwo[1]), false)
            }
        }
    }

    fun boundsMinX(): Float = pts.minOf { it.x }
    fun boundsMaxX(): Float = pts.maxOf { it.x }
    fun boundsMinY(): Float = pts.minOf { it.y }
    fun boundsMaxY(): Float = pts.maxOf { it.y }

    fun centerX(): Float = (boundsMinX() + boundsMaxX()) / 2f
    fun centerY(): Float = (boundsMinY() + boundsMaxY()) / 2f

    fun boundingRect(): RectF {
        return RectF(boundsMinX(), boundsMinY(), boundsMaxX(), boundsMaxY())
    }

    fun center(): PointF {
        return PointF(centerX(), centerY())
    }

    fun width(): Float {
        return max(0f, boundsMaxX() - boundsMinX())
    }

    fun height(): Float {
        return max(0f, boundsMaxY() - boundsMinY())
    }

    /** Width along the box's local top/bottom edges rather than screen-space AABB. */
    fun localWidth(): Float {
        if (abs(angle) <= 0.01f) return width()
        val top = hypot((pts[1].x - pts[0].x).toDouble(), (pts[1].y - pts[0].y).toDouble()).toFloat()
        val bottom = hypot((pts[2].x - pts[3].x).toDouble(), (pts[2].y - pts[3].y).toDouble()).toFloat()
        return max(0f, (top + bottom) * 0.5f)
    }

    /** Height along the box's local left/right edges rather than screen-space AABB. */
    fun localHeight(): Float {
        if (abs(angle) <= 0.01f) return height()
        val left = hypot((pts[3].x - pts[0].x).toDouble(), (pts[3].y - pts[0].y).toDouble()).toFloat()
        val right = hypot((pts[2].x - pts[1].x).toDouble(), (pts[2].y - pts[1].y).toDouble()).toFloat()
        return max(0f, (left + right) * 0.5f)
    }

    fun area(): Float {
        return localWidth() * localHeight()
    }

    /**
     * Estimates the thickness of a single text line/column inside this quad so block-level
     * detections (e.g. ogkalu whole-bubble boxes) do not inflate font-size or mask-dilation estimates.
     */
    fun estimateSingleLineThickness(): Float {
        val w = localWidth()
        val h = localHeight()
        if (!isBlockLevel) {
            return if (isVertical) w else h
        }
        val minor = min(w, h).coerceAtLeast(1f)
        val major = max(w, h).coerceAtLeast(1f)
        if (major / minor >= 2.2f || minor <= 34f) {
            return minor
        }
        val estLines = kotlin.math.round(minor / 52f).coerceIn(2f, 5f)
        return (minor / estLines).coerceAtLeast(14f)
    }

    private fun rectEquals(a: RectF?, b: RectF?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        return a.left == b.left && a.top == b.top && a.right == b.right && a.bottom == b.bottom
    }

    private fun rectHashCode(r: RectF?): Int {
        if (r == null) return 0
        var h = r.left.hashCode()
        h = 31 * h + r.top.hashCode()
        h = 31 * h + r.right.hashCode()
        h = 31 * h + r.bottom.hashCode()
        return h
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as Quadrilateral

        if (pts != other.pts) return false
        if (text != other.text) return false
        if (prob != other.prob) return false
        if (!fgColor.contentEquals(other.fgColor)) return false
        if (!bgColor.contentEquals(other.bgColor)) return false
        if (angle != other.angle) return false
        if (isVertical != other.isVertical) return false
        if (isBlockLevel != other.isBlockLevel) return false
        if (!rectEquals(bubbleBounds, other.bubbleBounds)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = pts.hashCode()
        result = 31 * result + text.hashCode()
        result = 31 * result + prob.hashCode()
        result = 31 * result + fgColor.contentHashCode()
        result = 31 * result + bgColor.contentHashCode()
        result = 31 * result + angle.hashCode()
        result = 31 * result + isVertical.hashCode()
        result = 31 * result + isBlockLevel.hashCode()
        result = 31 * result + rectHashCode(bubbleBounds)
        return result
    }
}
