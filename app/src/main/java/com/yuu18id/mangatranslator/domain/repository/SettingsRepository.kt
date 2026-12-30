package com.yuu18id.mangatranslator.domain.repository

import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.StoredApiKeyVerification
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface SettingsRepository {
    fun getTranslationConfig(): Flow<TranslationConfig>
    suspend fun saveTranslationConfig(config: TranslationConfig)
    suspend fun updateTranslationConfig(transform: (TranslationConfig) -> TranslationConfig)
    
    fun getApiKey(translatorType: TranslatorType): Flow<String>
    suspend fun saveApiKey(translatorType: TranslatorType, key: String): Boolean
    fun hasUnencryptedApiKeys(): Flow<Boolean> = flowOf(false)

    fun getApiKeyVerifications(): Flow<Map<TranslatorType, StoredApiKeyVerification>>
    suspend fun saveApiKeyVerification(
        translatorType: TranslatorType,
        verification: StoredApiKeyVerification?
    )
    
    fun getModel(translatorType: TranslatorType): Flow<String>
    suspend fun saveModel(translatorType: TranslatorType, modelId: String)
    
    fun getCachedModels(translatorType: TranslatorType): Flow<List<AiModelInfo>>
    suspend fun saveCachedModels(translatorType: TranslatorType, models: List<AiModelInfo>)
    
    fun getCustomBaseUrl(): Flow<String>
    suspend fun saveCustomBaseUrl(url: String)

    fun getOpenRouterModel(): Flow<String>
    suspend fun saveOpenRouterModel(modelId: String)

    fun getCustomSystemPrompt(): Flow<String>
    suspend fun saveCustomSystemPrompt(prompt: String)

    fun getUseCustomSystemPrompt(): Flow<Boolean>
    suspend fun saveUseCustomSystemPrompt(enabled: Boolean)

    suspend fun getNextBatchNumber(): Int
    suspend fun saveNextBatchNumber(nextNumber: Int)

    fun getTypesetStylePresets(): Flow<List<TypesetStylePreset>>
    suspend fun saveTypesetStylePresets(presets: List<TypesetStylePreset>)

    fun getAppThemeMode(): Flow<AppThemeMode> = flowOf(AppThemeMode.SYSTEM)
    suspend fun saveAppThemeMode(mode: AppThemeMode) {}

    fun getReaderMode(): Flow<ReaderMode> = flowOf(ReaderMode.AUTO)
    suspend fun saveReaderMode(mode: ReaderMode) {}

    fun hasCompletedOnboarding(): Flow<Boolean> = flowOf(true)
    suspend fun setOnboardingCompleted(completed: Boolean) {}

    fun observeProviderReadiness(): Flow<Map<TranslatorType, ProviderReadinessInfo>> = flowOf(emptyMap())
}
