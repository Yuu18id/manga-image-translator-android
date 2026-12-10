package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class RenderEditorStateTest {

    @Test
    fun rotatedBy_updatesAngleWithoutShiftingCenterAndSnapsNearZero() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "ドン！",
            translatedText = "BAM!",
            bounds = RectF(100f, 170f, 300f, 230f) // 200x60 centered at (200, 200)
        )

        val rotated = block.rotatedBy(45f)
        assertEquals(45f, rotated.angle, 0.01f)
        assertEquals(200f, rotated.center().x, 0.01f)
        assertEquals(200f, rotated.center().y, 0.01f)
        assertEquals(200f, rotated.bounds.width(), 0.01f)
        assertEquals(60f, rotated.bounds.height(), 0.01f)

        val wrapped = block.rotatedBy(170f).rotatedBy(20f)
        assertEquals(-170f, wrapped.angle, 0.01f)

        val snapped = block.rotatedBy(15f).rotatedBy(-14.5f)
        assertEquals(0f, snapped.angle, 0.01f)
    }

    @Test
    fun rotationHandlePoint_staysPerpendicularOutwardFromTopEdge() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "a",
            translatedText = "a",
            bounds = RectF(100f, 100f, 200f, 160f) // center=(150,130), halfH=30
        )

        val h0 = block.rotationHandlePoint(30f)
        assertEquals(150f, h0.x, 0.01f)
        assertEquals(70f, h0.y, 0.01f)

        val h90 = block.rotatedBy(90f).rotationHandlePoint(30f)
        assertEquals(130f, h90.y, 0.05f)
        assertEquals(150f + 60f, h90.x, 0.05f)

        val h180 = block.rotatedBy(180f).rotationHandlePoint(30f)
        assertEquals(150f, h180.x, 0.05f)
        assertEquals(130f + 60f, h180.y, 0.05f)
    }

    @Test
    fun containsPoint_checksRotatedLocalBoundsAccurately() {
        val rotated = EditableRenderBlock(
            id = 1,
            originalText = "SFX",
            translatedText = "WHOOSH",
            bounds = RectF(100f, 180f, 300f, 220f), // 200x40 centered at (200, 200)
            angle = 45f
        )

        assertTrue(rotated.containsPoint(200f, 200f))
        val d = 50f * cos(Math.toRadians(45.0)).toFloat()
        assertTrue(rotated.containsPoint(200f + d, 200f + d))

        // Inside inflated AABB, but clearly outside perpendicular strip
        assertFalse(rotated.containsPoint(255f, 145f))
    }

    @Test
    fun resizeCornerOriented_pinsOppositeWorldCornerWithoutCenterDrift() {
        val rotated = EditableRenderBlock(
            id = 1,
            originalText = "BAM",
            translatedText = "BAM!",
            bounds = RectF(200f, 270f, 400f, 330f), // 200x60 at (300,300)
            customFontSize = 24f,
            angle = 45f
        )
        val anchorWorldBefore = rotated.worldCorners()[0]
        val (u, v) = Quadrilateral.localAxes(45f)
        val draggedWorld = PointF(
            anchorWorldBefore.x + 260f * u.x + 100f * v.x,
            anchorWorldBefore.y + 260f * u.y + 100f * v.y
        )

        val resized = rotated.resizeCornerOriented(
            cornerIndex = 2,
            newWorldPt = draggedWorld,
            boundW = 800f,
            boundH = 800f
        )

        assertEquals(45f, resized.angle, 0.01f)
        assertNull("Resizing must reset customFontSize for dynamic refit", resized.customFontSize)
        assertEquals(260f, resized.bounds.width(), 0.2f)
        assertEquals(100f, resized.bounds.height(), 0.2f)

        val anchorWorldAfter = resized.worldCorners()[0]
        assertEquals(anchorWorldBefore.x, anchorWorldAfter.x, 0.1f)
        assertEquals(anchorWorldBefore.y, anchorWorldAfter.y, 0.1f)

        val clamped = rotated.resizeCornerOriented(
            cornerIndex = 2,
            newWorldPt = PointF(1500f, 1500f),
            boundW = 600f,
            boundH = 600f
        )
        assertEquals(45f, clamped.angle, 0.01f)
        for (pt in clamped.worldCorners()) {
            assertTrue("x=${pt.x} must stay within image bounds", pt.x in -0.05f..600.05f)
            assertTrue("y=${pt.y} must stay within image bounds", pt.y in -0.05f..600.05f)
        }
    }

    @Test
    fun toTextBlock_preservesRotatedQuadAndAngleWhenLinesEmpty() {
        val block = EditableRenderBlock(
            id = 1,
            originalText = "ドン",
            translatedText = "BOOM",
            bounds = RectF(100f, 100f, 300f, 160f),
            angle = 35f
        )
        val textBlock = block.toTextBlock()
        assertEquals(35f, textBlock.angle, 0.01f)
        assertTrue(textBlock.isManualBounds)
        assertEquals(1, textBlock.lines.size)
        assertEquals(35f, textBlock.lines.first().angle, 0.01f)
        assertEquals(200f, textBlock.lines.first().localWidth(), 0.2f)
        assertEquals(60f, textBlock.lines.first().localHeight(), 0.2f)
    }
}
