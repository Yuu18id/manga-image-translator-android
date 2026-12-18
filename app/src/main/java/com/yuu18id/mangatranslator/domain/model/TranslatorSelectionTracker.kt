package com.yuu18id.mangatranslator.domain.model

data class TranslatorSelection(
    val sourceLang: Language?,
    val targetLang: Language,
    val translatorType: TranslatorType
)

fun TranslationConfig.withTranslatorSelection(selection: TranslatorSelection): TranslationConfig {
    return copy(
        translator = translator.copy(
            sourceLang = selection.sourceLang,
            targetLang = selection.targetLang,
            translatorType = selection.translatorType
        )
    )
}

/**
 * Coordinates global [TranslatorConfig] defaults from Settings against per-session
 * manual overrides and history-locked retranslation sessions.
 */
class TranslatorSelectionTracker(
    initialSelection: TranslatorSelection = TranslatorSelection(
        sourceLang = Language.JPN,
        targetLang = Language.ENG,
        translatorType = TranslatorType.NONE
    )
) {
    private var currentSelection: TranslatorSelection = initialSelection
    private var lastGlobalConfig: TranslatorConfig? = null
    private var isHistoryLocked: Boolean = false
    private var sourceOverridden: Boolean = false
    private var targetOverridden: Boolean = false
    private var translatorOverridden: Boolean = false

    @Synchronized
    fun current(): TranslatorSelection = currentSelection

    /**
     * Locks selection updates synchronously before async history loading completes so
     * concurrent Settings emissions cannot overwrite the loaded history record.
     */
    @Synchronized
    fun beginHistorySession() {
        isHistoryLocked = true
        sourceOverridden = false
        targetOverridden = false
        translatorOverridden = false
    }

    @Synchronized
    fun applyHistorySelection(
        sourceLang: Language?,
        targetLang: Language,
        translatorType: TranslatorType
    ): TranslatorSelection {
        isHistoryLocked = true
        sourceOverridden = false
        targetOverridden = false
        translatorOverridden = false
        currentSelection = TranslatorSelection(
            sourceLang = sourceLang,
            targetLang = targetLang,
            translatorType = translatorType
        )
        return currentSelection
    }

    @Synchronized
    fun resetToGlobal(): TranslatorSelection? {
        isHistoryLocked = false
        sourceOverridden = false
        targetOverridden = false
        translatorOverridden = false
        val global = lastGlobalConfig ?: return null
        currentSelection = TranslatorSelection(
            sourceLang = global.sourceLang,
            targetLang = global.targetLang,
            translatorType = global.translatorType
        )
        return currentSelection
    }

    @Synchronized
    fun setManualSourceLang(lang: Language?): TranslatorSelection {
        sourceOverridden = true
        currentSelection = currentSelection.copy(sourceLang = lang)
        return currentSelection
    }

    @Synchronized
    fun setManualTargetLang(lang: Language): TranslatorSelection {
        targetOverridden = true
        currentSelection = currentSelection.copy(targetLang = lang)
        return currentSelection
    }

    @Synchronized
    fun setManualTranslatorType(type: TranslatorType): TranslatorSelection {
        translatorOverridden = true
        currentSelection = currentSelection.copy(translatorType = type)
        return currentSelection
    }

    /**
     * Applies an emitted global [config] unless [deferApplying] is true (e.g., an active
     * batch run is in progress) or the session is locked to a loaded history record.
     * When a field changes globally relative to the prior emitted global config, any stale
     * per-session override on that specific field is cleared so Settings updates take effect.
     */
    @Synchronized
    fun onGlobalConfig(
        config: TranslatorConfig,
        deferApplying: Boolean = false
    ): TranslatorSelection? {
        val prevGlobal = lastGlobalConfig
        lastGlobalConfig = config

        if (prevGlobal != null) {
            if (config.sourceLang != prevGlobal.sourceLang) sourceOverridden = false
            if (config.targetLang != prevGlobal.targetLang) targetOverridden = false
            if (config.translatorType != prevGlobal.translatorType) translatorOverridden = false
        }

        if (isHistoryLocked || deferApplying) {
            return null
        }

        val next = TranslatorSelection(
            sourceLang = if (sourceOverridden) currentSelection.sourceLang else config.sourceLang,
            targetLang = if (targetOverridden) currentSelection.targetLang else config.targetLang,
            translatorType = if (translatorOverridden) currentSelection.translatorType else config.translatorType
        )
        currentSelection = next
        return next
    }

    @Synchronized
    fun syncFromLastGlobal(): TranslatorSelection? {
        val global = lastGlobalConfig ?: return null
        return onGlobalConfig(global, deferApplying = false)
    }

    @Synchronized
    fun resolveSelection(
        fallbackGlobal: TranslatorConfig,
        onResolved: (TranslatorSelection) -> Unit = {}
    ): TranslatorSelection {
        if (lastGlobalConfig == null) {
            onGlobalConfig(fallbackGlobal, deferApplying = false)?.let(onResolved)
        }
        return currentSelection
    }
}
