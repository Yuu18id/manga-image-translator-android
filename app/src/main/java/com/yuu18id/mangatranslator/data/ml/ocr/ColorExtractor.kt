package com.yuu18id.mangatranslator.data.ml.ocr

import android.graphics.Bitmap
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimRegistry
import com.yuu18id.mangatranslator.data.ml.ScratchMemoryTrimmable
import com.yuu18id.mangatranslator.domain.model.TextColor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class ColorExtractor @Inject constructor() : ScratchMemoryTrimmable {

    private class ColorHistogramScratch {
        var pixels: IntArray = IntArray(0)
        val binCounts = IntArray(4096)
        val binR = LongArray(4096)
        val binG = LongArray(4096)
        val binB = LongArray(4096)
        val activeBins = IntArray(4096)
        val fgCandidateBins = IntArray(128)

        fun ensurePixels(size: Int): IntArray {
            if (pixels.size >= size) return pixels
            return IntArray(size).also { pixels = it }
        }
    }

    private val scratch = ColorHistogramScratch()

    init {
        ScratchMemoryTrimRegistry.register(this)
    }

    override fun trimScratchMemory() {
        synchronized(scratch) {
            scratch.pixels = IntArray(0)
        }
    }

    /**
     * Extracts foreground (text strokes) and background (balloon/panel interior) colors
     * using multi-bin color histogram clustering and contrast separation.
     */
    fun extractColorsFromBitmap(bitmap: Bitmap): TextColor {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 4 || h < 4) {
            return TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
        }

        val totalPixels = w * h
        synchronized(scratch) {
            val pixels = scratch.ensurePixels(totalPixels)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            return extractColorsFromPixelsLocked(pixels, totalPixels)
        }
    }

    /**
     * Extracts foreground and background colors directly from an already-read ARGB pixel buffer
     * of length >= [pixelCount], avoiding an extra JNI `bitmap.getPixels` copy.
     */
    fun extractColorsFromArgbPixels(pixels: IntArray, pixelCount: Int): TextColor {
        if (pixelCount < 16 || pixels.size < pixelCount) {
            return TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
        }
        synchronized(scratch) {
            return extractColorsFromPixelsLocked(pixels, pixelCount)
        }
    }

    private fun extractColorsFromPixelsLocked(pixels: IntArray, totalPixels: Int): TextColor {
        val binCounts = scratch.binCounts
        val binR = scratch.binR
        val binG = scratch.binG
        val binB = scratch.binB
        val activeBins = scratch.activeBins

        var activeCount = 0
        var totalSampled = 0
        val step = if (totalPixels > 20000) 2 else 1
        var i = 0
        while (i < totalPixels) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val bin = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            if (binCounts[bin] == 0) {
                activeBins[activeCount++] = bin
            }
            binCounts[bin]++
            binR[bin] += r.toLong()
            binG[bin] += g.toLong()
            binB[bin] += b.toLong()
            totalSampled++
            i += step
        }

        try {
            if (totalSampled == 0 || activeCount == 0) {
                return TextColor(intArrayOf(0, 0, 0), intArrayOf(255, 255, 255))
            }

            // Find dominant background bin in O(activeCount) without sorting all 4096 bins
            var dominantBgBin = activeBins[0]
            var bgCount = binCounts[dominantBgBin]
            for (k in 1 until activeCount) {
                val bin = activeBins[k]
                val count = binCounts[bin]
                if (count > bgCount) {
                    bgCount = count
                    dominantBgBin = bin
                }
            }

            val bgR = (binR[dominantBgBin] / bgCount).toInt()
            val bgG = (binG[dominantBgBin] / bgCount).toInt()
            val bgB = (binB[dominantBgBin] / bgCount).toInt()
            val bgLum = (299 * bgR + 587 * bgG + 114 * bgB) / 1000

            // Filter to only bins meeting minTextPixelCount (at most ~83 bins) before sorting descending
            val minTextPixelCount = (totalSampled * 0.012f).toInt().coerceAtLeast(3)
            val candidates = scratch.fgCandidateBins
            var candidateCount = 0
            for (k in 0 until activeCount) {
                val bin = activeBins[k]
                if (bin != dominantBgBin && binCounts[bin] >= minTextPixelCount && candidateCount < candidates.size) {
                    candidates[candidateCount++] = bin
                }
            }
            for (k in 1 until candidateCount) {
                val keyBin = candidates[k]
                val keyCount = binCounts[keyBin]
                var m = k - 1
                while (m >= 0 && binCounts[candidates[m]] < keyCount) {
                    candidates[m + 1] = candidates[m]
                    m--
                }
                candidates[m + 1] = keyBin
            }

            // Find the text stroke cluster: the most prominent minority cluster with sufficient contrast against the balloon
            var fgR = 0
            var fgG = 0
            var fgB = 0
            var foundFg = false

            for (idx in 0 until candidateCount) {
                val bin = candidates[idx]
                val count = binCounts[bin]

                val r = (binR[bin] / count).toInt()
                val g = (binG[bin] / count).toInt()
                val b = (binB[bin] / count).toInt()
                val lum = (299 * r + 587 * g + 114 * b) / 1000

                val colorDist = abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
                val lumDist = abs(lum - bgLum)

                if (colorDist > 40 || lumDist > 30) {
                    fgR = r
                    fgG = g
                    fgB = b
                    foundFg = true
                    break
                }
            }

            if (!foundFg) {
                if (bgLum > 128) {
                    fgR = 0; fgG = 0; fgB = 0
                } else {
                    fgR = 255; fgG = 255; fgB = 255
                }
            }

            return TextColor(
                fg = intArrayOf(fgR, fgG, fgB),
                bg = intArrayOf(bgR, bgG, bgB)
            )
        } finally {
            // Reset only touched histogram buckets
            for (idx in 0 until activeCount) {
                val bin = activeBins[idx]
                binCounts[bin] = 0
                binR[bin] = 0L
                binG[bin] = 0L
                binB[bin] = 0L
            }
        }
    }
}
