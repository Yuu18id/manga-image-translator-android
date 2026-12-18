package com.yuu18id.mangatranslator.domain.usecase

import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.ui.translate.TranslateUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun runTranslationAndInpaintingConcurrently_preservesInpaintedResultWhenTranslationFails() = runBlocking {
        var inpaintCompleted = false
        val outcome = TranslateImageUseCase.runTranslationAndInpaintingConcurrently(
            runTranslation = {
                delay(15)
                throw IllegalStateException("NSFW content blocked")
            },
            runInpainting = {
                delay(45)
                inpaintCompleted = true
                "inpainted-ok"
            }
        )

        assertTrue("Inpainting must not be cancelled when translation fails", inpaintCompleted)
        assertEquals("inpainted-ok", outcome.inpainted)
        assertNotNull(outcome.translationFailure)
        assertNull(outcome.inpaintingFailure)
        assertNull(outcome.translatedBlocks)
    }

    @Test
    fun runTranslationAndInpaintingConcurrently_propagatesCancellationException() = runBlocking {
        var caughtCancel = false
        try {
            TranslateImageUseCase.runTranslationAndInpaintingConcurrently(
                runTranslation = { throw CancellationException("User cancelled") },
                runInpainting = {
                    delay(500)
                    "never"
                }
            )
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
    }

    @Test
    fun translateUiState_reportsRetryCheckpointWhenInpaintedAndBlocksExistWithoutTranslation() {
        val dummyBmp = object : ImageBitmap {
            override val width: Int = 100
            override val height: Int = 100
            override val colorSpace: ColorSpace get() = throw UnsupportedOperationException()
            override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
            override val hasAlpha: Boolean = true
            override fun prepareToDraw() {}
            override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) {}
        }
        val block = TextBlock(lines = emptyList(), text = "すごい", boundingBox = RectF(0f, 0f, 50f, 50f))

        val errorCheckpointState = TranslateUiState(
            originalImage = dummyBmp,
            translatedImage = null,
            inpaintedImage = dummyBmp,
            currentTextBlocks = listOf(block),
            error = "Timeout"
        )
        assertTrue(errorCheckpointState.canFastRetranslate)
        assertTrue(errorCheckpointState.hasRetryCheckpoint)

        val completedState = errorCheckpointState.copy(translatedImage = dummyBmp, error = null)
        assertTrue(completedState.canFastRetranslate)
        assertFalse(completedState.hasRetryCheckpoint)
    }

    @Test
    fun resolveAutoSourceConfig_resolvesCjkeFromOcrBlocksWhenAuto() {
        val autoConfig = TranslationConfig(
            translator = TranslatorConfig(targetLang = Language.IND, sourceLang = null)
        )
        val korBlock = TextBlock(lines = emptyList(), text = "안녕하세요", boundingBox = RectF(0f, 0f, 100f, 40f))
        val chsBlock = TextBlock(lines = emptyList(), text = "这是中文漫画测试", boundingBox = RectF(0f, 0f, 100f, 40f))
        val engBlock = TextBlock(lines = emptyList(), text = "Wait a second!", boundingBox = RectF(0f, 0f, 100f, 40f))
        val jpnBlock = TextBlock(lines = emptyList(), text = "何だと！？", boundingBox = RectF(0f, 0f, 40f, 100f))
        val dotsBlock = TextBlock(lines = emptyList(), text = "……", boundingBox = RectF(0f, 0f, 20f, 20f))

        assertEquals(Language.KOR, TranslateImageUseCase.resolveAutoSourceConfig(autoConfig, listOf(korBlock)).translator.sourceLang)
        assertEquals(Language.CHS, TranslateImageUseCase.resolveAutoSourceConfig(autoConfig, listOf(chsBlock)).translator.sourceLang)
        assertEquals(Language.ENG, TranslateImageUseCase.resolveAutoSourceConfig(autoConfig, listOf(engBlock)).translator.sourceLang)
        assertEquals(Language.JPN, TranslateImageUseCase.resolveAutoSourceConfig(autoConfig, listOf(jpnBlock)).translator.sourceLang)
        assertNull(TranslateImageUseCase.resolveAutoSourceConfig(autoConfig, listOf(dotsBlock)).translator.sourceLang)

        val explicitConfig = TranslationConfig(
            translator = TranslatorConfig(targetLang = Language.IND, sourceLang = Language.CHT)
        )
        assertEquals(
            Language.CHT,
            TranslateImageUseCase.resolveAutoSourceConfig(explicitConfig, listOf(chsBlock)).translator.sourceLang
        )
    }
}
