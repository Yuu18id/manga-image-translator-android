package com.yuu18id.mangatranslator.data.textline

import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.TextBlock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Sorts speech bubbles into natural manga reading order using horizontal band clustering
 * before sweeping columns (right-to-left for Japanese/Korean/Chinese, left-to-right for Western).
 */
@Singleton
class ReadingOrderSorter @Inject constructor() {

    fun sort(blocks: List<TextBlock>, isRtl: Boolean = true): List<TextBlock> {
        if (blocks.size <= 1) return blocks

        // Sort top-to-bottom so the highest box in each row initializes the horizontal band
        val sortedByTop = blocks.sortedWith(
            compareBy<TextBlock> { it.boundingBox.top }.thenBy { it.boundingBox.centerY() }
        )
        val bands = mutableListOf<MutableList<TextBlock>>()

        for (candidate in sortedByTop) {
            val cRect = candidate.boundingBox
            val targetBand = bands.lastOrNull()?.takeIf { band ->
                belongsToBand(band, cRect)
            }
            if (targetBand != null) {
                targetBand.add(candidate)
            } else {
                bands.add(mutableListOf(candidate))
            }
        }

        val sortedRegions = ArrayList<TextBlock>(blocks.size)
        for (band in bands) {
            if (isRtl) {
                band.sortWith(compareByDescending<TextBlock> { it.boundingBox.centerX() }.thenBy { it.boundingBox.top })
            } else {
                band.sortWith(compareBy<TextBlock> { it.boundingBox.centerX() }.thenBy { it.boundingBox.top })
            }
            sortedRegions.addAll(band)
        }
        return sortedRegions
    }

    private fun belongsToBand(band: List<TextBlock>, candidate: RectF): Boolean {
        val cW = max(1f, candidate.width())
        val cH = max(1f, candidate.height())
        val cCenterY = candidate.centerY()

        var hasVerticalOverlap = false
        for (member in band) {
            val mRect = member.boundingBox
            val mW = max(1f, mRect.width())
            val mH = max(1f, mRect.height())

            val vOverlap = min(mRect.bottom, candidate.bottom) - max(mRect.top, candidate.top)
            val hOverlap = min(mRect.right, candidate.right) - max(mRect.left, candidate.left)

            // Stacked in the same column below an earlier band member -> start a new lower row
            if (hOverlap > 0.35f * min(mW, cW) && vOverlap < 0.25f * min(mH, cH)) {
                return false
            }

            if (vOverlap >= 0.30f * min(mH, cH) ||
                cCenterY in mRect.top..mRect.bottom ||
                mRect.centerY() in candidate.top..candidate.bottom
            ) {
                hasVerticalOverlap = true
            }
        }
        return hasVerticalOverlap
    }
}
