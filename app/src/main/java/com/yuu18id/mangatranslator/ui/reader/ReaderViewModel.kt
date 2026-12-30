package com.yuu18id.mangatranslator.ui.reader

import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.data.storage.ExportImageRequest
import com.yuu18id.mangatranslator.data.storage.MediaExportCoordinator
import com.yuu18id.mangatranslator.data.storage.MediaExportEvent
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@Immutable
data class ReaderUiState(
    val pages: List<TranslationHistoryItem> = emptyList(),
    val currentPageIndex: Int = 0,
    val originalImagePath: String? = null,
    val translatedImagePath: String? = null,
    val totalPages: Int = 1,
    val preferredReaderMode: ReaderMode = ReaderMode.AUTO,
    val effectiveReaderMode: ReaderMode = ReaderMode.COMIC_LTR,
    val isLoading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    mediaExporter: MediaExporter
) : ViewModel() {

    private val exportCoordinator = MediaExportCoordinator<String>(mediaExporter, viewModelScope)

    val exportEvents: SharedFlow<MediaExportEvent> = exportCoordinator.exportEvents
    val isExporting: StateFlow<Boolean> = exportCoordinator.exportingKeys
        .map { it.isNotEmpty() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null
    private var pendingInitialPageIndex: Int? =
        savedStateHandle.get<Int>("initialPage")?.takeIf { it > 0 }
    private var firstPageAspectRatio: Float? = null

    init {
        viewModelScope.launch {
            settingsRepository.getReaderMode().collect { preferred ->
                _uiState.update { current ->
                    val effective = ReaderMode.resolveEffectiveMode(
                        preferred = preferred,
                        sourceLang = current.pages.firstOrNull()?.sourceLang,
                        pageAspectHeightOverWidth = firstPageAspectRatio
                    )
                    current.copy(
                        preferredReaderMode = preferred,
                        effectiveReaderMode = effective
                    )
                }
            }
        }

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

    fun setReaderMode(mode: ReaderMode) {
        viewModelScope.launch {
            settingsRepository.saveReaderMode(mode)
        }
    }

    fun loadHistoryItems(ids: List<Long>) {
        loadJob?.cancel()
        if (ids.isEmpty()) {
            _uiState.update { it.copy(isLoading = false, error = "No pages to display") }
            return
        }
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                historyRepository.observeTranslationsByIds(ids).collect { loadedItems ->
                    if (loadedItems.isNotEmpty()) {
                        val initialOverride = pendingInitialPageIndex
                        pendingInitialPageIndex = null
                        val firstPath = loadedItems.first().let {
                            it.resultPath.ifBlank { it.thumbnailPath }
                        }
                        if (firstPageAspectRatio == null && firstPath.isNotBlank()) {
                            firstPageAspectRatio = probeAspectHeightOverWidth(firstPath)
                        }
                        _uiState.update { current ->
                            val targetIdx = (initialOverride ?: current.currentPageIndex)
                                .coerceIn(0, loadedItems.size - 1)
                            val currentItem = loadedItems[targetIdx]
                            val effectiveMode = ReaderMode.resolveEffectiveMode(
                                preferred = current.preferredReaderMode,
                                sourceLang = loadedItems.firstOrNull()?.sourceLang,
                                pageAspectHeightOverWidth = firstPageAspectRatio
                            )
                            current.copy(
                                pages = loadedItems,
                                currentPageIndex = targetIdx,
                                originalImagePath = currentItem.thumbnailPath,
                                translatedImagePath = currentItem.resultPath,
                                totalPages = loadedItems.size,
                                effectiveReaderMode = effectiveMode,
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

    private suspend fun probeAspectHeightOverWidth(path: String): Float? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(path)
            if (!file.exists()) return@withContext null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                opts.outHeight.toFloat() / opts.outWidth.toFloat()
            } else null
        }.getOrNull()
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

    fun saveCurrentPage() {
        val state = _uiState.value
        if (state.pages.isEmpty()) return
        val currentItem = state.pages[state.currentPageIndex]
        val sourcePath = if (currentItem.resultPath.isNotBlank()) currentItem.resultPath else currentItem.thumbnailPath
        val subFolder = currentItem.batchName
        val fileName = if (!subFolder.isNullOrBlank()) {
            MediaExporter.formatBatchPageFileName(currentItem.pageIndex)
        } else {
            val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(currentItem.timestamp))
            "MangaTranslator_$dateStr"
        }
        exportCoordinator.startExport(setOf("reader_single_${currentItem.id}"), listOf(ExportImageRequest(sourcePath, fileName, subFolder)))
    }

    fun saveEntireChapter() {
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
        exportCoordinator.startExport(setOf("reader_chapter_$subFolder"), requests)
    }

    fun onWriteConsentResult(granted: Boolean) {
        exportCoordinator.onWriteConsentResult(granted)
    }

    fun deleteCurrentItem(onDeleted: () -> Unit) {
        val state = _uiState.value
        val currentItem = state.pages.getOrNull(state.currentPageIndex) ?: return
        val updatedPages = state.pages.filter { it.id != currentItem.id }
        if (updatedPages.isEmpty()) {
            // Stop observing before deleting the final page so Room does not flash an error state before navigation pops.
            loadJob?.cancel()
            loadJob = null
        }

        viewModelScope.launch {
            historyRepository.deleteTranslation(currentItem.id)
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
                .asSequence()
                .mapNotNull { it.trim().toLongOrNull() }
                .filter { it > 0L }
                .take(MAX_DEEP_LINK_IDS)
                .toList()
        }
    }
}
