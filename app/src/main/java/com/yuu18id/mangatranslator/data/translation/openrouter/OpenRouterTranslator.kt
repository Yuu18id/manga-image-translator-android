package com.yuu18id.mangatranslator.data.translation.openrouter

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.translation.openai.OpenAiCompatibleClient
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.data.translation.prompt.LlmResponseParser
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OpenRouterTranslator @Inject constructor(
    private val openAiClient: OpenAiCompatibleClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.OPENROUTER).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("OpenRouter API Key is missing. Please set it in Settings.")
        }

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = LlmPromptConfig.buildUserPrompt(sourceLang, targetLang, textBlocks)
        val systemPrompt = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt)
        val selectedModel = settingsRepository.getOpenRouterModel().firstOrNull()
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: "google/gemini-2.0-flash-001"

        val content = openAiClient.executeChatCompletion(
            url = "https://openrouter.ai/api/v1/chat/completions",
            apiKey = apiKey,
            model = selectedModel,
            systemPrompt = systemPrompt,
            userPrompt = prompt,
            providerName = "OpenRouter",
            extraHeaders = mapOf(
                "HTTP-Referer" to "https://github.com/Yuu18id/manga-image-translator-android",
                "X-Title" to "Manga Image Translator Android"
            )
        )

        return LlmResponseParser.applyToBlocksValidated(content, textBlocks, providerName = "OpenRouter")
    }

    override fun isAvailable(): Boolean = true
}
