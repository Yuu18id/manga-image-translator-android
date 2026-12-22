package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageViewportMathTest {

    @Test
    fun fitViewportDimensions_handlesPortraitLandscapeAndDegenerateInputs() {
        assertEquals(0f to 0f, fitViewportDimensions(0f, 1000f, 800f, 1200f))
        assertEquals(500f to 1000f, fitViewportDimensions(500f, 1000f, 0f, 1200f))

        val (fitW, fitH) = fitViewportDimensions(1000f, 1000f, 800f, 1600f)
        assertEquals(500f, fitW, 0.01f)
        assertEquals(1000f, fitH, 0.01f)
    }

    @Test
    fun clampViewportOffset_preventsPanInsideBoundsWhenUnzoomedAndClampsZoomedPan() {
        val unzoomed = clampViewportOffset(
            offsetX = 250f,
            offsetY = -300f,
            scale = 1f,
            containerW = 1000f,
            containerH = 1000f,
            imageW = 800f,
            imageH = 1000f
        )
        assertEquals(0f, unzoomed.x, 0.001f)
        assertEquals(0f, unzoomed.y, 0.001f)

        val zoomed = clampViewportOffset(
            offsetX = 2000f,
            offsetY = -2000f,
            scale = 2f,
            containerW = 1000f,
            containerH = 1000f,
            imageW = 800f,
            imageH = 1000f
        )
        // fitW = 800f -> 800 * 2 = 1600 -> maxX = (1600 - 1000) / 2 = 300
        assertEquals(300f, zoomed.x, 0.01f)
        assertEquals(-500f, zoomed.y, 0.01f)
    }

    @Test
    fun computeViewportPinchAndDoubleTap_resetsAtUnityAndClampsMaxZoom() {
        val (zoomOutScale, zoomOutX, zoomOutY) = computeViewportPinchTransform(
            currentScale = 1.5f,
            currentOffsetX = 120f,
            currentOffsetY = -80f,
            zoomChange = 0.5f,
            panChange = Offset(20f, 10f),
            centroid = Offset(500f, 500f),
            containerW = 1000f,
            containerH = 1000f,
            imageW = 1000f,
            imageH = 1000f
        )
        assertEquals(1f, zoomOutScale, 0.001f)
        assertEquals(0f, zoomOutX, 0.001f)
        assertEquals(0f, zoomOutY, 0.001f)

        val (cappedScale, cappedX, _) = computeViewportPinchTransform(
            currentScale = 3f,
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            zoomChange = 4f,
            panChange = Offset(5000f, 0f),
            centroid = Offset(500f, 500f),
            containerW = 1000f,
            containerH = 1000f,
            imageW = 1000f,
            imageH = 1000f,
            maxScale = 5f
        )
        assertEquals(5f, cappedScale, 0.001f)
        assertEquals(2000f, cappedX, 0.01f)

        val (dtScale, dtX, dtY) = computeViewportDoubleTapTransform(
            currentScale = 1f,
            tapPosition = Offset(750f, 500f),
            containerW = 1000f,
            containerH = 1000f,
            imageW = 1000f,
            imageH = 1000f,
            targetZoomScale = 2.5f
        )
        assertEquals(2.5f, dtScale, 0.001f)
        assertTrue(dtX < 0f)
        assertEquals(0f, dtY, 0.001f)

        val (resetScale, resetX, resetY) = computeViewportDoubleTapTransform(
            currentScale = dtScale,
            tapPosition = Offset(750f, 500f),
            containerW = 1000f,
            containerH = 1000f,
            imageW = 1000f,
            imageH = 1000f
        )
        assertEquals(1f, resetScale, 0.001f)
        assertEquals(0f, resetX, 0.001f)
        assertEquals(0f, resetY, 0.001f)
    }

    @Test
    fun adjustViewportTransformForResize_preservesScaleRatioAndClampsToNewContainer() {
        val (newScale, newX, newY) = adjustViewportTransformForResize(
            currentScale = 2f,
            currentOffsetX = 400f,
            currentOffsetY = 0f,
            oldW = 1000f,
            oldH = 1000f,
            newW = 2000f,
            newH = 1000f,
            imageW = 1000f,
            imageH = 1000f,
            maxScale = 5f
        )
        assertEquals(2f, newScale, 0.01f)
        // newFitW = 1000 * 2 = 2000 -> container width 2000 -> maxX = 0
        assertEquals(0f, newX, 0.01f)
        assertEquals(0f, newY, 0.01f)
    }

    @Test
    fun computeViewportPinchTransform_ignoresUnspecifiedCentroidAndNonFiniteInputs() {
        // Reproduces UP event where calculateCentroid(useCurrent = false) returns Offset.Unspecified (NaN, NaN).
        val (scale, x, y) = computeViewportPinchTransform(
            currentScale = 2.4f,
            currentOffsetX = -140f,
            currentOffsetY = 220f,
            zoomChange = 1f,
            panChange = Offset.Zero,
            centroid = Offset.Unspecified,
            containerW = 1080f,
            containerH = 1920f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(2.4f, scale, 0.001f)
        assertEquals(-140f, x, 0.01f)
        assertEquals(220f, y, 0.01f)
        assertTrue(x.isFinite() && y.isFinite())

        val (sanitizedScale, sanitizedX, sanitizedY) = computeViewportPinchTransform(
            currentScale = Float.NaN,
            currentOffsetX = Float.POSITIVE_INFINITY,
            currentOffsetY = Float.NEGATIVE_INFINITY,
            zoomChange = Float.NaN,
            panChange = Offset.Unspecified,
            centroid = Offset.Unspecified,
            containerW = 1080f,
            containerH = 1920f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(1f, sanitizedScale, 0.001f)
        assertEquals(0f, sanitizedX, 0.001f)
        assertEquals(0f, sanitizedY, 0.001f)

        val clampedNaN = clampViewportOffset(
            offsetX = Float.NaN,
            offsetY = Float.POSITIVE_INFINITY,
            scale = 2.5f,
            containerW = 1080f,
            containerH = 1920f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(0f, clampedNaN.x, 0.001f)
        assertEquals(0f, clampedNaN.y, 0.001f)

        val (dtScale, dtX, dtY) = computeViewportDoubleTapTransform(
            currentScale = 1f,
            tapPosition = Offset.Unspecified,
            containerW = 1080f,
            containerH = 1920f,
            imageW = 1000f,
            imageH = 1400f
        )
        assertEquals(2.5f, dtScale, 0.001f)
        assertEquals(0f, dtX, 0.001f)
        assertEquals(0f, dtY, 0.001f)
    }
}
