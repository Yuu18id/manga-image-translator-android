package com.yuu18id.mangatranslator.data.textline

import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingOrderSorterTest {

    private val sorter = ReadingOrderSorter()

    private fun block(id: String, left: Float, top: Float, right: Float, bottom: Float): TextBlock {
        return TextBlock(
            lines = emptyList(),
            text = id,
            boundingBox = RectF(left, top, right, bottom)
        )
    }

    @Test
    fun sortRtl_placesTallRightBubbleBeforeShorterUpperLeftBubbleInSameRow() {
        // Upper-right tall bubble overlaps upper-left bubble vertically, even though
        // upper-right's centerY (160) is slightly below upper-left's bottom (150).
        val upperLeft = block("UL", left = 50f, top = 100f, right = 150f, bottom = 150f)
        val upperRightTall = block("UR", left = 300f, top = 80f, right = 400f, bottom = 240f)
        val bottom = block("BOT", left = 180f, top = 280f, right = 280f, bottom = 340f)

        val sorted = sorter.sort(listOf(upperLeft, bottom, upperRightTall), isRtl = true)

        assertEquals(listOf("UR", "UL", "BOT"), sorted.map { it.text })
    }

    @Test
    fun sortRtl_doesNotMergeVerticallyStackedColumnBubblesThroughTallSidebar() {
        val leftTop = block("L_TOP", left = 50f, top = 80f, right = 150f, bottom = 130f)
        val rightSidebar = block("R_SIDE", left = 320f, top = 90f, right = 400f, bottom = 270f)
        val leftMid = block("L_MID", left = 50f, top = 160f, right = 150f, bottom = 220f)

        val sorted = sorter.sort(listOf(leftMid, rightSidebar, leftTop), isRtl = true)

        assertEquals(listOf("R_SIDE", "L_TOP", "L_MID"), sorted.map { it.text })
    }

    @Test
    fun sortLtr_ordersSameBandLeftToRight() {
        val left = block("L", left = 50f, top = 100f, right = 150f, bottom = 160f)
        val right = block("R", left = 300f, top = 95f, right = 400f, bottom = 175f)
        val nextRow = block("N", left = 60f, top = 220f, right = 160f, bottom = 280f)

        val sorted = sorter.sort(listOf(nextRow, right, left), isRtl = false)

        assertEquals(listOf("L", "R", "N"), sorted.map { it.text })
    }
}
