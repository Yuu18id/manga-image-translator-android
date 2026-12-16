package com.yuu18id.mangatranslator.data.repository

import com.yuu18id.mangatranslator.data.local.SettingsDataStore
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.data.translation.model.ModelFetcherService
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.DetectorConfig
import com.yuu18id.mangatranslator.domain.model.InpaintConfig
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

class SettingsRepositoryImpl @Inject constructor(
    private val settingsDataStore: SettingsDataStore
) : SettingsRepository {

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private const val KEY_TRANSLATOR_TYPE = "translator_type"
        private const val KEY_SOURCE_LANG = "source_lang"
        private const val KEY_TARGET_LANG = "target_lang"
        private const val KEY_INPAINTING_SIZE = "inpainting_size"
        private const val KEY_FONT_SIZE_OFFSET = "font_size_offset"
        private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
        private const val KEY_CUSTOM_SYSTEM_PROMPT = "custom_system_prompt"
        private const val KEY_USE_CUSTOM_SYSTEM_PROMPT = "use_custom_system_prompt"
        private const val KEY_DEFAULT_FONT_FAMILY = "default_font_family"
        private const val KEY_DEFAULT_IMPORTED_FONT_ID = "default_imported_font_id"
        private const val KEY_NEXT_BATCH_NUMBER = "next_batch_number"
        internal const val SOURCE_LANG_AUTO = "AUTO"

        internal fun parseStoredSourceLang(rawValue: String?): Language? {
            return when {
                rawValue == null -> Language.JPN
                rawValue.isBlank() || rawValue == SOURCE_LANG_AUTO -> null
                else -> runCatching { Language.valueOf(rawValue) }.getOrNull()
            }
        }
    }

    override fun getTranslationConfig(): Flow<TranslationConfig> {
        return settingsDataStore.preferencesFlow.map { prefs ->
            val translatorTypeName = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_TRANSLATOR_TYPE)] ?: TranslatorType.NONE.name
            val sourceLangName = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_SOURCE_LANG)]
            val targetLangName = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_TARGET_LANG)] ?: Language.ENG.name
            val inpaintingSize = prefs[androidx.datastore.preferences.core.intPreferencesKey(KEY_INPAINTING_SIZE)] ?: 512
            val fontSizeOffset = prefs[androidx.datastore.preferences.core.intPreferencesKey(KEY_FONT_SIZE_OFFSET)] ?: 0
            val systemPrompt = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_CUSTOM_SYSTEM_PROMPT)] ?: ""
            val useCustomPrompt = prefs[androidx.datastore.preferences.core.booleanPreferencesKey(KEY_USE_CUSTOM_SYSTEM_PROMPT)]
                ?: (systemPrompt.isNotBlank())
            val defaultFontName = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_DEFAULT_FONT_FAMILY)]
            val defaultImportedId = prefs[androidx.datastore.preferences.core.stringPreferencesKey(KEY_DEFAULT_IMPORTED_FONT_ID)]
                ?.takeIf { it.isNotBlank() }

            val translatorType = runCatching { TranslatorType.valueOf(translatorTypeName) }.getOrDefault(TranslatorType.NONE)
            val sourceLang = parseStoredSourceLang(sourceLangName)
            val targetLang = runCatching { Language.valueOf(targetLangName) }.getOrDefault(Language.ENG)

            TranslationConfig(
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
                    defaultFontFamily = CustomFontFamily.fromStoredName(defaultFontName),
                    defaultImportedFontId = defaultImportedId
                )
            )
        }
    }

    override suspend fun saveTranslationConfig(config: TranslationConfig) {
        settingsDataStore.saveConfigString(KEY_TRANSLATOR_TYPE, config.translator.translatorType.name)
        settingsDataStore.saveConfigString(KEY_SOURCE_LANG, config.translator.sourceLang?.name ?: SOURCE_LANG_AUTO)
        settingsDataStore.saveConfigString(KEY_TARGET_LANG, config.translator.targetLang.name)
        settingsDataStore.saveConfigBoolean(KEY_USE_CUSTOM_SYSTEM_PROMPT, config.translator.useCustomSystemPrompt)
        settingsDataStore.saveConfigString(KEY_CUSTOM_SYSTEM_PROMPT, config.translator.systemPrompt)
        settingsDataStore.saveConfigInt(KEY_INPAINTING_SIZE, config.inpainter.inpaintingSize)
        settingsDataStore.saveConfigInt(KEY_FONT_SIZE_OFFSET, config.render.fontSizeOffset)
        settingsDataStore.saveConfigString(KEY_DEFAULT_FONT_FAMILY, config.render.defaultFontFamily.name)
        settingsDataStore.saveConfigString(KEY_DEFAULT_IMPORTED_FONT_ID, config.render.defaultImportedFontId ?: "")
    }

    override fun getApiKey(translatorType: TranslatorType): Flow<String> {
        return settingsDataStore.getApiKey(translatorType.name)
    }

    override suspend fun saveApiKey(translatorType: TranslatorType, key: String): Boolean {
        return settingsDataStore.saveApiKey(translatorType.name, key)
    }

    override fun getModel(translatorType: TranslatorType): Flow<String> {
        val defaultModel = translatorType.defaultModel
        return settingsDataStore.getConfigString("model_${translatorType.name}", defaultModel)
    }

    override suspend fun saveModel(translatorType: TranslatorType, modelId: String) {
        settingsDataStore.saveConfigString("model_${translatorType.name}", modelId.trim())
    }

    override fun getCachedModels(translatorType: TranslatorType): Flow<List<AiModelInfo>> {
        return settingsDataStore.getConfigString("cached_models_${translatorType.name}", "").map { jsonStr ->
            if (jsonStr.isBlank()) {
                emptyList()
            } else {
                runCatching {
                    val decoded = json.decodeFromString<List<AiModelInfo>>(jsonStr)
                    // Sanitize old presets with claims
                    if (decoded.any { it.displayName.contains("Recommended", ignoreCase = true) }) {
                        emptyList()
                    } else {
                        decoded
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    override suspend fun saveCachedModels(translatorType: TranslatorType, models: List<AiModelInfo>) {
        val jsonStr = json.encodeToString(models)
        settingsDataStore.saveConfigString("cached_models_${translatorType.name}", jsonStr)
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
}
