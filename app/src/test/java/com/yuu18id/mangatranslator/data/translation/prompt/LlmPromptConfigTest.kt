package com.yuu18id.mangatranslator.data.translation.prompt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmPromptConfigTest {

    @Test
    fun getSystemPrompt_withNullOrBlank_returnsPersonaAndHardcodedBatchContract() {
        val promptNull = LlmPromptConfig.getSystemPrompt("Indonesian", null)
        val promptBlank = LlmPromptConfig.getSystemPrompt("Indonesian", "   ")

        assertTrue(promptNull.contains("Indonesian"))
        assertTrue(promptNull.contains("<|number|>"))
        assertTrue(promptNull.contains("<|1|>"))
        assertTrue(promptNull.contains("<|2|>"))
        assertEquals(promptNull, promptBlank)
    }

    @Test
    fun getSystemPrompt_withCustomPersonaOnly_alwaysEnforcesHardcodedBatchFormatContract() {
        val custom = "Translate casually into {target_lang} with natural tone. Target: {target}"
        val result = LlmPromptConfig.getSystemPrompt("English", custom)

        assertTrue(result.contains("Translate casually into English"))
        assertTrue(result.contains("Target: English"))
        assertFalse(result.contains("{target_lang}"))
        assertFalse(result.contains("{target}"))
        assertTrue(result.contains("<|number|>"))
        assertTrue(result.contains("<|1|>"))
        assertTrue(result.contains("<|2|>"))
    }

    @Test
    fun getDefaultTemplate_onlyContainsEditablePersonaAndTargetPlaceholder() {
        val template = LlmPromptConfig.getDefaultTemplate()
        assertTrue(template.contains("{target_lang}"))
        assertFalse(template.contains("<|number|>"))
        assertFalse(template.contains("<|1|>"))
        assertFalse(template.contains("<|2|>"))
    }

    @Test
    fun getSystemPrompt_stripsLegacyFormatExampleLinesWithoutDuplication() {
        val legacySavedTemplate = """
            You are an expert manga and comic dialogue translator specializing in translating text into {target_lang}.
            Translate line by line, maintaining the original emotional tone and character voice faithfully.
            Output each segment with its prefix format (<|number|>) and provide only the translated text without notes or raw text:
            <|1|>[Translation in {target_lang}]
            <|2|>[Translation in {target_lang}]
        """.trimIndent()

        val result = LlmPromptConfig.getSystemPrompt("Indonesian", legacySavedTemplate)

        assertEquals(1, Regex("""<\|1\|>""").findAll(result).count())
        assertEquals(1, Regex("""<\|2\|>""").findAll(result).count())
    }

    @Test
    fun getSingleSystemPrompt_omitsMultiLineNumberedTagsEvenForLegacyPrompt() {
        val custom = "Use casual tone into {target_lang}."
        val singleResult = LlmPromptConfig.getSingleSystemPrompt("Indonesian", custom)

        assertTrue(singleResult.contains("Use casual tone into Indonesian."))
        assertFalse(singleResult.contains("<|1|>"))
        assertFalse(singleResult.contains("<|2|>"))
        assertFalse(singleResult.contains("<|number|>"))

        val legacySavedTemplate = """
            Translate with snappy dialogue into {target_lang}.
            Output each segment with its prefix format (<|number|>) and provide only the translated text without notes or raw text:
            <|1|>[Translation in {target_lang}]
            <|2|>[Translation in {target_lang}]
        """.trimIndent()
        val singleFromLegacy = LlmPromptConfig.getSingleSystemPrompt("English", legacySavedTemplate)

        assertTrue(singleFromLegacy.contains("Translate with snappy dialogue into English."))
        assertFalse(singleFromLegacy.contains("<|1|>"))
        assertFalse(singleFromLegacy.contains("<|2|>"))
        assertFalse(singleFromLegacy.contains("<|number|>"))
    }

    @Test
    fun translatorConfig_activeCustomPrompt_onlyReturnedWhenEnabledAndNotBlank() {
        val configDisabled = com.yuu18id.mangatranslator.domain.model.TranslatorConfig(
            useCustomSystemPrompt = false,
            systemPrompt = "My custom prompt"
        )
        assertEquals(null, configDisabled.activeCustomPrompt)

        val configEnabledEmpty = com.yuu18id.mangatranslator.domain.model.TranslatorConfig(
            useCustomSystemPrompt = true,
            systemPrompt = "   "
        )
        assertEquals(null, configEnabledEmpty.activeCustomPrompt)

        val configEnabledWithPrompt = com.yuu18id.mangatranslator.domain.model.TranslatorConfig(
            useCustomSystemPrompt = true,
            systemPrompt = "My custom prompt"
        )
        assertEquals("My custom prompt", configEnabledWithPrompt.activeCustomPrompt)
    }
}
