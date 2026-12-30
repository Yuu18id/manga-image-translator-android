package com.yuu18id.mangatranslator.ui.settings

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.data.translation.model.ModelFetcherService
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.domain.model.ApiKeyStatus
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationHelper
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.ImportedFontInfo
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.StoredApiKeyVerification
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject

@Immutable
data class SettingsUiState(
    val config: TranslationConfig = TranslationConfig(),
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val readerMode: ReaderMode = ReaderMode.AUTO,
    val providerStatuses: Map<TranslatorType, ProviderReadinessInfo> = emptyMap(),
    val apiKeys: Map<TranslatorType, String> = emptyMap(),
    val selectedModels: Map<TranslatorType, String> = emptyMap(),
    val cachedModels: Map<TranslatorType, List<AiModelInfo>> = emptyMap(),
    val savedVerifications: Map<TranslatorType, StoredApiKeyVerification> = emptyMap(),
    val isFetchingModels: Map<TranslatorType, Boolean> = emptyMap(),
    val fetchError: Map<TranslatorType, String?> = emptyMap(),
    val customBaseUrl: String = "http://localhost:11434/v1",
    val importedFonts: List<ImportedFontInfo> = emptyList(),
    val hasUnencryptedKeyWarning: Boolean = false,
    val storageBytesUsed: Long = 0L,
    val storagePageCount: Int = 0
) {
    fun getKeyStatus(provider: TranslatorType): ApiKeyStatus {
        return SettingsViewModel.resolveKeyStatus(
            provider = provider,
            apiKey = apiKeys[provider] ?: "",
            customBaseUrl = customBaseUrl,
            savedVerification = savedVerifications[provider],
            isVerifying = isFetchingModels[provider] == true,
            transientError = fetchError[provider]
        )
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val modelFetcherService: ModelFetcherService,
    private val fontManager: FontManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()
    private val verificationJobs = mutableMapOf<TranslatorType, Job>()

    init {
        viewModelScope.launch {
            settingsRepository.getTranslationConfig().collect { config ->
                _uiState.update { it.copy(config = config) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getAppThemeMode().collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getReaderMode().collect { mode ->
                _uiState.update { it.copy(readerMode = mode) }
            }
        }
        viewModelScope.launch {
            settingsRepository.observeProviderReadiness().collect { statuses ->
                _uiState.update { it.copy(providerStatuses = statuses) }
            }
        }
        viewModelScope.launch {
            settingsRepository.getApiKeyVerifications().collect { verifications ->
                _uiState.update { it.copy(savedVerifications = verifications) }
            }
        }
        viewModelScope.launch {
            settingsRepository.hasUnencryptedApiKeys().collect { hasPlaintext ->
                _uiState.update { it.copy(hasUnencryptedKeyWarning = hasPlaintext) }
            }
        }
        viewModelScope.launch {
            historyRepository.getAllTranslations().collect { items ->
                val totalBytes = calculateAppHistoryStorageBytes()
                _uiState.update {
                    it.copy(
                        storageBytesUsed = totalBytes,
                        storagePageCount = items.size
                    )
                }
            }
        }
        loadSettings()
        viewModelScope.launch {
            fontManager.importedFonts.collect { fonts ->
                _uiState.update { it.copy(importedFonts = fonts) }
            }
        }
    }

    private suspend fun calculateAppHistoryStorageBytes(): Long = withContext(Dispatchers.IO) {
        fun dirSize(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        dirSize(File(context.filesDir, "history")) +
            dirSize(File(context.cacheDir, "batch_checkpoints")) +
            dirSize(File(context.cacheDir, "share"))
    }

    fun updateThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsRepository.saveAppThemeMode(mode)
        }
    }

    fun updateReaderMode(mode: ReaderMode) {
        viewModelScope.launch {
            settingsRepository.saveReaderMode(mode)
        }
    }

    private fun loadSettings() {
        viewModelScope.launch {
            val customUrl = settingsRepository.getCustomBaseUrl().first()

            val keysMap = mutableMapOf<TranslatorType, String>()
            val modelsMap = mutableMapOf<TranslatorType, String>()
            val cachedModelsMap = mutableMapOf<TranslatorType, List<AiModelInfo>>()

            for (type in TranslatorType.entries) {
                if (type.requiresApiKey) {
                    keysMap[type] = settingsRepository.getApiKey(type).first()
                }
                if (type.isLlm) {
                    modelsMap[type] = settingsRepository.getModel(type).first()
                    cachedModelsMap[type] = settingsRepository.getCachedModels(type).first()
                }
            }

            _uiState.update {
                it.copy(
                    apiKeys = keysMap,
                    selectedModels = modelsMap,
                    cachedModels = cachedModelsMap,
                    customBaseUrl = customUrl
                )
            }
        }
    }

    private fun updateConfig(transform: (TranslationConfig) -> TranslationConfig) {
        viewModelScope.launch {
            settingsRepository.updateTranslationConfig(transform)
        }
    }

    fun updateTargetLanguage(language: Language) {
        updateConfig { current ->
            current.copy(translator = current.translator.copy(targetLang = language))
        }
    }

    fun updateTranslator(translator: TranslatorType) {
        updateConfig { current ->
            current.copy(translator = current.translator.copy(translatorType = translator))
        }
    }

    fun setUseCustomSystemPrompt(enabled: Boolean) {
        updateConfig { current ->
            current.copy(translator = current.translator.copy(useCustomSystemPrompt = enabled))
        }
    }

    fun updateCustomSystemPrompt(prompt: String) {
        updateConfig { current ->
            current.copy(translator = current.translator.copy(systemPrompt = prompt))
        }
    }

    fun updateDefaultFont(family: CustomFontFamily, importedFontId: String?) {
        updateConfig { current ->
            current.copy(
                render = current.render.copy(
                    defaultFontFamily = family,
                    defaultImportedFontId = importedFontId
                )
            )
        }
    }

    fun updateDefaultTypography(
        disableFontBorder: Boolean,
        outlineWidthRatio: Float?,
        lineSpacingMultiplier: Float?,
        letterSpacing: Float?,
        hyphenWrap: Boolean?
    ) {
        updateConfig { current ->
            current.copy(
                render = current.render.copy(
                    disableFontBorder = disableFontBorder,
                    defaultOutlineWidthRatio = outlineWidthRatio?.let {
                        it.coerceIn(
                            TextBlock.DEFAULT_OUTLINE_WIDTH_RATIO * TextBlock.MIN_OUTLINE_SCALE,
                            TextBlock.DEFAULT_OUTLINE_WIDTH_RATIO * TextBlock.MAX_OUTLINE_SCALE
                        )
                    },
                    defaultLineSpacingMultiplier = lineSpacingMultiplier?.let(TextBlock::clampLineSpacingMultiplier),
                    defaultLetterSpacing = letterSpacing?.let(TextBlock::clampLetterSpacing),
                    defaultHyphenWrap = hyphenWrap
                )
            )
        }
    }

    fun resetDefaultTypography() {
        updateDefaultTypography(
            disableFontBorder = false,
            outlineWidthRatio = null,
            lineSpacingMultiplier = null,
            letterSpacing = null,
            hyphenWrap = null
        )
    }

    suspend fun importCustomFonts(uris: List<Uri>): Result<List<ImportedFontInfo>> {
        return fontManager.importFonts(uris)
    }

    fun deleteImportedFont(fontId: String) {
        viewModelScope.launch {
            fontManager.deleteImportedFont(fontId)
            settingsRepository.updateTranslationConfig { current ->
                if (current.render.defaultImportedFontId == fontId) {
                    current.copy(
                        render = current.render.copy(
                            defaultFontFamily = CustomFontFamily.SYSTEM_DEFAULT,
                            defaultImportedFontId = null
                        )
                    )
                } else {
                    current
                }
            }
        }
    }

    fun getTypefaceForFamily(family: CustomFontFamily) = fontManager.getTypefaceForFamily(family)

    fun getTypefaceForImportedFont(fontId: String?) = fontManager.getTypefaceForImportedFont(fontId)

    fun saveApiKeyDraft(translatorType: TranslatorType, key: String) {
        val cleanKey = key.trim()
        val prevKey = (_uiState.value.apiKeys[translatorType] ?: "").trim()
        if (cleanKey == prevKey) return

        verificationJobs[translatorType]?.cancel()
        _uiState.update { state ->
            val newKeys = state.apiKeys.toMutableMap().apply { put(translatorType, cleanKey) }
            val newErrors = state.fetchError.toMutableMap().apply { put(translatorType, null) }
            val newFetching = state.isFetchingModels.toMutableMap().apply { put(translatorType, false) }
            val newVerifications = state.savedVerifications.toMutableMap().apply { remove(translatorType) }
            state.copy(
                apiKeys = newKeys,
                fetchError = newErrors,
                isFetchingModels = newFetching,
                savedVerifications = newVerifications
            )
        }

        viewModelScope.launch {
            withContext(NonCancellable) {
                val isEncrypted = settingsRepository.saveApiKey(translatorType, cleanKey)
                if (!isEncrypted && cleanKey.isNotBlank()) {
                    android.util.Log.w("SettingsViewModel", "API key for $translatorType was saved unencrypted due to KeyStore hardware unavailability")
                    _uiState.update { it.copy(hasUnencryptedKeyWarning = true) }
                }
                settingsRepository.saveApiKeyVerification(translatorType, null)
            }
        }
    }

    fun selectModel(translatorType: TranslatorType, modelId: String) {
        val cleanModel = modelId.trim()
        _uiState.update { state ->
            val newModels = state.selectedModels.toMutableMap().apply { put(translatorType, cleanModel) }
            state.copy(selectedModels = newModels)
        }
        viewModelScope.launch {
            withContext(NonCancellable) {
                settingsRepository.saveModel(translatorType, cleanModel)
            }
        }
    }

    fun saveCustomBaseUrl(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl == _uiState.value.customBaseUrl.trim()) return

        verificationJobs[TranslatorType.CUSTOM]?.cancel()
        _uiState.update { state ->
            val newErrors = state.fetchError.toMutableMap().apply { put(TranslatorType.CUSTOM, null) }
            val newFetching = state.isFetchingModels.toMutableMap().apply { put(TranslatorType.CUSTOM, false) }
            val newVerifications = state.savedVerifications.toMutableMap().apply { remove(TranslatorType.CUSTOM) }
            state.copy(
                customBaseUrl = cleanUrl,
                fetchError = newErrors,
                isFetchingModels = newFetching,
                savedVerifications = newVerifications
            )
        }
        viewModelScope.launch {
            withContext(NonCancellable) {
                settingsRepository.saveCustomBaseUrl(cleanUrl)
                settingsRepository.saveApiKeyVerification(TranslatorType.CUSTOM, null)
            }
        }
    }

    fun verifyAndFetchProvider(
        provider: TranslatorType,
        draftKey: String? = null,
        draftBaseUrl: String? = null
    ) {
        val effectiveKey = (draftKey ?: _uiState.value.apiKeys[provider] ?: "").trim()
        val effectiveBaseUrl = if (provider == TranslatorType.CUSTOM) {
            (draftBaseUrl ?: _uiState.value.customBaseUrl).trim()
        } else {
            ""
        }

        verificationJobs[provider]?.cancel()

        // Commit draft synchronously into state so there is never stale key/URL on Verify/Fetch click
        _uiState.update { state ->
            val newKeys = state.apiKeys.toMutableMap().apply { put(provider, effectiveKey) }
            val fetching = state.isFetchingModels.toMutableMap().apply { put(provider, true) }
            val errors = state.fetchError.toMutableMap().apply { put(provider, null) }
            state.copy(
                apiKeys = newKeys,
                customBaseUrl = if (provider == TranslatorType.CUSTOM) effectiveBaseUrl else state.customBaseUrl,
                isFetchingModels = fetching,
                fetchError = errors
            )
        }

        verificationJobs[provider] = viewModelScope.launch {
            val isEncrypted = withContext(NonCancellable) {
                val encrypted = settingsRepository.saveApiKey(provider, effectiveKey)
                if (provider == TranslatorType.CUSTOM) {
                    settingsRepository.saveCustomBaseUrl(effectiveBaseUrl)
                }
                encrypted
            }
            if (!isEncrypted && effectiveKey.isNotBlank()) {
                android.util.Log.w("SettingsViewModel", "API key for $provider was saved unencrypted due to KeyStore hardware unavailability")
                _uiState.update { it.copy(hasUnencryptedKeyWarning = true) }
            }

            val result = modelFetcherService.verifyProvider(provider, effectiveKey, effectiveBaseUrl)
            val fingerprint = ApiKeyVerificationHelper.computeFingerprint(provider, effectiveKey, effectiveBaseUrl)

            if (result.isSuccess) {
                val outcome = result.getOrThrow()
                val verifiedRecord = StoredApiKeyVerification(
                    fingerprint = fingerprint,
                    state = ApiKeyVerificationState.VERIFIED,
                    message = null
                )
                settingsRepository.saveApiKeyVerification(provider, verifiedRecord)

                val pickedModel = if (provider.isLlm) {
                    settingsRepository.saveCachedModels(provider, outcome.models)
                    resolveAutoSelectedModel(
                        provider = provider,
                        currentSelected = _uiState.value.selectedModels[provider],
                        fetchedModels = outcome.models
                    )
                } else {
                    null
                }
                if (pickedModel != null) {
                    settingsRepository.saveModel(provider, pickedModel)
                }

                _uiState.update { state ->
                    val fetching = state.isFetchingModels.toMutableMap().apply { put(provider, false) }
                    val errors = state.fetchError.toMutableMap().apply { put(provider, null) }
                    val verifications = state.savedVerifications.toMutableMap().apply { put(provider, verifiedRecord) }
                    val newCached = if (provider.isLlm) {
                        state.cachedModels.toMutableMap().apply { put(provider, outcome.models) }
                    } else {
                        state.cachedModels
                    }
                    val newSelected = if (pickedModel != null) {
                        state.selectedModels.toMutableMap().apply { put(provider, pickedModel) }
                    } else {
                        state.selectedModels
                    }
                    state.copy(
                        isFetchingModels = fetching,
                        cachedModels = newCached,
                        selectedModels = newSelected,
                        savedVerifications = verifications,
                        fetchError = errors
                    )
                }
            } else {
                val err = result.exceptionOrNull()!!
                val errorMsg = LlmErrorFormatter.formatThrowable(err)
                val isAuthError = ModelFetcherService.isAuthRejection(err)
                val invalidRecord = if (isAuthError) {
                    StoredApiKeyVerification(
                        fingerprint = fingerprint,
                        state = ApiKeyVerificationState.INVALID,
                        message = errorMsg
                    ).also { record ->
                        settingsRepository.saveApiKeyVerification(provider, record)
                    }
                } else {
                    null
                }

                _uiState.update { state ->
                    val fetching = state.isFetchingModels.toMutableMap().apply { put(provider, false) }
                    val errors = state.fetchError.toMutableMap().apply { put(provider, errorMsg) }
                    val verifications = if (invalidRecord != null) {
                        state.savedVerifications.toMutableMap().apply { put(provider, invalidRecord) }
                    } else {
                        state.savedVerifications
                    }
                    state.copy(
                        isFetchingModels = fetching,
                        savedVerifications = verifications,
                        fetchError = errors
                    )
                }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepository.clearHistory()
            withContext(Dispatchers.IO) {
                runCatching { File(context.cacheDir, "batch_checkpoints").deleteRecursively() }
                runCatching { File(context.cacheDir, "share").deleteRecursively() }
            }
            val bytes = calculateAppHistoryStorageBytes()
            _uiState.update { it.copy(storageBytesUsed = bytes, storagePageCount = 0) }
        }
    }

    companion object {
        internal fun formatStorageSize(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
        internal fun resolveAutoSelectedModel(
            provider: TranslatorType,
            currentSelected: String?,
            fetchedModels: List<AiModelInfo>
        ): String? {
            if (!provider.isLlm || fetchedModels.isEmpty()) return null
            val trimmed = currentSelected?.trim().orEmpty()
            val shouldPickFirst = trimmed.isBlank() ||
                (provider == TranslatorType.CUSTOM &&
                    trimmed == TranslatorType.CUSTOM.defaultModel &&
                    fetchedModels.none { it.id == trimmed })
            return if (shouldPickFirst) fetchedModels.first().id else null
        }

        internal fun resolveKeyStatus(
            provider: TranslatorType,
            apiKey: String,
            customBaseUrl: String,
            savedVerification: StoredApiKeyVerification?,
            isVerifying: Boolean,
            transientError: String?
        ): ApiKeyStatus {
            if (isVerifying) {
                return ApiKeyStatus(ApiKeyVerificationState.VERIFYING)
            }

            val cleanKey = apiKey.trim()
            if (provider == TranslatorType.PAPAGO) {
                if (cleanKey.isBlank()) {
                    return ApiKeyStatus(ApiKeyVerificationState.UNSET)
                }
                return if (ApiKeyVerificationHelper.isValidPapagoCredentialFormat(cleanKey)) {
                    ApiKeyStatus(ApiKeyVerificationState.UNVERIFIED)
                } else {
                    ApiKeyStatus(ApiKeyVerificationState.INVALID, "Use format clientId:clientSecret")
                }
            }

            if (cleanKey.isBlank() && provider != TranslatorType.CUSTOM) {
                return ApiKeyStatus(ApiKeyVerificationState.UNSET)
            }

            if (!transientError.isNullOrBlank()) {
                return ApiKeyStatus(ApiKeyVerificationState.INVALID, transientError)
            }

            val currentFingerprint = ApiKeyVerificationHelper.computeFingerprint(provider, cleanKey, customBaseUrl)
            if (savedVerification != null && savedVerification.fingerprint == currentFingerprint) {
                return ApiKeyStatus(savedVerification.state, savedVerification.message)
            }

            return ApiKeyStatus(ApiKeyVerificationState.UNVERIFIED)
        }
    }
}
