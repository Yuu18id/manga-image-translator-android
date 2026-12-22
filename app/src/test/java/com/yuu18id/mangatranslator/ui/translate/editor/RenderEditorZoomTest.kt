package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun computeDoubleTapZoom_togglesBetweenFocalZoomAndReset() {
        val (zoomedScale, zoomedOffset) = computeDoubleTapZoom(
            currentScale = 1.0f,
            tapPosition = Offset(740f, 300f),
            canvasW = 1080f,
            canvasH = 1200f,
            fitWidth = 900f,
            fitHeight = 1200f
        )
        assertEquals(2.5f, zoomedScale, 0.01f)
        assertTrue("Double tap right of center should shift image left", zoomedOffset.x < 0f)
        assertTrue("Double tap above center should shift image down", zoomedOffset.y > 0f)

        val (resetScale, resetOffset) = computeDoubleTapZoom(
            currentScale = zoomedScale,
            tapPosition = Offset(540f, 600f),
            canvasW = 1080f,
            canvasH = 1200f,
            fitWidth = 900f,
            fitHeight = 1200f
        )
        assertEquals(1.0f, resetScale, 0.001f)
        assertEquals(Offset.Zero, resetOffset)
    }

    @Test
    fun computeBlockTileSpec_includesStrokeMarginAndCapsHugeTiles() {
        val smallBubble = computeBlockTileSpec(
            boxWidth = 140f,
            boxHeight = 90f,
            layoutTotalWidth = 120f,
            layoutTotalHeight = 72f,
            fontSize = 24f,
            isOutlineEnabled = true,
            desiredTileScale = 2.5f
        )
        assertNotNull(smallBubble)
        smallBubble!!
        assertTrue(smallBubble.padX >= 14f)
        assertTrue(smallBubble.padY >= 14f)
        assertEquals(2.5f, smallBubble.tileScale, 0.01f)
        assertTrue(smallBubble.tileWidthPx <= 768)
        assertTrue(smallBubble.tileHeightPx <= 768)

        // Larger banner box scales down tileScale cleanly to respect 768px/512^2 budget
        val banner = computeBlockTileSpec(
            boxWidth = 650f,
            boxHeight = 320f,
            layoutTotalWidth = 600f,
            layoutTotalHeight = 280f,
            fontSize = 36f,
            isOutlineEnabled = true,
            desiredTileScale = 2.5f
        )
        assertNotNull(banner)
        banner!!
        assertTrue(banner.tileScale < 2.5f)
        assertTrue(banner.tileWidthPx <= 768)
        assertTrue(banner.tileHeightPx <= 768)
        assertTrue(banner.tileWidthPx.toLong() * banner.tileHeightPx.toLong() <= 530_000L)

        // Degenerate oversized or zero box skips tile baking gracefully
        assertNull(
            computeBlockTileSpec(0f, 100f, 0f, 0f, 20f, true, 2.5f)
        )
        assertNull(
            computeBlockTileSpec(1400f, 1400f, 1200f, 1200f, 40f, true, 2.5f)
        )

        val archJitterSpec = computeBlockTileSpec(
            boxWidth = 140f,
            boxHeight = 90f,
            layoutTotalWidth = 120f,
            layoutTotalHeight = 72f,
            fontSize = 24f,
            isOutlineEnabled = true,
            desiredTileScale = 2.5f,
            jitterAmount = 0.80f,
            flowMode = TextFlowMode.ARCH
        )!!
        assertTrue(archJitterSpec.padX > smallBubble.padX)
        assertTrue(archJitterSpec.padY > smallBubble.padY)
    }

    @Test
    fun shouldDrawBlockAsCrispVector_usesTilesAtNormalZoomAndUpgradesVisibleBlocksOnSettledExtremeZoom() {
        val visibleBlock = EditableRenderBlock(
            id = 1,
            originalText = "test",
            translatedText = "HELLO",
            bounds = RectF(100f, 100f, 260f, 180f)
        )
        val offscreenBlock = EditableRenderBlock(
            id = 2,
            originalText = "test2",
            translatedText = "WORLD",
            bounds = RectF(800f, 1200f, 950f, 1280f)
        )
        val rotatedEdgeBlock = EditableRenderBlock(
            id = 3,
            originalText = "sfx",
            translatedText = "BOOM",
            bounds = RectF(270f, 200f, 470f, 240f),
            angle = 45f
        )

        // Normal zoom / during pinch gesture: settledHighZoomSpec has displayScale = 0f -> always use tiles
        assertFalse(
            shouldDrawBlockAsCrispVector(
                block = visibleBlock,
                settledSpec = SettledHighZoomSpec(),
                tileScale = 2.5f,
                hasValidTile = true,
                isActivelyResizing = false
            )
        )

        // Settled at 6x zoom around visibleBlock: visible block upgrades to crisp vector,
        // offscreen block retains cached bitmap tile so panning won't drop it.
        val settled6x = SettledHighZoomSpec(
            displayScale = 6.0f,
            visLeft = 50f,
            visTop = 50f,
            visRight = 320f,
            visBottom = 260f
        )
        assertTrue(
            shouldDrawBlockAsCrispVector(
                block = visibleBlock,
                settledSpec = settled6x,
                tileScale = 2.5f,
                hasValidTile = true,
                isActivelyResizing = false
            )
        )
        assertFalse(
            shouldDrawBlockAsCrispVector(
                block = offscreenBlock,
                settledSpec = settled6x,
                tileScale = 2.5f,
                hasValidTile = true,
                isActivelyResizing = false
            )
        )
        // Rotated block whose center radius reaches into expanded viewport upgrades too
        assertTrue(
            shouldDrawBlockAsCrispVector(
                block = rotatedEdgeBlock,
                settledSpec = settled6x,
                tileScale = 2.5f,
                hasValidTile = true,
                isActivelyResizing = false
            )
        )

        // Actively resizing or missing tile falls back to direct vector immediately
        assertTrue(
            shouldDrawBlockAsCrispVector(
                block = offscreenBlock,
                settledSpec = SettledHighZoomSpec(),
                tileScale = 2.5f,
                hasValidTile = true,
                isActivelyResizing = true
            )
        )
    }

    @Test
    fun formatZoomBadgeLabel_formatsTenthsWithoutLocaleFormatter() {
        assertEquals("1.1×", formatZoomBadgeLabel(11))
        assertEquals("2.5×", formatZoomBadgeLabel(25))
        assertEquals("10.0×", formatZoomBadgeLabel(100))
        assertEquals("0.0×", formatZoomBadgeLabel(-3))
    }

    @Test
    fun computeBlockTileSpec_expandsPaddingForCustomThickOutline() {
        val standardTile = computeBlockTileSpec(
            boxWidth = 140f,
            boxHeight = 90f,
            layoutTotalWidth = 120f,
            layoutTotalHeight = 72f,
            fontSize = 30f,
            isOutlineEnabled = true,
            desiredTileScale = 2.0f,
            outlineWidthRatio = null
        )!!
        val thickTile = computeBlockTileSpec(
            boxWidth = 140f,
            boxHeight = 90f,
            layoutTotalWidth = 120f,
            layoutTotalHeight = 72f,
            fontSize = 30f,
            isOutlineEnabled = true,
            desiredTileScale = 2.0f,
            outlineWidthRatio = com.yuu18id.mangatranslator.domain.model.TextBlock.outlineWidthRatioFromScale(2.5f)
        )!!

        assertTrue("Thick outline tile padding (${thickTile.padX}) must exceed standard (${standardTile.padX})", thickTile.padX > standardTile.padX)
        assertTrue(thickTile.padY > standardTile.padY)
    }

    @Test
    fun adjustZoomPanForViewportResize_preservesMagnificationAndFocalCenterAcrossChromeResize() {
        val imageW = 1000f
        val imageH = 1400f
        val canvasW = 1080f
        val tallChromeCanvasH = 1200f // Height-constrained: oldBaseScale = 1200/1400 = 0.8571
        val compactChromeCanvasH = 1700f // Eyedropper mode: newBaseScale = 1080/1000 = 1.08

        val startScale = 4.0f
        val startOffset = Offset(-640f, -520f)
        val oldBaseScale = kotlin.math.min(canvasW / imageW, tallChromeCanvasH / imageH)
        val expectedDisplayScale = oldBaseScale * startScale

        // Entering eyedropper mode (canvas expands vertically) keeps display magnification & focal offset intact
        val (eyedropperScale, eyedropperOffset) = adjustZoomPanForViewportResize(
            currentScale = startScale,
            currentOffset = startOffset,
            oldCanvasW = canvasW,
            oldCanvasH = tallChromeCanvasH,
            newCanvasW = canvasW,
            newCanvasH = compactChromeCanvasH,
            imageWidth = imageW,
            imageHeight = imageH
        )
        val newBaseScale = kotlin.math.min(canvasW / imageW, compactChromeCanvasH / imageH)
        assertEquals(expectedDisplayScale, newBaseScale * eyedropperScale, 0.01f)
        assertEquals(startOffset.x, eyedropperOffset.x, 0.01f)
        assertEquals(startOffset.y, eyedropperOffset.y, 0.01f)

        // Exiting eyedropper mode (canvas shrinks back) restores exact initial scale and offset
        val (restoredScale, restoredOffset) = adjustZoomPanForViewportResize(
            currentScale = eyedropperScale,
            currentOffset = eyedropperOffset,
            oldCanvasW = canvasW,
            oldCanvasH = compactChromeCanvasH,
            newCanvasW = canvasW,
            newCanvasH = tallChromeCanvasH,
            imageWidth = imageW,
            imageHeight = imageH
        )
        assertEquals(startScale, restoredScale, 0.01f)
        assertEquals(startOffset.x, restoredOffset.x, 0.01f)
        assertEquals(startOffset.y, restoredOffset.y, 0.01f)
    }

    @Test
    fun adjustZoomPanForViewportResize_keepsUnzoomedFitAndClampsEdgePan() {
        val (unzoomedScale, unzoomedOffset) = adjustZoomPanForViewportResize(
            currentScale = 1.0f,
            currentOffset = Offset(12f, -8f),
            oldCanvasW = 1080f,
            oldCanvasH = 1200f,
            newCanvasW = 1080f,
            newCanvasH = 1700f,
            imageWidth = 1000f,
            imageHeight = 1400f
        )
        assertEquals(1.0f, unzoomedScale, 0.001f)
        assertEquals(Offset.Zero, unzoomedOffset)

        // When panned to the bottom edge and viewport height expands, offset clamps cleanly to new edge
        val (edgeScale, edgeOffset) = adjustZoomPanForViewportResize(
            currentScale = 2.0f,
            currentOffset = Offset(0f, -600f),
            oldCanvasW = 1080f,
            oldCanvasH = 1200f,
            newCanvasW = 1080f,
            newCanvasH = 1700f,
            imageWidth = 1000f,
            imageHeight = 1400f
        )
        val newBase = 1080f / 1000f
        val expectedMaxY = (1400f * newBase * edgeScale - 1700f) / 2f
        assertEquals(-expectedMaxY, edgeOffset.y, 0.05f)
    }

    @Test
    fun computePinchZoomPan_sanitizesUnspecifiedCentroidAndNonFiniteInputs() {
        val (safeScale, safeOffset) = computePinchZoomPan(
            currentScale = 2.5f,
            currentOffset = Offset(-120f, 80f),
            zoom = 1.0f,
            pan = Offset.Zero,
            centroid = Offset.Unspecified,
            canvasW = 1080f,
            canvasH = 1200f,
            fitWidth = 850f,
            fitHeight = 1200f,
            maxScale = 30f
        )
        assertEquals(2.5f, safeScale, 0.001f)
        assertEquals(-120f, safeOffset.x, 0.01f)
        assertEquals(80f, safeOffset.y, 0.01f)
        assertTrue(safeOffset.x.isFinite() && safeOffset.y.isFinite())

        val clampedNaN = clampCanvasOffset(
            off = Offset(Float.NaN, Float.POSITIVE_INFINITY),
            scale = 2.0f,
            viewW = 1080f,
            viewH = 1200f,
            fitW = 850f,
            fitH = 1200f
        )
        assertEquals(0f, clampedNaN.x, 0.001f)
        assertEquals(0f, clampedNaN.y, 0.001f)

        val (resetScale, resetOffset) = computePinchZoomPan(
            currentScale = 1.05f,
            currentOffset = Offset(Float.NaN, Float.NaN),
            zoom = 0.9f,
            pan = Offset.Unspecified,
            centroid = Offset.Unspecified,
            canvasW = 1080f,
            canvasH = 1200f,
            fitWidth = 850f,
            fitHeight = 1200f,
            maxScale = 30f
        )
        assertEquals(1.0f, resetScale, 0.001f)
        assertEquals(Offset.Zero, resetOffset)
    }
}
