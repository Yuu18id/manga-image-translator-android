package com.yuu18id.mangatranslator.ui.gallery

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    data class Error(val message: String) : ExportEvent
}

@HiltViewModel
class GalleryViewModel @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val mediaExporter: MediaExporter
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>()
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _exportingKeys = MutableStateFlow<Set<String>>(emptySet())
    val exportingKeys: StateFlow<Set<String>> = _exportingKeys.asStateFlow()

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
        _exportingKeys.value = _exportingKeys.value + key
        viewModelScope.launch {
            try {
                val sourcePath = if (item.resultPath.isNotBlank()) item.resultPath else item.thumbnailPath
                val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date(item.timestamp))
                val fileName = "MangaTranslator_$dateStr"
                val result = mediaExporter.exportImage(sourcePath, fileName)
                if (result.isSuccess) {
                    _exportEvents.emit(ExportEvent.Success(1))
                } else {
                    _exportEvents.emit(ExportEvent.Error(result.exceptionOrNull()?.message ?: "Failed to save image"))
                }
            } finally {
                _exportingKeys.value = _exportingKeys.value - key
            }
        }
    }

    fun saveAlbum(album: TranslationHistoryGroup.Album) {
        val key = album.key
        if (_exportingKeys.value.contains(key)) return
        _exportingKeys.value = _exportingKeys.value + key
        viewModelScope.launch {
            try {
                val pairs = buildAlbumExportPairs(album)
                val count = mediaExporter.exportBatch(pairs, album.title)
                if (count > 0) {
                    _exportEvents.emit(ExportEvent.Success(count))
                } else {
                    _exportEvents.emit(ExportEvent.Error("Failed to save album images"))
                }
            } finally {
                _exportingKeys.value = _exportingKeys.value - key
            }
        }
    }

    fun saveSelectedItems(selectedKeys: Set<String>) {
        if (selectedKeys.isEmpty()) return
        if (_exportingKeys.value.any { it in selectedKeys }) return
        _exportingKeys.value = _exportingKeys.value + selectedKeys
        viewModelScope.launch {
            try {
                val currentItems = galleryItems.value.filter { it.key in selectedKeys }
                var totalSaved = 0
                for (uiItem in currentItems) {
                    when (uiItem) {
                        is TranslationHistoryGroup.Single -> {
                            val item = uiItem.item
                            val sourcePath = if (item.resultPath.isNotBlank()) item.resultPath else item.thumbnailPath
                            val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date(item.timestamp))
                            val fileName = "MangaTranslator_$dateStr"
                            val res = mediaExporter.exportImage(sourcePath, fileName)
                            if (res.isSuccess) totalSaved++
                        }
                        is TranslationHistoryGroup.Album -> {
                            val pairs = buildAlbumExportPairs(uiItem)
                            totalSaved += mediaExporter.exportBatch(pairs, uiItem.title)
                        }
                    }
                }
                if (totalSaved > 0) {
                    _exportEvents.emit(ExportEvent.Success(totalSaved))
                } else {
                    _exportEvents.emit(ExportEvent.Error("Failed to save selected images"))
                }
            } finally {
                _exportingKeys.value = _exportingKeys.value - selectedKeys
            }
        }
    }

    private fun buildAlbumExportPairs(album: TranslationHistoryGroup.Album): List<Pair<String, String>> {
        return album.pageItems.map { page ->
            val sourcePath = if (page.resultPath.isNotBlank()) page.resultPath else page.thumbnailPath
            Pair(sourcePath, MediaExporter.formatBatchPageFileName(page.pageIndex))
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
