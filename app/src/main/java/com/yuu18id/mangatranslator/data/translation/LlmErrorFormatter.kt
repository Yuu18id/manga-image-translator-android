package com.yuu18id.mangatranslator.data.translation

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal object LlmErrorFormatter {

    private const val MAX_MESSAGE_LEN = 72
    private const val MAX_DISPLAY_LEN = 88
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val TRAILING_ADVICE_SENTENCE_REGEX = Regex(
        "\\.\\s+(?:Please|Try|You can)\\b.*$",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_WRAPPER_MESSAGES = setOf(
        "provider returned error",
        "bad request",
        "error",
        "unknown error"
    )

    fun formatHttpError(providerName: String, statusCode: Int, rawBody: String): String {
        val statusFallback = mapHttpStatus(statusCode)
        val extracted = extractBodyMessage(rawBody)
        val clean = cleanMessage(extracted, providerName)
        val detail = when {
            clean == null -> statusFallback
            statusFallback != null && clean.lowercase() in GENERIC_WRAPPER_MESSAGES -> statusFallback
            else -> clean
        }
        return if (detail != null) {
            "$providerName ($statusCode): $detail"
        } else {
            "$providerName: HTTP $statusCode"
        }
    }

    fun formatProviderMessage(providerName: String, rawMessage: String?): String {
        val cleaned = cleanMessage(rawMessage, providerName) ?: "Translation failed"
        return "$providerName: $cleaned"
    }

    fun formatThrowable(t: Throwable): String {
        return when (t) {
            is OutOfMemoryError -> "Image too large (out of memory)"
            is SocketTimeoutException -> "Request timed out"
            is UnknownHostException, is ConnectException -> "Connection failed"
            is SerializationException -> "Invalid response format"
            else -> {
                val raw = t.message?.trim().orEmpty()
                if (raw.isBlank()) return "Translation failed"
                if (raw.startsWith("Out of Memory", ignoreCase = true) ||
                    raw.startsWith("Memori tidak mencukupi", ignoreCase = true)
                ) {
                    return "Image too large (out of memory)"
                }
                val singleLine = raw
                    .lineSequence()
                    .firstOrNull { it.isNotBlank() }
                    ?.replace(WHITESPACE_REGEX, " ")
                    ?.trim()
                    .orEmpty()
                if (singleLine.isBlank()) return "Translation failed"
                val candidate = singleLine.replace(TRAILING_ADVICE_SENTENCE_REGEX, "").trimEnd('.', ' ')
                truncate(candidate.ifBlank { singleLine }, MAX_DISPLAY_LEN)
            }
        }
    }

    internal fun extractBodyMessage(rawBody: String): String? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("<")) return null
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return extractFromJsonText(trimmed)
        }
        return trimmed
    }

    private fun extractFromJsonText(jsonText: String): String? {
        val element = runCatching { JSON.parseToJsonElement(jsonText) }.getOrNull() ?: return null
        val obj = element as? JsonObject ?: return null

        val errObj = runCatching { obj["error"]?.jsonObject }.getOrNull()
        if (errObj != null) {
            val errMsg = (errObj["message"] as? JsonPrimitive)?.contentOrNull?.trim()
            val nestedRaw = runCatching { errObj["metadata"]?.jsonObject?.get("raw") as? JsonPrimitive }
                .getOrNull()?.contentOrNull?.trim()
            if (!nestedRaw.isNullOrBlank()) {
                val nestedMsg = if (nestedRaw.startsWith("{")) extractFromJsonText(nestedRaw) else nestedRaw
                if (!nestedMsg.isNullOrBlank() &&
                    (errMsg.isNullOrBlank() || errMsg.lowercase() in GENERIC_WRAPPER_MESSAGES)
                ) {
                    return nestedMsg
                }
            }
            if (!errMsg.isNullOrBlank()) return errMsg
            val errDetail = (errObj["detail"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?: (errObj["description"] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!errDetail.isNullOrBlank()) return errDetail
        }

        for (key in listOf("message", "error_description", "detail", "error")) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun cleanMessage(raw: String?, providerName: String): String? {
        val text = raw
            ?.replace(WHITESPACE_REGEX, " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null

        val withoutPrefix = if (text.startsWith("$providerName:", ignoreCase = true)) {
            text.substring(providerName.length + 1).trim()
        } else {
            text
        }
        val withoutAdvice = withoutPrefix.replace(TRAILING_ADVICE_SENTENCE_REGEX, "").trimEnd('.', ' ')
        return truncate(withoutAdvice.ifBlank { withoutPrefix }, MAX_MESSAGE_LEN)
    }

    private fun mapHttpStatus(statusCode: Int): String? = when (statusCode) {
        400 -> "Bad request"
        401 -> "Invalid API key"
        402 -> "Insufficient credits"
        403 -> "Access denied"
        404 -> "Model or endpoint not found"
        408 -> "Request timed out"
        413 -> "Request too large"
        422 -> "Unprocessable request"
        429 -> "Rate limited"
        in 500..599 -> "Server error"
        else -> null
    }

    private fun truncate(text: String, maxLen: Int): String {
        if (text.length <= maxLen) return text
        return text.take((maxLen - 1).coerceAtLeast(1)).trimEnd() + "…"
    }
}
