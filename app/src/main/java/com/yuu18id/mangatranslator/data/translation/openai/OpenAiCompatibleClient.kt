package com.yuu18id.mangatranslator.data.translation.openai

import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.di.NetworkModule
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

    fun executeChatCompletion(
        url: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        providerName: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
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

        return client.newCall(requestBuilder.build()).execute().use { response ->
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
