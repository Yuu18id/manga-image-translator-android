package com.yuu18id.mangatranslator.data.translation

import android.graphics.RectF
import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.textline.DictionaryFilter
import com.yuu18id.mangatranslator.data.textline.PostTranslationVerifier
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranslationBlockProcessorTest {

    private fun createProcessor(): TranslationBlockProcessor {
        return TranslationBlockProcessor(
            dictionaryFilter = DictionaryFilter(),
            textPostProcessor = TextPostProcessor(),
            postTranslationVerifier = PostTranslationVerifier()
        )
    }

    private fun block(
        text: String,
        translatedText: String = "",
        customFontSize: Float? = null,
        language: Language? = Language.JPN
    ): TextBlock {
        return TextBlock(
            lines = emptyList(),
            text = text,
            translatedText = translatedText,
            language = language,
            boundingBox = RectF(0f, 0f, 100f, 100f),
            customFontSize = customFontSize
        )
    }

    @Test
    fun translateAndVerify_skipsDotsOnlyBlocksAndPreservesOriginalOrder() = runBlocking {
        val capturedInput = mutableListOf<String>()
        val fakeTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                capturedInput.addAll(textBlocks.map { it.text })
                assertTrue(
                    "Old translatedText must be cleared before calling translator",
                    textBlocks.all { it.translatedText.isEmpty() }
                )
                return listOf(
                    textBlocks[0].copy(translatedText = "Hello♡"),
                    textBlocks[1].copy(translatedText = "World")
                )
            }

            override fun isAvailable(): Boolean = true
        }

        val input = listOf(
            block("……"),
            block("おはよう", translatedText = "stale"),
            block("....."),
            block("世界")
        )
        val config = TranslatorConfig(
            translatorType = TranslatorType.OPENAI,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        val result = createProcessor().translateAndVerify(input, fakeTranslator, config)

        assertEquals(listOf("おはよう", "世界"), capturedInput)
        assertEquals(4, result.size)
        assertEquals("", result[0].translatedText)
        assertEquals(Language.JPN, result[0].language)
        assertEquals("Hello♥", result[1].translatedText)
        assertEquals(Language.ENG, result[1].language)
        assertEquals("", result[2].translatedText)
        assertEquals("World", result[3].translatedText)
        assertEquals(Language.ENG, result[3].language)
    }

    @Test
    fun translateAndVerify_rejectsHallucinatedScriptMismatchAndPromptLeakage() = runBlocking {
        val fakeTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                return listOf(
                    textBlocks[0].copy(translatedText = "これは日本語のままです"),
                    textBlocks[1].copy(translatedText = "CRITICAL OUTPUT FORMAT: DO NOT MERGE speech bubbles"),
                    textBlocks[2].copy(translatedText = "I am fine.")
                )
            }

            override fun isAvailable(): Boolean = true
        }

        val input = listOf(
            block("テスト一"),
            block("テスト二"),
            block("元気です")
        )
        val config = TranslatorConfig(
            translatorType = TranslatorType.GEMINI,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        val result = createProcessor().translateAndVerify(input, fakeTranslator, config)

        assertEquals("", result[0].translatedText)
        assertEquals(Language.JPN, result[0].language)
        assertEquals("", result[1].translatedText)
        assertEquals(Language.JPN, result[1].language)
        assertEquals("I am fine.", result[2].translatedText)
        assertEquals(Language.ENG, result[2].language)
    }

    @Test
    fun translateAndVerify_clearsCustomFontSizeOnlyWhenRequested() = runBlocking {
        val fakeTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                return textBlocks.map { it.copy(translatedText = "Okay") }
            }

            override fun isAvailable(): Boolean = true
        }

        val input = listOf(block("了解", customFontSize = 36f))
        val config = TranslatorConfig(
            translatorType = TranslatorType.DEEPL,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        val preserved = createProcessor().translateAndVerify(
            input, fakeTranslator, config, clearCustomFontSize = false
        )
        assertEquals(36f, preserved[0].customFontSize)

        val cleared = createProcessor().translateAndVerify(
            input, fakeTranslator, config, clearCustomFontSize = true
        )
        assertNull(cleared[0].customFontSize)
    }

    @Test
    fun translateAndVerify_rethrowsCancellationException() = runBlocking {
        val cancellingTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                throw CancellationException("Job cancelled")
            }

            override fun isAvailable(): Boolean = true
        }

        val input = listOf(block("こんにちは"))
        val config = TranslatorConfig(
            translatorType = TranslatorType.OPENAI,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        try {
            createProcessor().translateAndVerify(input, cancellingTranslator, config)
            fail("Expected CancellationException to propagate")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun translateAndVerify_preservesManualOnlyTextboxesWithoutSendingToTranslator() = runBlocking {
        val sentTexts = mutableListOf<String>()
        val fakeTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                sentTexts.addAll(textBlocks.map { it.text })
                return textBlocks.map { it.copy(translatedText = "Translated") }
            }

            override fun isAvailable(): Boolean = true
        }

        val manualBlock = TextBlock(
            lines = emptyList(),
            text = "",
            translatedText = "Manual caption",
            language = null,
            boundingBox = RectF(10f, 10f, 120f, 60f),
            isManualBounds = true
        )
        val input = listOf(block("こんにちは"), manualBlock)
        val config = TranslatorConfig(
            translatorType = TranslatorType.OPENAI,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        val result = createProcessor().translateAndVerify(input, fakeTranslator, config)
        assertEquals(listOf("こんにちは"), sentTexts)
        assertEquals("Translated", result[0].translatedText)
        assertEquals("Manual caption", result[1].translatedText)
        assertTrue(result[1].isManualBounds)
    }

    @Test
    fun translateAndVerify_preservesCustomOutlineSettingAcrossRetranslation() = runBlocking {
        val fakeTranslator = object : CloudTranslator {
            override suspend fun translate(
                textBlocks: List<TextBlock>,
                config: TranslatorConfig
            ): List<TextBlock> {
                return textBlocks.map { it.copy(translatedText = "Retranslated") }
            }

            override fun isAvailable(): Boolean = true
        }

        val input = listOf(
            block("了解", customFontSize = 32f).copy(customOutlineEnabled = false),
            block("はい").copy(customOutlineEnabled = true)
        )
        val config = TranslatorConfig(
            translatorType = TranslatorType.DEEPL,
            targetLang = Language.ENG,
            sourceLang = Language.JPN
        )

        val result = createProcessor().translateAndVerify(
            blocks = input,
            translator = fakeTranslator,
            config = config,
            clearCustomFontSize = true
        )

        assertNull(result[0].customFontSize)
        assertEquals(false, result[0].customOutlineEnabled)
        assertFalse(result[0].isOutlineEffective())
        assertEquals(true, result[1].customOutlineEnabled)
        assertTrue(result[1].isOutlineEffective())
    }
}
