package com.yuu18id.mangatranslator.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.asImageBitmap
import com.yuu18id.mangatranslator.data.local.model.TextBlockDto
import com.yuu18id.mangatranslator.data.ml.Inpainter
import com.yuu18id.mangatranslator.data.ml.OnnxModelManager
import com.yuu18id.mangatranslator.data.ml.TextRenderer
import com.yuu18id.mangatranslator.data.storage.SafImageFolderScanner
import com.yuu18id.mangatranslator.di.ApplicationScope
import com.yuu18id.mangatranslator.domain.model.*
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.domain.usecase.TranslateImageUseCase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton manager for batch manga translation.
 * Holds state and executes translation independently of UI screen lifecycles,
 * allowing batch operations to continue uninterrupted in the background.
 */
@Singleton
class BatchTranslationManager @Inject constructor(
    private val translateImageUseCase: TranslateImageUseCase,
    private val inpainter: Inpainter,
    private val textRenderer: TextRenderer,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    @ApplicationContext private val context: Context,
    private val onnxModelManager: OnnxModelManager,
    @ApplicationScope private val managerScope: CoroutineScope
) {

    private val _uiState = MutableStateFlow(BatchUiState())
    val uiState: StateFlow<BatchUiState> = _uiState.asStateFlow()

    private var batchJob: Job? = null
    private var renderEditorLoadJob: Job? = null
    private var detectionReviewDeferred: CompletableDeferred<List<Quadrilateral>?>? = null

    private val checkpointRootDir: File by lazy {
        File(context.cacheDir, "batch_checkpoints").apply { if (!exists()) mkdirs() }
    }
    private val checkpointJson = Json { ignoreUnknownKeys = true }

    private data class DiskPageCheckpoint(
        val sourceBlocks: List<TextBlock>,
        val inpaintedBitmap: Bitmap
    )

    private var currentEditingInpaintedBitmap: Bitmap? = null
    private var currentEditingOriginalBitmap: Bitmap? = null
    private var editingPageSourceLang: Language? = null
    private var editingPageTargetLang: Language? = null
    private var editingPageTranslatorType: TranslatorType? = null
    private val selectionTracker = TranslatorSelectionTracker()
    @Volatile
    private var clearCompletedOnExitOrReentry: Boolean = false
    @Volatile
    private var pendingGeneratedBatchNumber: Int? = null

    init {
        managerScope.launch {
            settingsRepository.getTranslationConfig().collect { config ->
                val next = selectionTracker.onGlobalConfig(
                    config = config.translator,
                    deferApplying = _uiState.value.isProcessing
                )
                if (next != null) {
                    applySelectionToUiState(next)
                }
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

    private val persistedUriGrants = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun releasePersistedUriGrant(uriString: String) {
        if (!persistedUriGrants.remove(uriString)) return
        try {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uriString),
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
        } catch (_: Throwable) {}
    }

    private fun releaseAllPersistedUriGrants() {
        val snapshot = synchronized(persistedUriGrants) {
            val copy = persistedUriGrants.toList()
            persistedUriGrants.clear()
            copy
        }
        for (uriString in snapshot) {
            try {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(uriString),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            } catch (_: Throwable) {}
        }
    }

    fun addImages(uris: List<Uri>) {
        if (uris.isEmpty() || _uiState.value.isProcessing) return
        managerScope.launch(Dispatchers.IO) {
            val resolvedEntries = uris.mapIndexed { i, uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    persistedUriGrants.add(uri.toString())
                } catch (_: SecurityException) {
                    // Some providers do not support persistable permissions
                } catch (_: Throwable) {}

                val resolvedName = queryFileName(uri) ?: "Page_${i + 1}.jpg"
                uri.toString() to resolvedName
            }
            val existingNames = historyRepository.getDistinctBatchNames()
            val nextSeq = settingsRepository.getNextBatchNumber()
            val (defaultName, usedSeq) = resolveNextDefaultBatchName(nextSeq, existingNames)
            var assignedBatchSeq: Int? = pendingGeneratedBatchNumber
            _uiState.update { current ->
                val result = appendUniquePages(
                    existingPages = current.pages,
                    entries = resolvedEntries,
                    existingBatchName = current.currentBatchName
                )
                val resolvedName = if (result.batchName.isBlank() && result.pages.isNotEmpty()) {
                    assignedBatchSeq = usedSeq
                    defaultName
                } else {
                    result.batchName
                }
                current.copy(
                    pages = result.pages,
                    currentBatchName = resolvedName
                )
            }
            pendingGeneratedBatchNumber = assignedBatchSeq
        }
    }

    fun addFolder(treeUri: Uri) {
        if (_uiState.value.isProcessing) return
        _uiState.update { it.copy(isScanningFolder = true, folderNotice = null) }
        managerScope.launch(Dispatchers.IO) {
            try {
                val scanResult = SafImageFolderScanner.scanFolder(context, treeUri)
                persistedUriGrants.add(treeUri.toString())
                if (scanResult.images.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isScanningFolder = false,
                            folderNotice = BatchFolderNotice(
                                type = BatchFolderNoticeType.FOLDER_EMPTY,
                                folderName = scanResult.folderName
                            )
                        )
                    }
                    return@launch
                }

                val entries = scanResult.images.map { it.uriString to it.fileName }
                val existingNames = historyRepository.getDistinctBatchNames()
                val resolvedFolderName = scanResult.folderName?.let { raw ->
                    resolveUniqueFolderBatchName(raw, existingNames)
                }
                val fallbackResolution = if (resolvedFolderName == null) {
                    resolveNextDefaultBatchName(settingsRepository.getNextBatchNumber(), existingNames)
                } else null

                var assignedBatchSeq: Int? = pendingGeneratedBatchNumber
                _uiState.update { current ->
                    val appendResult = appendUniquePages(
                        existingPages = current.pages,
                        entries = entries,
                        existingBatchName = current.currentBatchName,
                        folderName = resolvedFolderName
                    )
                    val resolvedName = when {
                        appendResult.batchName.isNotBlank() -> {
                            if (current.currentBatchName.isBlank()) {
                                assignedBatchSeq = null
                            }
                            appendResult.batchName
                        }
                        appendResult.pages.isNotEmpty() && fallbackResolution != null -> {
                            assignedBatchSeq = fallbackResolution.second
                            fallbackResolution.first
                        }
                        else -> appendResult.batchName
                    }
                    val noticeType = if (appendResult.addedCount > 0) {
                        BatchFolderNoticeType.ADDED_FROM_FOLDER
                    } else {
                        BatchFolderNoticeType.FOLDER_ALL_DUPLICATES
                    }
                    current.copy(
                        pages = appendResult.pages,
                        currentBatchName = resolvedName,
                        isScanningFolder = false,
                        folderNotice = BatchFolderNotice(
                            type = noticeType,
                            count = appendResult.addedCount,
                            folderName = resolvedFolderName ?: scanResult.folderName
                        )
                    )
                }
                pendingGeneratedBatchNumber = assignedBatchSeq
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _uiState.update {
                    it.copy(
                        isScanningFolder = false,
                        folderNotice = BatchFolderNotice(type = BatchFolderNoticeType.FOLDER_SCAN_FAILED)
                    )
                }
            }
        }
    }

    fun clearFolderNotice() {
        _uiState.update { it.copy(folderNotice = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun movePageUp(index: Int) {
        _uiState.update { current ->
            if (current.isProcessing || index <= 0 || index >= current.pages.size) return@update current
            val pages = current.pages.toMutableList()
            val item = pages.removeAt(index)
            pages.add(index - 1, item)
            current.copy(pages = pages.mapIndexed { i, p -> p.copy(orderIndex = i + 1) })
        }
    }

    fun movePageDown(index: Int) {
        _uiState.update { current ->
            if (current.isProcessing || index < 0 || index >= current.pages.size - 1) return@update current
            val pages = current.pages.toMutableList()
            val item = pages.removeAt(index)
            pages.add(index + 1, item)
            current.copy(pages = pages.mapIndexed { i, p -> p.copy(orderIndex = i + 1) })
        }
    }

    fun removePage(pageId: String) {
        if (_uiState.value.isProcessing) return
        val removedUri = _uiState.value.pages.firstOrNull { it.id == pageId }?.uriString
        managerScope.launch(Dispatchers.IO) {
            deletePageCheckpoint(pageId)
            if (removedUri != null) {
                releasePersistedUriGrant(removedUri)
            }
        }
        _uiState.update { current ->
            val remaining = current.pages
                .filter { it.id != pageId }
                .mapIndexed { i, p -> p.copy(orderIndex = i + 1) }
            val resetSelection = if (remaining.isEmpty()) {
                pendingGeneratedBatchNumber = null
                selectionTracker.resetToGlobal()
            } else {
                null
            }
            removePageStateUpdate(current, remaining, resetSelection)
        }
    }

    fun sortByFileName() {
        _uiState.update { current ->
            if (current.isProcessing) return@update current
            val sorted = current.pages
                .sortedWith(NaturalOrderComparator { it.fileName })
                .mapIndexed { i, p -> p.copy(orderIndex = i + 1) }
            current.copy(pages = sorted)
        }
    }

    fun clearAll() {
        clearCompletedOnExitOrReentry = false
        pendingGeneratedBatchNumber = null
        dismissRenderEditor()
        val wasProcessing = _uiState.value.isProcessing
        if (wasProcessing) {
            cancelBatchTranslation()
        }
        managerScope.launch(Dispatchers.IO) {
            clearAllCheckpoints()
            releaseAllPersistedUriGrants()
        }
        if (!wasProcessing) {
            onnxModelManager.releaseHeavySessions()
        }
        val resetSelection = selectionTracker.resetToGlobal()
        _uiState.update {
            it.copy(
                pages = emptyList(),
                sourceLang = resetSelection?.sourceLang ?: it.sourceLang,
                targetLang = resetSelection?.targetLang ?: it.targetLang,
                translatorType = resetSelection?.translatorType ?: it.translatorType,
                isProcessing = false,
                isScanningFolder = false,
                folderNotice = null,
                currentProcessingIndex = -1,
                overallProgress = 0f,
                completedCount = 0,
                failedCount = 0,
                lastRunSucceeded = null,
                error = null,
                currentBatchId = null,
                currentBatchName = ""
            )
        }
    }

    /**
     * Marks a 100%-completed session to be cleared once the user finishes exiting [BatchScreen]
     * back to Home, or immediately on re-entry if navigation happens before disposal completes.
     * In-progress or incomplete/failed queues are always preserved.
     */
    fun markCompletedSessionClosing() {
        if (shouldAutoClearOnExit(_uiState.value)) {
            clearCompletedOnExitOrReentry = true
        }
    }

    /**
     * Executes a pending auto-clear scheduled by [markCompletedSessionClosing] iff the current
     * session is still 100% completed (idempotent and safe across exit animation overlap).
     */
    fun consumePendingCompletedReset() {
        if (clearCompletedOnExitOrReentry) {
            clearCompletedOnExitOrReentry = false
            if (shouldAutoClearOnExit(_uiState.value)) {
                clearAll()
            }
        }
    }

    fun updateAlbumName(newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        pendingGeneratedBatchNumber = null
        val batchId = _uiState.value.currentBatchId
        val completedIds = _uiState.value.pages.mapNotNull { it.historyId }

        _uiState.update { it.copy(currentBatchName = trimmed) }

        managerScope.launch(Dispatchers.IO) {
            if (!batchId.isNullOrBlank()) {
                historyRepository.updateBatchName(batchId, trimmed)
            } else if (completedIds.isNotEmpty()) {
                historyRepository.updateBatchNameByIds(completedIds, trimmed)
            }
        }
    }

    fun setSourceLang(lang: Language?) {
        applySelectionToUiState(selectionTracker.setManualSourceLang(lang))
    }

    fun setTargetLang(lang: Language) {
        applySelectionToUiState(selectionTracker.setManualTargetLang(lang))
    }

    fun setTranslatorType(type: TranslatorType) {
        applySelectionToUiState(selectionTracker.setManualTranslatorType(type))
    }

    fun toggleReviewMode() {
        _uiState.update { it.copy(isReviewModeEnabled = !it.isReviewModeEnabled) }
    }

    // Detection Review Handling
    fun confirmDetections(curatedQuads: List<Quadrilateral>) {
        _uiState.update {
            it.copy(
                isShowingDetectionEditor = false,
                reviewImageBitmap = null,
                pendingDetections = emptyList(),
                reviewPageIndex = -1
            )
        }
        detectionReviewDeferred?.complete(curatedQuads)
        detectionReviewDeferred = null
    }

    fun dismissDetectionEditor() {
        _uiState.update {
            it.copy(
                isShowingDetectionEditor = false,
                reviewImageBitmap = null,
                pendingDetections = emptyList(),
                reviewPageIndex = -1
            )
        }
        detectionReviewDeferred?.complete(null)
        detectionReviewDeferred = null
    }

    // Render Typeset Editor Handling
    fun openRenderEditor(pageIndex: Int) {
        val page = _uiState.value.pages.getOrNull(pageIndex) ?: return
        val historyId = page.historyId ?: return

        renderEditorLoadJob?.cancel()
        renderEditorLoadJob = managerScope.launch(Dispatchers.IO) {
            val record = historyRepository.getFullHistoryRecord(historyId, includeTranslatedBitmap = false)
            ensureActive()
            val baseInpainted = record?.inpaintedBitmap ?: record?.originalBitmap
            if (record != null && baseInpainted != null) {
                currentEditingInpaintedBitmap = baseInpainted
                currentEditingOriginalBitmap = record.originalBitmap ?: baseInpainted
                editingPageSourceLang = record.item.sourceLang
                editingPageTargetLang = record.item.targetLang
                editingPageTranslatorType = record.item.translatorType
                _uiState.update {
                    it.copy(
                        isShowingRenderEditor = true,
                        renderEditorOriginalBitmap = currentEditingOriginalBitmap?.asImageBitmap(),
                        renderEditorInpaintedBitmap = baseInpainted.asImageBitmap(),
                        renderEditorBlocks = record.textBlocks,
                        editingHistoryId = historyId,
                        editingPageIndex = pageIndex
                    )
                }
            }
        }
    }

    fun dismissRenderEditor() {
        renderEditorLoadJob?.cancel()
        renderEditorLoadJob = null
        _uiState.update {
            it.copy(
                isShowingRenderEditor = false,
                renderEditorOriginalBitmap = null,
                renderEditorInpaintedBitmap = null,
                renderEditorBlocks = emptyList(),
                editingHistoryId = null,
                editingPageIndex = -1
            )
        }
        currentEditingInpaintedBitmap = null
        currentEditingOriginalBitmap = null
        editingPageSourceLang = null
        editingPageTargetLang = null
        editingPageTranslatorType = null
    }

    suspend fun cleanInpaintRegion(baseBitmap: Bitmap, maskBitmap: Bitmap): Bitmap {
        val savedConfig = settingsRepository.getTranslationConfig().first()
        return withContext(Dispatchers.Default) {
            inpainter.inpaint(baseBitmap, maskBitmap, savedConfig.inpainter)
        }
    }

    fun applyEditedRender(
        updatedBlocks: List<TextBlock>,
        updatedInpaintedBitmap: Bitmap? = null
    ) {
        // Snapshot both editing bitmaps BEFORE dismissRenderEditor() clears their references.
        val origInpainted = currentEditingInpaintedBitmap ?: run {
            if (updatedInpaintedBitmap != null && !updatedInpaintedBitmap.isRecycled) {
                runCatching { updatedInpaintedBitmap.recycle() }
            }
            return
        }
        val inpainted = updatedInpaintedBitmap ?: origInpainted
        val original = currentEditingOriginalBitmap ?: inpainted
        val historyId = _uiState.value.editingHistoryId ?: run {
            if (updatedInpaintedBitmap != null && updatedInpaintedBitmap !== origInpainted && !updatedInpaintedBitmap.isRecycled) {
                runCatching { updatedInpaintedBitmap.recycle() }
            }
            return
        }
        val pageIndex = _uiState.value.editingPageIndex
        val currentState = _uiState.value
        val activeSelection = TranslatorSelection(
            sourceLang = editingPageSourceLang,
            targetLang = editingPageTargetLang ?: currentState.targetLang,
            translatorType = editingPageTranslatorType ?: currentState.translatorType
        )

        dismissRenderEditor()

        managerScope.launch {
            var newFinalImage: Bitmap? = null
            try {
                val savedConfig = settingsRepository.getTranslationConfig().first()
                val activeConfig = savedConfig.withTranslatorSelection(activeSelection)
                val renderedPair = withContext(Dispatchers.Default) {
                    textRenderer.renderWithUpdatedBlocks(inpainted, updatedBlocks, activeConfig.render)
                }
                newFinalImage = renderedPair.first
                val finalizedBlocks = renderedPair.second

                val updatedResult = TranslationResult(
                    originalImage = original,
                    translatedImage = newFinalImage,
                    textBlocks = finalizedBlocks,
                    config = activeConfig,
                    timestamp = System.currentTimeMillis(),
                    processingTimeMs = 0L,
                    inpaintedImage = inpainted
                )
                historyRepository.updateTranslation(
                    id = historyId,
                    result = updatedResult,
                    replaceInpaintedImage = updatedInpaintedBitmap != null
                )
                val refreshedResultPath = withContext(Dispatchers.IO) {
                    historyRepository.getTranslationById(historyId)?.resultPath
                }

                _uiState.update { current ->
                    val existing = current.pages.getOrNull(pageIndex) ?: return@update current
                    if (existing.historyId != historyId) return@update current
                    val updatedList = current.pages.toMutableList()
                    updatedList[pageIndex] = existing.copy(
                        status = BatchPageStatus.COMPLETED,
                        stageMessage = "",
                        resultPath = refreshedResultPath ?: existing.resultPath
                    )
                    current.copy(pages = updatedList)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _uiState.update { it.copy(error = "Typeset update error: ${e.message}") }
            } finally {
                listOfNotNull(newFinalImage, original, origInpainted, updatedInpaintedBitmap)
                    .distinct()
                    .forEach { bmp ->
                        if (!bmp.isRecycled) {
                            runCatching { bmp.recycle() }
                        }
                    }
            }
        }
    }

    fun startBatchTranslation(singlePageIndex: Int? = null) {
        val state = _uiState.value
        val pagesToProcess = state.pages
        if (pagesToProcess.isEmpty() || state.isProcessing) return

        batchJob?.cancel()
        batchJob = managerScope.launch {
            val initialCompletedCount = pagesToProcess.count { it.status == BatchPageStatus.COMPLETED }
            val total = pagesToProcess.size
            val initialProgress = if (total > 0) (initialCompletedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

            // Prepare pages: reset FAILED / CANCELLED status for pages to be translated
            val preparedPages = pagesToProcess.mapIndexed { index, page ->
                if (singlePageIndex != null) {
                    if (index == singlePageIndex && page.status != BatchPageStatus.COMPLETED) {
                        page.copy(status = BatchPageStatus.QUEUED, errorMessage = null, stageMessage = "")
                    } else page
                } else {
                    if (page.status != BatchPageStatus.COMPLETED) {
                        page.copy(status = BatchPageStatus.QUEUED, errorMessage = null, stageMessage = "")
                    } else page
                }
            }

            val remainingFailed = preparedPages.count { it.status == BatchPageStatus.FAILED }

            _uiState.update {
                it.copy(
                    isProcessing = true,
                    pages = preparedPages,
                    completedCount = initialCompletedCount,
                    failedCount = remainingFailed,
                    lastRunSucceeded = null,
                    overallProgress = initialProgress,
                    error = null
                )
            }

            val savedConfig = settingsRepository.getTranslationConfig().first()
            val resolvedSelection = selectionTracker.resolveSelection(
                fallbackGlobal = savedConfig.translator,
                onResolved = ::applySelectionToUiState
            )
            val config = savedConfig.withTranslatorSelection(resolvedSelection)

            val isNewBatchSession = _uiState.value.currentBatchId == null
            val currentBatchId = _uiState.value.currentBatchId ?: "batch_${System.currentTimeMillis()}"
            var currentBatchName = _uiState.value.currentBatchName.trim()
            val committedSequence: Int? = if (currentBatchName.isBlank()) {
                val existingNames = withContext(Dispatchers.IO) { historyRepository.getDistinctBatchNames() }
                val nextSeq = settingsRepository.getNextBatchNumber()
                val (resolvedName, usedSeq) = resolveNextDefaultBatchName(nextSeq, existingNames)
                currentBatchName = resolvedName
                usedSeq
            } else if (isNewBatchSession) {
                pendingGeneratedBatchNumber
            } else {
                null
            }
            if (committedSequence != null) {
                val storedSeq = settingsRepository.getNextBatchNumber()
                if (committedSequence >= storedSeq) {
                    settingsRepository.saveNextBatchNumber(committedSequence + 1)
                }
                pendingGeneratedBatchNumber = null
            }

            _uiState.update {
                it.copy(
                    currentBatchId = currentBatchId,
                    currentBatchName = currentBatchName
                )
            }

            // Start Foreground Service with WakeLock
            BatchTranslationService.start(context, total)
            BatchTranslationService.updateProgress(
                context,
                initialCompletedCount,
                total,
                initialProgress,
                ""
            )
            var lastServiceCompleted = initialCompletedCount
            var lastServicePercent = (initialProgress * 100f).toInt()
            var lastServiceMessage = ""

            fun notifyServiceProgressIfChanged(completed: Int, overall: Float, message: String) {
                val percent = (overall * 100f).toInt()
                if (completed != lastServiceCompleted || percent != lastServicePercent || message != lastServiceMessage) {
                    lastServiceCompleted = completed
                    lastServicePercent = percent
                    lastServiceMessage = message
                    BatchTranslationService.updateProgress(
                        context,
                        completed,
                        total,
                        overall,
                        message
                    )
                }
            }

            try {
                for (i in pagesToProcess.indices) {
                    val page = _uiState.value.pages.getOrNull(i) ?: break
                    if (page.status == BatchPageStatus.COMPLETED) {
                        continue
                    }
                    if (singlePageIndex != null && i != singlePageIndex) {
                        continue
                    }

                    _uiState.update { current ->
                        if (i !in current.pages.indices) return@update current
                        val updatedList = current.pages.toMutableList()
                        updatedList[i] = page.copy(
                            status = BatchPageStatus.PROCESSING,
                            progress = 0f,
                            stageMessage = "Loading..."
                        )
                        current.copy(
                            pages = updatedList,
                            currentProcessingIndex = i
                        )
                    }

                    var originalBitmap: Bitmap? = null
                    var diskCheckpoint: DiskPageCheckpoint? = null
                    var errorCheckpointBitmap: Bitmap? = null
                    try {
                        val (decodedBitmap, loadedCheckpoint) = withContext(Dispatchers.IO) {
                            Pair(
                                decodeBitmapFromUri(Uri.parse(page.uriString)),
                                loadPageCheckpoint(page.id)
                            )
                        }
                        originalBitmap = decodedBitmap
                        diskCheckpoint = loadedCheckpoint

                        val pipelineFlow: Flow<PipelineState> = if (diskCheckpoint != null) {
                            _uiState.update { current ->
                                val updatedList = current.pages.toMutableList()
                                updatedList[i] = updatedList[i].copy(
                                    stageMessage = "Retrying translation...",
                                    progress = 0.45f
                                )
                                current.copy(pages = updatedList)
                            }
                            translateImageUseCase.translateFromCheckpoint(
                                originalImage = originalBitmap,
                                sourceBlocks = diskCheckpoint.sourceBlocks,
                                inpaintedImage = diskCheckpoint.inpaintedBitmap,
                                config = config,
                                clearCustomFontSize = true
                            )
                        } else if (state.isReviewModeEnabled) {
                            // 1. Detection Only
                            _uiState.update { current ->
                                val updatedList = current.pages.toMutableList()
                                updatedList[i] = updatedList[i].copy(
                                    stageMessage = "Detecting text bubbles...",
                                    progress = 0.15f
                                )
                                current.copy(pages = updatedList)
                            }

                            val detResult = translateImageUseCase.detectOnly(originalBitmap, config.detector)

                            val deferred = CompletableDeferred<List<Quadrilateral>?>()
                            detectionReviewDeferred = deferred

                            _uiState.update {
                                it.copy(
                                    isShowingDetectionEditor = true,
                                    reviewImageBitmap = originalBitmap.asImageBitmap(),
                                    pendingDetections = detResult.textlines,
                                    reviewPageIndex = i
                                )
                            }

                            // Wait for user review response
                            val curatedQuads = deferred.await()
                            val finalQuads = curatedQuads ?: detResult.textlines

                            translateImageUseCase.executeFromDetections(
                                image = originalBitmap,
                                customTextlines = finalQuads,
                                config = config
                            )
                        } else {
                            translateImageUseCase(originalBitmap, config)
                        }

                        pipelineFlow.collect { pipelineState ->
                            when (pipelineState) {
                                is PipelineState.Progress -> {
                                    val updatedState = _uiState.updateAndGet { current ->
                                        if (i !in current.pages.indices) return@updateAndGet current
                                        val updatedList = current.pages.toMutableList()
                                        updatedList[i] = updatedList[i].copy(
                                            currentStage = pipelineState.stage,
                                            progress = pipelineState.progress,
                                            stageMessage = pipelineState.message
                                        )
                                        val pageProgressContribution = pipelineState.progress / total.toFloat()
                                        val currentOverall = ((current.completedCount.toFloat() / total.toFloat()) + pageProgressContribution).coerceIn(0f, 1f)
                                        current.copy(
                                            pages = updatedList,
                                            overallProgress = currentOverall
                                        )
                                    }
                                    notifyServiceProgressIfChanged(
                                        completed = updatedState.completedCount,
                                        overall = updatedState.overallProgress,
                                        message = pipelineState.message
                                    )
                                }
                                is PipelineState.Completed -> {
                                    val result = pipelineState.result
                                    val (historyId, savedResultPath) = try {
                                        withContext(Dispatchers.IO) {
                                            val id = saveResultToHistory(result, currentBatchId, currentBatchName, i)
                                            val path = historyRepository.getTranslationById(id)?.resultPath
                                            deletePageCheckpoint(page.id)
                                            Pair(id, path)
                                        }
                                    } finally {
                                        // Safely and deterministically recycle native memory for page bitmaps once persistence finishes or aborts
                                        try {
                                            if (result.translatedImage !== originalBitmap && !result.translatedImage.isRecycled) {
                                                result.translatedImage.recycle()
                                            }
                                            result.inpaintedImage?.let {
                                                if (it !== originalBitmap && it !== result.translatedImage && !it.isRecycled) {
                                                    it.recycle()
                                                }
                                            }
                                        } catch (_: Throwable) {}
                                    }

                                    val updatedState = _uiState.updateAndGet { current ->
                                        if (i !in current.pages.indices) return@updateAndGet current
                                        val updatedList = current.pages.toMutableList()
                                        val updatedCompleted = current.completedCount + 1
                                        val remainingFailedCount = updatedList.count { it.status == BatchPageStatus.FAILED }
                                        updatedList[i] = updatedList[i].copy(
                                            status = BatchPageStatus.COMPLETED,
                                            progress = 1.0f,
                                            stageMessage = "",
                                            historyId = historyId,
                                            resultPath = savedResultPath
                                        )
                                        val currentOverall = (updatedCompleted.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                        current.copy(
                                            pages = updatedList,
                                            completedCount = updatedCompleted,
                                            failedCount = remainingFailedCount,
                                            overallProgress = currentOverall
                                        )
                                    }
                                    notifyServiceProgressIfChanged(
                                        completed = updatedState.completedCount,
                                        overall = updatedState.overallProgress,
                                        message = ""
                                    )
                                }
                                is PipelineState.Error -> {
                                    val partialCheckpoint = pipelineState.checkpoint
                                    if (partialCheckpoint != null) {
                                        errorCheckpointBitmap = partialCheckpoint.inpaintedImage
                                        if (diskCheckpoint == null) {
                                            withContext(Dispatchers.IO) {
                                                savePageCheckpoint(page.id, partialCheckpoint)
                                            }
                                        }
                                    }
                                    throw Exception(pipelineState.message)
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        if (t is OutOfMemoryError) System.gc()
                        val errMsg = com.yuu18id.mangatranslator.data.translation.LlmErrorFormatter.formatThrowable(t)
                        _uiState.update { current ->
                            val updatedList = current.pages.toMutableList()
                            updatedList[i] = updatedList[i].copy(
                                status = BatchPageStatus.FAILED,
                                progress = 0f,
                                errorMessage = errMsg
                            )
                            current.copy(
                                pages = updatedList,
                                failedCount = current.failedCount + 1
                            )
                        }
                        // Back off if rate limit / quota exceeded to avoid cascading failures on subsequent pages
                        if (t.message?.contains("429") == true || t.message?.contains("rate", ignoreCase = true) == true) {
                            kotlinx.coroutines.delay(2000L)
                        }
                    } finally {
                        val toRecycle = listOfNotNull(
                            errorCheckpointBitmap,
                            diskCheckpoint?.inpaintedBitmap,
                            originalBitmap
                        ).distinct()
                        for (bmp in toRecycle) {
                            try {
                                if (!bmp.isRecycled) bmp.recycle()
                            } catch (_: Throwable) {}
                        }
                        originalBitmap = null
                        // Cooperative inter-page delay to avoid bursting cloud rate limits (not needed when offline/NONE)
                        if (coroutineContext.isActive && config.translator.translatorType != TranslatorType.NONE) {
                            kotlinx.coroutines.delay(200L)
                        }
                    }
                }
            } finally {
                val currentJob = coroutineContext[Job]
                val isStillActiveBatchJob = batchJob == null || batchJob === currentJob
                if (isStillActiveBatchJob) {
                    onnxModelManager.releaseHeavySessions()
                    val finalState = _uiState.value
                    val finalCompleted = finalState.pages.count { it.status == BatchPageStatus.COMPLETED }
                    val finalFailed = finalState.pages.count { it.status == BatchPageStatus.FAILED }
                    val isCancelled = batchJob?.isCancelled == true || !coroutineContext.isActive || finalState.pages.any { it.status == BatchPageStatus.CANCELLED }
                    val isSuccess = computeBatchSuccess(
                        finalCompleted = finalCompleted,
                        finalFailed = finalFailed,
                        total = total,
                        isCancelled = isCancelled,
                        singlePageIndex = singlePageIndex,
                        singlePageStatus = singlePageIndex?.let { finalState.pages.getOrNull(it)?.status }
                    )
                    _uiState.update { current ->
                        current.copy(
                            isProcessing = false,
                            currentProcessingIndex = -1,
                            completedCount = finalCompleted,
                            failedCount = finalFailed,
                            lastRunSucceeded = isSuccess,
                            overallProgress = if (total > 0) (finalCompleted.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                        )
                    }
                    selectionTracker.syncFromLastGlobal()?.let(::applySelectionToUiState)
                    BatchTranslationService.stop(
                        context,
                        isSuccess = isSuccess,
                        completed = finalCompleted,
                        total = total,
                        historyIds = finalState.pages.mapNotNull { it.historyId }
                    )
                }
            }
        }
    }

    fun cancelBatchTranslation() {
        batchJob?.cancel()
        dismissDetectionEditor()
        onnxModelManager.releaseHeavySessions()
        _uiState.update { current ->
            val updatedList = current.pages.map { page ->
                if (page.status == BatchPageStatus.PROCESSING || page.status == BatchPageStatus.QUEUED) {
                    page.copy(status = BatchPageStatus.CANCELLED, stageMessage = "Cancelled")
                } else page
            }
            current.copy(
                isProcessing = false,
                currentProcessingIndex = -1,
                lastRunSucceeded = false,
                pages = updatedList
            )
        }
        selectionTracker.syncFromLastGlobal()?.let(::applySelectionToUiState)
        BatchTranslationService.stop(context, isSuccess = false, completed = 0, total = 0)
    }

    private fun queryFileName(uri: Uri): String? {
        var name: String? = null
        try {
            if (uri.scheme == "content") {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1 && cursor.moveToFirst()) {
                        name = cursor.getString(nameIndex)
                    }
                }
            }
            if (name == null) {
                name = uri.lastPathSegment
            }
        } catch (_: Exception) {}
        return name
    }

    private fun savePageCheckpoint(pageId: String, checkpoint: PartialTranslationCheckpoint) {
        val dir = File(checkpointRootDir, pageId)
        if (!dir.exists()) dir.mkdirs()
        val blocksTmp = File(dir, "blocks.json.tmp")
        val blocksFile = File(dir, "blocks.json")
        val inpaintTmp = File(dir, "inpainted.png.tmp")
        val inpaintFile = File(dir, "inpainted.png")
        try {
            val dtos = checkpoint.sourceBlocks.map { TextBlockDto.fromDomain(it) }
            val jsonStr = checkpointJson.encodeToString(dtos)
            blocksTmp.writeText(jsonStr)
            if (blocksFile.exists()) blocksFile.delete()
            if (!blocksTmp.renameTo(blocksFile)) {
                blocksFile.writeText(jsonStr)
                blocksTmp.delete()
            }

            FileOutputStream(inpaintTmp).use { out ->
                checkpoint.inpaintedImage.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (inpaintFile.exists()) inpaintFile.delete()
            if (!inpaintTmp.renameTo(inpaintFile)) {
                FileOutputStream(inpaintFile).use { out ->
                    checkpoint.inpaintedImage.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                inpaintTmp.delete()
            }
        } catch (t: Throwable) {
            runCatching { blocksTmp.delete() }
            runCatching { inpaintTmp.delete() }
            deletePageCheckpoint(pageId)
            android.util.Log.w("MangaTranslator", "Failed saving batch checkpoint for $pageId: ${t.message}")
        }
    }

    private fun loadPageCheckpoint(pageId: String): DiskPageCheckpoint? {
        val dir = File(checkpointRootDir, pageId)
        val blocksFile = File(dir, "blocks.json")
        val inpaintFile = File(dir, "inpainted.png")
        if (!blocksFile.exists() || !inpaintFile.exists()) return null
        return try {
            val dtos = checkpointJson.decodeFromString<List<TextBlockDto>>(blocksFile.readText())
            val blocks = restoreCheckpointBlocks(dtos)
            val bmp = BitmapFactory.decodeFile(inpaintFile.absolutePath)
            if (blocks.isEmpty() || bmp == null) {
                bmp?.takeIf { !it.isRecycled }?.recycle()
                deletePageCheckpoint(pageId)
                null
            } else {
                DiskPageCheckpoint(sourceBlocks = blocks, inpaintedBitmap = bmp)
            }
        } catch (_: Throwable) {
            deletePageCheckpoint(pageId)
            null
        }
    }

    private fun deletePageCheckpoint(pageId: String) {
        runCatching {
            val dir = File(checkpointRootDir, pageId)
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    private fun clearAllCheckpoints() {
        runCatching {
            if (checkpointRootDir.exists()) checkpointRootDir.deleteRecursively()
        }
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap {
        return com.yuu18id.mangatranslator.data.storage.BitmapDecoder.decodeFromUri(context, uri)
    }

    private suspend fun saveResultToHistory(
        result: TranslationResult,
        batchId: String,
        batchName: String,
        pageIndex: Int
    ): Long {
        return historyRepository.saveTranslation(
            result = result,
            batchId = batchId,
            batchName = batchName,
            pageIndex = pageIndex
        )
    }

    companion object {
        internal fun restoreCheckpointBlocks(dtos: List<TextBlockDto>): List<TextBlock> {
            return dtos.map { dto ->
                val domain = dto.toDomain()
                if (domain.lines.isNotEmpty()) {
                    domain
                } else {
                    val pts = listOf(
                        android.graphics.PointF(dto.left, dto.top),
                        android.graphics.PointF(dto.right, dto.top),
                        android.graphics.PointF(dto.right, dto.bottom),
                        android.graphics.PointF(dto.left, dto.bottom)
                    )
                    val cx = (dto.left + dto.right) * 0.5f
                    val cy = (dto.top + dto.bottom) * 0.5f
                    val orientedPts = if (kotlin.math.abs(domain.angle) > 0.01f) {
                        pts.map { Quadrilateral.rotatePoint(it, android.graphics.PointF(cx, cy), domain.angle) }
                    } else {
                        pts
                    }
                    val syntheticQuad = Quadrilateral.fromOrientedPoints(
                        pts = orientedPts,
                        angle = domain.angle,
                        isVertical = domain.isVertical,
                        prob = 1f,
                        isBlockLevel = true,
                        bubbleBounds = domain.bubbleBounds
                    )
                    domain.copy(lines = listOf(syntheticQuad))
                }
            }
        }

        internal fun resolveNextDefaultBatchName(
            nextSequence: Int,
            existingNames: Collection<String>
        ): Pair<String, Int> {
            val existingLower = existingNames.mapTo(HashSet()) { it.trim().lowercase() }
            var num = nextSequence.coerceAtLeast(1)
            while ("batch #$num" in existingLower) {
                num++
            }
            return "Batch #$num" to num
        }

        internal fun resolveUniqueFolderBatchName(
            folderName: String,
            existingNames: Collection<String>
        ): String {
            val clean = folderName.trim()
            if (clean.isEmpty()) return clean
            val existingLower = existingNames.mapTo(HashSet()) { it.trim().lowercase() }
            if (clean.lowercase() !in existingLower) return clean
            var suffix = 2
            while ("$clean ($suffix)".lowercase() in existingLower) {
                suffix++
            }
            return "$clean ($suffix)"
        }

        internal data class AppendPagesResult(
            val pages: List<BatchPageItem>,
            val addedCount: Int,
            val batchName: String
        )

        internal fun appendUniquePages(
            existingPages: List<BatchPageItem>,
            entries: List<Pair<String, String>>,
            existingBatchName: String,
            folderName: String? = null,
            idGenerator: () -> String = { UUID.randomUUID().toString() }
        ): AppendPagesResult {
            val seenUris = existingPages.mapTo(HashSet()) { it.uriString }
            val updatedPages = existingPages.toMutableList()
            var addedCount = 0

            for ((uriString, fileName) in entries) {
                if (seenUris.add(uriString)) {
                    updatedPages.add(
                        BatchPageItem(
                            id = idGenerator(),
                            uriString = uriString,
                            fileName = fileName,
                            orderIndex = updatedPages.size + 1
                        )
                    )
                    addedCount++
                }
            }

            val resolvedBatchName = if (existingBatchName.isBlank() && !folderName.isNullOrBlank()) {
                folderName.trim()
            } else {
                existingBatchName
            }

            return AppendPagesResult(
                pages = updatedPages,
                addedCount = addedCount,
                batchName = resolvedBatchName
            )
        }

        internal fun removePageStateUpdate(
            current: BatchUiState,
            remaining: List<BatchPageItem>,
            resetSelection: TranslatorSelection? = null
        ): BatchUiState {
            return if (remaining.isEmpty()) {
                current.copy(
                    pages = emptyList(),
                    sourceLang = resetSelection?.sourceLang ?: current.sourceLang,
                    targetLang = resetSelection?.targetLang ?: current.targetLang,
                    translatorType = resetSelection?.translatorType ?: current.translatorType,
                    currentBatchId = null,
                    currentBatchName = "",
                    completedCount = 0,
                    failedCount = 0,
                    overallProgress = 0f,
                    lastRunSucceeded = null
                )
            } else {
                current.copy(pages = remaining)
            }
        }

        internal fun shouldAutoClearOnExit(state: BatchUiState): Boolean = state.isAllCompleted

        internal fun computeBatchSuccess(
            finalCompleted: Int,
            finalFailed: Int,
            total: Int,
            isCancelled: Boolean,
            singlePageIndex: Int? = null,
            singlePageStatus: BatchPageStatus? = null
        ): Boolean {
            return if (singlePageIndex != null) {
                !isCancelled && singlePageStatus == BatchPageStatus.COMPLETED
            } else {
                !isCancelled && finalFailed == 0 && finalCompleted == total && total > 0
            }
        }

        class NaturalOrderComparator<T>(private val selector: (T) -> String) : Comparator<T> {
            override fun compare(o1: T, o2: T): Int {
                val s1 = selector(o1)
                val s2 = selector(o2)
                var i = 0
                var j = 0
                while (i < s1.length && j < s2.length) {
                    val c1 = s1[i]
                    val c2 = s2[j]
                    if (c1.isDigit() && c2.isDigit()) {
                        val start1 = i
                        while (i < s1.length && s1[i].isDigit()) i++
                        val start2 = j
                        while (j < s2.length && s2[j].isDigit()) j++
                        val num1 = s1.substring(start1, i).toLongOrNull() ?: 0L
                        val num2 = s2.substring(start2, j).toLongOrNull() ?: 0L
                        val diff = num1.compareTo(num2)
                        if (diff != 0) return diff
                    } else {
                        val diff = c1.lowercaseChar().compareTo(c2.lowercaseChar())
                        if (diff != 0) return diff
                        i++
                        j++
                    }
                }
                return s1.length - s2.length
            }
        }
    }
}
