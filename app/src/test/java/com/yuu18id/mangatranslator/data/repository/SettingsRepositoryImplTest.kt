package com.yuu18id.mangatranslator.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuu18id.mangatranslator.data.local.SettingsDataStore
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationHelper
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.StoredApiKeyVerification
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun updateTranslationConfig_concurrentUpdatesDoNotOverwriteEachOther() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { tempFolder.newFile("concurrent_settings.preferences_pb") }
            )
            val settingsDataStore = SettingsDataStore(dataStore)
            val repo = SettingsRepositoryImpl(settingsDataStore)

            // Rapid concurrent updates like changing Target Language then Translator then Font in Settings
            awaitAll(
                async {
                    repo.updateTranslationConfig { cfg ->
                        cfg.copy(translator = cfg.translator.copy(targetLang = Language.IND))
                    }
                },
                async {
                    repo.updateTranslationConfig { cfg ->
                        cfg.copy(translator = cfg.translator.copy(translatorType = TranslatorType.GEMINI))
                    }
                },
                async {
                    repo.updateTranslationConfig { cfg ->
                        cfg.copy(translator = cfg.translator.copy(sourceLang = null))
                    }
                },
                async {
                    repo.updateTranslationConfig { cfg ->
                        cfg.copy(render = cfg.render.copy(defaultFontFamily = CustomFontFamily.MANGO))
                    }
                }
            )

            val latest = repo.getTranslationConfig().first()
            assertEquals(Language.IND, latest.translator.targetLang)
            assertEquals(TranslatorType.GEMINI, latest.translator.translatorType)
            assertEquals(null, latest.translator.sourceLang)
            assertEquals(CustomFontFamily.MANGO, latest.render.defaultFontFamily)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun updateTranslationConfig_persistsTargetLanguageAcrossDataStoreReload() = runBlocking {
        val file = tempFolder.newFile("persisted_settings.preferences_pb")
        val dsScope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore1 = PreferenceDataStoreFactory.create(
                scope = dsScope1,
                produceFile = { file }
            )
            val repo1 = SettingsRepositoryImpl(SettingsDataStore(dataStore1))
            repo1.updateTranslationConfig { cfg ->
                cfg.copy(translator = cfg.translator.copy(targetLang = Language.FRA))
            }
        } finally {
            dsScope1.cancel()
        }

        // Wait briefly for dsScope1 file lock release before reopening DataStore on same file
        kotlinx.coroutines.delay(50)
        val dsScope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore2 = PreferenceDataStoreFactory.create(
                scope = dsScope2,
                produceFile = { file }
            )
            val repo2 = SettingsRepositoryImpl(SettingsDataStore(dataStore2))
            val loaded = repo2.getTranslationConfig().first()
            assertEquals(Language.FRA, loaded.translator.targetLang)
            assertEquals(null, loaded.translator.sourceLang)
        } finally {
            dsScope2.cancel()
        }
    }

    @Test
    fun getTranslationConfig_ignoresLegacyImplicitJapanesePreferenceForAutoDetectUpgrade() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { tempFolder.newFile("legacy_upgrade_settings.preferences_pb") }
            )
            // Simulate v1.2.1 implicitly writing "source_lang" = "JPN" when saving other settings
            dataStore.edit { prefs ->
                prefs[stringPreferencesKey("source_lang")] = "JPN"
                prefs[stringPreferencesKey("target_lang")] = "IND"
            }

            val repo = SettingsRepositoryImpl(SettingsDataStore(dataStore))
            val loaded = repo.getTranslationConfig().first()
            assertEquals(Language.IND, loaded.translator.targetLang)
            assertEquals(null, loaded.translator.sourceLang)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun apiKeyVerifications_persistFingerprintWithoutPlaintextSecretAndClearCleanly() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = tempFolder.newFile("verify_status_settings.preferences_pb")
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { file }
            )
            val repo = SettingsRepositoryImpl(SettingsDataStore(dataStore))
            val secretKey = "AIzaSySuperSecretExampleKey"
            val fp = ApiKeyVerificationHelper.computeFingerprint(TranslatorType.GEMINI, secretKey)

            repo.saveApiKeyVerification(
                TranslatorType.GEMINI,
                StoredApiKeyVerification(fp, ApiKeyVerificationState.VERIFIED, null)
            )
            val stored = repo.getApiKeyVerifications().first()[TranslatorType.GEMINI]
            assertEquals(fp, stored?.fingerprint)
            assertEquals(ApiKeyVerificationState.VERIFIED, stored?.state)
            assertEquals(false, file.readText().contains(secretKey))

            repo.saveApiKeyVerification(TranslatorType.GEMINI, null)
            assertEquals(null, repo.getApiKeyVerifications().first()[TranslatorType.GEMINI])
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun updateTranslationConfig_persistsAndClearsDefaultTypographyFields() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { tempFolder.newFile("typography_defaults.preferences_pb") }
            )
            val repo = SettingsRepositoryImpl(SettingsDataStore(dataStore))

            repo.updateTranslationConfig { cfg ->
                cfg.copy(
                    render = cfg.render.copy(
                        disableFontBorder = true,
                        defaultOutlineWidthRatio = 0.42f,
                        defaultLineSpacingMultiplier = 1.38f,
                        defaultLetterSpacing = 0.07f,
                        defaultHyphenWrap = false
                    )
                )
            }
            val saved = repo.getTranslationConfig().first().render
            assertEquals(true, saved.disableFontBorder)
            assertEquals(0.42f, saved.defaultOutlineWidthRatio!!, 0.001f)
            assertEquals(1.38f, saved.defaultLineSpacingMultiplier!!, 0.001f)
            assertEquals(0.07f, saved.defaultLetterSpacing!!, 0.001f)
            assertEquals(false, saved.defaultHyphenWrap)

            repo.updateTranslationConfig { cfg ->
                cfg.copy(
                    render = cfg.render.copy(
                        disableFontBorder = false,
                        defaultOutlineWidthRatio = null,
                        defaultLineSpacingMultiplier = null,
                        defaultLetterSpacing = null,
                        defaultHyphenWrap = null
                    )
                )
            }
            val cleared = repo.getTranslationConfig().first().render
            assertEquals(false, cleared.disableFontBorder)
            assertEquals(null, cleared.defaultOutlineWidthRatio)
            assertEquals(null, cleared.defaultLineSpacingMultiplier)
            assertEquals(null, cleared.defaultLetterSpacing)
            assertEquals(null, cleared.defaultHyphenWrap)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun typesetStylePresets_seedDefaultsWhenUnsetAndRespectSavedCustomAndEmptyLists() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { tempFolder.newFile("style_presets.preferences_pb") }
            )
            val repo = SettingsRepositoryImpl(SettingsDataStore(dataStore))

            val initial = repo.getTypesetStylePresets().first()
            assertEquals(TypesetStylePreset.builtInDefaults(), initial)

            val custom = TypesetStylePreset(
                id = "custom_1",
                name = "SFX Neon",
                fontFamily = CustomFontFamily.MANGO.name,
                fontStyle = "BOLD",
                includeColors = true,
                textColor = 0xFF00FF00.toInt(),
                outlineEnabled = true,
                outlineWidthRatio = 0.56f,
                lineSpacingMultiplier = 1.12f,
                letterSpacing = 0.04f,
                hyphenWrap = true
            )
            repo.saveTypesetStylePresets(listOf(custom))
            assertEquals(listOf(custom), repo.getTypesetStylePresets().first())

            repo.saveTypesetStylePresets(emptyList())
            assertEquals(emptyList<TypesetStylePreset>(), repo.getTypesetStylePresets().first())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun cachedModels_storedInCacheDirAndMigratedOutOfDataStore() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dsFile = tempFolder.newFile("model_catalog_settings.preferences_pb")
            val cacheDir = tempFolder.newFolder("model_catalogs")
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { dsFile }
            )
            // Seed legacy DataStore cached_models_OPENROUTER entry
            dataStore.edit { prefs ->
                prefs[stringPreferencesKey("cached_models_OPENROUTER")] =
                    """[{"id":"legacy/model","displayName":"Legacy Model"}]"""
            }

            val repo = SettingsRepositoryImpl(SettingsDataStore(dataStore), cacheDir)
            val migrated = repo.getCachedModels(TranslatorType.OPENROUTER).first()
            assertEquals(1, migrated.size)
            assertEquals("legacy/model", migrated.first().id)

            // Legacy entry should be removed from DataStore and written to cacheDir file
            val remainingLegacy = dataStore.data.first()[stringPreferencesKey("cached_models_OPENROUTER")]
            assertEquals(null, remainingLegacy)

            val freshModels = listOf(
                com.yuu18id.mangatranslator.data.translation.model.AiModelInfo("openai/gpt-4o", "GPT-4o")
            )
            repo.saveCachedModels(TranslatorType.OPENROUTER, freshModels)
            assertEquals(freshModels, repo.getCachedModels(TranslatorType.OPENROUTER).first())

            // Reload from disk with a new repository instance
            val repoReloaded = SettingsRepositoryImpl(SettingsDataStore(dataStore), cacheDir)
            assertEquals(freshModels, repoReloaded.getCachedModels(TranslatorType.OPENROUTER).first())
        } finally {
            dsScope.cancel()
        }
    }
}
