package com.yuu18id.mangatranslator.domain.usecase

import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateImageUseCaseTest {

    @Test
    fun resolveReadingOrderRtl_respectsExplicitLanguageAndAutoDetection() {
        val horizontalEnglishBlock = TextBlock(
            lines = emptyList(),
            text = "Hello there!",
            boundingBox = RectF(0f, 0f, 100f, 40f),
            isVertical = false
        )
        val horizontalKoreanBlock = TextBlock(
            lines = emptyList(),
            text = "안녕하세요",
            boundingBox = RectF(0f, 0f, 100f, 40f),
            isVertical = false
        )
        val verticalJapaneseBlock = TextBlock(
            lines = emptyList(),
            text = "おはよう",
            boundingBox = RectF(0f, 0f, 40f, 120f),
            isVertical = true
        )

        assertTrue(TranslateImageUseCase.resolveReadingOrderRtl(Language.JPN, listOf(horizontalEnglishBlock)))
        assertTrue(TranslateImageUseCase.resolveReadingOrderRtl(Language.CHS, listOf(horizontalEnglishBlock)))
        assertFalse(TranslateImageUseCase.resolveReadingOrderRtl(Language.ENG, listOf(verticalJapaneseBlock)))
        assertFalse(TranslateImageUseCase.resolveReadingOrderRtl(Language.KOR, listOf(horizontalKoreanBlock)))

        // Auto mode (sourceLang == null)
        assertTrue(TranslateImageUseCase.resolveReadingOrderRtl(null, listOf(verticalJapaneseBlock)))
        assertFalse(TranslateImageUseCase.resolveReadingOrderRtl(null, listOf(horizontalEnglishBlock)))
        assertFalse(TranslateImageUseCase.resolveReadingOrderRtl(null, listOf(horizontalKoreanBlock)))

        // Narrow English/Korean block with vertical aspect shape must still resolve LTR by detected script
        val narrowEnglishBlock = horizontalEnglishBlock.copy(
            boundingBox = RectF(0f, 0f, 40f, 120f),
            isVertical = true
        )
        assertFalse(TranslateImageUseCase.resolveReadingOrderRtl(null, listOf(narrowEnglishBlock)))
    }

    @Test
    fun wrapQuadsAsBlocks_preservesAdjacentDetectionsAsSeparateBlocks() {
        val leftQuad = Quadrilateral.fromBlockBounds(
            left = 100f,
            top = 100f,
            right = 200f,
            bottom = 260f,
            bubbleBounds = RectF(80f, 80f, 220f, 280f)
        )
        val rightQuad = Quadrilateral.fromBlockBounds(
            left = 205f,
            top = 100f,
            right = 310f,
            bottom = 260f
        )

        val blocks = TranslateImageUseCase.wrapQuadsAsBlocks(listOf(leftQuad, rightQuad))
        assertEquals(2, blocks.size)
        assertEquals(80f, blocks[0].bubbleBounds!!.left, 0.01f)
        assertEquals(205f, blocks[1].boundingBox.left, 0.01f)
        assertTrue(blocks[0].isVertical)
    }
}
