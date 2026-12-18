package com.yuu18id.mangatranslator.data.translation.prompt

import com.yuu18id.mangatranslator.domain.model.TextBlock

/**
 * LLM Translation Prompt Configuration
 *
 * Separates user-editable translation persona/style instructions from the hard-coded
 * output format contracts required by [LlmResponseParser] and single-line fallbacks.
 */
object LlmPromptConfig {

    private val LEGACY_FORMAT_LINE_REGEX = Regex(
        """^(?:Output each segment with its prefix format.*|<\|?\d+\|?>.*)$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Default persona/style template exposed to the UI so users can customize tone,
     * character voice, or terminology without exposing or breaking output format tags.
     */
    fun getDefaultTemplate(targetLang: String = "{target_lang}"): String {
        return """
You are an expert manga and comic dialogue translator specializing in translating text into $targetLang.
Maintain the original emotional tone, character voice, and natural phrasing faithfully.
""".trimIndent()
    }

    private fun resolvePersona(targetLang: String, customPrompt: String?): String {
        if (customPrompt.isNullOrBlank()) {
            return getDefaultTemplate(targetLang)
        }
        val substituted = customPrompt
            .replace("{target_lang}", targetLang, ignoreCase = true)
            .replace("{target}", targetLang, ignoreCase = true)
        val cleaned = substituted
            .lines()
            .filterNot { LEGACY_FORMAT_LINE_REGEX.matches(it.trim()) }
            .joinToString("\n")
            .trim()
        return cleaned.ifBlank { getDefaultTemplate(targetLang) }
    }

    private fun buildBatchOutputContract(targetLang: String): String {
        return """
Output format requirements (strict):
- Translate line by line in exact 1:1 correspondence with each numbered input segment.
- Output each translated segment with its prefix format (<|number|>) and provide ONLY the $targetLang translation without notes, explanations, or raw text:
<|1|>[Translation in $targetLang]
<|2|>[Translation in $targetLang]
""".trimIndent()
    }

    private fun buildSingleOutputContract(targetLang: String): String {
        return "Output format requirements (strict): Output ONLY the $targetLang translation without numbering, prefixes, notes, explanations, or raw source text."
    }

    private fun composeSystemPrompt(
        targetLang: String,
        customPrompt: String?,
        outputContract: String
    ): String {
        val persona = resolvePersona(targetLang, customPrompt)
        return "$persona\n\n$outputContract"
    }

    /**
     * Builds the System Prompt for numbered multi-block translation by combining the
     * active persona (default or user-customized) with the hard-coded `<|number|>` format contract.
     */
    fun getSystemPrompt(targetLang: String, customPrompt: String? = null): String {
        return composeSystemPrompt(
            targetLang = targetLang,
            customPrompt = customPrompt,
            outputContract = buildBatchOutputContract(targetLang)
        )
    }

    /**
     * Builds the System Prompt for single-block fallback translation without numbered
     * multi-line prefix examples.
     */
    fun getSingleSystemPrompt(targetLang: String, customPrompt: String? = null): String {
        return composeSystemPrompt(
            targetLang = targetLang,
            customPrompt = customPrompt,
            outputContract = buildSingleOutputContract(targetLang)
        )
    }

    /**
     * Builds the User Prompt sent to the LLM model.
     * Uses standard manga-image-translator `<|1|>` prefix format.
     */
    fun buildUserPrompt(
        sourceLang: String,
        targetLang: String,
        textBlocks: List<TextBlock>
    ): String {
        return buildString {
            append("Translate the following manga dialogue from $sourceLang into $targetLang. Keep the exact prefix <|number|> for each line:\n")
            textBlocks.forEachIndexed { index, block ->
                append("<|${index + 1}|>${block.text.trim()}\n")
            }
        }.trimEnd()
    }

    /**
     * Builds a prompt for translating a single dialogue block (used for fallback when batch merges bubbles).
     */
    fun buildSingleUserPrompt(
        sourceLang: String,
        targetLang: String,
        text: String
    ): String {
        return "Translate the following manga dialogue from $sourceLang into $targetLang. Output ONLY the translation without explanations:\n${text.trim()}"
    }
}
