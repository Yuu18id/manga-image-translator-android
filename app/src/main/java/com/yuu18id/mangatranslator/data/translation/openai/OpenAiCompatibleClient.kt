package com.yuu18id.mangatranslator.data.translation.openai

import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.data.translation.prompt.LlmResponseParser
import com.yuu18id.mangatranslator.di.NetworkModule
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared client for all OpenAI-compatible `/chat/completions` LLM translation providers
 * (OpenAI, DeepSeek, Groq, GLM, OpenRouter, and Custom/Local endpoints).
 *
 * Centralizes API key trimming, optional custom headers, nullable JSON field safety,
 * and structured provider error reporting.
 */
@Singleton
class OpenAiCompatibleClient @Inject constructor(
    private val client: OkHttpClient
) {
    @Serializable
    internal data class Message(
        val role: String,
        val content: String? = null
    )

    @Serializable
    internal data class ChatRequest(
        val model: String,
        val messages: List<Message>
    )

    @Serializable
    internal data class ErrorPayload(
        val message: String? = null
    )

    @Serializable
    internal data class ChatResponse(
        val choices: List<Choice> = emptyList(),
        val error: ErrorPayload? = null
    ) {
        @Serializable
        data class Choice(
            val message: Message? = null,
            val finish_reason: String? = null
        )
    }

    suspend fun executeChatCompletion(
        url: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        providerName: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String = withContext(Dispatchers.IO) {
        val requestBody = ChatRequest(
            model = model.trim(),
            messages = listOf(
                Message(role = "system", content = systemPrompt),
                Message(role = "user", content = userPrompt)
            )
        )

        val body = DEFAULT_JSON.encodeToString(requestBody).toRequestBody(JSON_MEDIA_TYPE)
        val requestBuilder = Request.Builder()
            .url(url)
            .post(body)

        val cleanKey = apiKey.trim()
        if (cleanKey.isNotBlank()) {
            requestBuilder.addHeader("Authorization", "Bearer $cleanKey")
        }
        for ((headerName, headerValue) in extraHeaders) {
            requestBuilder.addHeader(headerName, headerValue)
        }

        NetworkModule.awaitCall(client, requestBuilder.build()).use { response ->
            val responseBody = NetworkModule.readBoundedResponseBody(response)
            if (!response.isSuccessful) {
                throw Exception(LlmErrorFormatter.formatHttpError(providerName, response.code, responseBody))
            }
            if (responseBody.isBlank()) {
                throw Exception("$providerName: Empty response")
            }
            parseChatCompletionResponse(responseBody, providerName, DEFAULT_JSON)
        }
    }

    suspend fun translateBlocks(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig,
        translatorType: TranslatorType,
        settingsRepository: SettingsRepository,
        url: String,
        providerName: String,
        defaultModel: String = translatorType.defaultModel,
        extraHeaders: Map<String, String> = emptyMap(),
        selectedModelProvider: suspend () -> String? = {
            settingsRepository.getModel(translatorType).firstOrNull()
        }
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(translatorType).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("$providerName: API key not set")
        }

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = LlmPromptConfig.buildUserPrompt(sourceLang, targetLang, textBlocks)
        val systemPrompt = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt)
        val selectedModel = selectedModelProvider()?.trim()?.takeIf { it.isNotBlank() }
            ?: defaultModel

        val content = executeChatCompletion(
            url = url,
            apiKey = apiKey,
            model = selectedModel,
            systemPrompt = systemPrompt,
            userPrompt = prompt,
            providerName = providerName,
            extraHeaders = extraHeaders
        )

        return LlmResponseParser.applyToBlocksValidated(content, textBlocks, providerName = providerName)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        internal val DEFAULT_JSON = Json { ignoreUnknownKeys = true }

        internal fun parseChatCompletionResponse(
            responseBody: String,
            providerName: String,
            json: Json = DEFAULT_JSON
        ): String {
            val chatResponse = json.decodeFromString<ChatResponse>(responseBody)
            chatResponse.error?.message?.takeIf { it.isNotBlank() }?.let { errMsg ->
                throw Exception(LlmErrorFormatter.formatProviderMessage(providerName, errMsg))
            }
            val firstChoice = chatResponse.choices.firstOrNull()
                ?: throw Exception("$providerName: Empty response")
            val content = firstChoice.message?.content
            if (content.isNullOrBlank()) {
                val reason = firstChoice.finish_reason ?: "unknown"
                if (reason.contains("filter", ignoreCase = true) || reason.contains("safety", ignoreCase = true)) {
                    throw Exception("$providerName: Blocked ($reason)")
                }
                throw Exception("$providerName: Empty response ($reason)")
            }
            return content
        }
    }
}
