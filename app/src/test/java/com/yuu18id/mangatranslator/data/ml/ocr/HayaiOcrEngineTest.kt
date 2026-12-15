package com.yuu18id.mangatranslator.data.ml.ocr

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HayaiOcrEngineTest {

    private fun makeLine(x: Float, y: Float, w: Float, h: Float): Quadrilateral {
        val pts = listOf(
            PointF(x, y),
            PointF(x + w, y),
            PointF(x + w, y + h),
            PointF(x, y + h)
        )
        return Quadrilateral(pts = pts, isVertical = h > w)
    }

    @Test
    fun isExtremeDenseBlock_allowsStandardAndMediumMultiLineBlocksInSinglePass() {
        val dummyBox = RectF(0f, 0f, 200f, 350f)

        // 4 lines normal narration box -> Hayai handles in single pass (unlike Manga-OCR)
        val block4 = TextBlock(
            lines = List(4) { i -> makeLine(i * 30f, 0f, 24f, 260f) },
            text = "",
            boundingBox = dummyBox,
            isVertical = true
        )
        assertFalse(HayaiOcrEngine.isExtremeDenseBlock(block4))

        // 5 moderately sized lines -> still well within p384 budget
        val block5Small = TextBlock(
            lines = List(5) { i -> makeLine(i * 28f, 0f, 24f, 220f) },
            text = "",
            boundingBox = RectF(0f, 0f, 150f, 220f),
            isVertical = true
        )
        assertFalse(HayaiOcrEngine.isExtremeDenseBlock(block5Small))

        // Giant 6-line full-height narration box (> 600px tall, wide area) -> extreme fallback
        val giantBlock = TextBlock(
            lines = List(6) { i -> makeLine(i * 55f, 0f, 45f, 760f) },
            text = "",
            boundingBox = RectF(0f, 0f, 340f, 760f),
            isVertical = true
        )
        assertTrue(HayaiOcrEngine.isExtremeDenseBlock(giantBlock))
    }

    @Test
    fun hasRepetitiveTokenLoop_permitsValidCjkRepetitionWhileStoppingRunawayLoops() {
        // 5 repetitions of same content token allowed (e.g. stuttering / SFX), 6th breaks
        val fiveSame = List(5) { 42L }
        assertFalse(HayaiOcrEngine.hasRepetitiveTokenLoop(fiveSame, 42L, isPunctuation = false))
        val sixSame = List(6) { 42L }
        assertTrue(HayaiOcrEngine.hasRepetitiveTokenLoop(sixSame, 42L, isPunctuation = false))

        // Punctuation allowed up to 14 repetitions
        val thirteenPunct = List(13) { 863L }
        assertFalse(HayaiOcrEngine.hasRepetitiveTokenLoop(thirteenPunct, 863L, isPunctuation = true))
        val fourteenPunct = List(14) { 863L }
        assertTrue(HayaiOcrEngine.hasRepetitiveTokenLoop(fourteenPunct, 863L, isPunctuation = true))

        // 2-token cycle of 4 cycles (8 tokens) triggers break; 3 cycles (6 tokens) allowed (e.g. ドキドキドキ)
        val threeCycles = listOf(10L, 20L, 10L, 20L, 10L)
        assertFalse(HayaiOcrEngine.hasRepetitiveTokenLoop(threeCycles, 20L, isPunctuation = false))
        val fourCyclesPrefix = listOf(10L, 20L, 10L, 20L, 10L, 20L, 10L)
        assertTrue(HayaiOcrEngine.hasRepetitiveTokenLoop(fourCyclesPrefix, 20L, isPunctuation = false))
    }

    @Test
    fun buildInitialPastAttentionMask_copiesVisValidAndAppendsBosOne() {
        val visValid = longArrayOf(1L, 1L, 1L, 0L, 1L)
        val out = LongArray(16)
        val total = HayaiOcrEngine.writeInitialPastAttentionMask(visValid, visValid.size, out)
        assertEquals(6, total)
        assertEquals(listOf(1L, 1L, 1L, 0L, 1L, 1L), out.take(total))
    }

    @Test
    fun findArgMaxTokenId_returnsPeakIndexWithinVocabCount() {
        val logits = floatArrayOf(-5.0f, 1.2f, 4.75f, 3.9f, -0.5f)
        assertEquals(2L, HayaiOcrEngine.findArgMaxTokenId(logits, logits.size))
        assertEquals(1L, HayaiOcrEngine.findArgMaxTokenId(logits, 2))
    }

    @Test
    fun mergeOverlappingLines_handlesOverlapAndDirectionSeparators() {
        assertEquals(
            "案内二人きりになっちゃうけど...リサちゃん大丈夫?",
            HayaiOcrEngine.mergeOverlappingLines(
                listOf("案内二人きりになっちゃうけど...", "なっちゃうけど...リサちゃん大丈夫?"),
                isVertical = true
            )
        )
        assertEquals(
            "Hello world",
            HayaiOcrEngine.mergeOverlappingLines(listOf("Hello", "world"), isVertical = false)
        )
    }

    @Test
    fun planDenseMaskChunks_splitsHorizontalLinesTopToBottomWithoutCuttingLines() {
        val width = 700
        val height = 420
        val rowCounts = IntArray(height)
        val colCounts = IntArray(width)
        // Continuous horizontal span across 40..660 so vertical projection is 1 wide band
        for (x in 40..660) colCounts[x] = 120
        // 4 separated horizontal text rows
        val lineRanges = listOf(30..80, 120..170, 210..260, 300..350)
        for (r in lineRanges) {
            for (y in r) rowCounts[y] = 280
        }

        val chunks = HayaiOcrEngine.planDenseMaskChunks(
            rowCounts = rowCounts,
            colCounts = colCounts,
            width = width,
            height = height,
            hintIsVertical = false
        )

        assertTrue("Expected >= 2 horizontal sub-chunks, got ${chunks.size}", chunks.size >= 2)
        assertFalse(chunks.first().isVertical)
        for (i in 0 until chunks.size - 1) {
            assertTrue("Horizontal chunks must be ordered top-to-bottom", chunks[i].top < chunks[i + 1].top)
        }
    }

    @Test
    fun planDenseMaskChunks_splitsVerticalColumnsRightToLeftAndSkipsSingleBlob() {
        val width = 460
        val height = 520
        val rowCounts = IntArray(height)
        val colCounts = IntArray(width)
        for (y in 40..480) rowCounts[y] = 150
        // 4 separated vertical text columns
        val colRanges = listOf(40..90, 140..190, 250..300, 360..410)
        for (c in colRanges) {
            for (x in c) colCounts[x] = 280
        }

        val vChunks = HayaiOcrEngine.planDenseMaskChunks(
            rowCounts = rowCounts,
            colCounts = colCounts,
            width = width,
            height = height,
            hintIsVertical = true
        )

        assertTrue("Expected >= 2 vertical sub-chunks, got ${vChunks.size}", vChunks.size >= 2)
        assertTrue(vChunks.first().isVertical)
        for (i in 0 until vChunks.size - 1) {
            assertTrue("Vertical chunks must be ordered right-to-left", vChunks[i].left > vChunks[i + 1].left)
        }

        // Single continuous title blob must NOT be split
        val singleRow = IntArray(300) { if (it in 50..250) 200 else 0 }
        val singleCol = IntArray(600) { if (it in 40..560) 150 else 0 }
        assertTrue(
            HayaiOcrEngine.planDenseMaskChunks(singleRow, singleCol, width = 600, height = 300, hintIsVertical = false)
                .isEmpty()
        )
    }

    @Test
    fun planDenseMaskChunks_separatesLinesDespiteSmallNoiseBridgesAndKeepsFullOrthogonalWidth() {
        val width = 500
        val height = 280
        // Simulate stray 6px mask pixels bridging gaps while peak line density is 220px
        val rowCounts = IntArray(height) { 6 }
        val colCounts = IntArray(width) { 40 }
        for (y in 20..70) rowCounts[y] = 220
        for (y in 95..145) rowCounts[y] = 210
        for (y in 170..220) rowCounts[y] = 225

        val chunks = HayaiOcrEngine.planDenseMaskChunks(
            rowCounts = rowCounts,
            colCounts = colCounts,
            width = width,
            height = height,
            hintIsVertical = false
        )

        assertTrue("Peak-relative threshold should separate lines despite 6px gap bridges", chunks.size >= 2)
        // Must retain full orthogonal width so faint edge characters outside mask bounds are never clipped
        assertEquals(0, chunks.first().left)
        assertEquals(width, chunks.first().right)
    }

    @Test
    fun planDenseMaskChunks_bisectsTightlyPackedSingleMergedBandAlongInteriorValley() {
        val width = 340
        val height = 320
        val rowCounts = IntArray(height)
        val colCounts = IntArray(width) { if (it in 20..320) 180 else 0 }
        // Solid merged block across 20..300 with an internal 30px dip at 145..175 (~15% of peak)
        for (y in 20..300) {
            rowCounts[y] = if (y in 145..175) 28 else 210
        }

        val chunks = HayaiOcrEngine.planDenseMaskChunks(
            rowCounts = rowCounts,
            colCounts = colCounts,
            width = width,
            height = height,
            hintIsVertical = false
        )

        assertEquals(2, chunks.size)
        assertTrue("Overlapping bisection should overlap slightly around the valley", chunks[0].bottom > chunks[1].top)
        assertTrue(chunks[0].top < chunks[1].top)
    }
}
