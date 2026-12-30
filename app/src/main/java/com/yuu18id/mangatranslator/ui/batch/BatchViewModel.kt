package com.yuu18id.mangatranslator.ui.batch

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.domain.model.BatchUiState
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class BatchViewModel @Inject constructor(
    private val batchTranslationManager: BatchTranslationManager,
    settingsRepository: SettingsRepository
) : ViewModel() {

    val uiState: StateFlow<BatchUiState> = batchTranslationManager.uiState

    val providerStatuses: StateFlow<Map<TranslatorType, ProviderReadinessInfo>> =
        settingsRepository.observeProviderReadiness()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyMap()
            )

    fun addImages(uris: List<Uri>) = batchTranslationManager.addImages(uris)

    fun addFolder(treeUri: Uri) = batchTranslationManager.addFolder(treeUri)

    fun clearFolderNotice() = batchTranslationManager.clearFolderNotice()

    fun clearError() = batchTranslationManager.clearError()

    fun movePageUp(index: Int) = batchTranslationManager.movePageUp(index)

    fun movePageDown(index: Int) = batchTranslationManager.movePageDown(index)

    fun removePage(pageId: String) = batchTranslationManager.removePage(pageId)

    fun sortByFileName() = batchTranslationManager.sortByFileName()

    fun clearAll() = batchTranslationManager.clearAll()

    fun markCompletedSessionClosing() = batchTranslationManager.markCompletedSessionClosing()

    fun consumePendingCompletedReset() = batchTranslationManager.consumePendingCompletedReset()

    fun updateAlbumName(newName: String) = batchTranslationManager.updateAlbumName(newName)

    fun setTargetLang(lang: Language) = batchTranslationManager.setTargetLang(lang)

    fun setTranslatorType(type: TranslatorType) = batchTranslationManager.setTranslatorType(type)

    fun toggleReviewMode() = batchTranslationManager.toggleReviewMode()

    fun confirmDetections(curatedQuads: List<Quadrilateral>) =
        batchTranslationManager.confirmDetections(curatedQuads)

    fun dismissDetectionEditor() = batchTranslationManager.dismissDetectionEditor()

    fun openRenderEditor(pageIndex: Int) = batchTranslationManager.openRenderEditor(pageIndex)

    fun dismissRenderEditor() = batchTranslationManager.dismissRenderEditor()

    suspend fun cleanInpaintRegion(baseBitmap: Bitmap, maskBitmap: Bitmap): Bitmap =
        batchTranslationManager.cleanInpaintRegion(baseBitmap, maskBitmap)

    fun applyEditedRender(
        updatedBlocks: List<TextBlock>,
        updatedInpaintedBitmap: Bitmap? = null
    ) = batchTranslationManager.applyEditedRender(updatedBlocks, updatedInpaintedBitmap)

    fun startBatchTranslation(singlePageIndex: Int? = null) =
        batchTranslationManager.startBatchTranslation(singlePageIndex)

    fun cancelBatchTranslation() = batchTranslationManager.cancelBatchTranslation()

    // Note: onCleared does NOT cancel the batch translation so that the background process
    // persists even when navigating away from the BatchScreen.
}
