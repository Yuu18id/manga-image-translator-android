package com.yuu18id.mangatranslator.ui.translate

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.domain.model.PipelineState
import com.yuu18id.mangatranslator.domain.model.TranslationConfig
import com.yuu18id.mangatranslator.domain.model.TranslatorSelection
import com.yuu18id.mangatranslator.domain.model.TranslatorSelectionTracker
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.model.withTranslatorSelection
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.domain.usecase.TranslateImageUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationResult
import kotlinx.coroutines.CancellationException

@Immutable
data class TranslateUiState(
    val selectedImageUri: Uri? = null,
    val originalImage: ImageBitmap? = null,
    val translatedImage: ImageBitmap? = null,
    val inpaintedImage: ImageBitmap? = null,
    val currentTextBlocks: List<TextBlock> = emptyList(),
    val showOriginal: Boolean = false,
    val isReviewModeEnabled: Boolean = false,
    val isShowingDetectionEditor: Boolean = false,
    val isShowingRenderEditor: Boolean = false,
    val pendingDetections: List<com.yuu18id.mangatranslator.domain.model.Quadrilateral> = emptyList(),
    val sourceLang: Language? = null,
    val targetLang: Language = Language.ENG,
    val translatorType: TranslatorType = TranslatorType.NONE,
    val error: String? = null,
    val savedHistoryId: Long? = null
) {
    val canFastRetranslate: Boolean get() = inpaintedImage != null && currentTextBlocks.isNotEmpty()
    val hasRetryCheckpoint: Boolean get() = translatedImage == null && canFastRetranslate
}

@Immutable
data class TranslateProgressState(
    val currentStage: PipelineStage = PipelineStage.DETECTION,
    val stageMessage: String = "",
    val progress: Float = 0f,
    val isTranslating: Boolean = false
)

