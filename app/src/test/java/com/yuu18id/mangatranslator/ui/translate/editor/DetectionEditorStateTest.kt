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
    fun rotatedBy_usesVisualEdgeTiltBaselineForTiltedQuad() {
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

    @Test
    fun fromPoints_infersAngleAboveThresholdAndHandlesBorderClippedEdges() {
        // 2-degree jitter stays 0f under default 5-degree detector threshold
        val vertical = EditableBox.fromRect(1, RectF(100f, 100f, 140f, 280f)) // 40x180
        val jitterPts = vertical.pts.map { Quadrilateral.rotatePoint(it, vertical.center(), 2.0f) }
        val jitterQuad = Quadrilateral.fromPoints(jitterPts)
        assertEquals(0f, jitterQuad.angle, 0.01f)

        // 18-degree tilted vertical bubble and -32-degree tilted horizontal box are inferred
        val tiltedVertPts = vertical.pts.map { Quadrilateral.rotatePoint(it, vertical.center(), 18f) }
        val tiltedVertQuad = Quadrilateral.fromPoints(tiltedVertPts)
        assertEquals(18f, tiltedVertQuad.angle, 0.1f)
        assertTrue(tiltedVertQuad.isVertical)

        val horiz = EditableBox.fromRect(2, RectF(100f, 200f, 320f, 240f)) // 220x40
        val tiltedHorizPts = horiz.pts.map { Quadrilateral.rotatePoint(it, horiz.center(), -32f) }
        val tiltedHorizQuad = Quadrilateral.fromPoints(tiltedHorizPts)
        assertEquals(-32f, tiltedHorizQuad.angle, 0.1f)
        assertFalse(tiltedHorizQuad.isVertical)

        // Narrow vertical 20x200 box tilted +25 deg whose top edge got flattened to y=0 at image border
        val borderBox = EditableBox.fromRect(3, RectF(190f, 0f, 210f, 200f))
        val rotatedBorder = borderBox.pts.map { Quadrilateral.rotatePoint(it, PointF(200f, 100f), 25f) }
        val clippedTopPts = rotatedBorder.map { pt -> PointF(pt.x, kotlin.math.max(0f, pt.y)) }
        // Force both top vertices onto y=0 so top edge reads 0 deg while long side edges keep ~25 deg
        val flatTopPts = listOf(
            PointF(clippedTopPts[0].x, 0f),
            PointF(clippedTopPts[1].x, 0f),
            clippedTopPts[2],
            clippedTopPts[3]
        )
        val borderQuad = Quadrilateral.fromPoints(flatTopPts)
        assertEquals(25f, borderQuad.angle, 2.0f)
    }

    @Test
    fun resizeCornerOriented_preservesTiltWithoutPriorManualRotation() {
        // 1. Detected 30-degree tilted quad resized directly without touching rotation handle first
        val baseRect = EditableBox.fromRect(1, RectF(200f, 270f, 400f, 330f))
        val tilted30Pts = baseRect.pts.map { Quadrilateral.rotatePoint(it, baseRect.center(), 30f) }
        val detectedBox = EditableBox.fromQuadrilateral(
            id = 1,
            quad = Quadrilateral.fromPoints(tilted30Pts, prob = 0.95f)
        )
        assertEquals(30f, detectedBox.angle, 0.1f)

        val anchor30 = PointF(detectedBox.pts[0].x, detectedBox.pts[0].y)
        val (u30, v30) = Quadrilateral.localAxes(30f)
        val resized30 = detectedBox.resizeCornerOriented(
            cornerIndex = 2,
            newPt = PointF(anchor30.x + 260f * u30.x + 80f * v30.x, anchor30.y + 260f * u30.y + 80f * v30.y),
            boundW = 900f,
            boundH = 900f
        )
        assertEquals(30f, resized30.angle, 0.1f)
        assertEquals(anchor30.x, resized30.pts[0].x, 0.1f)
        assertEquals(anchor30.y, resized30.pts[0].y, 0.1f)
        assertEquals(30f, resized30.toQuadrilateral().angle, 0.1f)

        // 2. Subtle 3.5-degree quad explicitly constructed with quad.angle == 0f (below 5 deg detector cutoff)
        val verticalBase = EditableBox.fromRect(2, RectF(300f, 100f, 340f, 300f))
        val tiltedSubtlePts = verticalBase.pts.map { Quadrilateral.rotatePoint(it, verticalBase.center(), 3.5f) }
        val subtleBox = EditableBox.fromQuadrilateral(
            id = 2,
            quad = Quadrilateral(pts = tiltedSubtlePts, angle = 0f, isVertical = true, prob = 0.9f)
        )
        assertEquals(3.5f, subtleBox.effectiveAngleDegrees(), 0.1f)

        val anchorSubtle = PointF(subtleBox.pts[0].x, subtleBox.pts[0].y)
        val (uSub, vSub) = Quadrilateral.localAxes(3.5f)
        val resizedSubtle = subtleBox.resizeCornerOriented(
            cornerIndex = 2,
            newPt = PointF(anchorSubtle.x + 55f * uSub.x + 240f * vSub.x, anchorSubtle.y + 55f * uSub.y + 240f * vSub.y),
            boundW = 900f,
            boundH = 900f
        )
        assertEquals(3.5f, resizedSubtle.angle, 0.1f)
        assertTrue(resizedSubtle.isManuallyOriented)
        assertEquals(anchorSubtle.x, resizedSubtle.pts[0].x, 0.1f)
        assertEquals(anchorSubtle.y, resizedSubtle.pts[0].y, 0.1f)
        assertEquals(3.5f, resizedSubtle.toQuadrilateral().angle, 0.1f)
    }

    @Test
    fun resetRotation_restoresUprightRectanglePreservingLocalDimensions() {
        // 30x200 vertical bubble rotated 35 deg (inflated AABB would be ~139x181)
        val rotated = EditableBox.fromRect(1, RectF(185f, 100f, 215f, 300f)).rotatedBy(35f)
        assertEquals(35f, rotated.angle, 0.01f)

        val reset = rotated.resetRotation(boundW = 800f, boundH = 800f)
        assertEquals(0f, reset.angle, 0.01f)
        assertFalse(reset.isManuallyOriented)
        assertTrue(reset.isVertical)
        assertEquals(200f, reset.center().x, 0.2f)
        assertEquals(200f, reset.center().y, 0.2f)
        assertEquals(30f, reset.pts[1].x - reset.pts[0].x, 0.2f)
        assertEquals(200f, reset.pts[3].y - reset.pts[0].y, 0.2f)

        // Subtle 3.5-deg tilted box with angle=0f resets cleanly back to 0-deg upright
        val vertical = EditableBox.fromRect(2, RectF(100f, 100f, 130f, 280f))
        val subtlePts = vertical.pts.map { Quadrilateral.rotatePoint(it, vertical.center(), 3.5f) }
        val subtleBox = EditableBox.fromQuadrilateral(
            id = 2,
            quad = Quadrilateral(pts = subtlePts, angle = 0f, isVertical = true)
        )
        val resetSubtle = subtleBox.resetRotation(boundW = 800f, boundH = 800f)
        assertEquals(0f, resetSubtle.effectiveAngleDegrees(), 0.01f)
        assertEquals(30f, resetSubtle.pts[1].x - resetSubtle.pts[0].x, 0.2f)
        assertEquals(180f, resetSubtle.pts[3].y - resetSubtle.pts[0].y, 0.2f)
    }

    @Test
    fun boundingRect_handlesNegativeCoordinatesAndEmptyPointsSafely() {
        val emptyRect = EditableBox(id = 1, pts = emptyList()).boundingRect()
        assertEquals(0f, emptyRect.left, 0.001f)
        assertEquals(0f, emptyRect.top, 0.001f)
        assertEquals(0f, emptyRect.right, 0.001f)
        assertEquals(0f, emptyRect.bottom, 0.001f)

        val negBox = EditableBox(
            id = 2,
            pts = listOf(
                PointF(-40f, -20f),
                PointF(-10f, -20f),
                PointF(-10f, -5f),
                PointF(-40f, -5f)
            )
        )
        val rect = negBox.boundingRect()
        assertEquals(-40f, rect.left, 0.001f)
        assertEquals(-20f, rect.top, 0.001f)
        assertEquals(-10f, rect.right, 0.001f)
        assertEquals(-5f, rect.bottom, 0.001f)
    }
}
