package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class DetectionEditorStateTest {

    @Test
    fun rotatedBy_rotatesCornersRigidlyAndPreservesLocalOrientationPast45Degrees() {
        val box = EditableBox.fromRect(1, RectF(100f, 100f, 300f, 160f)) // 200x60 horizontal
        val rotated45 = box.rotatedBy(45f)
        val rotated60 = rotated45.rotatedBy(15f)

        assertEquals(60f, rotated60.angle, 0.01f)
        assertEquals(200f, rotated60.center().x, 0.05f)
        assertEquals(130f, rotated60.center().y, 0.05f)
        assertFalse("Horizontal rotated box must keep local horizontal orientation past 45 deg", rotated60.isVertical)

        val quad = rotated60.toQuadrilateral()
        assertEquals(60f, quad.angle, 0.01f)
        assertFalse(quad.isVertical)
        assertEquals(200f, quad.localWidth(), 0.1f)
        assertEquals(60f, quad.localHeight(), 0.1f)
        assertEquals(rotated60.pts[0].x, quad.pts[0].x, 0.01f)
        assertEquals(rotated60.pts[0].y, quad.pts[0].y, 0.01f)
    }

    @Test
    fun rotatedBy_normalizesAcross180AndSnapsTinyReturnNearZero() {
        val box = EditableBox.fromRect(1, RectF(100f, 100f, 220f, 160f))
        val wrapped = box.rotatedBy(170f).rotatedBy(20f)
        assertEquals(-170f, wrapped.angle, 0.01f)

        val returned = box.rotatedBy(15f).rotatedBy(-14.6f)
        assertEquals(0f, returned.angle, 0.01f)
    }

    @Test
    fun rotatedBy_usesVisualEdgeTiltBaselineForTiltedCtdQuad() {
        // 30-degree tilted quad loaded with default quad.angle = 0f from detector
        val baseRect = EditableBox.fromRect(1, RectF(100f, 100f, 260f, 140f))
        val tiltedPts = baseRect.pts.map { Quadrilateral.rotatePoint(it, baseRect.center(), 30f) }
        val loaded = EditableBox.fromQuadrilateral(
            id = 2,
            quad = Quadrilateral.fromPoints(tiltedPts, prob = 0.9f)
        )

        val adjusted = loaded.rotatedBy(10f)
        assertEquals(40f, adjusted.angle, 0.1f)
    }

    @Test
    fun resizeCornerOriented_preservesRotationAnchorAndRectangularity() {
        val box = EditableBox.fromRect(1, RectF(200f, 270f, 400f, 330f)).rotatedBy(35f) // 200x60 at (300,300)
        val anchorBefore = PointF(box.pts[0].x, box.pts[0].y)

        // Drag bottom-right corner outward in rotated local frame
        val (u, v) = Quadrilateral.localAxes(35f)
        val targetPt = PointF(
            anchorBefore.x + 250f * u.x + 90f * v.x,
            anchorBefore.y + 250f * u.y + 90f * v.y
        )
        val resized = box.resizeCornerOriented(cornerIndex = 2, newPt = targetPt, boundW = 800f, boundH = 800f)

        assertEquals(35f, resized.angle, 0.01f)
        assertEquals(anchorBefore.x, resized.pts[0].x, 0.05f)
        assertEquals(anchorBefore.y, resized.pts[0].y, 0.05f)

        val topEdgeX = resized.pts[1].x - resized.pts[0].x
        val topEdgeY = resized.pts[1].y - resized.pts[0].y
        val leftEdgeX = resized.pts[3].x - resized.pts[0].x
        val leftEdgeY = resized.pts[3].y - resized.pts[0].y
        val dot = topEdgeX * leftEdgeX + topEdgeY * leftEdgeY
        assertEquals("Adjacent edges must stay orthogonal after oriented resize", 0f, dot, 0.5f)
        assertEquals(250f, hypot(topEdgeX.toDouble(), topEdgeY.toDouble()).toFloat(), 0.2f)
        assertEquals(90f, hypot(leftEdgeX.toDouble(), leftEdgeY.toDouble()).toFloat(), 0.2f)

        // Boundary clamp keeps every corner within image without skewing angle
        val outOfBoundsPt = PointF(1200f, 1200f)
        val clamped = box.resizeCornerOriented(cornerIndex = 2, newPt = outOfBoundsPt, boundW = 600f, boundH = 600f)
        assertEquals(35f, clamped.angle, 0.01f)
        for (pt in clamped.pts) {
            assertTrue("x=${pt.x} must stay within image bounds", pt.x in -0.01f..600.01f)
            assertTrue("y=${pt.y} must stay within image bounds", pt.y in -0.01f..600.01f)
        }
    }

    @Test
    fun containsPoint_matchesRotatedPolygonInsteadOfInflatedAabb() {
        val rotated = EditableBox.fromRect(1, RectF(100f, 185f, 300f, 215f)).rotatedBy(45f) // 200x30 around (200,200)
        assertTrue(rotated.containsPoint(200f, 200f))

        val alongAxis = 50f * cos(Math.toRadians(45.0)).toFloat()
        assertTrue(rotated.containsPoint(200f + alongAxis, 200f + alongAxis))

        // Inside inflated AABB [~118..281] x [~118..281], but perpendicular far outside rotated strip
        assertFalse(rotated.containsPoint(260f, 140f))
    }

    @Test
    fun rotationHandlePoint_staysPerpendicularOutwardFromLocalTopEdge() {
        val box = EditableBox.fromRect(1, RectF(100f, 100f, 200f, 160f))
        val h0 = box.rotationHandlePoint(30f)
        assertEquals(150f, h0.x, 0.01f)
        assertEquals(70f, h0.y, 0.01f)

        val box90 = box.rotatedBy(90f) // Top edge now faces right (+X)
        val topMid90 = box90.topEdgeMidpoint()
        val h90 = box90.rotationHandlePoint(30f)
        assertEquals(topMid90.x + 30f, h90.x, 0.05f)
        assertEquals(topMid90.y, h90.y, 0.05f)

        val box180 = box.rotatedBy(180f) // Top edge now faces down (+Y)
        val topMid180 = box180.topEdgeMidpoint()
        val h180 = box180.rotationHandlePoint(30f)
        assertEquals(topMid180.x, h180.x, 0.05f)
        assertEquals(topMid180.y + 30f, h180.y, 0.05f)
    }
}
