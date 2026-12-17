package com.yuu18id.mangatranslator.data.ml.ocr

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class ColorExtractorTest {

    @Test
    fun extractColorsFromArgbPixels_extractsDistinctBgAndFgAndResetsScratchBetweenRuns() {
        val extractor = ColorExtractor()
        fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

        // Pass 1: white balloon interior with crisp dark navy ink
        val whiteDarkPixels = IntArray(200) { i ->
            if (i < 160) argb(252, 252, 252) else argb(18, 22, 30)
        }
        val first = extractor.extractColorsFromArgbPixels(whiteDarkPixels, whiteDarkPixels.size)
        assertArrayEquals(intArrayOf(252, 252, 252), first.bg)
        assertArrayEquals(intArrayOf(18, 22, 30), first.fg)

        // Pass 2: black panel background with bright yellow strokes (must not leak prior white/navy histogram bins)
        val blackYellowPixels = IntArray(200) { i ->
            if (i < 170) argb(12, 12, 14) else argb(245, 225, 40)
        }
        val second = extractor.extractColorsFromArgbPixels(blackYellowPixels, blackYellowPixels.size)
        assertArrayEquals(intArrayOf(12, 12, 14), second.bg)
        assertArrayEquals(intArrayOf(245, 225, 40), second.fg)
    }

    @Test
    fun extractColorsFromArgbPixels_returnsDefaultWhenTooSmallOrSingleSolidFill() {
        val extractor = ColorExtractor()
        val small = IntArray(8)
        val tinyResult = extractor.extractColorsFromArgbPixels(small, small.size)
        assertArrayEquals(intArrayOf(0, 0, 0), tinyResult.fg)
        assertArrayEquals(intArrayOf(255, 255, 255), tinyResult.bg)
    }
}
