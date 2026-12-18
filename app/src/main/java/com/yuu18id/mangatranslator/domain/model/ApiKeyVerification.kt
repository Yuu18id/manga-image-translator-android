package com.yuu18id.mangatranslator.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.security.MessageDigest

enum class ApiKeyVerificationState {
    UNSET,
    UNVERIFIED,
    VERIFYING,
    VERIFIED,
    INVALID
}

@Immutable
data class ApiKeyStatus(
    val state: ApiKeyVerificationState = ApiKeyVerificationState.UNSET,
    val message: String? = null
)

@Serializable
data class StoredApiKeyVerification(
    val fingerprint: String,
    val state: ApiKeyVerificationState,
    val message: String? = null
)

object ApiKeyVerificationHelper {
    fun computeFingerprint(
        provider: TranslatorType,
        apiKey: String,
        customBaseUrl: String = ""
    ): String {
        val cleanKey = apiKey.trim()
        val cleanUrl = customBaseUrl.trim().trimEnd('/')
        val raw = when (provider) {
            TranslatorType.CUSTOM -> "$cleanKey|$cleanUrl"
            else -> {
                if (cleanKey.isBlank()) return ""
                cleanKey
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                append(((digest[i].toInt() ushr 4) and 0xF).toString(16))
                append((digest[i].toInt() and 0xF).toString(16))
            }
        }
    }

    fun isValidPapagoCredentialFormat(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        val parts = trimmed.split(":")
        return parts.size == 2 && parts[0].trim().isNotEmpty() && parts[1].trim().isNotEmpty()
    }
}
