package com.yuu18id.mangatranslator.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@Immutable
data class ActiveBatchSummary(
    val completedCount: Int,
    val totalCount: Int
)

@Immutable
data class HomeUiState(
    val recentTranslations: List<TranslationHistoryGroup> = emptyList(),
    val activeConfig: TranslationConfig = TranslationConfig(),
    val activeBatch: ActiveBatchSummary? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val batchTranslationManager: BatchTranslationManager
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = combine(
        historyRepository.getRecentTranslations(RECENT_HISTORY_FETCH_LIMIT),
        settingsRepository.getTranslationConfig(),
        batchTranslationManager.uiState
    ) { history, config, batchState ->
        buildUiState(history, config, batchState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState(isLoading = true)
    )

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
            config: TranslationConfig,
            batchState: BatchUiState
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

            return HomeUiState(
                recentTranslations = groupedRecent,
                activeConfig = config,
                activeBatch = activeBatch,
                isLoading = false
            )
        }
    }
}
