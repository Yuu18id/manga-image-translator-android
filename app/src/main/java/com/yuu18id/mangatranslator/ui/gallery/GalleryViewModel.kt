package com.yuu18id.mangatranslator.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.data.storage.ExportImageRequest
import com.yuu18id.mangatranslator.data.storage.MediaExportCoordinator
import com.yuu18id.mangatranslator.data.storage.MediaExportEvent
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GalleryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    mediaExporter: MediaExporter
) : ViewModel() {

    private val exportCoordinator = MediaExportCoordinator<String>(mediaExporter, viewModelScope)

    val exportEvents: SharedFlow<MediaExportEvent> = exportCoordinator.exportEvents
    val exportingKeys: StateFlow<Set<String>> = exportCoordinator.exportingKeys

    val galleryItems: StateFlow<List<TranslationHistoryGroup>> = historyRepository.getAllTranslations()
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
        exportCoordinator.startExport(setOf(key), listOf(buildSingleExportRequest(item)))
    }

    fun saveAlbum(album: TranslationHistoryGroup.Album) {
        exportCoordinator.startExport(setOf(album.key), buildAlbumExportRequests(album))
    }

    fun saveSelectedItems(selectedKeys: Set<String>) {
        if (selectedKeys.isEmpty()) return
        val currentItems = galleryItems.value.filter { it.key in selectedKeys }
        val requests = currentItems.flatMap { uiItem ->
            when (uiItem) {
                is TranslationHistoryGroup.Single -> listOf(buildSingleExportRequest(uiItem.item))
                is TranslationHistoryGroup.Album -> buildAlbumExportRequests(uiItem)
            }
        }
        exportCoordinator.startExport(selectedKeys, requests)
    }

    fun onWriteConsentResult(granted: Boolean) {
        exportCoordinator.onWriteConsentResult(granted)
    }

    private fun buildSingleExportRequest(item: TranslationHistoryItem): ExportImageRequest {
        val sourcePath = if (item.resultPath.isNotBlank()) item.resultPath else item.thumbnailPath
        val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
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

    fun renameSingleItem(id: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            historyRepository.updateBatchNameByIds(listOf(id), trimmed)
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
