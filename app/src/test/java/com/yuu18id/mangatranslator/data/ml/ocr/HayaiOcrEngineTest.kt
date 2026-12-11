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
}
