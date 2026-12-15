package com.yuu18id.mangatranslator.data.ml.inpainting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AotInpainterMaskTest {

    @Test
    fun isMaskedInputPixel_includesAntialiasedSoftEdgesAndExcludesBackground() {
        // Pure background / near-black noise below threshold
        assertFalse(AotInpainter.isMaskedInputPixel(0xFF000000.toInt()))
        assertFalse(AotInpainter.isMaskedInputPixel(0xFF0F0F0F.toInt()))

        // Soft anti-aliased edge after bilinear scaling (>= 16)
        assertTrue(AotInpainter.isMaskedInputPixel(0xFF101010.toInt()))
        assertTrue(AotInpainter.isMaskedInputPixel(0xFF505050.toInt()))
        assertTrue(AotInpainter.isMaskedInputPixel(0xFF7F7F7F.toInt()))
        assertTrue(AotInpainter.isMaskedInputPixel(0xFFFFFFFF.toInt()))
    }

    @Test
    fun alignToMultipleOf8_enforcesMinSafeDimensionForReflectionPad() {
        assertEquals(72, AotInpainter.alignToMultipleOf8(16))
        assertEquals(72, AotInpainter.alignToMultipleOf8(64))
        assertEquals(72, AotInpainter.alignToMultipleOf8(68))
        assertEquals(72, AotInpainter.alignToMultipleOf8(72))
        assertEquals(80, AotInpainter.alignToMultipleOf8(73))
        assertEquals(256, AotInpainter.alignToMultipleOf8(256))
        assertEquals(512, AotInpainter.alignToMultipleOf8(509))
    }

    @Test
    fun mergeOverlappingBoxes_mergesNearbyLinesAndKeepsDistantBubblesSeparate() {
        val line1 = AotInpainter.PixelBounds(100, 100, 220, 140)
        val line2 = AotInpainter.PixelBounds(105, 152, 215, 192) // 12px gap <= 24px
        val farBubble = AotInpainter.PixelBounds(500, 600, 620, 720)

        val merged = AotInpainter.mergeOverlappingBoxes(
            boxes = listOf(line1, line2, farBubble),
            mergeGapPx = 24,
            maxClusterDim = 420
        )

        assertEquals(2, merged.size)
        assertTrue(merged.contains(AotInpainter.PixelBounds(100, 100, 220, 192)))
        assertTrue(merged.contains(farBubble))

        // Respect maxClusterDim cap so oversized merges stay split
        val wideLeft = AotInpainter.PixelBounds(10, 100, 260, 200)
        val wideRight = AotInpainter.PixelBounds(270, 100, 500, 200)
        val unmerged = AotInpainter.mergeOverlappingBoxes(
            boxes = listOf(wideLeft, wideRight),
            mergeGapPx = 24,
            maxClusterDim = 420
        )
        assertEquals(2, unmerged.size)
    }

    @Test
    fun computeContextRect_expandsProportionallyAndClampsWithinImage() {
        val edgeBox = AotInpainter.PixelBounds(10, 15, 110, 95) // 100x80 -> pad=32
        val edgeContext = AotInpainter.computeContextRect(edgeBox, imgW = 800, imgH = 1200)
        assertEquals(0, edgeContext.left)
        assertEquals(0, edgeContext.top)
        assertEquals(142, edgeContext.right)
        assertEquals(127, edgeContext.bottom)

        val bigBox = AotInpainter.PixelBounds(200, 300, 500, 520) // 300x220 -> pad=80 (capped)
        val bigContext = AotInpainter.computeContextRect(bigBox, imgW = 800, imgH = 1200)
        assertEquals(120, bigContext.left)
        assertEquals(220, bigContext.top)
        assertEquals(580, bigContext.right)
        assertEquals(600, bigContext.bottom)
    }
}
