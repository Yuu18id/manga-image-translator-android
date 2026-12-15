package com.yuu18id.mangatranslator.data.ml.inpainting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InpaintTouchUpHelperTest {

    @Test
    fun computeDirtyStrokeBounds_ignoresEraserStrokesAndClampsToImage() {
        val onlyEraser = listOf(
            StagedMaskStroke(listOf(MaskPoint(50f, 50f), MaskPoint(80f, 80f)), radiusPx = 15f, isEraser = true)
        )
        assertNull(InpaintTouchUpHelper.computeDirtyStrokeBounds(onlyEraser, imageWidth = 400, imageHeight = 600))

        val strokes = listOf(
            StagedMaskStroke(listOf(MaskPoint(2f, 4f), MaskPoint(40f, 50f)), radiusPx = 10f, isEraser = false),
            StagedMaskStroke(listOf(MaskPoint(300f, 500f)), radiusPx = 20f, isEraser = true)
        )
        val rect = InpaintTouchUpHelper.computeDirtyStrokeBounds(
            strokes = strokes,
            imageWidth = 400,
            imageHeight = 600,
            extraPaddingPx = 4
        )!!
        assertEquals(0, rect.left)
        assertEquals(0, rect.top)
        assertEquals(54, rect.right)
        assertEquals(64, rect.bottom)
        assertEquals(54, rect.width)
        assertEquals(64, rect.height)
    }

    @Test
    fun computeContextRoiBounds_expandsWithinImageLimitsWithoutFullPageOverhead() {
        val dirty = MaskBounds(300, 400, 360, 440)
        val ctx = InpaintTouchUpHelper.computeContextRoiBounds(dirty, imageWidth = 1000, imageHeight = 4000)
        assertEquals(300 - 96, ctx.left)
        assertEquals(400 - 96, ctx.top)
        assertEquals(360 + 96, ctx.right)
        assertEquals(440 + 96, ctx.bottom)

        // Larger 400x200 region clamps context padding at MAX_CONTEXT_PAD_PX = 140
        val large = MaskBounds(50, 50, 450, 250)
        val largeCtx = InpaintTouchUpHelper.computeContextRoiBounds(large, imageWidth = 1000, imageHeight = 1000)
        assertEquals(0, largeCtx.left)
        assertEquals(0, largeCtx.top)
        assertEquals(450 + 140, largeCtx.right)
        assertEquals(250 + 140, largeCtx.bottom)
    }

    @Test
    fun tightenNonZeroBounds_shrinksToActiveMaskPixelsAndRejectsBlank() {
        val empty = IntArray(20 * 20)
        assertNull(InpaintTouchUpHelper.tightenNonZeroBounds(empty, width = 20, height = 20))

        val sparse = IntArray(20 * 20)
        sparse[5 * 20 + 7] = 255
        sparse[10 * 20 + 12] = 180
        val tight = InpaintTouchUpHelper.tightenNonZeroBounds(sparse, width = 20, height = 20, padPx = 2)!!
        assertEquals(5, tight.left)
        assertEquals(3, tight.top)
        assertEquals(15, tight.right)
        assertEquals(13, tight.bottom)
    }

    @Test
    fun featherMaskAlpha3x3_keepsInteriorSolidAndSmoothsEdges() {
        val w = 15
        val h = 15
        val alpha = IntArray(w * h)
        for (y in 4..10) {
            for (x in 4..10) {
                alpha[y * w + x] = 255
            }
        }

        val smoothed = InpaintTouchUpHelper.featherMaskAlpha3x3(alpha, width = w, height = h, passes = 2)
        // Center pixel stays solid 255
        assertEquals(255, smoothed[7 * w + 7])
        // Transition rim softens strictly between 1..254
        assertTrue(smoothed[4 * w + 7] in 100..254)
        assertTrue(smoothed[3 * w + 7] in 1..150)
        // Far outer pixels stay untouched
        assertEquals(0, smoothed[0])
    }

    @Test
    fun blendArgbArrays_mixesChannelsAccordingToAlpha() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val base = intArrayOf(black, black, black)
        val rep = intArrayOf(white, white, white)
        val alpha = intArrayOf(0, 128, 255)
        val out = IntArray(3)

        InpaintTouchUpHelper.blendArgbArrays(base, rep, alpha, out)
        assertEquals(black, out[0])
        val midR = (out[1] ushr 16) and 0xFF
        assertTrue("Expected near-mid gray for alpha=128, got $midR", midR in 126..130)
        assertEquals(white, out[2])
    }
}
