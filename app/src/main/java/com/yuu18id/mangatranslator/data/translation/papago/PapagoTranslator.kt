package com.yuu18id.mangatranslator.data.translation.papago

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.di.NetworkModule
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PapagoTranslator @Inject constructor(
    private val client: OkHttpClient,
    private val settingsRepository: SettingsRepository
) : CloudTranslator {

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class PapagoResponse(
        val message: MessageBlock? = null
    ) {
        @Serializable
        data class MessageBlock(
            val result: ResultBlock? = null
        )
        
        @Serializable
        data class ResultBlock(
            val translatedText: String = ""
        )
    }

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val apiKey = settingsRepository.getApiKey(TranslatorType.PAPAGO).firstOrNull()?.trim()
        if (apiKey.isNullOrBlank()) {
            throw Exception("Papago: API key not set")
        }

        // Expected Naver Cloud Platform Papago credential format: "clientId:clientSecret"
        val parts = apiKey.split(":", limit = 2)
        val clientId = parts.getOrNull(0)?.trim().orEmpty()
        val clientSecret = parts.getOrNull(1)?.trim().orEmpty()
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw Exception("Papago: Invalid API key format. Expected 'clientId:clientSecret'.")
        }

        val resolvedSourceLang = config.sourceLang ?: languageDetector.detectSourceLanguage(textBlocks.map { it.text })
        val targetLangCode = toPapagoLanguageCode(config.targetLang)
        val sourceLangCode = toPapagoLanguageCode(resolvedSourceLang)

        val semaphore = Semaphore(3)
        return coroutineScope {
            textBlocks.map { block ->
                async(Dispatchers.IO) {
                    if (block.text.isBlank()) return@async block

                    semaphore.withPermit {
                        val formBody = FormBody.Builder()
                            .add("source", sourceLangCode)
                            .add("target", targetLangCode)
                            .add("text", block.text)
                            .build()

                        val request = Request.Builder()
                            .url(NCP_PAPAGO_NMT_URL)
                            .addHeader("X-NCP-APIGW-API-KEY-ID", clientId)
                            .addHeader("X-NCP-APIGW-API-KEY", clientSecret)
                            .post(formBody)
                            .build()

                        val translatedText = NetworkModule.awaitCall(client, request).use { response ->
                            if (!response.isSuccessful) {
                                val errBody = NetworkModule.readBoundedResponseBody(response)
                                throw Exception(LlmErrorFormatter.formatHttpError("Papago", response.code, errBody))
                            }
                            if (response.body == null) throw Exception("Papago: Empty response")
                            val responseBody = NetworkModule.readBoundedResponseBody(response)
                            val papagoResponse = json.decodeFromString<PapagoResponse>(responseBody)
                            papagoResponse.message?.result?.translatedText ?: ""
                        }

                        block.copy(translatedText = translatedText)
                    }
                }
            }.awaitAll()
        }
    }

    override fun isAvailable(): Boolean = true

    companion object {
        private const val NCP_PAPAGO_NMT_URL = "https://papago.apigw.ntruss.com/nmt/v1/translation"
        private val languageDetector = LanguageDetector()

        internal fun toPapagoLanguageCode(lang: Language?): String {
            return when (lang) {
                null -> "auto"
                Language.ENG -> "en"
                Language.JPN -> "ja"
                Language.KOR -> "ko"
                Language.CHS -> "zh-CN"
                Language.CHT -> "zh-TW"
                Language.IND -> "id"
                Language.POR -> "pt"
                Language.VIE -> "vi"
                Language.THA -> "th"
                Language.DEU -> "de"
                Language.RUS -> "ru"
                Language.ESP -> "es"
                Language.ITA -> "it"
                Language.FRA -> "fr"
                Language.SWE -> "sv"
                Language.POL -> "pl"
                Language.TUR -> "tr"
                else -> lang.code.lowercase().take(2)
            }
        }
    }
}
