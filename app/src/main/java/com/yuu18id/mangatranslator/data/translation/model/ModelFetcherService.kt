package com.yuu18id.mangatranslator.data.translation.model

import android.util.Log
import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.di.NetworkModule
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModelFetcherService @Inject constructor(
    private val client: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val fetchClient = client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    class ProviderHttpException(
        val statusCode: Int,
        message: String
    ) : Exception(message)

    class MissingApiKeyException(message: String) : Exception(message)

    data class ProviderVerificationResult(
        val models: List<AiModelInfo> = emptyList()
    )

    companion object {
        private const val TAG = "ModelFetcherService"

        internal fun resolveCustomModelsUrl(baseUrl: String): String {
            val cleanUrl = if (baseUrl.isBlank()) {
                "http://localhost:11434/v1"
            } else {
                baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')
            }
            return if (cleanUrl.endsWith("/models")) cleanUrl else "$cleanUrl/models"
        }

        internal fun resolveDeepLUsageUrl(apiKey: String): String {
            val cleanKey = apiKey.trim()
            return if (cleanKey.endsWith(":fx", ignoreCase = true)) {
                "https://api-free.deepl.com/v2/usage"
            } else {
                "https://api.deepl.com/v2/usage"
            }
        }

        fun isAuthRejection(t: Throwable): Boolean {
            return t is MissingApiKeyException ||
                (t is ProviderHttpException && (t.statusCode == 401 || t.statusCode == 403))
        }
    }

    suspend fun verifyProvider(
        provider: TranslatorType,
        apiKey: String,
        customBaseUrl: String = ""
    ): Result<ProviderVerificationResult> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        try {
            if (provider == TranslatorType.DEEPL) {
                verifyDeepLKey(cleanKey)
                return@withContext Result.success(ProviderVerificationResult())
            }

            val models = when (provider) {
                TranslatorType.OPENROUTER -> fetchOpenRouterModels(cleanKey)
                TranslatorType.OPENAI -> fetchOpenAiModels(cleanKey)
                TranslatorType.GEMINI -> fetchGeminiModels(cleanKey)
                TranslatorType.CLAUDE -> fetchClaudeModels(cleanKey)
                TranslatorType.GROQ -> fetchGroqModels(cleanKey)
                TranslatorType.DEEPSEEK -> fetchDeepSeekModels(cleanKey)
                TranslatorType.GLM -> fetchGlmModels(cleanKey)
                TranslatorType.CUSTOM -> fetchCustomModels(cleanKey, customBaseUrl)
                else -> return@withContext Result.failure(
                    IllegalArgumentException("${provider.displayName} does not support key verification")
                )
            }

            if (models.isNotEmpty()) {
                Result.success(ProviderVerificationResult(models = models))
            } else {
                Result.failure(Exception("No models returned by ${provider.displayName}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to verify/fetch for ${provider.displayName}: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun requireApiKey(provider: TranslatorType, apiKey: String) {
        if (apiKey.isBlank()) {
            throw MissingApiKeyException("${provider.displayName}: API key required")
        }
    }

    private fun executeGetJson(
        url: String,
        providerName: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (name, value) -> requestBuilder.addHeader(name, value) }

        return fetchClient.newCall(requestBuilder.build()).execute().use { response ->
            val body = NetworkModule.readBoundedResponseBody(
                response,
                NetworkModule.MODEL_CATALOG_MAX_RESPONSE_BYTES
            )
            if (!response.isSuccessful) {
                val formatted = LlmErrorFormatter.formatHttpError(providerName, response.code, body)
                throw ProviderHttpException(response.code, formatted)
            }
            body
        }
    }

    private fun verifyDeepLKey(apiKey: String) {
        requireApiKey(TranslatorType.DEEPL, apiKey)
        executeGetJson(
            url = resolveDeepLUsageUrl(apiKey),
            providerName = "DeepL",
            headers = mapOf("Authorization" to "DeepL-Auth-Key $apiKey")
        )
    }

    private fun fetchOpenRouterModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.OPENROUTER, apiKey)
        val authHeaders = mapOf("Authorization" to "Bearer $apiKey")
        // Verify key scope first because /api/v1/models is a public endpoint
        executeGetJson(
            url = "https://openrouter.ai/api/v1/key",
            providerName = "OpenRouter",
            headers = authHeaders
        )

        val body = executeGetJson(
            url = "https://openrouter.ai/api/v1/models",
            providerName = "OpenRouter",
            headers = authHeaders
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: id
            AiModelInfo(id = id, displayName = name, description = "")
        }.sortedBy { it.id }
    }

    private fun fetchOpenAiModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.OPENAI, apiKey)
        val body = executeGetJson(
            url = "https://api.openai.com/v1/models",
            providerName = "OpenAI",
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val id = (element as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            if (id.startsWith("gpt-") || id.startsWith("o1") || id.startsWith("o3") || id.startsWith("o4") || id.startsWith("chatgpt")) {
                AiModelInfo(id = id, displayName = id, description = "")
            } else null
        }.sortedBy { it.id }
    }

    private fun fetchGeminiModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.GEMINI, apiKey)
        val body = executeGetJson(
            url = "https://generativelanguage.googleapis.com/v1beta/models",
            providerName = "Gemini",
            headers = mapOf("x-goog-api-key" to apiKey)
        )
        if (body.isEmpty()) return emptyList()
        val modelsArray = (json.parseToJsonElement(body) as? JsonObject)?.get("models") as? JsonArray ?: return emptyList()
        return modelsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: name
            val methods = (obj["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                ?: emptyList()

            if ("generateContent" in methods && (name.contains("gemini") || name.contains("gemma"))) {
                val cleanId = name.removePrefix("models/")
                AiModelInfo(id = cleanId, displayName = displayName, description = "")
            } else null
        }.sortedBy { it.id }
    }

    private fun fetchClaudeModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.CLAUDE, apiKey)
        val body = executeGetJson(
            url = "https://api.anthropic.com/v1/models",
            providerName = "Claude",
            headers = mapOf(
                "x-api-key" to apiKey,
                "anthropic-version" to "2023-06-01"
            )
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = obj["display_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: id
            AiModelInfo(id = id, displayName = name, description = "")
        }.sortedBy { it.id }
    }

    private fun fetchGroqModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.GROQ, apiKey)
        val body = executeGetJson(
            url = "https://api.groq.com/openai/v1/models",
            providerName = "Groq",
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val active = obj["active"]?.jsonPrimitive?.contentOrNull != "false"
            if (active && !id.contains("whisper")) {
                AiModelInfo(id = id, displayName = id, description = "")
            } else null
        }.sortedBy { it.id }
    }

    private fun fetchDeepSeekModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.DEEPSEEK, apiKey)
        val body = executeGetJson(
            url = "https://api.deepseek.com/models",
            providerName = "DeepSeek",
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val id = (element as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            AiModelInfo(id = id, displayName = id, description = "")
        }.sortedBy { it.id }
    }

    private fun fetchGlmModels(apiKey: String): List<AiModelInfo> {
        requireApiKey(TranslatorType.GLM, apiKey)
        val body = executeGetJson(
            url = "https://open.bigmodel.cn/api/paas/v4/models",
            providerName = "GLM",
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        if (body.isEmpty()) return emptyList()
        val dataArray = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val id = (element as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            AiModelInfo(id = id, displayName = id, description = "")
        }.sortedBy { it.id }
    }

    private fun fetchCustomModels(apiKey: String, baseUrl: String): List<AiModelInfo> {
        val url = NetworkModule.validateCustomEndpointUrl(resolveCustomModelsUrl(baseUrl)).toString()
        val headers = if (apiKey.isNotBlank()) mapOf("Authorization" to "Bearer $apiKey") else emptyMap()
        val body = executeGetJson(url = url, providerName = "Custom OpenAI", headers = headers)
        if (body.isEmpty()) return emptyList()
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val dataArray = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyList()
        return dataArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["model"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val name = obj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: id
            AiModelInfo(id = id, displayName = name, description = "")
        }.sortedBy { it.id }
    }
}
