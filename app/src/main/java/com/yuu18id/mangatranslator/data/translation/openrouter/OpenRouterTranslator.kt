package com.yuu18id.mangatranslator.data.translation.openrouter

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.translation.openai.OpenAiCompatibleClient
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
    ): List<TextBlock> = openAiClient.translateBlocks(
        textBlocks = textBlocks,
        config = config,
        translatorType = TranslatorType.OPENROUTER,
        settingsRepository = settingsRepository,
        url = "https://openrouter.ai/api/v1/chat/completions",
        providerName = "OpenRouter",
        defaultModel = "google/gemini-2.0-flash-001",
        extraHeaders = mapOf(
            "HTTP-Referer" to "https://github.com/Yuu18id/manga-image-translator-android",
            "X-Title" to "Manga Image Translator Android"
        ),
        selectedModelProvider = { settingsRepository.getOpenRouterModel().firstOrNull() }
    )

    override fun isAvailable(): Boolean = true
}
