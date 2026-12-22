package com.yuu18id.mangatranslator.data.translation.deepseek

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.translation.openai.OpenAiCompatibleClient
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeepSeekTranslator @Inject constructor(
    private val openAiClient: OpenAiCompatibleClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> = openAiClient.translateBlocks(
        textBlocks = textBlocks,
        config = config,
        translatorType = TranslatorType.DEEPSEEK,
        settingsRepository = settingsRepository,
        url = "https://api.deepseek.com/chat/completions",
        providerName = "DeepSeek"
    )

    override fun isAvailable(): Boolean = true
}
