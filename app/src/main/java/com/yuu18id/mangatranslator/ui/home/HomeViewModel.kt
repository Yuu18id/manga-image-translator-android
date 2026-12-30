package com.yuu18id.mangatranslator.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Immutable
data class ActiveBatchSummary(
    val completedCount: Int,
    val totalCount: Int
)

@Immutable
data class HomeUiState(
    val recentTranslations: List<TranslationHistoryGroup> = emptyList(),
    val activeBatch: ActiveBatchSummary? = null,
    val targetLang: Language = Language.ENG,
    val translatorType: TranslatorType = TranslatorType.GOOGLE,
    val providerStatuses: Map<TranslatorType, ProviderReadinessInfo> = emptyMap(),
    val showOnboarding: Boolean = false,
    val isLoading: Boolean = false
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val batchTranslationManager: BatchTranslationManager,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = combine(
        historyRepository.getRecentTranslations(RECENT_HISTORY_FETCH_LIMIT),
        batchTranslationManager.uiState,
        settingsRepository.getTranslationConfig(),
        settingsRepository.observeProviderReadiness(),
        settingsRepository.hasCompletedOnboarding()
    ) { history, batchState, config, providerStatuses, onboardingCompleted ->
        buildUiState(
            history = history,
            batchState = batchState,
            config = config,
            providerStatuses = providerStatuses,
            onboardingCompleted = onboardingCompleted
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState(isLoading = true)
    )

    fun updateTargetLanguage(language: Language) {
        viewModelScope.launch {
            settingsRepository.updateTranslationConfig { current ->
                current.copy(translator = current.translator.copy(targetLang = language))
            }
        }
    }

    fun updateTranslator(type: TranslatorType) {
        viewModelScope.launch {
            settingsRepository.updateTranslationConfig { current ->
                current.copy(translator = current.translator.copy(translatorType = type))
            }
        }
    }

    fun completeOnboarding(targetLang: Language, translatorType: TranslatorType) {
        viewModelScope.launch {
            settingsRepository.updateTranslationConfig { current ->
                current.copy(
                    translator = current.translator.copy(
                        targetLang = targetLang,
                        translatorType = translatorType
                    )
                )
            }
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    fun dismissOnboarding() {
        viewModelScope.launch {
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    companion object {
        private const val RECENT_HISTORY_FETCH_LIMIT = 200
        private const val MAX_RECENT_CARDS = 8

        /**
         * Builds [HomeUiState] by grouping page-level history rows into chapter albums and
         * single translations (capped to [MAX_RECENT_CARDS] cards) and exposing live progress
         * only when a background batch job is actively running.
         */
        internal fun buildUiState(
            history: List<TranslationHistoryItem>,
            batchState: BatchUiState,
            config: TranslationConfig = TranslationConfig(),
            providerStatuses: Map<TranslatorType, ProviderReadinessInfo> = emptyMap(),
            onboardingCompleted: Boolean = true
        ): HomeUiState {
            val groupedRecent = TranslationHistoryGroup
                .groupHistoryItems(history)
                .take(MAX_RECENT_CARDS)

            val activeBatch = if (batchState.isProcessing && batchState.pages.isNotEmpty()) {
                ActiveBatchSummary(
                    completedCount = batchState.completedCount,
                    totalCount = batchState.pages.size
                )
            } else {
                null
            }

            val shouldShowOnboarding = !onboardingCompleted && history.isEmpty()

            return HomeUiState(
                recentTranslations = groupedRecent,
                activeBatch = activeBatch,
                targetLang = config.translator.targetLang,
                translatorType = config.translator.translatorType,
                providerStatuses = providerStatuses,
                showOnboarding = shouldShowOnboarding,
                isLoading = false
            )
        }
    }
}
