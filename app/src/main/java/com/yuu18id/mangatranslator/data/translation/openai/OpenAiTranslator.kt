package com.yuu18id.mangatranslator.data.translation.openai

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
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
class OpenAiTranslator @Inject constructor(
    private val openAiClient: OpenAiCompatibleClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.OPENAI).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("OpenAI API Key is missing. Please configure it in Settings.")
        }

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = LlmPromptConfig.buildUserPrompt(sourceLang, targetLang, textBlocks)
        val systemPrompt = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt)
        val selectedModel = settingsRepository.getModel(TranslatorType.OPENAI).firstOrNull()
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: TranslatorType.OPENAI.defaultModel

        val content = openAiClient.executeChatCompletion(
            url = "https://api.openai.com/v1/chat/completions",
            apiKey = apiKey,
            model = selectedModel,
            systemPrompt = systemPrompt,
            userPrompt = prompt,
            providerName = "OpenAI"
        )

        return LlmResponseParser.applyToBlocksValidated(content, textBlocks, providerName = "OpenAI")
    }

    override fun isAvailable(): Boolean = true
}
