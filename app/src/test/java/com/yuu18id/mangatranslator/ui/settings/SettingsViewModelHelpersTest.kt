package com.yuu18id.mangatranslator.ui.settings

import com.yuu18id.mangatranslator.data.local.SettingsDataStore
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationHelper
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.StoredApiKeyVerification
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsViewModelHelpersTest {

    @Test
    fun resolveKeyStatus_tracksLifecycleAndInvalidatesWhenKeyOrCustomUrlChanges() {
        assertEquals(
            ApiKeyVerificationState.UNSET,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.GEMINI,
                apiKey = "",
                customBaseUrl = "",
                savedVerification = null,
                isVerifying = false,
                transientError = null
            ).state
        )

        val fp = ApiKeyVerificationHelper.computeFingerprint(TranslatorType.GEMINI, "AIzaValid")
        val verifiedRecord = StoredApiKeyVerification(fp, ApiKeyVerificationState.VERIFIED, null)

        assertEquals(
            ApiKeyVerificationState.VERIFIED,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.GEMINI,
                apiKey = "AIzaValid",
                customBaseUrl = "",
                savedVerification = verifiedRecord,
                isVerifying = false,
                transientError = null
            ).state
        )

        // Editing the key invalidates the stale verified status immediately
        assertEquals(
            ApiKeyVerificationState.UNVERIFIED,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.GEMINI,
                apiKey = "AIzaEditedKey",
                customBaseUrl = "",
                savedVerification = verifiedRecord,
                isVerifying = false,
                transientError = null
            ).state
        )

        assertEquals(
            ApiKeyVerificationState.VERIFYING,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.GEMINI,
                apiKey = "AIzaEditedKey",
                customBaseUrl = "",
                savedVerification = verifiedRecord,
                isVerifying = true,
                transientError = "ignored while verifying"
            ).state
        )

        val customFp = ApiKeyVerificationHelper.computeFingerprint(
            TranslatorType.CUSTOM,
            "",
            "http://192.168.1.10:11434/v1"
        )
        val customVerified = StoredApiKeyVerification(customFp, ApiKeyVerificationState.VERIFIED, null)
        assertEquals(
            ApiKeyVerificationState.UNVERIFIED,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.CUSTOM,
                apiKey = "",
                customBaseUrl = "http://192.168.1.11:11434/v1",
                savedVerification = customVerified,
                isVerifying = false,
                transientError = null
            ).state
        )
    }

    @Test
    fun resolveKeyStatus_validatesPapagoCredentialFormatCleanly() {
        assertEquals(
            ApiKeyVerificationState.INVALID,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.PAPAGO,
                apiKey = "onlyClientId",
                customBaseUrl = "",
                savedVerification = null,
                isVerifying = false,
                transientError = null
            ).state
        )
        assertEquals(
            ApiKeyVerificationState.UNVERIFIED,
            SettingsViewModel.resolveKeyStatus(
                provider = TranslatorType.PAPAGO,
                apiKey = "clientId:clientSecret",
                customBaseUrl = "",
                savedVerification = null,
                isVerifying = false,
                transientError = null
            ).state
        )
    }

    @Test
    fun resolveAutoSelectedModel_picksFirstFetchedOnlyWhenMissingOrCustomPlaceholder() {
        val fetched = listOf(
            AiModelInfo(id = "qwen2.5:14b"),
            AiModelInfo(id = "gemma3:12b")
        )
        assertEquals(
            "qwen2.5:14b",
            SettingsViewModel.resolveAutoSelectedModel(
                provider = TranslatorType.CUSTOM,
                currentSelected = TranslatorType.CUSTOM.defaultModel,
                fetchedModels = fetched
            )
        )
        assertNull(
            SettingsViewModel.resolveAutoSelectedModel(
                provider = TranslatorType.CUSTOM,
                currentSelected = "gemma3:12b",
                fetchedModels = fetched
            )
        )
        assertNull(
            SettingsViewModel.resolveAutoSelectedModel(
                provider = TranslatorType.GEMINI,
                currentSelected = "gemini-2.0-flash",
                fetchedModels = listOf(AiModelInfo(id = "gemini-2.5-flash"))
            )
        )
    }

    @Test
    fun containsUnencryptedApiKey_detectsFallbackPlaintextWhileIgnoringEncryptedAndBlank() {
        assertFalse(SettingsDataStore.containsUnencryptedApiKey(listOf(null, "", "   ", "enc:v1:abc123==")))
        assertTrue(SettingsDataStore.containsUnencryptedApiKey(listOf("enc:v1:abc123==", "sk-plaintext-fallback")))
    }
}
