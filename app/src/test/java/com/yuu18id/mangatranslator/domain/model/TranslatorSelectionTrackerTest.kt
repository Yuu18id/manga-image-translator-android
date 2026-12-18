package com.yuu18id.mangatranslator.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslatorSelectionTrackerTest {

    @Test
    fun globalSettingsUpdates_propagateWhenNotOverridden() {
        val tracker = TranslatorSelectionTracker()

        val initial = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.IND,
                sourceLang = Language.JPN
            )
        )
        assertEquals(Language.IND, initial?.targetLang)
        assertEquals(TranslatorType.GEMINI, initial?.translatorType)

        // Changing Settings again later updates the active selection immediately
        val updated = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.FRA,
                sourceLang = Language.KOR
            )
        )
        assertEquals(Language.FRA, updated?.targetLang)
        assertEquals(Language.KOR, updated?.sourceLang)
        assertEquals(TranslatorType.GEMINI, updated?.translatorType)
    }

    @Test
    fun manualOverride_isPreservedUntilFieldChangesGloballyOrSessionResets() {
        val tracker = TranslatorSelectionTracker()
        tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.ENG,
                sourceLang = Language.JPN
            )
        )

        // User picks a per-batch target language override
        val manual = tracker.setManualTargetLang(Language.JPN)
        assertEquals(Language.JPN, manual.targetLang)

        // Unrelated Settings change (e.g. default translator changed) does NOT clobber manual targetLang
        val afterEngineChange = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.OPENAI,
                targetLang = Language.ENG,
                sourceLang = Language.JPN
            )
        )
        assertEquals(Language.JPN, afterEngineChange?.targetLang)
        assertEquals(TranslatorType.OPENAI, afterEngineChange?.translatorType)

        // Explicitly changing Default Target Language in Settings DOES take effect globally
        val afterGlobalTargetChange = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.OPENAI,
                targetLang = Language.IND,
                sourceLang = Language.JPN
            )
        )
        assertEquals(Language.IND, afterGlobalTargetChange?.targetLang)

        // Manual override followed by resetToGlobal() restores latest global defaults
        tracker.setManualTargetLang(Language.ESP)
        val afterReset = tracker.resetToGlobal()
        assertEquals(Language.IND, afterReset?.targetLang)
    }

    @Test
    fun deferredGlobalUpdateDuringBatchProcessing_appliesOnceProcessingFinishes() {
        val tracker = TranslatorSelectionTracker()
        tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.ENG,
                sourceLang = Language.JPN
            )
        )

        // Settings changes while batch is actively processing -> deferred
        val whileRunning = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.IND,
                sourceLang = Language.JPN
            ),
            deferApplying = true
        )
        assertNull(whileRunning)
        assertEquals(Language.ENG, tracker.current().targetLang)

        // Processing finishes -> syncing applies deferred global targetLang
        val afterFinish = tracker.syncFromLastGlobal()
        assertEquals(Language.IND, afterFinish?.targetLang)
    }

    @Test
    fun historySession_preservesHistoryLanguageEvenIfGlobalConfigEmitsLater() {
        val tracker = TranslatorSelectionTracker()

        // Lock synchronously when loadFromHistory begins before async DataStore finishes
        tracker.beginHistorySession()

        // Slow DataStore global config emits ENG -> must NOT overwrite locked history session
        val globalResult = tracker.onGlobalConfig(
            TranslatorConfig(
                translatorType = TranslatorType.GEMINI,
                targetLang = Language.ENG,
                sourceLang = Language.JPN
            )
        )
        assertNull(globalResult)

        val historySelection = tracker.applyHistorySelection(
            sourceLang = Language.KOR,
            targetLang = Language.IND,
            translatorType = TranslatorType.DEEPL
        )
        assertEquals(Language.KOR, historySelection.sourceLang)
        assertEquals(Language.IND, historySelection.targetLang)
        assertEquals(TranslatorType.DEEPL, historySelection.translatorType)

        // Subsequent Settings emission still does not overwrite the history item being retranslated
        assertNull(
            tracker.onGlobalConfig(
                TranslatorConfig(
                    translatorType = TranslatorType.OPENAI,
                    targetLang = Language.FRA,
                    sourceLang = Language.JPN
                )
            )
        )
        assertEquals(Language.IND, tracker.current().targetLang)

        // Starting a fresh non-history image resets back to the latest global Settings
        val newImageSelection = tracker.resetToGlobal()
        assertEquals(Language.FRA, newImageSelection?.targetLang)
        assertEquals(TranslatorType.OPENAI, newImageSelection?.translatorType)
    }

    @Test
    fun withTranslatorSelection_preservesActiveTargetLangForEditedRenderPersistence() {
        val savedSettings = TranslationConfig(
            translator = TranslatorConfig(
                translatorType = TranslatorType.NONE,
                targetLang = Language.ENG,
                sourceLang = Language.JPN
            )
        )
        val activePage = TranslatorSelection(
            sourceLang = Language.KOR,
            targetLang = Language.IND,
            translatorType = TranslatorType.GEMINI
        )

        val resolved = savedSettings.withTranslatorSelection(activePage)
        assertEquals(Language.KOR, resolved.translator.sourceLang)
        assertEquals(Language.IND, resolved.translator.targetLang)
        assertEquals(TranslatorType.GEMINI, resolved.translator.translatorType)
    }

    @Test
    fun resolveSelection_usesFallbackBeforeFirstEmissionAndRespectsHistoryLock() {
        val tracker = TranslatorSelectionTracker()
        var callbackTarget: Language? = null
        val fallback = TranslatorConfig(
            translatorType = TranslatorType.GEMINI,
            targetLang = Language.IND,
            sourceLang = Language.JPN
        )

        val resolved = tracker.resolveSelection(fallback) { callbackTarget = it.targetLang }
        assertEquals(Language.IND, resolved.targetLang)
        assertEquals(Language.IND, callbackTarget)

        val historyTracker = TranslatorSelectionTracker()
        historyTracker.applyHistorySelection(Language.KOR, Language.ENG, TranslatorType.DEEPL)
        val resolvedHistory = historyTracker.resolveSelection(fallback)
        assertEquals(Language.ENG, resolvedHistory.targetLang)
        assertEquals(TranslatorType.DEEPL, resolvedHistory.translatorType)
    }
}
