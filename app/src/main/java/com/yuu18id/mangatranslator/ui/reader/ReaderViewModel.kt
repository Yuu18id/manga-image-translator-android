package com.yuu18id.mangatranslator.ui.reader

import android.content.IntentSender
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.data.storage.ExportImageRequest
import com.yuu18id.mangatranslator.data.storage.MediaExportOutcome
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

sealed interface ReaderExportEvent {
    data class Success(val count: Int) : ReaderExportEvent
    data class NeedsWriteConsent(val intentSender: IntentSender) : ReaderExportEvent
    data object ConsentDenied : ReaderExportEvent
    data object ReadPermissionRequired : ReaderExportEvent
    data object OverwriteBlockedByProtectedFile : ReaderExportEvent
    data class Error(val message: String) : ReaderExportEvent
}

@Immutable
data class ReaderUiState(
    val pages: List<TranslationHistoryItem> = emptyList(),
    val currentPageIndex: Int = 0,
    val originalImagePath: String? = null,
    val translatedImagePath: String? = null,
    val totalPages: Int = 1,
    val isLoading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val historyRepository: HistoryRepository,
    private val mediaExporter: MediaExporter
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ReaderExportEvent>()
    val exportEvents: SharedFlow<ReaderExportEvent> = _exportEvents.asSharedFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()
    private var pendingConsentRequests: List<ExportImageRequest>? = null

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()
    private var pendingInitialPageIndex: Int? =
        savedStateHandle.get<Int>("initialPage")?.takeIf { it > 0 }

    init {
        val rawId = savedStateHandle.get<Any>("translationId") ?: savedStateHandle.get<Any>("historyId")
        if (rawId != null) {
            val ids = parseHistoryIdsArg(rawId.toString())
            if (ids.isNotEmpty()) {
                loadHistoryItems(ids)
            } else {
                _uiState.update { it.copy(isLoading = false, error = "Invalid history ID") }
            }
        } else {
            _uiState.update { it.copy(isLoading = false, error = "Translation ID not provided") }
        }
    }

    fun loadHistoryItems(ids: List<Long>) {
        if (ids.isEmpty()) {
            _uiState.update { it.copy(isLoading = false, error = "No pages to display") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                historyRepository.observeTranslationsByIds(ids).collect { loadedItems ->
                    if (loadedItems.isNotEmpty()) {
                        val initialOverride = pendingInitialPageIndex
                        pendingInitialPageIndex = null
                        _uiState.update { current ->
                            val targetIdx = (initialOverride ?: current.currentPageIndex)
                                .coerceIn(0, loadedItems.size - 1)
                            val currentItem = loadedItems[targetIdx]
                            current.copy(
                                pages = loadedItems,
                                currentPageIndex = targetIdx,
                                originalImagePath = currentItem.thumbnailPath,
                                translatedImagePath = currentItem.resultPath,
                                totalPages = loadedItems.size,
                                isLoading = false,
                                error = null
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isLoading = false, error = "Translation pages not found") }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to load translation") }
            }
        }
    }

    fun goToPage(index: Int) {
        val state = _uiState.value
        if (index < 0 || index >= state.pages.size) return
        val item = state.pages[index]
        _uiState.update {
            it.copy(
                currentPageIndex = index,
                originalImagePath = item.thumbnailPath,
                translatedImagePath = item.resultPath
            )
        }
    }

    fun nextPage() {
        val state = _uiState.value
        if (state.currentPageIndex < state.pages.size - 1) {
            goToPage(state.currentPageIndex + 1)
        }
    }

    fun previousPage() {
        val state = _uiState.value
        if (state.currentPageIndex > 0) {
            goToPage(state.currentPageIndex - 1)
        }
    }

    fun saveCurrentPage() {
        if (_isExporting.value) return
        val state = _uiState.value
        if (state.pages.isEmpty()) return
        val currentItem = state.pages[state.currentPageIndex]
        val sourcePath = if (currentItem.resultPath.isNotBlank()) currentItem.resultPath else currentItem.thumbnailPath
        val subFolder = currentItem.batchName
        val fileName = if (!subFolder.isNullOrBlank()) {
            MediaExporter.formatBatchPageFileName(currentItem.pageIndex)
        } else {
            val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(currentItem.timestamp))
            "MangaTranslator_$dateStr"
        }
        executeExportRequests(listOf(ExportImageRequest(sourcePath, fileName, subFolder)))
    }

    fun saveEntireChapter() {
        if (_isExporting.value) return
        val state = _uiState.value
        if (state.pages.isEmpty()) return
        val firstItem = state.pages.first()
        val subFolder = firstItem.batchName ?: "Chapter"
        val requests = state.pages.map { page ->
            val sourcePath = if (page.resultPath.isNotBlank()) page.resultPath else page.thumbnailPath
            ExportImageRequest(
                sourceFilePath = sourcePath,
                fileName = MediaExporter.formatBatchPageFileName(page.pageIndex),
                subFolder = subFolder
            )
        }
        executeExportRequests(requests)
    }

    fun onWriteConsentResult(granted: Boolean) {
        val pending = pendingConsentRequests ?: return
        pendingConsentRequests = null
        if (!granted) {
            viewModelScope.launch {
                _exportEvents.emit(ReaderExportEvent.ConsentDenied)
            }
            return
        }
        executeExportRequests(pending)
    }

    private fun executeExportRequests(requests: List<ExportImageRequest>) {
        if (_isExporting.value || requests.isEmpty()) return
        _isExporting.value = true
        viewModelScope.launch {
            try {
                when (val outcome = mediaExporter.exportRequests(requests)) {
                    is MediaExportOutcome.Success -> {
                        pendingConsentRequests = null
                        _exportEvents.emit(ReaderExportEvent.Success(outcome.exportedCount))
                    }
                    is MediaExportOutcome.NeedsConsent -> {
                        pendingConsentRequests = requests
                        _exportEvents.emit(ReaderExportEvent.NeedsWriteConsent(outcome.intentSender))
                    }
                    MediaExportOutcome.ReadPermissionRequired -> {
                        pendingConsentRequests = null
                        _exportEvents.emit(ReaderExportEvent.ReadPermissionRequired)
                    }
                    MediaExportOutcome.OverwriteBlockedByProtectedFile -> {
                        pendingConsentRequests = null
                        _exportEvents.emit(ReaderExportEvent.OverwriteBlockedByProtectedFile)
                    }
                    is MediaExportOutcome.Failure -> {
                        pendingConsentRequests = null
                        _exportEvents.emit(ReaderExportEvent.Error(outcome.message))
                    }
                }
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun deleteCurrentItem(onDeleted: () -> Unit) {
        val state = _uiState.value
        if (state.pages.isEmpty()) return
        val currentItem = state.pages[state.currentPageIndex]

        viewModelScope.launch {
            historyRepository.deleteTranslation(currentItem.id)
            val updatedPages = state.pages.filter { it.id != currentItem.id }
            if (updatedPages.isEmpty()) {
                onDeleted()
            } else {
                val newIndex = state.currentPageIndex.coerceAtMost(updatedPages.size - 1)
                val newItem = updatedPages[newIndex]
                _uiState.update {
                    it.copy(
                        pages = updatedPages,
                        currentPageIndex = newIndex,
                        originalImagePath = newItem.thumbnailPath,
                        translatedImagePath = newItem.resultPath,
                        totalPages = updatedPages.size
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_DEEP_LINK_IDS = 500

        internal fun parseHistoryIdsArg(raw: String?): List<Long> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(",")
                .mapNotNull { it.trim().toLongOrNull() }
                .filter { it > 0L }
                .take(MAX_DEEP_LINK_IDS)
        }
    }
}
