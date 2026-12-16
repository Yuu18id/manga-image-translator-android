package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderEditorZoomTest {

    @Test
    fun maxEditorZoomScale_adaptsToImageAndViewportRatio() {
        // Small crop where baseScale > 1.5 retains at least 16x zoom
        assertEquals(16.0f, maxEditorZoomScale(2.0f), 0.01f)
        // Standard manga page (~0.8x fit): targets ~24 screen px per image px (30x)
        assertEquals(30.0f, maxEditorZoomScale(0.8f), 0.01f)
        // Tall webtoon strip (0.2x fit): capped cleanly at 64x
        assertEquals(64.0f, maxEditorZoomScale(0.2f), 0.01f)
    }

    @Test
    fun computePinchZoomPan_clampsHighZoomScaleAndPannableBounds() {
        val (newScale, newOffset) = computePinchZoomPan(
            currentScale = 20.0f,
            currentOffset = Offset(0f, 0f),
            zoom = 2.0f,
            pan = Offset(50000f, -50000f),
            centroid = Offset(540f, 600f),
            canvasW = 1080f,
            canvasH = 1200f,
            fitWidth = 850f,
            fitHeight = 1200f,
            maxScale = maxEditorZoomScale(0.8f) // 30f
        )
        assertEquals(30.0f, newScale, 0.01f)
        val expectedMaxX = (850f * 30f - 1080f) / 2f
        val expectedMaxY = (1200f * 30f - 1200f) / 2f
        assertTrue(newOffset.x <= expectedMaxX + 0.01f)
        assertTrue(newOffset.y >= -expectedMaxY - 0.01f)
    }
}
