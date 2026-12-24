package com.yuu18id.mangatranslator.data.translation.claude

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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ClaudeTranslator @Inject constructor(
    private val client: OkHttpClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    @Serializable
    private data class Message(val role: String, val content: String)

    @Serializable
    private data class ClaudeRequest(
        val model: String,
        val max_tokens: Int = 4096,
        val system: String,
        val messages: List<Message>
    )

    @Serializable
    internal data class ContentBlock(val type: String = "text", val text: String? = null)

    @Serializable
    internal data class ClaudeResponse(val content: List<ContentBlock> = emptyList())

    companion object {
        private val DEFAULT_JSON = Json { ignoreUnknownKeys = true }

        internal fun parseClaudeResponse(responseBody: String, json: Json = DEFAULT_JSON): String {
            val claudeResponse = json.decodeFromString<ClaudeResponse>(responseBody)
            return claudeResponse.content
                .filter { it.type == "text" && !it.text.isNullOrBlank() }
                .joinToString("\n") { it.text!!.trim() }
                .ifBlank {
                    claudeResponse.content.firstOrNull { !it.text.isNullOrBlank() }?.text ?: ""
                }
        }
    }

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.CLAUDE).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("Claude: API key not set")
        }

        val sourceLang = config.sourceLang?.displayName ?: "Auto"
        val targetLang = config.targetLang.displayName
        val prompt = LlmPromptConfig.buildUserPrompt(
            sourceLang,
            targetLang,
            textBlocks
        )

        val selectedModel = settingsRepository.getModel(TranslatorType.CLAUDE).firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: TranslatorType.CLAUDE.defaultModel

        val requestBody = ClaudeRequest(
            model = selectedModel,
            system = LlmPromptConfig.getSystemPrompt(targetLang, config.activeCustomPrompt),
            messages = listOf(Message(role = "user", content = prompt))
        )

        val body = DEFAULT_JSON.encodeToString(requestBody).toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .post(body)
            .build()

        val content = withContext(Dispatchers.IO) {
            NetworkModule.awaitCall(client, request).use { response ->
                if (!response.isSuccessful) {
                    val errBody = NetworkModule.readBoundedResponseBody(response)
                    throw Exception(LlmErrorFormatter.formatHttpError("Claude", response.code, errBody))
                }
                if (response.body == null) throw Exception("Claude: Empty response")
                val responseBody = NetworkModule.readBoundedResponseBody(response)
                parseClaudeResponse(responseBody, DEFAULT_JSON)
            }
        }

        return LlmResponseParser.applyToBlocksValidated(
            content = content,
            textBlocks = textBlocks,
            providerName = "Claude"
        )
    }

    override fun isAvailable(): Boolean = true
}
