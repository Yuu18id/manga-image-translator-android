package com.yuu18id.mangatranslator.data.ml.inpainting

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
}
