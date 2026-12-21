package com.yuu18id.mangatranslator.ui.gallery

import android.content.IntentSender
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.data.storage.ExportImageRequest
import com.yuu18id.mangatranslator.data.storage.MediaExportOutcome
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ExportEvent {
    data class Success(val count: Int) : ExportEvent
    data class NeedsWriteConsent(val intentSender: IntentSender) : ExportEvent
    data object ConsentDenied : ExportEvent
    data object ReadPermissionRequired : ExportEvent
    data object OverwriteBlockedByProtectedFile : ExportEvent
    data class Error(val message: String) : ExportEvent
}

private data class PendingGalleryExport(
    val keys: Set<String>,
    val requests: List<ExportImageRequest>
)

@HiltViewModel
class GalleryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val mediaExporter: MediaExporter
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>()
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _exportingKeys = MutableStateFlow<Set<String>>(emptySet())
    val exportingKeys: StateFlow<Set<String>> = _exportingKeys.asStateFlow()

    private var pendingConsentExport: PendingGalleryExport? = null

    val galleryItems: StateFlow<List<TranslationHistoryGroup>> = historyRepository.getRecentTranslations(300)
        .map { items ->
            TranslationHistoryGroup.groupHistoryItems(items)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun saveSingleItem(item: TranslationHistoryItem) {
        val key = "single_${item.id}"
        if (_exportingKeys.value.contains(key)) return
        executeExportRequests(setOf(key), listOf(buildSingleExportRequest(item)))
    }

    fun saveAlbum(album: TranslationHistoryGroup.Album) {
        val key = album.key
        if (_exportingKeys.value.contains(key)) return
        executeExportRequests(setOf(key), buildAlbumExportRequests(album))
    }

    fun saveSelectedItems(selectedKeys: Set<String>) {
        if (selectedKeys.isEmpty()) return
        if (_exportingKeys.value.any { it in selectedKeys }) return
        val currentItems = galleryItems.value.filter { it.key in selectedKeys }
        val requests = currentItems.flatMap { uiItem ->
            when (uiItem) {
                is TranslationHistoryGroup.Single -> listOf(buildSingleExportRequest(uiItem.item))
                is TranslationHistoryGroup.Album -> buildAlbumExportRequests(uiItem)
            }
        }
        if (requests.isEmpty()) return
        executeExportRequests(selectedKeys, requests)
    }

    fun onWriteConsentResult(granted: Boolean) {
        val pending = pendingConsentExport ?: return
        pendingConsentExport = null
        if (!granted) {
            viewModelScope.launch {
                _exportEvents.emit(ExportEvent.ConsentDenied)
            }
            return
        }
        executeExportRequests(pending.keys, pending.requests)
    }

    private fun executeExportRequests(keys: Set<String>, requests: List<ExportImageRequest>) {
        if (_exportingKeys.value.any { it in keys }) return
        _exportingKeys.value = _exportingKeys.value + keys
        viewModelScope.launch {
            try {
                when (val outcome = mediaExporter.exportRequests(requests)) {
                    is MediaExportOutcome.Success -> {
                        pendingConsentExport = null
                        _exportEvents.emit(ExportEvent.Success(outcome.exportedCount))
                    }
                    is MediaExportOutcome.NeedsConsent -> {
                        pendingConsentExport = PendingGalleryExport(keys, requests)
                        _exportEvents.emit(ExportEvent.NeedsWriteConsent(outcome.intentSender))
                    }
                    MediaExportOutcome.ReadPermissionRequired -> {
                        pendingConsentExport = null
                        _exportEvents.emit(ExportEvent.ReadPermissionRequired)
                    }
                    MediaExportOutcome.OverwriteBlockedByProtectedFile -> {
                        pendingConsentExport = null
                        _exportEvents.emit(ExportEvent.OverwriteBlockedByProtectedFile)
                    }
                    is MediaExportOutcome.Failure -> {
                        pendingConsentExport = null
                        _exportEvents.emit(ExportEvent.Error(outcome.message))
                    }
                }
            } finally {
                _exportingKeys.value = _exportingKeys.value - keys
            }
        }
    }

    private fun buildSingleExportRequest(item: TranslationHistoryItem): ExportImageRequest {
        val sourcePath = if (item.resultPath.isNotBlank()) item.resultPath else item.thumbnailPath
        val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
            .format(java.util.Date(item.timestamp))
        return ExportImageRequest(
            sourceFilePath = sourcePath,
            fileName = "MangaTranslator_$dateStr",
            subFolder = null
        )
    }

    private fun buildAlbumExportRequests(album: TranslationHistoryGroup.Album): List<ExportImageRequest> {
        return album.pageItems.map { page ->
            val sourcePath = if (page.resultPath.isNotBlank()) page.resultPath else page.thumbnailPath
            ExportImageRequest(
                sourceFilePath = sourcePath,
                fileName = MediaExporter.formatBatchPageFileName(page.pageIndex),
                subFolder = album.title
            )
        }
    }

    fun renameAlbum(batchId: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            historyRepository.updateBatchName(batchId, trimmed)
        }
    }

    fun deleteItem(id: Long) {
        viewModelScope.launch {
            historyRepository.deleteTranslation(id)
        }
    }

    fun deleteSelectedItems(ids: Collection<Long>) {
        viewModelScope.launch {
            historyRepository.deleteTranslations(ids)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            historyRepository.clearHistory()
        }
    }
}
