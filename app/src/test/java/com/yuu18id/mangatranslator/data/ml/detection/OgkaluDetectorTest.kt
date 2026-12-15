package com.yuu18id.mangatranslator.data.ml.detection

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgkaluDetectorTest {

    @Test
    fun computeVerticalTiles_keepsSingleTileForStandardPagesAndTilesTallWebtoons() {
        val standard = OgkaluDetector.computeVerticalTiles(imageWidth = 1080, imageHeight = 1920)
        assertEquals(1, standard.size)
        assertEquals(0, standard[0].top)
        assertEquals(1920, standard[0].height)

        val tallWebtoon = OgkaluDetector.computeVerticalTiles(imageWidth = 800, imageHeight = 3600)
        assertTrue("Tall webtoon should be split into overlapping tiles", tallWebtoon.size >= 3)
        assertEquals(0, tallWebtoon.first().top)
        assertEquals(3600, tallWebtoon.last().bottom)
        for (i in 0 until tallWebtoon.size - 1) {
            assertTrue(
                "Adjacent vertical tiles must overlap to protect seam bubbles",
                tallWebtoon[i].bottom > tallWebtoon[i + 1].top
            )
        }

        val extremeStrip = OgkaluDetector.computeVerticalTiles(imageWidth = 600, imageHeight = 25000)
        assertTrue("Extreme strip tile count should stay bounded", extremeStrip.size <= 15)
        assertEquals(25000, extremeStrip.last().bottom)

        val narrowStrip = OgkaluDetector.computeVerticalTiles(imageWidth = 80, imageHeight = 500)
        assertTrue(narrowStrip.size >= 3)
        assertEquals(0, narrowStrip.first().top)
        assertEquals(500, narrowStrip.last().bottom)
    }

    @Test
    fun buildBlockQuadrilaterals_prefersUnclippedBoxOverSeamClippedFragmentAndAttachesTightestBubble() {
        val raw = listOf(
            // Seam-clipped upper fragment with slightly higher raw confidence
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_TEXT_BUBBLE,
                score = 0.89f,
                left = 120f,
                top = 900f,
                right = 280f,
                bottom = 1000f,
                isSeamClipped = true
            ),
            // Full unclipped detection from next overlapping tile
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_TEXT_BUBBLE,
                score = 0.84f,
                left = 118f,
                top = 898f,
                right = 282f,
                bottom = 1120f,
                isSeamClipped = false
            ),
            // Loose oversized bubble box & tighter enclosing bubble box
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_BUBBLE,
                score = 0.91f,
                left = 40f,
                top = 700f,
                right = 500f,
                bottom = 1300f
            ),
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_BUBBLE,
                score = 0.88f,
                left = 90f,
                top = 860f,
                right = 310f,
                bottom = 1160f
            ),
            // Floating free text outside any bubble
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_TEXT_FREE,
                score = 0.72f,
                left = 500f,
                top = 300f,
                right = 680f,
                bottom = 350f
            )
        )

        val quads = OgkaluDetector.buildBlockQuadrilaterals(raw, imageWidth = 800, imageHeight = 2000)

        // Bubble class (0) must never be emitted as textline; seam duplicate must collapse to 1 text_bubble + 1 text_free
        assertEquals(2, quads.size)

        val dialogueQuad = quads[0]
        assertTrue(dialogueQuad.isBlockLevel)
        assertEquals(898f, dialogueQuad.boundsMinY(), 0.1f)
        assertEquals(1120f, dialogueQuad.boundsMaxY(), 0.1f)
        assertNotNull(dialogueQuad.bubbleBounds)
        assertEquals(90f, dialogueQuad.bubbleBounds!!.left, 0.1f)
        assertEquals(310f, dialogueQuad.bubbleBounds!!.right, 0.1f)

        val freeQuad = quads[1]
        assertTrue(freeQuad.isBlockLevel)
        assertNull(freeQuad.bubbleBounds)
    }

    @Test
    fun buildBlockQuadrilaterals_suppressesDuplicateCrossClassTextDetection() {
        val raw = listOf(
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_TEXT_BUBBLE,
                score = 0.78f,
                left = 100f,
                top = 100f,
                right = 240f,
                bottom = 220f
            ),
            OgkaluDetector.RawBoxDetection(
                label = OgkaluDetector.CLASS_TEXT_FREE,
                score = 0.55f,
                left = 104f,
                top = 102f,
                right = 238f,
                bottom = 216f
            )
        )

        val quads = OgkaluDetector.buildBlockQuadrilaterals(raw, imageWidth = 800, imageHeight = 800)
        assertEquals(1, quads.size)
        assertEquals(0.78f, quads[0].prob, 0.001f)
    }

    @Test
    fun estimateSingleLineThickness_preventsBlockLevelFontAndKernelInflation() {
        val multiLineBlock = Quadrilateral.fromBlockBounds(
            left = 100f,
            top = 100f,
            right = 280f,
            bottom = 320f,
            prob = 0.9f
        )
        val estBlockLine = multiLineBlock.estimateSingleLineThickness()
        assertTrue("Multi-line block should estimate per-line thickness around 30-70px, got $estBlockLine", estBlockLine in 25f..70f)

        val singleHorizontalStrip = Quadrilateral.fromBlockBounds(
            left = 100f,
            top = 100f,
            right = 340f,
            bottom = 132f,
            prob = 0.9f
        )
        assertEquals(32f, singleHorizontalStrip.estimateSingleLineThickness(), 0.1f)

        val singleLineBox = Quadrilateral(
            pts = listOf(
                PointF(100f, 100f),
                PointF(128f, 100f),
                PointF(128f, 280f),
                PointF(100f, 280f)
            ),
            isVertical = true,
            isBlockLevel = false
        )
        assertEquals(28f, singleLineBox.estimateSingleLineThickness(), 0.1f)
        assertFalse(singleLineBox.isBlockLevel)
    }
}