@HiltViewModel
class TranslateViewModel @Inject constructor(
    private val translateImageUseCase: TranslateImageUseCase,
    private val inpainter: Inpainter,
    private val textRenderer: TextRenderer,
    private val textPostProcessor: TextPostProcessor,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    @ApplicationContext private val context: Context,
    private val onnxModelManager: com.yuu18id.mangatranslator.data.ml.OnnxModelManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(TranslateUiState())
    val uiState: StateFlow<TranslateUiState> = _uiState.asStateFlow()

    private val _progressState = MutableStateFlow(TranslateProgressState())
    val progressState: StateFlow<TranslateProgressState> = _progressState.asStateFlow()

    private var translationJob: Job? = null
    private var loadJob: Job? = null
    private var renderApplyJob: Job? = null
    private var historySaveJob: Job? = null
    private var bitmapsPinnedByHistorySave: Set<Bitmap> = emptySet()
    
    private var _originalBitmap: Bitmap? = null
    private var _translatedBitmap: Bitmap? = null
    private var _inpaintedBitmap: Bitmap? = null
    private var _currentTextBlocks: List<TextBlock> = emptyList()
    private val selectionTracker = TranslatorSelectionTracker()

    init {
        viewModelScope.launch {
            settingsRepository.getTranslationConfig().collect { config ->
                selectionTracker.onGlobalConfig(config.translator)?.let(::applySelectionToUiState)
            }
        }
    }

    private fun applySelectionToUiState(selection: TranslatorSelection) {
        _uiState.update {
            it.copy(
                sourceLang = selection.sourceLang,
                targetLang = selection.targetLang,
                translatorType = selection.translatorType
            )
        }
    }

    private suspend fun resolveActiveTranslationConfig(): TranslationConfig {
        val savedConfig = settingsRepository.getTranslationConfig().first()
        val selection = selectionTracker.resolveSelection(
            fallbackGlobal = savedConfig.translator,
            onResolved = ::applySelectionToUiState
        )
        return savedConfig.withTranslatorSelection(selection)
    }

    fun setImageUri(uri: Uri) {
        val uriStr = uri.toString()
        if (uriStr.startsWith("history:")) {
            val historyId = uriStr.removePrefix("history:").toLongOrNull()
            if (historyId != null) {
                loadFromHistory(historyId)
                return
            }
        }

        val resetSelection = selectionTracker.resetToGlobal()
        translationJob?.cancel()
        renderApplyJob?.cancel()
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                historySaveJob?.join()
                val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    decodeBitmapFromUri(uri)
                }
                recycleBitmaps()
                _originalBitmap = bitmap
                _translatedBitmap = null
                _inpaintedBitmap = null
                _currentTextBlocks = emptyList()
                _uiState.update {
                    it.copy(
                        selectedImageUri = uri,
                        originalImage = bitmap.asImageBitmap(),
                        translatedImage = null, // Reset translation
                        inpaintedImage = null,
                        currentTextBlocks = emptyList(),
                        sourceLang = resetSelection?.sourceLang ?: it.sourceLang,
                        targetLang = resetSelection?.targetLang ?: it.targetLang,
                        translatorType = resetSelection?.translatorType ?: it.translatorType,
                        error = null,
                        savedHistoryId = null,
                        isShowingDetectionEditor = false,
                        isShowingRenderEditor = false,
                        pendingDetections = emptyList()
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (t is OutOfMemoryError) {
                    System.gc()
                    _uiState.update { it.copy(error = "Memori tidak mencukupi untuk memuat gambar (Out of Memory). Gunakan gambar dengan resolusi lebih kecil.") }
                } else {
                    _uiState.update { it.copy(error = "Failed to load image: ${t.message ?: "Unknown error"}") }
                }
            }
        }
    }

    fun loadFromHistory(historyId: Long) {
        selectionTracker.beginHistorySession()
        translationJob?.cancel()
        renderApplyJob?.cancel()
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _progressState.update {
                it.copy(
                    isTranslating = true,
                    progress = 0.5f,
                    stageMessage = "Loading..."
                )
            }
            try {
                historySaveJob?.join()
                val record = historyRepository.getFullHistoryRecord(historyId)
                if (record != null) {
                    recycleBitmaps()
                    _originalBitmap = record.originalBitmap
                    _translatedBitmap = record.translatedBitmap
                    _inpaintedBitmap = record.inpaintedBitmap ?: record.originalBitmap ?: record.translatedBitmap
                    val sanitizedBlocks = record.textBlocks.map { b ->
                        b.copy(translatedText = textPostProcessor.process(b.translatedText, b.text))
                    }
                    _currentTextBlocks = sanitizedBlocks
                    val historySelection = selectionTracker.applyHistorySelection(
                        sourceLang = null,
                        targetLang = record.item.targetLang,
                        translatorType = record.item.translatorType
                    )

                    _uiState.update {
                        it.copy(
                            selectedImageUri = Uri.parse("history:$historyId"),
                            originalImage = record.originalBitmap?.asImageBitmap(),
                            translatedImage = record.translatedBitmap?.asImageBitmap(),
                            inpaintedImage = _inpaintedBitmap?.asImageBitmap(),
                            currentTextBlocks = sanitizedBlocks,
                            sourceLang = historySelection.sourceLang,
                            targetLang = historySelection.targetLang,
                            translatorType = historySelection.translatorType,
                            savedHistoryId = record.item.id,
                            error = null,
                            isShowingDetectionEditor = false,
                            isShowingRenderEditor = false
                        )
                    }
                } else {
                    selectionTracker.resetToGlobal()?.let(::applySelectionToUiState)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                selectionTracker.resetToGlobal()?.let(::applySelectionToUiState)
                _uiState.update { it.copy(error = "Failed to load history: ${e.message}") }
            } finally {
                _progressState.update { it.copy(isTranslating = false) }
            }
        }
    }

    fun setTargetLang(lang: Language) {
        applySelectionToUiState(selectionTracker.setManualTargetLang(lang))
    }

    fun setTranslatorType(type: TranslatorType) {
        applySelectionToUiState(selectionTracker.setManualTranslatorType(type))
    }

    fun toggleShowOriginal() {
        _uiState.update { it.copy(showOriginal = !it.showOriginal) }
    }

    fun toggleReviewMode() {
        _uiState.update { it.copy(isReviewModeEnabled = !it.isReviewModeEnabled) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissDetectionEditor() {
        _uiState.update { it.copy(isShowingDetectionEditor = false, pendingDetections = emptyList()) }
        _progressState.update { it.copy(isTranslating = false, progress = 0f, stageMessage = "") }
    }

    fun startTranslation() {
        val bitmap = _originalBitmap ?: return
        val state = _uiState.value
        
        if (_progressState.value.isTranslating) return

        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            clearProcessedResultState()
            _progressState.update { 
                it.copy(
                    isTranslating = true, 
                    progress = 0.1f, 
                    stageMessage = ""
                ) 
            }

            val config = resolveActiveTranslationConfig()

            if (state.isReviewModeEnabled) {
                // Run detection only, then pause and show interactive editor
                try {
                    val detectionResult = translateImageUseCase.detectOnly(bitmap, config.detector)
                    _progressState.update { it.copy(isTranslating = false, progress = 0f, stageMessage = "") }
                    _uiState.update {
                        it.copy(
                            isShowingDetectionEditor = true,
                            pendingDetections = detectionResult.textlines
                        )
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    _progressState.update { it.copy(isTranslating = false, stageMessage = "Error detection") }
                    _uiState.update {
                        it.copy(
                            error = LlmErrorFormatter.formatThrowable(e)
                        )
                    }
                }
                return@launch
            }

            // Direct auto translation
            try {
                translateImageUseCase(bitmap, config).collect { pipelineState ->
                    handlePipelineState(pipelineState)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        stageMessage = "Error occurred"
                    )
                }
                _uiState.update {
                    it.copy(
                        error = LlmErrorFormatter.formatThrowable(e)
                    )
                }
            }
        }
    }

    private suspend fun clearProcessedResultState() {
        historySaveJob?.join()
        val oldTranslated = _translatedBitmap
        val oldInpainted = _inpaintedBitmap
        _translatedBitmap = null
        _inpaintedBitmap = null
        _currentTextBlocks = emptyList()
        _uiState.update {
            it.copy(
                translatedImage = null,
                inpaintedImage = null,
                currentTextBlocks = emptyList(),
                savedHistoryId = null,
                error = null,
                showOriginal = false
            )
        }
        val toRecycle = listOfNotNull(oldTranslated, oldInpainted)
            .distinct()
            .filter { it !== _originalBitmap && !it.isRecycled }
        for (bmp in toRecycle) {
            runCatching { bmp.recycle() }
        }
    }

    fun applyEditedDetectionsAndTranslate(curatedTextlines: List<com.yuu18id.mangatranslator.domain.model.Quadrilateral>) {
        val bitmap = _originalBitmap ?: return

        _uiState.update {
            it.copy(
                isShowingDetectionEditor = false,
                pendingDetections = emptyList(),
                error = null
            )
        }

        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            _progressState.update {
                it.copy(
                    isTranslating = true,
                    progress = 0.2f,
                    stageMessage = ""
                )
            }

            val config = resolveActiveTranslationConfig()

            try {
                translateImageUseCase.executeFromDetections(bitmap, curatedTextlines, config).collect { pipelineState ->
                    handlePipelineState(pipelineState)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        stageMessage = "Error occurred"
                    )
                }
                _uiState.update {
                    it.copy(
                        error = LlmErrorFormatter.formatThrowable(e)
                    )
                }
            }
        }
    }

    fun openRenderEditor() {
        if ((_inpaintedBitmap ?: _translatedBitmap ?: _originalBitmap) != null) {
            _uiState.update { it.copy(isShowingRenderEditor = true) }
        }
    }

    fun dismissRenderEditor() {
        _uiState.update { it.copy(isShowingRenderEditor = false) }
    }

    suspend fun cleanInpaintRegion(baseBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        val savedConfig = settingsRepository.getTranslationConfig().first()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            inpainter.inpaint(baseBitmap, maskBitmap, savedConfig.inpainter)
        }
    }

    fun applyEditedRender(
        updatedBlocks: List<TextBlock>,
        updatedInpaintedBitmap: Bitmap? = null
    ) {
        val prevInpainted = _inpaintedBitmap
        val prevTranslated = _translatedBitmap
        val inpainted = updatedInpaintedBitmap ?: _inpaintedBitmap ?: _translatedBitmap ?: _originalBitmap ?: return
        _uiState.update { it.copy(isShowingRenderEditor = false) }

        translationJob?.cancel()
        renderApplyJob?.cancel()
        renderApplyJob = viewModelScope.launch {
            _progressState.update {
                it.copy(
                    isTranslating = true,
                    progress = 0.9f,
                    stageMessage = ""
                )
            }

            var ownershipTransferred = false
            try {
                historySaveJob?.join()
                val activeConfig = resolveActiveTranslationConfig()
                val (newFinalImage, finalizedBlocks) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    textRenderer.renderWithUpdatedBlocks(inpainted, updatedBlocks, activeConfig.render)
                }
                _translatedBitmap = newFinalImage
                _inpaintedBitmap = inpainted
                ownershipTransferred = true
                _currentTextBlocks = finalizedBlocks

                val original = _originalBitmap ?: inpainted
                val updatedResult = TranslationResult(
                    originalImage = original,
                    translatedImage = newFinalImage,
                    textBlocks = finalizedBlocks,
                    config = activeConfig,
                    timestamp = System.currentTimeMillis(),
                    processingTimeMs = 0L,
                    inpaintedImage = inpainted
                )
                val currentHistoryId = _uiState.value.savedHistoryId
                val historyId = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (currentHistoryId != null) {
                        historyRepository.updateTranslation(
                            id = currentHistoryId,
                            result = updatedResult,
                            replaceInpaintedImage = updatedInpaintedBitmap != null
                        )
                    } else {
                        historyRepository.saveTranslation(updatedResult)
                    }
                }

                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        progress = 1.0f,
                        stageMessage = ""
                    )
                }
                _uiState.update {
                    it.copy(
                        translatedImage = newFinalImage.asImageBitmap(),
                        inpaintedImage = inpainted.asImageBitmap(),
                        currentTextBlocks = finalizedBlocks,
                        savedHistoryId = historyId
                    )
                }

                // Wait briefly so Compose RenderThread finishes drawing the previous frame before recycling
                kotlinx.coroutines.delay(150)
                listOfNotNull(prevInpainted, prevTranslated)
                    .distinct()
                    .forEach { oldBmp ->
                        if (oldBmp !== _originalBitmap &&
                            oldBmp !== _translatedBitmap &&
                            oldBmp !== _inpaintedBitmap &&
                            !oldBmp.isRecycled
                        ) {
                            runCatching { oldBmp.recycle() }
                        }
                    }
            } catch (e: Exception) {
                if (!ownershipTransferred &&
                    updatedInpaintedBitmap != null &&
                    updatedInpaintedBitmap !== prevInpainted &&
                    !updatedInpaintedBitmap.isRecycled
                ) {
                    runCatching { updatedInpaintedBitmap.recycle() }
                }
                if (e is CancellationException) throw e
                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        stageMessage = "Render error"
                    )
                }
                _uiState.update {
                    it.copy(
                        error = e.message ?: "Failed to render"
                    )
                }
            }
        }
    }

    fun retranslateTextOnly(
        newTranslatorType: TranslatorType? = null,
        newTargetLang: Language? = null
    ) {
        val inpainted = _inpaintedBitmap ?: return
        val currentBlocks = _currentTextBlocks
        if (currentBlocks.isEmpty()) return

        if (newTranslatorType != null) {
            selectionTracker.setManualTranslatorType(newTranslatorType)
        }
        if (newTargetLang != null) {
            selectionTracker.setManualTargetLang(newTargetLang)
        }
        val activeSelection = selectionTracker.current()

        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            historySaveJob?.join()
            _uiState.update {
                it.copy(
                    error = null,
                    translatorType = activeSelection.translatorType,
                    targetLang = activeSelection.targetLang,
                    sourceLang = activeSelection.sourceLang
                )
            }
            _progressState.update {
                it.copy(
                    isTranslating = true,
                    currentStage = PipelineStage.TRANSLATION,
                    progress = 0.45f,
                    stageMessage = ""
                )
            }

            try {
                val config = resolveActiveTranslationConfig()
                val original = _originalBitmap ?: inpainted
                translateImageUseCase.translateFromCheckpoint(
                    originalImage = original,
                    sourceBlocks = currentBlocks,
                    inpaintedImage = inpainted,
                    config = config,
                    clearCustomFontSize = true
                ).collect { pipelineState ->
                    handlePipelineState(pipelineState)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        stageMessage = "Error occurred"
                    )
                }
                _uiState.update {
                    it.copy(
                        error = LlmErrorFormatter.formatThrowable(e)
                    )
                }
            }
        }
    }

    private suspend fun handlePipelineState(pipelineState: PipelineState) {
        when (pipelineState) {
            is PipelineState.Progress -> {
                _progressState.update {
                    it.copy(
                        currentStage = pipelineState.stage,
                        progress = pipelineState.progress,
                        stageMessage = pipelineState.message
                    )
                }
            }
            is PipelineState.Completed -> {
                val result = pipelineState.result
                val resultBitmap = result.translatedImage
                _translatedBitmap = resultBitmap
                _inpaintedBitmap = result.inpaintedImage ?: resultBitmap
                _currentTextBlocks = result.textBlocks

                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        progress = 1.0f,
                        stageMessage = "Translation complete"
                    )
                }
                _uiState.update {
                    it.copy(
                        translatedImage = resultBitmap.asImageBitmap(),
                        inpaintedImage = _inpaintedBitmap?.asImageBitmap(),
                        currentTextBlocks = result.textBlocks,
                        error = null
                    )
                }

                val previousSave = historySaveJob
                val pinned = listOfNotNull(
                    result.originalImage,
                    result.translatedImage,
                    result.inpaintedImage
                ).toSet()
                bitmapsPinnedByHistorySave = pinned
                val targetHistoryId = _uiState.value.savedHistoryId
                historySaveJob = viewModelScope.launch {
                    try {
                        previousSave?.join()
                        val historyId = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            if (targetHistoryId != null) {
                                historyRepository.updateTranslation(targetHistoryId, result)
                            } else {
                                historyRepository.saveTranslation(result)
                            }
                        }
                        if (_translatedBitmap === resultBitmap) {
                            _uiState.update { it.copy(savedHistoryId = historyId) }
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("MangaTranslator", "Failed persisting translation history: ${e.message}")
                    } finally {
                        if (bitmapsPinnedByHistorySave === pinned) {
                            bitmapsPinnedByHistorySave = emptySet()
                        }
                    }
                }
            }
            is PipelineState.Error -> {
                val checkpoint = pipelineState.checkpoint
                val prevInpainted = if (checkpoint != null) {
                    val prev = _inpaintedBitmap
                    _inpaintedBitmap = checkpoint.inpaintedImage
                    _currentTextBlocks = checkpoint.sourceBlocks
                    prev
                } else {
                    null
                }
                _progressState.update {
                    it.copy(
                        isTranslating = false,
                        stageMessage = "Error occurred"
                    )
                }
                _uiState.update {
                    it.copy(
                        inpaintedImage = checkpoint?.inpaintedImage?.asImageBitmap() ?: it.inpaintedImage,
                        currentTextBlocks = checkpoint?.sourceBlocks ?: it.currentTextBlocks,
                        error = pipelineState.message
                    )
                }
                if (prevInpainted != null &&
                    prevInpainted !== checkpoint?.inpaintedImage &&
                    prevInpainted !== _originalBitmap &&
                    prevInpainted !== _translatedBitmap &&
                    !prevInpainted.isRecycled
                ) {
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(150)
                        if (prevInpainted !== _originalBitmap &&
                            prevInpainted !== _translatedBitmap &&
                            prevInpainted !== _inpaintedBitmap &&
                            !prevInpainted.isRecycled
                        ) {
                            runCatching { prevInpainted.recycle() }
                        }
                    }
                }
            }
        }
    }

    fun cancelTranslation() {
        translationJob?.cancel()
        _progressState.update {
            it.copy(
                isTranslating = false,
                stageMessage = "Cancelled",
                progress = 0f
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        translationJob?.cancel()
        loadJob?.cancel()
        renderApplyJob?.cancel()
        val activeSave = historySaveJob
        // Note: viewModelScope is cancelled before onCleared() runs, so a NonCancellable save is
        // in Cancelling state (isActive == false, isCompleted == false) until disk write finishes.
        val pinned = if (activeSave != null && !activeSave.isCompleted) bitmapsPinnedByHistorySave else emptySet()
        recycleBitmaps(exclude = pinned)
        if (pinned.isNotEmpty() && activeSave != null) {
            activeSave.invokeOnCompletion {
                for (bmp in pinned) {
                    try {
                        if (!bmp.isRecycled) {
                            bmp.recycle()
                        }
                    } catch (_: Throwable) {}
                }
            }
        }
        onnxModelManager.releaseHeavySessions()
    }

    private fun recycleBitmaps(exclude: Set<Bitmap> = emptySet()) {
        _uiState.update {
            it.copy(
                originalImage = null,
                translatedImage = null,
                inpaintedImage = null
            )
        }
        val bitmaps = listOfNotNull(_originalBitmap, _translatedBitmap, _inpaintedBitmap).distinct()
        _originalBitmap = null
        _translatedBitmap = null
        _inpaintedBitmap = null
        for (bmp in bitmaps) {
            if (bmp in exclude) continue
            try {
                if (!bmp.isRecycled) {
                    bmp.recycle()
                }
            } catch (_: Throwable) {}
        }
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap {
        return com.yuu18id.mangatranslator.data.storage.BitmapDecoder.decodeFromUri(context, uri)
    }
}
