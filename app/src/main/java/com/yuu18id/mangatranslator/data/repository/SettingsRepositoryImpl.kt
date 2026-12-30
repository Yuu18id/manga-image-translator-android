package com.yuu18id.mangatranslator.data.repository

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuu18id.mangatranslator.data.local.SettingsDataStore
import com.yuu18id.mangatranslator.data.security.SecurityCrypto
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationHelper
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessState
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.StoredApiKeyVerification
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject

class SettingsRepositoryImpl internal constructor(
    private val settingsDataStore: SettingsDataStore,
    private val modelCatalogCacheDir: File?
) : SettingsRepository {

    @Inject
    constructor(
        settingsDataStore: SettingsDataStore,
        @ApplicationContext context: Context
    ) : this(
        settingsDataStore = settingsDataStore,
        modelCatalogCacheDir = File(context.cacheDir, MODEL_CATALOG_CACHE_DIR_NAME)
    )

    internal constructor(settingsDataStore: SettingsDataStore) : this(
        settingsDataStore = settingsDataStore,
        modelCatalogCacheDir = null
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val cachedModelsState = MutableStateFlow<Map<TranslatorType, List<AiModelInfo>>>(emptyMap())
    private val modelCacheLock = Any()

    companion object {
        private const val MODEL_CATALOG_CACHE_DIR_NAME = "model_catalogs"
        private val PREF_TRANSLATOR_TYPE = stringPreferencesKey("translator_type")
        private val LEGACY_PREF_SOURCE_LANG = stringPreferencesKey("source_lang")
        private val PREF_SOURCE_LANG = stringPreferencesKey("source_lang_v2")
        private val PREF_TARGET_LANG = stringPreferencesKey("target_lang")
        private val PREF_INPAINTING_SIZE = intPreferencesKey("inpainting_size")
        private val PREF_FONT_SIZE_OFFSET = intPreferencesKey("font_size_offset")
        private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
        private const val KEY_CUSTOM_SYSTEM_PROMPT = "custom_system_prompt"
        private const val KEY_USE_CUSTOM_SYSTEM_PROMPT = "use_custom_system_prompt"
        private const val KEY_NEXT_BATCH_NUMBER = "next_batch_number"
        private val PREF_CUSTOM_SYSTEM_PROMPT = stringPreferencesKey(KEY_CUSTOM_SYSTEM_PROMPT)
        private val PREF_USE_CUSTOM_SYSTEM_PROMPT = booleanPreferencesKey(KEY_USE_CUSTOM_SYSTEM_PROMPT)
        private val PREF_DEFAULT_FONT_FAMILY = stringPreferencesKey("default_font_family")
        private val PREF_DEFAULT_IMPORTED_FONT_ID = stringPreferencesKey("default_imported_font_id")
        private val PREF_DISABLE_FONT_BORDER = booleanPreferencesKey("default_disable_font_border")
        private val PREF_DEFAULT_OUTLINE_WIDTH_RATIO = floatPreferencesKey("default_outline_width_ratio")
        private val PREF_DEFAULT_LINE_SPACING_MULTIPLIER = floatPreferencesKey("default_line_spacing_multiplier")
        private val PREF_DEFAULT_LETTER_SPACING = floatPreferencesKey("default_letter_spacing")
        private val PREF_DEFAULT_HYPHEN_WRAP = booleanPreferencesKey("default_hyphen_wrap")
        private val PREF_TYPESET_STYLE_PRESETS = stringPreferencesKey(TypesetStylePreset.PREF_KEY_PRESETS_JSON)
        private val PREF_APP_THEME_MODE = stringPreferencesKey("app_theme_mode")
        private val PREF_READER_MODE = stringPreferencesKey("reader_mode")
        private val PREF_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed_v1")
        internal const val SOURCE_LANG_AUTO = "AUTO"

        internal fun parseStoredSourceLang(rawValue: String?): Language? {
            return when {
                rawValue.isNullOrBlank() || rawValue == SOURCE_LANG_AUTO -> null
                else -> runCatching { Language.valueOf(rawValue) }.getOrNull()
            }
        }
    }

    private fun preferencesToTranslationConfig(prefs: Preferences): TranslationConfig {
        val translatorTypeName = prefs[PREF_TRANSLATOR_TYPE] ?: TranslatorType.GOOGLE.name
        val sourceLangName = prefs[PREF_SOURCE_LANG]
        val defaultLocaleLang = Language.fromLocale()
        val targetLangName = prefs[PREF_TARGET_LANG] ?: defaultLocaleLang.name
        val inpaintingSize = prefs[PREF_INPAINTING_SIZE] ?: 512
        val fontSizeOffset = prefs[PREF_FONT_SIZE_OFFSET] ?: 0
        val systemPrompt = prefs[PREF_CUSTOM_SYSTEM_PROMPT] ?: ""
        val useCustomPrompt = prefs[PREF_USE_CUSTOM_SYSTEM_PROMPT]
            ?: (systemPrompt.isNotBlank())
        val defaultFontName = prefs[PREF_DEFAULT_FONT_FAMILY]
        val defaultImportedId = prefs[PREF_DEFAULT_IMPORTED_FONT_ID]
            ?.takeIf { it.isNotBlank() }
        val disableFontBorder = prefs[PREF_DISABLE_FONT_BORDER] ?: false
        val defaultOutlineWidthRatio = prefs[PREF_DEFAULT_OUTLINE_WIDTH_RATIO]
        val defaultLineSpacingMultiplier = prefs[PREF_DEFAULT_LINE_SPACING_MULTIPLIER]
        val defaultLetterSpacing = prefs[PREF_DEFAULT_LETTER_SPACING]
        val defaultHyphenWrap = prefs[PREF_DEFAULT_HYPHEN_WRAP]

        val translatorType = runCatching { TranslatorType.valueOf(translatorTypeName) }.getOrDefault(TranslatorType.GOOGLE)
        val sourceLang = parseStoredSourceLang(sourceLangName)
        val targetLang = runCatching { Language.valueOf(targetLangName) }.getOrDefault(defaultLocaleLang)

        return TranslationConfig(
            detector = DetectorConfig(),
            ocr = com.yuu18id.mangatranslator.domain.model.OcrConfig(
                ocrType = com.yuu18id.mangatranslator.domain.model.OcrType.HAYAI_OCR
            ),
            translator = TranslatorConfig(
                translatorType = translatorType,
                sourceLang = sourceLang,
                targetLang = targetLang,
                useCustomSystemPrompt = useCustomPrompt,
                systemPrompt = systemPrompt
            ),
            inpainter = InpaintConfig(
                inpaintingSize = inpaintingSize
            ),
            render = RenderConfig(
                fontSizeOffset = fontSizeOffset,
                disableFontBorder = disableFontBorder,
                defaultFontFamily = CustomFontFamily.fromStoredName(defaultFontName),
                defaultImportedFontId = defaultImportedId,
                defaultOutlineWidthRatio = defaultOutlineWidthRatio,
                defaultLineSpacingMultiplier = defaultLineSpacingMultiplier,
                defaultLetterSpacing = defaultLetterSpacing,
                defaultHyphenWrap = defaultHyphenWrap
            )
        )
    }

    private fun writeTranslationConfig(prefs: MutablePreferences, config: TranslationConfig) {
        prefs.remove(LEGACY_PREF_SOURCE_LANG)
        prefs[PREF_TRANSLATOR_TYPE] = config.translator.translatorType.name
        prefs[PREF_SOURCE_LANG] = config.translator.sourceLang?.name ?: SOURCE_LANG_AUTO
        prefs[PREF_TARGET_LANG] = config.translator.targetLang.name
        prefs[PREF_USE_CUSTOM_SYSTEM_PROMPT] = config.translator.useCustomSystemPrompt
        prefs[PREF_CUSTOM_SYSTEM_PROMPT] = config.translator.systemPrompt
        prefs[PREF_INPAINTING_SIZE] = config.inpainter.inpaintingSize
        prefs[PREF_FONT_SIZE_OFFSET] = config.render.fontSizeOffset
        prefs[PREF_DISABLE_FONT_BORDER] = config.render.disableFontBorder
        prefs[PREF_DEFAULT_FONT_FAMILY] = config.render.defaultFontFamily.name
        prefs[PREF_DEFAULT_IMPORTED_FONT_ID] = config.render.defaultImportedFontId ?: ""
        config.render.defaultOutlineWidthRatio?.let { prefs[PREF_DEFAULT_OUTLINE_WIDTH_RATIO] = it }
            ?: prefs.remove(PREF_DEFAULT_OUTLINE_WIDTH_RATIO)
        config.render.defaultLineSpacingMultiplier?.let { prefs[PREF_DEFAULT_LINE_SPACING_MULTIPLIER] = it }
            ?: prefs.remove(PREF_DEFAULT_LINE_SPACING_MULTIPLIER)
        config.render.defaultLetterSpacing?.let { prefs[PREF_DEFAULT_LETTER_SPACING] = it }
            ?: prefs.remove(PREF_DEFAULT_LETTER_SPACING)
        config.render.defaultHyphenWrap?.let { prefs[PREF_DEFAULT_HYPHEN_WRAP] = it }
            ?: prefs.remove(PREF_DEFAULT_HYPHEN_WRAP)
    }

    override fun getTranslationConfig(): Flow<TranslationConfig> {
        return settingsDataStore.preferencesFlow.map(::preferencesToTranslationConfig)
    }

    override suspend fun saveTranslationConfig(config: TranslationConfig) {
        settingsDataStore.editPreferences { prefs ->
            writeTranslationConfig(prefs, config)
        }
    }

    override suspend fun updateTranslationConfig(transform: (TranslationConfig) -> TranslationConfig) {
        settingsDataStore.editPreferences { prefs ->
            val current = preferencesToTranslationConfig(prefs)
            writeTranslationConfig(prefs, transform(current))
        }
    }

    override fun getApiKey(translatorType: TranslatorType): Flow<String> {
        return settingsDataStore.getApiKey(translatorType.name)
    }

    override suspend fun saveApiKey(translatorType: TranslatorType, key: String): Boolean {
        return settingsDataStore.saveApiKey(translatorType.name, key)
    }

    override fun hasUnencryptedApiKeys(): Flow<Boolean> {
        val apiKeyServices = TranslatorType.entries
            .filter { it.requiresApiKey }
            .map { it.name }
        return settingsDataStore.hasUnencryptedApiKeys(apiKeyServices)
    }

    override fun getApiKeyVerifications(): Flow<Map<TranslatorType, StoredApiKeyVerification>> {
        return settingsDataStore.preferencesFlow
            .map { prefs ->
                TranslatorType.entries.mapNotNull { type ->
                    prefs[stringPreferencesKey("api_key_verify_${type.name}")]
                        ?.takeIf { it.isNotBlank() }
                        ?.let { type to it }
                }
            }
            .distinctUntilChanged()
            .map { rawEntries ->
                val result = mutableMapOf<TranslatorType, StoredApiKeyVerification>()
                for ((type, raw) in rawEntries) {
                    runCatching { json.decodeFromString<StoredApiKeyVerification>(raw) }
                        .getOrNull()
                        ?.let { result[type] = it }
                }
                result
            }
    }

    override suspend fun saveApiKeyVerification(
        translatorType: TranslatorType,
        verification: StoredApiKeyVerification?
    ) {
        val prefKey = stringPreferencesKey("api_key_verify_${translatorType.name}")
        settingsDataStore.editPreferences { prefs ->
            if (verification == null) {
                prefs.remove(prefKey)
            } else {
                prefs[prefKey] = json.encodeToString(verification)
            }
        }
    }

    override fun getModel(translatorType: TranslatorType): Flow<String> {
        val defaultModel = translatorType.defaultModel
        return settingsDataStore.getConfigString("model_${translatorType.name}", defaultModel)
    }

    override suspend fun saveModel(translatorType: TranslatorType, modelId: String) {
        settingsDataStore.saveConfigString("model_${translatorType.name}", modelId.trim())
    }

    private fun decodeCachedModelsJson(jsonStr: String): List<AiModelInfo> {
        if (jsonStr.isBlank()) return emptyList()
        return runCatching {
            val decoded = json.decodeFromString<List<AiModelInfo>>(jsonStr)
            // Sanitize old presets with claims
            if (decoded.any { it.displayName.contains("Recommended", ignoreCase = true) }) {
                emptyList()
            } else {
                decoded
            }
        }.getOrDefault(emptyList())
    }

    private fun modelCacheFile(translatorType: TranslatorType): File? {
        val dir = modelCatalogCacheDir ?: return null
        return File(dir, "${translatorType.name}.json")
    }

    private suspend fun ensureModelCatalogLoaded(translatorType: TranslatorType) {
        if (translatorType in cachedModelsState.value) return
        val cacheFile = modelCacheFile(translatorType) ?: return
        val loaded = withContext(Dispatchers.IO) {
            val fromDisk = synchronized(modelCacheLock) {
                if (cacheFile.exists() && cacheFile.length() > 0L) {
                    runCatching { decodeCachedModelsJson(cacheFile.readText(Charsets.UTF_8)) }.getOrNull()
                } else {
                    null
                }
            }
            if (fromDisk != null) {
                fromDisk
            } else {
                // One-time migration from legacy Preferences DataStore entry to cacheDir file
                val legacyKey = stringPreferencesKey("cached_models_${translatorType.name}")
                val legacyRaw = settingsDataStore.preferencesFlow.first()[legacyKey].orEmpty()
                val migrated = decodeCachedModelsJson(legacyRaw)
                if (legacyRaw.isNotEmpty()) {
                    if (migrated.isNotEmpty()) {
                        writeModelCatalogFile(cacheFile, migrated)
                    }
                    settingsDataStore.editPreferences { prefs -> prefs.remove(legacyKey) }
                }
                migrated
            }
        }
        cachedModelsState.update { current ->
            if (translatorType in current) current else current + (translatorType to loaded)
        }
    }

    private fun writeModelCatalogFile(cacheFile: File, models: List<AiModelInfo>) {
        synchronized(modelCacheLock) {
            cacheFile.parentFile?.let { dir ->
                if (!dir.exists()) dir.mkdirs()
            }
            val encoded = json.encodeToString(models)
            val tmpFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            try {
                tmpFile.writeText(encoded, Charsets.UTF_8)
                if (!tmpFile.renameTo(cacheFile)) {
                    cacheFile.writeText(encoded, Charsets.UTF_8)
                }
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    override fun getCachedModels(translatorType: TranslatorType): Flow<List<AiModelInfo>> {
        if (modelCatalogCacheDir == null) {
            return settingsDataStore.getConfigString("cached_models_${translatorType.name}", "")
                .distinctUntilChanged()
                .map(::decodeCachedModelsJson)
        }
        return flow {
            ensureModelCatalogLoaded(translatorType)
            emitAll(
                cachedModelsState
                    .map { it[translatorType].orEmpty() }
                    .distinctUntilChanged()
            )
        }
    }

    override suspend fun saveCachedModels(translatorType: TranslatorType, models: List<AiModelInfo>) {
        val cacheFile = modelCacheFile(translatorType)
        if (cacheFile == null) {
            val jsonStr = json.encodeToString(models)
            settingsDataStore.saveConfigString("cached_models_${translatorType.name}", jsonStr)
            return
        }
        withContext(Dispatchers.IO) {
            writeModelCatalogFile(cacheFile, models)
            // Ensure no bulky legacy copy remains in Preferences DataStore
            val legacyKey = stringPreferencesKey("cached_models_${translatorType.name}")
            settingsDataStore.editPreferences { prefs ->
                if (prefs.contains(legacyKey)) prefs.remove(legacyKey)
            }
        }
        cachedModelsState.update { it + (translatorType to models) }
    }

    override fun getCustomBaseUrl(): Flow<String> {
        return settingsDataStore.getConfigString(KEY_CUSTOM_BASE_URL, "http://localhost:11434/v1")
    }

    override suspend fun saveCustomBaseUrl(url: String) {
        settingsDataStore.saveConfigString(KEY_CUSTOM_BASE_URL, url.trim())
    }

    override fun getOpenRouterModel(): Flow<String> {
        return getModel(TranslatorType.OPENROUTER)
    }

    override suspend fun saveOpenRouterModel(modelId: String) {
        saveModel(TranslatorType.OPENROUTER, modelId)
    }

    override fun getCustomSystemPrompt(): Flow<String> {
        return settingsDataStore.getConfigString(KEY_CUSTOM_SYSTEM_PROMPT, "")
    }

    override suspend fun saveCustomSystemPrompt(prompt: String) {
        settingsDataStore.saveConfigString(KEY_CUSTOM_SYSTEM_PROMPT, prompt)
    }

    override fun getUseCustomSystemPrompt(): Flow<Boolean> {
        return settingsDataStore.getConfigBoolean(KEY_USE_CUSTOM_SYSTEM_PROMPT, false)
    }

    override suspend fun saveUseCustomSystemPrompt(enabled: Boolean) {
        settingsDataStore.saveConfigBoolean(KEY_USE_CUSTOM_SYSTEM_PROMPT, enabled)
    }

    override suspend fun getNextBatchNumber(): Int {
        return settingsDataStore.getConfigInt(KEY_NEXT_BATCH_NUMBER, 1).first().coerceAtLeast(1)
    }

    override suspend fun saveNextBatchNumber(nextNumber: Int) {
        settingsDataStore.saveConfigInt(KEY_NEXT_BATCH_NUMBER, nextNumber.coerceAtLeast(1))
    }

    override fun getTypesetStylePresets(): Flow<List<TypesetStylePreset>> {
        return settingsDataStore.preferencesFlow
            .map { prefs -> prefs[PREF_TYPESET_STYLE_PRESETS] }
            .distinctUntilChanged()
            .map { raw ->
                if (raw == null) {
                    TypesetStylePreset.builtInDefaults()
                } else {
                    runCatching { json.decodeFromString<List<TypesetStylePreset>>(raw) }
                        .getOrElse { TypesetStylePreset.builtInDefaults() }
                }
            }
    }

    override suspend fun saveTypesetStylePresets(presets: List<TypesetStylePreset>) {
        val encoded = json.encodeToString(presets)
        settingsDataStore.editPreferences { prefs ->
            prefs[PREF_TYPESET_STYLE_PRESETS] = encoded
        }
    }

    override fun getAppThemeMode(): Flow<AppThemeMode> {
        return settingsDataStore.preferencesFlow
            .map { prefs -> AppThemeMode.fromStoredName(prefs[PREF_APP_THEME_MODE]) }
            .distinctUntilChanged()
    }

    override suspend fun saveAppThemeMode(mode: AppThemeMode) {
        settingsDataStore.editPreferences { prefs ->
            prefs[PREF_APP_THEME_MODE] = mode.name
        }
    }

    override fun getReaderMode(): Flow<ReaderMode> {
        return settingsDataStore.preferencesFlow
            .map { prefs -> ReaderMode.fromStoredName(prefs[PREF_READER_MODE]) }
            .distinctUntilChanged()
    }

    override suspend fun saveReaderMode(mode: ReaderMode) {
        settingsDataStore.editPreferences { prefs ->
            prefs[PREF_READER_MODE] = mode.name
        }
    }

    override fun hasCompletedOnboarding(): Flow<Boolean> {
        return settingsDataStore.preferencesFlow
            .map { prefs ->
                val explicit = prefs[PREF_ONBOARDING_COMPLETED]
                if (explicit != null) {
                    explicit
                } else {
                    // Existing installations that already saved a translator or any API key skip onboarding
                    val hasLegacyConfig = !prefs[PREF_TRANSLATOR_TYPE].isNullOrBlank() ||
                        TranslatorType.entries.any { type ->
                            type.requiresApiKey && !prefs[stringPreferencesKey("api_key_${type.name}")].isNullOrBlank()
                        }
                    hasLegacyConfig
                }
            }
            .distinctUntilChanged()
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        settingsDataStore.editPreferences { prefs ->
            prefs[PREF_ONBOARDING_COMPLETED] = completed
        }
    }

    override fun observeProviderReadiness(): Flow<Map<TranslatorType, ProviderReadinessInfo>> {
        return settingsDataStore.preferencesFlow
            .map { prefs ->
                val customBaseUrl = prefs[stringPreferencesKey(KEY_CUSTOM_BASE_URL)]
                    ?.trim()
                    .orEmpty()
                    .ifBlank { "http://localhost:11434/v1" }
                TranslatorType.supportedEntries.associateWith { type ->
                    when {
                        type == TranslatorType.NONE -> ProviderReadinessInfo(
                            type = type,
                            state = ProviderReadinessState.CLEAN_ONLY
                        )
                        !type.requiresApiKey -> ProviderReadinessInfo(
                            type = type,
                            state = ProviderReadinessState.FREE
                        )
                        else -> {
                            val rawKey = prefs[stringPreferencesKey("api_key_${type.name}")].orEmpty()
                            val decryptedKey = if (rawKey.isNotBlank()) SecurityCrypto.decrypt(rawKey).trim() else ""
                            val activeModel = if (type.isLlm) {
                                prefs[stringPreferencesKey("model_${type.name}")]
                                    ?.trim()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: type.defaultModel
                            } else null
                            val rawVerify = prefs[stringPreferencesKey("api_key_verify_${type.name}")]
                            val storedVerify = rawVerify?.takeIf { it.isNotBlank() }?.let {
                                runCatching { json.decodeFromString<StoredApiKeyVerification>(it) }.getOrNull()
                            }
                            val hasCredentials = decryptedKey.isNotBlank() ||
                                (type == TranslatorType.CUSTOM && customBaseUrl.isNotBlank())
                            val state = when {
                                !hasCredentials -> ProviderReadinessState.NEEDS_KEY
                                type == TranslatorType.PAPAGO -> {
                                    val parts = decryptedKey.split(":", limit = 2)
                                    if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                                        ProviderReadinessState.VERIFIED
                                    } else {
                                        ProviderReadinessState.INVALID
                                    }
                                }
                                storedVerify != null -> {
                                    val fp = ApiKeyVerificationHelper.computeFingerprint(
                                        provider = type,
                                        apiKey = decryptedKey,
                                        customBaseUrl = if (type == TranslatorType.CUSTOM) customBaseUrl else ""
                                    )
                                    if (storedVerify.fingerprint == fp) {
                                        when (storedVerify.state) {
                                            ApiKeyVerificationState.VERIFIED -> ProviderReadinessState.VERIFIED
                                            ApiKeyVerificationState.INVALID -> ProviderReadinessState.INVALID
                                            else -> ProviderReadinessState.SAVED_UNVERIFIED
                                        }
                                    } else {
                                        ProviderReadinessState.SAVED_UNVERIFIED
                                    }
                                }
                                type == TranslatorType.CUSTOM && decryptedKey.isBlank() ->
                                    ProviderReadinessState.NEEDS_KEY
                                else -> ProviderReadinessState.SAVED_UNVERIFIED
                            }
                            ProviderReadinessInfo(
                                type = type,
                                state = state,
                                activeModel = activeModel
                            )
                        }
                    }
                }
            }
            .distinctUntilChanged()
    }
}
