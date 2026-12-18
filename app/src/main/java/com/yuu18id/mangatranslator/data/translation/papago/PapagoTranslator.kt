package com.yuu18id.mangatranslator.data.translation.papago

import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.di.NetworkModule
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

        // Assume key format is "clientId:clientSecret"
        val parts = apiKey.split(":")
        val clientId = parts.getOrNull(0)?.trim() ?: apiKey
        val clientSecret = parts.getOrNull(1)?.trim() ?: ""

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
                            .url("https://openapi.naver.com/v1/papago/n2mt")
                            .addHeader("X-Naver-Client-Id", clientId)
                            .addHeader("X-Naver-Client-Secret", clientSecret)
                            .post(formBody)
                            .build()

                        val translatedText = client.newCall(request).execute().use { response ->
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
        private val languageDetector = LanguageDetector()

        internal fun toPapagoLanguageCode(lang: com.yuu18id.mangatranslator.domain.model.Language?): String {
            return when (lang) {
                null -> "ko"
                com.yuu18id.mangatranslator.domain.model.Language.ENG -> "en"
                com.yuu18id.mangatranslator.domain.model.Language.JPN -> "ja"
                com.yuu18id.mangatranslator.domain.model.Language.KOR -> "ko"
                com.yuu18id.mangatranslator.domain.model.Language.CHS -> "zh-CN"
                com.yuu18id.mangatranslator.domain.model.Language.CHT -> "zh-TW"
                com.yuu18id.mangatranslator.domain.model.Language.IND -> "id"
                com.yuu18id.mangatranslator.domain.model.Language.POR -> "pt"
                com.yuu18id.mangatranslator.domain.model.Language.VIE -> "vi"
                com.yuu18id.mangatranslator.domain.model.Language.THA -> "th"
                com.yuu18id.mangatranslator.domain.model.Language.DEU -> "de"
                com.yuu18id.mangatranslator.domain.model.Language.RUS -> "ru"
                com.yuu18id.mangatranslator.domain.model.Language.ESP -> "es"
                com.yuu18id.mangatranslator.domain.model.Language.ITA -> "it"
                com.yuu18id.mangatranslator.domain.model.Language.FRA -> "fr"
                com.yuu18id.mangatranslator.domain.model.Language.SWE -> "sv"
                else -> lang.code.lowercase().take(2)
            }
        }
    }
}
