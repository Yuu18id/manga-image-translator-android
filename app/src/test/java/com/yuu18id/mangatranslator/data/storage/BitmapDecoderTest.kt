package com.yuu18id.mangatranslator.data.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BitmapDecoderTest {

    @Test
    fun standardPageFitsWithinMaxDim() {
        val (w, h) = BitmapDecoder.computeTargetSize(width = 3000, height = 4000, maxDim = 2048)
        assertEquals(1536, w)
        assertEquals(2048, h)
    }

    @Test
    fun smallImageIsNotUpscaled() {
        val (w, h) = BitmapDecoder.computeTargetSize(width = 1200, height = 1600, maxDim = 2048)
        assertEquals(1200, w)
        assertEquals(1600, h)
    }

    @Test
    fun tallWebtoonUsesPixelBudgetInsteadOfCrushingWidth() {
        val (w, h) = BitmapDecoder.computeTargetSize(width = 800, height = 10000, maxDim = 2048)
        // Old maxDim-only logic crushed this to 163x2048; pixel-budget keeps readable width (> 500px).
        assertTrue("Expected webtoon width >= 500px, got $w", w >= 500)
        assertTrue("Expected webtoon height <= 8192px, got $h", h <= 8192)
        assertTrue("Total pixels should stay within ~4.2MP budget", w.toLong() * h.toLong() <= 4_250_000L)
    }
}
