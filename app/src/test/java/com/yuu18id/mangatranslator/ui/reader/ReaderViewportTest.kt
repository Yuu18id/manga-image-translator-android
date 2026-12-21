package com.yuu18id.mangatranslator.ui.reader

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderViewportTest {

    @Test
    fun clampReaderOffset_preventsPanningPortraitPageIntoLandscapeSidebars() {
        // 1000x1400 portrait page fitted inside 1000x500 landscape viewport -> fitted 357.1x500
        val (fitW, fitH) = computeReaderFitDimensions(
            containerW = 1000f,
            containerH = 500f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(357.14f, fitW, 0.2f)
        assertEquals(500f, fitH, 0.1f)

        // At 2.0x zoom, rendered width = 714.3 <= containerW (1000), so horizontal pan must stay locked at 0
        val clamped2x = clampReaderOffset(
            offsetX = 250f,
            offsetY = 600f,
            scale = 2.0f,
            containerW = 1000f,
            containerH = 500f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(0f, clamped2x.x, 0.01f)
        assertEquals(250f, clamped2x.y, 0.01f) // (500 * 2 - 500) / 2

        // At 4.0x zoom, rendered width = 1428.6 > containerW (1000), allowing pan up to ~214.3px
        val clamped4x = clampReaderOffset(
            offsetX = 900f,
            offsetY = 0f,
            scale = 4.0f,
            containerW = 1000f,
            containerH = 500f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(214.28f, clamped4x.x, 0.2f)
    }

    @Test
    fun computeReaderDoubleTapTransform_zoomsAroundTapPointAndResetsWhenZoomed() {
        val (zoomScale, zoomX, zoomY) = computeReaderDoubleTapTransform(
            currentScale = 1.0f,
            tapPosition = Offset(500f, 300f),
            containerW = 1000f,
            containerH = 1400f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(2.5f, zoomScale, 0.01f)
        assertEquals(0f, zoomX, 0.01f)
        assertTrue("Double tap above center should pan image downward", zoomY > 0f)

        val (resetScale, resetX, resetY) = computeReaderDoubleTapTransform(
            currentScale = zoomScale,
            tapPosition = Offset(100f, 100f),
            containerW = 1000f,
            containerH = 1400f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(1f, resetScale, 0.001f)
        assertEquals(0f, resetX, 0.001f)
        assertEquals(0f, resetY, 0.001f)
    }

    @Test
    fun adjustReaderTransformForResize_preservesRenderedScaleAndClampsBoundsOnFoldResize() {
        // Zoomed 3x in portrait 400x800 (fitW = 400 -> rendered = 1200) -> unfold to 800x800 (fitW = 571.4)
        val (newScale, newX, newY) = adjustReaderTransformForResize(
            currentScale = 3.0f,
            currentOffsetX = -150f,
            currentOffsetY = -500f,
            oldW = 400f,
            oldH = 800f,
            newW = 800f,
            newH = 800f,
            imageW = 1000f,
            imageH = 1400f
        )
        val (_, newFitH) = computeReaderFitDimensions(800f, 800f, 1000f, 1400f)
        assertEquals(2.1f, newScale, 0.02f)
        assertEquals(-150f, newX, 0.5f)
        val expectedMaxY = (newFitH * newScale - 800f) / 2f
        assertTrue(newY >= -expectedMaxY - 0.1f && newY <= expectedMaxY + 0.1f)
    }
}
