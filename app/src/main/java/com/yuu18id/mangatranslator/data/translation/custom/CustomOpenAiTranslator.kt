package com.yuu18id.mangatranslator.data.translation.custom

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.translation.openai.OpenAiCompatibleClient
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.data.translation.prompt.LlmResponseParser
import com.yuu18id.mangatranslator.di.NetworkModule
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CustomOpenAiTranslator @Inject constructor(
    private val openAiClient: OpenAiCompatibleClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.CUSTOM).firstOrNull()?.trim() ?: ""
        val baseUrl = settingsRepository.getCustomBaseUrl().firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: "http://localhost:11434/v1"

        val cleanUrl = baseUrl.trimEnd('/')
        val rawChatUrl = if (cleanUrl.endsWith("/chat/completions")) cleanUrl else "$cleanUrl/chat/completions"
        val chatUrl = NetworkModule.validateCustomEndpointUrl(rawChatUrl).toString()

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = LlmPromptConfig.buildUserPrompt(sourceLang, targetLang, textBlocks)
        val systemPrompt = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt)

        val selectedModel = settingsRepository.getModel(TranslatorType.CUSTOM).firstOrNull()
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: "default"

        val content = openAiClient.executeChatCompletion(
            url = chatUrl,
            apiKey = apiKey,
            model = selectedModel,
            systemPrompt = systemPrompt,
            userPrompt = prompt,
            providerName = "Custom OpenAI"
        )

        if (LlmResponseParser.isRefusalResponse(content)) {
            LlmResponseParser.applyToBlocksValidated(content, textBlocks, providerName = "Custom OpenAI")
        }
        val initialResults = LlmResponseParser.applyToBlocks(content, textBlocks)

        // Check if any blocks are missing translations (e.g. model merged multi-part bubbles)
        val missingIndices = initialResults.indices.filter { initialResults[it].translatedText.isBlank() }
        if (missingIndices.isNotEmpty() && textBlocks.size > 1) {
            android.util.Log.w(
                "CustomOpenAi",
                "Batch translation missing ${missingIndices.size}/${textBlocks.size} blocks. Triggering single-line fallback for indices: $missingIndices"
            )
            val updatedResults = initialResults.toMutableList()
            val singleSystemPrompt = LlmPromptConfig.getSingleSystemPrompt(targetLang, config.activeCustomPrompt)
            val host = chatUrl.toHttpUrlOrNull()?.host.orEmpty()
            val maxParallel = if (host.isNotEmpty() && !NetworkModule.isLocalOrPrivateHost(host)) 3 else 1
            val semaphore = Semaphore(maxParallel)
            val fallbackPairs = coroutineScope {
                missingIndices.map { idx ->
                    async(Dispatchers.IO) {
                        val block = textBlocks[idx]
                        if (block.text.isBlank()) return@async idx to null
                        semaphore.withPermit {
                            try {
                                val singlePrompt = LlmPromptConfig.buildSingleUserPrompt(sourceLang, targetLang, block.text)
                                val singleContent = openAiClient.executeChatCompletion(
                                    url = chatUrl,
                                    apiKey = apiKey,
                                    model = selectedModel,
                                    systemPrompt = singleSystemPrompt,
                                    userPrompt = singlePrompt,
                                    providerName = "Custom OpenAI"
                                )
                                val singleCleaned = cleanSingleFallbackResponse(singleContent)
                                if (singleCleaned.isNotBlank() && !LlmResponseParser.isPromptLeakage(singleCleaned)) {
                                    idx to singleCleaned
                                } else {
                                    idx to null
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                android.util.Log.e("CustomOpenAi", "Single-line fallback failed for block $idx: ${e.message}")
                                idx to null
                            }
                        }
                    }
                }.awaitAll()
            }
            for ((idx, cleaned) in fallbackPairs) {
                if (cleaned != null) {
                    updatedResults[idx] = textBlocks[idx].copy(translatedText = cleaned)
                }
            }
            return updatedResults
        }

        return initialResults
    }

    override fun isAvailable(): Boolean = true

    companion object {
        /**
         * Strips `<think>`/`<thought>` reasoning blocks, markdown code fences,
         * and enclosing quotes/brackets from a single-line fallback response.
         */
        internal fun cleanSingleFallbackResponse(singleContent: String): String {
            return LlmResponseParser.parse(singleContent, 1)[0]
                ?.takeIf { it.isNotBlank() }
                ?: LlmResponseParser.cleanDialogueText(singleContent)
        }
    }
}
