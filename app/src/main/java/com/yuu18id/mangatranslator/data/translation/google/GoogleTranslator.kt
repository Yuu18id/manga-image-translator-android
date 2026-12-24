package com.yuu18id.mangatranslator.data.translation.google

import android.net.Uri
import com.yuu18id.mangatranslator.BuildConfig
import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.di.NetworkModule
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoogleTranslator @Inject constructor(
    private val client: OkHttpClient
) : CloudTranslator {

    override suspend fun translate(
        textBlocks: List<TextBlock>,
        config: TranslatorConfig
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val targetLangCode = toGoogleLanguageCode(config.targetLang)
        val sourceLangCode = toGoogleLanguageCode(config.sourceLang)

        val semaphore = Semaphore(4)
        return coroutineScope {
            textBlocks.map { block: TextBlock ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        translateSingleBlock(block, sourceLangCode, targetLangCode)
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun translateSingleBlock(
        block: TextBlock,
        sourceLangCode: String,
        targetLangCode: String
    ): TextBlock {
        if (block.text.isBlank()) return block

        val url = Uri.parse("https://translate.googleapis.com/translate_a/single").buildUpon()
            .appendQueryParameter("client", "gtx")
            .appendQueryParameter("sl", sourceLangCode)
            .appendQueryParameter("tl", targetLangCode)
            .appendQueryParameter("dt", "t")
            .appendQueryParameter("q", block.text)
            .build()
            .toString()

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        val translatedText = try {
            NetworkModule.awaitCall(client, request).use { response ->
                if (!response.isSuccessful) {
                    try {
                        if (BuildConfig.DEBUG) {
                            val errBody = NetworkModule.readBoundedResponseBody(response)
                            android.util.Log.w("GoogleTranslator", "Google translation failed (${response.code}): $errBody")
                        } else {
                            android.util.Log.w("GoogleTranslator", "Google translation failed (${response.code})")
                        }
                    } catch (_: Throwable) {}
                    throw IOException("Google Translate HTTP error (${response.code})")
                }
                if (response.body == null) {
                    throw IOException("Google Translate returned empty body")
                }
                val responseBody = NetworkModule.readBoundedResponseBody(response)
                parseGoogleTranslateResponse(responseBody)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            try {
                android.util.Log.w("GoogleTranslator", "Error parsing Google translation: ${e.message}")
            } catch (_: Throwable) {}
            throw IOException("Failed to parse Google Translate response: ${e.message}", e)
        }

        return block.copy(translatedText = translatedText)
    }

    companion object {
        internal fun parseGoogleTranslateResponse(responseBody: String): String {
            val trimmed = responseBody.trim()
            if (trimmed.isEmpty() || (!trimmed.startsWith("[") && !trimmed.startsWith("{"))) {
                throw IOException("Google Translate returned non-JSON response (possible rate-limit or CAPTCHA)")
            }
            val jsonArray = try {
                Json.parseToJsonElement(trimmed) as? JsonArray
            } catch (e: Exception) {
                throw IOException("Google Translate returned malformed JSON", e)
            } ?: throw IOException("Google Translate returned unexpected JSON format")

            val translationsArray = jsonArray.getOrNull(0) as? JsonArray
                ?: throw IOException("Google Translate response missing translation segments")

            return buildString {
                for (item in translationsArray) {
                    val partArray = item as? JsonArray
                    if (partArray != null && partArray.isNotEmpty()) {
                        append(partArray[0].jsonPrimitive.content)
                    }
                }
            }
        }
    }

    private fun toGoogleLanguageCode(lang: Language?): String {
        if (lang == null) return "auto"
        return when (lang) {
            Language.ENG -> "en"
            Language.JPN -> "ja"
            Language.CHS -> "zh-CN"
            Language.CHT -> "zh-TW"
            Language.KOR -> "ko"
            Language.FRA -> "fr"
            Language.DEU -> "de"
            Language.ESP -> "es"
            Language.IND -> "id"
            Language.ITA -> "it"
            Language.POR -> "pt"
            Language.RUS -> "ru"
            Language.VIE -> "vi"
            Language.ARA -> "ar"
            Language.THA -> "th"
            Language.TUR -> "tr"
            Language.UKR -> "uk"
            Language.POL -> "pl"
            Language.NLD -> "nl"
            Language.CSY -> "cs"
            Language.HUN -> "hu"
            Language.ELL -> "el"
            Language.SWE -> "sv"
            Language.ROM -> "ro"
            Language.HRV -> "hr"
        }
    }

    override fun isAvailable(): Boolean = true
}
