package com.yuu18id.mangatranslator.data.translation.gemini

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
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
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GeminiTranslator @Inject constructor(
    private val client: OkHttpClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    @Serializable
    internal data class GeminiRequest(
        val contents: List<Content>,
        val systemInstruction: Content? = null
    ) {
        @Serializable
        data class Content(val parts: List<Part>? = emptyList())
        @Serializable
        data class Part(val text: String? = null)
    }

    @Serializable
    internal data class PromptFeedback(val blockReason: String? = null)

    @Serializable
    internal data class GeminiResponse(
        val candidates: List<Candidate>? = null,
        val promptFeedback: PromptFeedback? = null
    ) {
        @Serializable
        data class Candidate(
            val content: GeminiRequest.Content? = null,
            val finishReason: String? = null
        )
    }

    companion object {
        private val DEFAULT_JSON = Json { ignoreUnknownKeys = true }

        internal fun parseGeminiResponse(responseBody: String, json: Json = DEFAULT_JSON): String {
            val geminiResponse = json.decodeFromString<GeminiResponse>(responseBody)
            geminiResponse.promptFeedback?.blockReason?.takeIf { it.isNotBlank() }?.let { blockReason ->
                throw Exception("Gemini: Blocked ($blockReason)")
            }
            val candidate = geminiResponse.candidates?.firstOrNull()
            val text = candidate?.content?.parts.orEmpty()
                .mapNotNull { it.text?.takeIf { t -> t.isNotBlank() } }
                .joinToString("\n")
            if (text.isBlank()) {
                val reason = candidate?.finishReason
                if (!reason.isNullOrBlank() && reason != "STOP") {
                    throw Exception("Gemini: Stopped ($reason)")
                }
            }
            return text
        }
    }

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.GEMINI).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("Gemini: API key not set")
        }

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig.buildUserPrompt(
            sourceLang,
            targetLang,
            textBlocks
        )

        val selectedModel = settingsRepository.getModel(TranslatorType.GEMINI).firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: TranslatorType.GEMINI.defaultModel

        val requestBody = GeminiRequest(
            systemInstruction = GeminiRequest.Content(
                parts = listOf(GeminiRequest.Part(text = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt)))
            ),
            contents = listOf(
                GeminiRequest.Content(
                    parts = listOf(GeminiRequest.Part(text = prompt))
                )
            )
        )

        val cleanModel = selectedModel.removePrefix("models/")
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("generativelanguage.googleapis.com")
            .addPathSegment("v1beta")
            .addPathSegment("models")
            .addPathSegment("$cleanModel:generateContent")
            .build()
        val body = DEFAULT_JSON.encodeToString(requestBody).toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(body)
            .build()

        val content = withContext(Dispatchers.IO) {
            NetworkModule.awaitCall(client, request).use { response ->
                if (!response.isSuccessful) {
                    val errBody = NetworkModule.readBoundedResponseBody(response)
                    throw Exception(LlmErrorFormatter.formatHttpError("Gemini", response.code, errBody))
                }
                if (response.body == null) throw Exception("Gemini: Empty response")
                val responseBody = NetworkModule.readBoundedResponseBody(response)
                parseGeminiResponse(responseBody, DEFAULT_JSON)
            }
        }

        return LlmResponseParser.applyToBlocksValidated(
            content = content,
            textBlocks = textBlocks,
            providerName = "Gemini"
        )
    }

    override fun isAvailable(): Boolean = true
}
