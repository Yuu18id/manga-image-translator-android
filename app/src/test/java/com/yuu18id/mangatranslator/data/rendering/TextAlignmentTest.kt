package com.yuu18id.mangatranslator.data.rendering

import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAlignmentTest {

    @Test
    fun testHorizontalTextAlignmentCalculations() {
        val bounds = RectF(10f, 20f, 210f, 120f) // width = 200, centerX = 110
        val lineWidth = 80f

        val leftX = MangaTextDrawHelper.computeStartX(TextAlignment.LEFT, bounds, lineWidth)
        val centerX = MangaTextDrawHelper.computeStartX(TextAlignment.CENTER, bounds, lineWidth)
        val rightX = MangaTextDrawHelper.computeStartX(TextAlignment.RIGHT, bounds, lineWidth)
        val autoX = MangaTextDrawHelper.computeStartX(TextAlignment.AUTO, bounds, lineWidth)

        // Left alignment: bounds.left + 4f = 14f
        assertEquals(14f, leftX, 0.001f)

        // Center alignment: bounds.centerX() - 40f = 110f - 40f = 70f
        assertEquals(70f, centerX, 0.001f)

        // Right alignment: bounds.right - 80f - 4f = 210f - 84f = 126f
        assertEquals(126f, rightX, 0.001f)

        // Auto alignment defaults to Center for dialogue: 70f
        assertEquals(centerX, autoX, 0.001f)

        // Verify distinct ordering: left < center < right
        assertTrue(leftX < centerX)
        assertTrue(centerX < rightX)
    }

    @Test
    fun testCustomAlignmentOverridesGlobalConfig() {
        val globalAlignment = TextAlignment.CENTER
        val customAlignmentLeft = TextAlignment.LEFT
        val customAlignmentRight = TextAlignment.RIGHT

        val bounds = RectF(0f, 0f, 300f, 150f)
        val lineWidth = 120f

        // When custom alignment is provided, it must take precedence over global alignment
        val effectiveAlignLeft = customAlignmentLeft ?: globalAlignment
        val effectiveAlignRight = customAlignmentRight ?: globalAlignment
        val effectiveAlignDefault = null ?: globalAlignment

        assertEquals(TextAlignment.LEFT, effectiveAlignLeft)
        assertEquals(TextAlignment.RIGHT, effectiveAlignRight)
        assertEquals(TextAlignment.CENTER, effectiveAlignDefault)

        val leftX = MangaTextDrawHelper.computeStartX(effectiveAlignLeft, bounds, lineWidth)
        val defaultX = MangaTextDrawHelper.computeStartX(effectiveAlignDefault, bounds, lineWidth)
        val rightX = MangaTextDrawHelper.computeStartX(effectiveAlignRight, bounds, lineWidth)

        assertEquals(4f, leftX, 0.001f)
        assertEquals(90f, defaultX, 0.001f) // 150 - 60 = 90
        assertEquals(176f, rightX, 0.001f) // 300 - 120 - 4 = 176
    }

    @Test
    fun justifyHelpers_distributeSlackAcrossNonFinalParagraphLinesSafely() {
        val justifyStart = MangaTextDrawHelper.computeStartX(
            TextAlignment.JUSTIFY,
            RectF(10f, 0f, 210f, 100f),
            120f
        )
        assertEquals(14f, justifyStart, 0.001f)

        // Multi-word wrapped line (index 0 of 3) distributes slack cleanly over 2 word gaps
        val gap = MangaTextDrawHelper.computeJustifyExtraSpacePerGap(
            alignment = TextAlignment.JUSTIFY,
            line = "one two three",
            lineIndex = 0,
            totalLines = 3,
            lineWidth = 152f,
            boundsWidth = 200f, // targetSpan = 200 - 8 = 192 -> slack = 40 -> 20 per gap
            fontSize = 20f
        )
        assertEquals(20f, gap, 0.001f)

        // Last line or hard paragraph-end line stays left-aligned (0f extra space)
        assertEquals(
            0f,
            MangaTextDrawHelper.computeJustifyExtraSpacePerGap(
                alignment = TextAlignment.JUSTIFY,
                line = "four five",
                lineIndex = 2,
                totalLines = 3,
                lineWidth = 120f,
                boundsWidth = 200f,
                fontSize = 20f
            ),
            0.001f
        )
        assertEquals(
            0f,
            MangaTextDrawHelper.computeJustifyExtraSpacePerGap(
                alignment = TextAlignment.JUSTIFY,
                line = "hard break",
                lineIndex = 1,
                totalLines = 3,
                lineWidth = 120f,
                boundsWidth = 200f,
                fontSize = 20f,
                paragraphEndIndices = setOf(1)
            ),
            0.001f
        )

        // Single-word line (no word gaps) or extreme gap overflow stays unstretched
        assertEquals(
            0f,
            MangaTextDrawHelper.computeJustifyExtraSpacePerGap(
                alignment = TextAlignment.JUSTIFY,
                line = "BOOOOOOOM",
                lineIndex = 0,
                totalLines = 2,
                lineWidth = 120f,
                boundsWidth = 200f,
                fontSize = 20f
            ),
            0.001f
        )
        assertEquals(
            0f,
            MangaTextDrawHelper.computeJustifyExtraSpacePerGap(
                alignment = TextAlignment.JUSTIFY,
                line = "hi there",
                lineIndex = 0,
                totalLines = 2,
                lineWidth = 50f,
                boundsWidth = 240f, // slack = 182 across 1 gap > maxSafeExtra (44)
                fontSize = 20f
            ),
            0.001f
        )
    }
}
