package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintPatchHistoryEntry
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import com.yuu18id.mangatranslator.ui.theme.DevicePosture
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.rememberDevicePosture
import com.yuu18id.mangatranslator.ui.theme.resolveStackedPanelMaxHeightDp
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val MAX_MANUAL_FONT_SIZE = 160f

enum class ColorEditTarget {
    TEXT,
    BACKGROUND,
    OUTLINE
}


fun computeEffectiveFontSize(
    block: EditableRenderBlock,
    defaultRenderConfig: RenderConfig = RenderConfig()
): Float {
    if (block.customFontSize != null) return block.customFontSize
    val b = block.bounds
    val text = block.translatedText.trim()
    if (text.isBlank() || b.width() <= 0 || b.height() <= 0) return 18f

    val maxAllowedWidth = b.width() * 0.92f
    val maxAllowedHeight = b.height() * 0.90f
    val len = text.length.coerceAtLeast(1)
    if (block.effectiveFlowMode() == TextFlowMode.CASCADE) {
        val visibleChars = text.count { !it.isWhitespace() }.coerceAtLeast(1)
        val perStep = (b.height() * 0.90f) / visibleChars
        return min(b.width() * 0.85f, perStep).coerceIn(10f, MAX_MANUAL_FONT_SIZE)
    }
    val area = maxAllowedWidth * maxAllowedHeight
    val charArea = area / len
    val areaEstimate = sqrt(charArea * 0.70f)
    if (TextLayoutEngine.isCharacterWrapFont(block.customFontFamily, block.customImportedFontId)) {
        val explicitLines = TextLayoutEngine.splitExplicitLines(text)
        val heightCap = maxAllowedHeight / (explicitLines.size * block.effectiveLineSpacingMultiplier(defaultRenderConfig))
        return min(areaEstimate, heightCap).coerceIn(8f, MAX_MANUAL_FONT_SIZE)
    }
    return areaEstimate.coerceIn(10f, 42f)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RenderEditorDialog(
    originalBitmap: ImageBitmap? = null,
    inpaintedBitmap: ImageBitmap,
    canRunAiInpaint: Boolean = true,
    initialBlocks: List<TextBlock>,
    onDismiss: () -> Unit,
    onApplyAiInpaint: (suspend (baseBitmap: Bitmap, maskBitmap: Bitmap) -> Bitmap)? = null,
    onConfirmBlocks: (updatedBlocks: List<TextBlock>, updatedInpaintedBitmap: Bitmap?) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()

    val mapInitialBlocks: () -> List<EditableRenderBlock> = {
        initialBlocks.mapIndexed { idx, b ->
            val clean = b.copy(translatedText = TextPostProcessor.processText(b.translatedText, b.text))
            EditableRenderBlock.fromTextBlock(idx + 1, clean)
        }
    }
    val baselineBlocks = remember(initialBlocks) { mapInitialBlocks() }
    var blocks by remember(initialBlocks) { mutableStateOf(baselineBlocks) }
    val blockHistory = remember(initialBlocks) { EditorHistoryStack<List<EditableRenderBlock>>() }
    val hasBlockChanges = remember(blocks, baselineBlocks) {
        EditableRenderBlock.hasVisualChanges(blocks, baselineBlocks)
    }

    fun commitBlockChange(nextBlocks: List<EditableRenderBlock>) {
        if (nextBlocks == blocks) return
        blockHistory.pushSnapshot(blocks)
        blocks = nextBlocks
    }
    var showResetBlocksDialog by remember { mutableStateOf(false) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }
    var nextBlockId by remember(initialBlocks) { mutableIntStateOf(initialBlocks.size + 1) }
    val editorSessionKey = remember(initialBlocks, inpaintedBitmap) { Any() }
    val visibleImageViewport = remember { android.graphics.RectF() }
    val copiedClipboardBlock by RenderEditorClipboard.copiedBlock.collectAsState()
    var selectedBlockId by remember { mutableStateOf<Int?>(null) }
    var isAddBoxMode by remember { mutableStateOf(false) }
    var pendingNewBlockId by remember { mutableStateOf<Int?>(null) }
    var isEditingTextContent by remember { mutableStateOf(false) }
    var textEditingDraft by remember { mutableStateOf("") }
    var showColorPicker by remember { mutableStateOf(false) }
    var colorEditTarget by remember { mutableStateOf(ColorEditTarget.TEXT) }
    var isEyedropperActive by remember { mutableStateOf(false) }
    var eyedropperTarget by remember { mutableStateOf(ColorEditTarget.TEXT) }
    var eyedropperSampledColor by remember { mutableStateOf<Int?>(null) }
    var showOriginalImage by remember { mutableStateOf(false) }
    var activeInspectorTab by remember { mutableStateOf(TypesetInspectorTab.TEXT) }
    var activeTypoAdjustBlockId by remember { mutableStateOf<Int?>(null) }
    var sliderDragStartSnapshot by remember { mutableStateOf<List<EditableRenderBlock>?>(null) }
    val inspectorLanguageDetector = remember { LanguageDetector() }

    LaunchedEffect(selectedBlockId, activeInspectorTab) {
        val pendingSnapshot = sliderDragStartSnapshot
        if (pendingSnapshot != null && pendingSnapshot != blocks) {
            blockHistory.pushSnapshot(pendingSnapshot)
        }
        sliderDragStartSnapshot = null
        activeTypoAdjustBlockId = null
    }

    val initialRawInpainted = remember(inpaintedBitmap) { inpaintedBitmap.asAndroidBitmap() }
    val originalRawBitmap = remember(originalBitmap) { originalBitmap?.asAndroidBitmap() }

    var workingInpaintedBitmap by remember(initialRawInpainted) { mutableStateOf(initialRawInpainted) }
    var workingInpaintedUi by remember(initialRawInpainted) { mutableStateOf(inpaintedBitmap) }
    val appliedUndoStack = remember { mutableStateListOf<InpaintPatchHistoryEntry>() }
    val appliedRedoStack = remember { mutableStateListOf<InpaintPatchHistoryEntry>() }
    var hasEvictedUndoHistory by remember { mutableStateOf(false) }
    var currentRevision by remember { mutableIntStateOf(0) }
    var deliveredFinalBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val minBrushRadius = 2f
    val maxBrushRadius = remember(inpaintedBitmap) {
        (max(inpaintedBitmap.width, inpaintedBitmap.height) * 0.08f).coerceIn(64f, 160f)
    }
    val defaultBrushRadius = remember(inpaintedBitmap) {
        (min(inpaintedBitmap.width, inpaintedBitmap.height) * 0.025f).coerceIn(minBrushRadius, 48f)
    }

    var isInpaintMode by remember { mutableStateOf(false) }
    var inpaintOperation by remember { mutableStateOf(InpaintOperation.AI_CLEAN) }
    var isInpaintEraser by remember { mutableStateOf(false) }
    var inpaintBrushRadiusPx by remember(defaultBrushRadius) { mutableFloatStateOf(defaultBrushRadius) }
    var inpaintTextOverlayMode by remember { mutableStateOf(InpaintTextOverlayMode.DIMMED) }
    val stagedMaskStrokes = remember { mutableStateListOf<StagedMaskStroke>() }
    val undoneMaskStrokes = remember { mutableStateListOf<StagedMaskStroke>() }
    var isApplyingInpaint by remember { mutableStateOf(false) }
    var inpaintErrorMessage by remember { mutableStateOf<String?>(null) }

    val canUseAiClean = canRunAiInpaint && onApplyAiInpaint != null
    val canUseRestore = originalRawBitmap != null &&
        originalRawBitmap.width == workingInpaintedBitmap.width &&
        originalRawBitmap.height == workingInpaintedBitmap.height
    val canEnterInpaintMode = canUseAiClean || canUseRestore

    fun commitWorkingBitmapUpdate(
        nextBitmap: Bitmap,
        pushUndoEntry: InpaintPatchHistoryEntry? = null,
        clearRedo: Boolean = false
    ) {
        val previous = workingInpaintedBitmap
        if (pushUndoEntry != null) {
            if (appliedUndoStack.size >= InpaintTouchUpHelper.MAX_PATCH_HISTORY_STEPS) {
                val evicted = appliedUndoStack.removeAt(0)
                if (!evicted.patchBitmap.isRecycled) {
                    runCatching { evicted.patchBitmap.recycle() }
                }
                hasEvictedUndoHistory = true
            }
            appliedUndoStack.add(pushUndoEntry)
        }
        if (clearRedo) {
            appliedRedoStack.forEach { entry ->
                if (!entry.patchBitmap.isRecycled) runCatching { entry.patchBitmap.recycle() }
            }
            appliedRedoStack.clear()
        }
        workingInpaintedBitmap = nextBitmap
        workingInpaintedUi = nextBitmap.asImageBitmap()
        if (previous !== initialRawInpainted && previous !== nextBitmap && !previous.isRecycled) {
            coroutineScope.launch {
                withFrameNanos { }
                withFrameNanos { }
                if (!previous.isRecycled &&
                    workingInpaintedBitmap !== previous &&
                    deliveredFinalBitmap !== previous
                ) {
                    runCatching { previous.recycle() }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            appliedUndoStack.forEach { entry ->
                if (!entry.patchBitmap.isRecycled) runCatching { entry.patchBitmap.recycle() }
            }
            appliedRedoStack.forEach { entry ->
                if (!entry.patchBitmap.isRecycled) runCatching { entry.patchBitmap.recycle() }
            }
            val cur = workingInpaintedBitmap
            if (cur !== initialRawInpainted && cur !== deliveredFinalBitmap && !cur.isRecycled) {
                recycleBitmapsAfterTwoFrames(listOf(cur))
            }
        }
    }

    var showApplyStyleSheet by remember { mutableStateOf(false) }
    var showPresetsSheet by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var editingPreset by remember { mutableStateOf<TypesetStylePreset?>(null) }
    var paintSourceBlockId by remember { mutableStateOf<Int?>(null) }
    var paintOptions by remember { mutableStateOf(StyleApplyOptions.forPaintMode()) }
    var paintAppliedCount by remember { mutableIntStateOf(0) }
    val paintUndoStack = remember { mutableStateListOf<List<EditableRenderBlock>>() }
    var lastPaintedBlockId by remember { mutableStateOf<Int?>(null) }
    var lastPaintedEventToken by remember { mutableIntStateOf(0) }
    val paintSourceBlock = paintSourceBlockId?.let { id -> blocks.find { it.id == id } }
    val hapticFeedback = LocalHapticFeedback.current

    val currentBaselineBlocks by rememberUpdatedState(baselineBlocks)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnConfirmBlocks by rememberUpdatedState(onConfirmBlocks)

    val hasPendingInpaintStrokes = stagedMaskStrokes.any { !it.isEraser }

    fun saveAndClose() {
        val updatedTextBlocks = blocks.map {
            val tb = it.toTextBlock()
            tb.copy(translatedText = TextPostProcessor.processText(tb.translatedText, tb.text))
        }
        val liveHasInpaintChanges = currentRevision != 0 || hasEvictedUndoHistory
        val modifiedInpaintBitmap = if (liveHasInpaintChanges) workingInpaintedBitmap else null
        deliveredFinalBitmap = modifiedInpaintBitmap
        currentOnConfirmBlocks(updatedTextBlocks, modifiedInpaintBitmap)
    }

    fun handleBackNavigation() {
        val liveHasBlockChanges = EditableRenderBlock.hasVisualChanges(blocks, currentBaselineBlocks)
        val liveHasInpaintChanges = currentRevision != 0 || hasEvictedUndoHistory
        val liveHasPendingInpaintStrokes = stagedMaskStrokes.any { !it.isEraser }
        val liveHasAnyUnsavedChanges =
            liveHasBlockChanges || liveHasInpaintChanges || liveHasPendingInpaintStrokes
        val livePaintSourceActive = paintSourceBlockId?.let { id -> blocks.any { it.id == id } } == true

        when (
            resolveRenderEditorBackOutcome(
                isApplyingInpaint = isApplyingInpaint,
                isInpaintMode = isInpaintMode,
                isPaintStyleActive = livePaintSourceActive,
                isEyedropperActive = isEyedropperActive,
                hasUnsavedChanges = liveHasAnyUnsavedChanges
            )
        ) {
            RenderEditorBackOutcome.IGNORE_BUSY -> {}
            RenderEditorBackOutcome.EXIT_INPAINT_MODE -> isInpaintMode = false
            RenderEditorBackOutcome.EXIT_PAINT_STYLE_MODE -> {
                paintSourceBlockId = null
                paintAppliedCount = 0
                paintUndoStack.clear()
                lastPaintedBlockId = null
            }
            RenderEditorBackOutcome.EXIT_EYEDROPPER_MODE -> {
                isEyedropperActive = false
                eyedropperSampledColor = null
            }
            RenderEditorBackOutcome.CONFIRM_DISCARD -> showDiscardConfirmDialog = true
            RenderEditorBackOutcome.DISMISS_CLEAN -> currentOnDismiss()
        }
    }

    BackHandler { handleBackNavigation() }

    val context = LocalContext.current
    val fontManager = remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                EditorDependenciesEntryPoint::class.java
            ).fontManager()
        }.getOrNull()
    }
    val settingsRepository = remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                EditorDependenciesEntryPoint::class.java
            ).settingsRepository()
        }.getOrNull()
    }
    val translationConfig by if (settingsRepository != null) {
        settingsRepository.getTranslationConfig().collectAsState(initial = null)
    } else {
        remember { mutableStateOf(null) }
    }
    val defaultRenderConfig = translationConfig?.render ?: RenderConfig()
    val stylePresets by if (settingsRepository != null) {
        settingsRepository.getTypesetStylePresets()
            .collectAsState(initial = TypesetStylePreset.builtInDefaults())
    } else {
        remember { mutableStateOf(TypesetStylePreset.builtInDefaults()) }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val undoActionLabel = stringResource(R.string.typeset_action_undo)

    fun showUndoSnackbar(message: String, snapshot: List<EditableRenderBlock>) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = undoActionLabel,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                blocks = snapshot
            }
        }
    }

    val selectedBlock = blocks.find { it.id == selectedBlockId }

    fun closeTextEditDialog(discardPendingNew: Boolean) {
        val pendingId = pendingNewBlockId
        if (discardPendingNew && pendingId != null) {
            blocks = blocks.filter { it.id != pendingId }
            if (selectedBlockId == pendingId) {
                selectedBlockId = null
            }
        }
        pendingNewBlockId = null
        isEditingTextContent = false
    }

    val devicePosture = rememberDevicePosture()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val isCompactTopBar = widthDp < 360
        val paneMode = resolveWorkspacePaneMode(
            widthDp = widthDp,
            heightDp = heightDp,
            isTabletopPosture = devicePosture is DevicePosture.Tabletop
        )
        val dockToolStripInSidePanel = paneMode == WorkspacePaneMode.SIDE_BY_SIDE && heightDp < 500
        val stackedBottomMaxHeight = resolveStackedPanelMaxHeightDp(
            containerHeightDp = heightDp,
            fraction = 0.44f,
            minDp = 104,
            maxDp = 300
        ).dp
        val sidePanelWidth = (maxWidth * 0.40f).coerceIn(270.dp, 360.dp)

        val editorControlPanel: @Composable () -> Unit = {
            if (isEyedropperActive) {
                RenderEditorEyedropperPanel(
                    eyedropperTarget = eyedropperTarget,
                    eyedropperSampledColor = eyedropperSampledColor,
                    selectedBlock = selectedBlock,
                    onCancel = {
                        isEyedropperActive = false
                        eyedropperSampledColor = null
                    },
                    onApply = { sampled ->
                        if (selectedBlock != null) {
                            val updated = when (eyedropperTarget) {
                                ColorEditTarget.BACKGROUND -> selectedBlock.copy(customBgColor = sampled)
                                ColorEditTarget.OUTLINE -> selectedBlock.copy(
                                    customOutlineColor = sampled,
                                    isOutlineEnabled = true
                                )
                                ColorEditTarget.TEXT -> selectedBlock.copy(customTextColor = sampled)
                            }
                            commitBlockChange(blocks.map { if (it.id == updated.id) updated else it })
                        }
                        isEyedropperActive = false
                        eyedropperSampledColor = null
                    }
                )
            } else if (isInpaintMode) {
                    InpaintModeBottomPanel(
                        operation = inpaintOperation,
                        canUseAiClean = canUseAiClean,
                        canUseRestore = canUseRestore,
                        isEraser = isInpaintEraser,
                        brushRadiusPx = inpaintBrushRadiusPx,
                        minBrushRadius = minBrushRadius,
                        maxBrushRadius = maxBrushRadius,
                        textOverlayMode = inpaintTextOverlayMode,
                        hasStagedPaintStrokes = stagedMaskStrokes.any { !it.isEraser },
                        hasAnyStagedStrokes = stagedMaskStrokes.isNotEmpty(),
                        canUndo = (stagedMaskStrokes.isNotEmpty() || appliedUndoStack.isNotEmpty()) && !isApplyingInpaint,
                        canRedo = (undoneMaskStrokes.isNotEmpty() || appliedRedoStack.isNotEmpty()) && !isApplyingInpaint,
                        isApplying = isApplyingInpaint,
                        errorMessage = inpaintErrorMessage,
                        onSelectOperation = { op ->
                            if (inpaintOperation != op) {
                                inpaintOperation = op
                                isInpaintEraser = false
                            }
                        },
                        onToggleEraser = { eraser -> isInpaintEraser = eraser },
                        onBrushRadiusChange = { r -> inpaintBrushRadiusPx = r },
                        onCycleTextOverlay = {
                            inpaintTextOverlayMode = when (inpaintTextOverlayMode) {
                                InpaintTextOverlayMode.DIMMED -> InpaintTextOverlayMode.HIDDEN
                                InpaintTextOverlayMode.HIDDEN -> InpaintTextOverlayMode.FULL
                                InpaintTextOverlayMode.FULL -> InpaintTextOverlayMode.DIMMED
                            }
                        },
                        onUndo = {
                            inpaintErrorMessage = null
                            if (stagedMaskStrokes.isNotEmpty()) {
                                val last = stagedMaskStrokes.removeAt(stagedMaskStrokes.lastIndex)
                                undoneMaskStrokes.add(last)
                            } else if (appliedUndoStack.isNotEmpty() && !isApplyingInpaint) {
                                isApplyingInpaint = true
                                coroutineScope.launch {
                                    val entry = appliedUndoStack.last()
                                    try {
                                        val res = withContext(Dispatchers.Default) {
                                            InpaintTouchUpHelper.applyPatchToBitmap(
                                                baseBitmap = workingInpaintedBitmap,
                                                rect = entry.dirtyRect,
                                                patchBitmap = entry.patchBitmap
                                            )
                                        }
                                        appliedUndoStack.removeAt(appliedUndoStack.lastIndex)
                                        if (!entry.patchBitmap.isRecycled) {
                                            runCatching { entry.patchBitmap.recycle() }
                                        }
                                        appliedRedoStack.add(
                                            InpaintPatchHistoryEntry(res.dirtyRect, res.beforePatch)
                                        )
                                        currentRevision--
                                        commitWorkingBitmapUpdate(res.updatedBitmap)
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Throwable) {
                                        inpaintErrorMessage = e.message ?: "Undo failed"
                                    } finally {
                                        isApplyingInpaint = false
                                    }
                                }
                            }
                        },
                        onRedo = {
                            inpaintErrorMessage = null
                            if (undoneMaskStrokes.isNotEmpty()) {
                                val restored = undoneMaskStrokes.removeAt(undoneMaskStrokes.lastIndex)
                                stagedMaskStrokes.add(restored)
                            } else if (appliedRedoStack.isNotEmpty() && !isApplyingInpaint) {
                                isApplyingInpaint = true
                                coroutineScope.launch {
                                    val entry = appliedRedoStack.last()
                                    try {
                                        val res = withContext(Dispatchers.Default) {
                                            InpaintTouchUpHelper.applyPatchToBitmap(
                                                baseBitmap = workingInpaintedBitmap,
                                                rect = entry.dirtyRect,
                                                patchBitmap = entry.patchBitmap
                                            )
                                        }
                                        appliedRedoStack.removeAt(appliedRedoStack.lastIndex)
                                        if (!entry.patchBitmap.isRecycled) {
                                            runCatching { entry.patchBitmap.recycle() }
                                        }
                                        currentRevision++
                                        commitWorkingBitmapUpdate(
                                            nextBitmap = res.updatedBitmap,
                                            pushUndoEntry = InpaintPatchHistoryEntry(res.dirtyRect, res.beforePatch),
                                            clearRedo = false
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Throwable) {
                                        inpaintErrorMessage = e.message ?: "Redo failed"
                                    } finally {
                                        isApplyingInpaint = false
                                    }
                                }
                            }
                        },
                        onClearStaged = {
                            inpaintErrorMessage = null
                            stagedMaskStrokes.clear()
                            undoneMaskStrokes.clear()
                        },
                        onApply = {
                            if (isApplyingInpaint) return@InpaintModeBottomPanel
                            val strokesSnapshot = stagedMaskStrokes.toList()
                            if (strokesSnapshot.none { !it.isEraser }) return@InpaintModeBottomPanel
                            inpaintErrorMessage = null
                            isApplyingInpaint = true
                            coroutineScope.launch {
                                try {
                                    val result = when (inpaintOperation) {
                                        InpaintOperation.AI_CLEAN -> {
                                            val aiRunner = onApplyAiInpaint ?: return@launch
                                            withContext(Dispatchers.Default) {
                                                InpaintTouchUpHelper.applyAiCleanStrokes(
                                                    baseBitmap = workingInpaintedBitmap,
                                                    strokes = strokesSnapshot,
                                                    runAiInpaint = aiRunner
                                                )
                                            }
                                        }
                                        InpaintOperation.RESTORE_ORIGINAL -> {
                                            val origBmp = originalRawBitmap ?: return@launch
                                            withContext(Dispatchers.Default) {
                                                InpaintTouchUpHelper.applyRestoreOriginalStrokes(
                                                    baseBitmap = workingInpaintedBitmap,
                                                    originalBitmap = origBmp,
                                                    strokes = strokesSnapshot
                                                )
                                            }
                                        }
                                    }
                                    stagedMaskStrokes.clear()
                                    undoneMaskStrokes.clear()
                                    if (result != null) {
                                        currentRevision++
                                        commitWorkingBitmapUpdate(
                                            nextBitmap = result.updatedBitmap,
                                            pushUndoEntry = InpaintPatchHistoryEntry(result.dirtyRect, result.beforePatch),
                                            clearRedo = true
                                        )
                                    }
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    inpaintErrorMessage = e.message ?: "Inpaint failed"
                                } finally {
                                    isApplyingInpaint = false
                                }
                            }
                        },
                        onDoneMode = { isInpaintMode = false }
                    )
                } else if (paintSourceBlock != null) {
                    StylePaintBottomPanel(
                        sourceBlock = paintSourceBlock,
                        options = paintOptions,
                        appliedCount = paintAppliedCount,
                        canUndo = paintUndoStack.isNotEmpty(),
                        fontManager = fontManager,
                        defaultRenderConfig = defaultRenderConfig,
                        onOptionsChange = { paintOptions = it },
                        onUndo = {
                            if (paintUndoStack.isNotEmpty()) {
                                val snapshot = paintUndoStack.removeAt(paintUndoStack.lastIndex)
                                blocks = snapshot
                                paintAppliedCount = (paintAppliedCount - 1).coerceAtLeast(0)
                                lastPaintedBlockId = null
                            }
                        },
                        onDone = {
                            paintSourceBlockId = null
                            paintAppliedCount = 0
                            paintUndoStack.clear()
                            lastPaintedBlockId = null
                        }
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        tonalElevation = 6.dp,
                        shadowElevation = 10.dp,
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                    )
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Inspector Card for Selected Block (Does NOT flicker on drag!)
                            if (selectedBlock != null) {
                            TypesetBlockInspectorCard(
                                selectedBlock = selectedBlock,
                                defaultRenderConfig = defaultRenderConfig,
                                fontManager = fontManager,
                                inspectorLanguageDetector = inspectorLanguageDetector,
                                activeInspectorTab = activeInspectorTab,
                                isEyedropperActive = isEyedropperActive,
                                eyedropperTarget = eyedropperTarget,
                                onSelectInspectorTab = { activeInspectorTab = it },
                                onApplyEdit = { transform ->
                                    val updated = selectedBlock.transform()
                                    val nextBlocks = blocks.map { if (it.id == updated.id) updated else it }
                                    if (activeTypoAdjustBlockId != null) {
                                        blocks = nextBlocks
                                    } else {
                                        commitBlockChange(nextBlocks)
                                    }
                                },
                                onResetRotation = {
                                    val reset = selectedBlock.resetRotation(
                                        boundW = inpaintedBitmap.width.toFloat(),
                                        boundH = inpaintedBitmap.height.toFloat()
                                    )
                                    commitBlockChange(blocks.map { if (it.id == reset.id) reset else it })
                                },
                                onStartStylePaint = {
                                    paintSourceBlockId = selectedBlock.id
                                    paintAppliedCount = 0
                                    paintUndoStack.clear()
                                    lastPaintedBlockId = null
                                    isAddBoxMode = false
                                    isEyedropperActive = false
                                    eyedropperSampledColor = null
                                    showColorPicker = false
                                },
                                onOpenApplyStyleSheet = { showApplyStyleSheet = true },
                                onOpenPresetsSheet = { showPresetsSheet = true },
                                onOpenSavePresetDialog = { showSavePresetDialog = true },
                                onSaveBlockAsDefault = { snapshotBlock ->
                                    val savedMsg = context.getString(R.string.typeset_style_saved_default)
                                    coroutineScope.launch {
                                        settingsRepository?.updateTranslationConfig { current ->
                                            current.copy(
                                                render = current.render.copy(
                                                    disableFontBorder = !snapshotBlock.isOutlineEnabled,
                                                    defaultFontFamily = snapshotBlock.customFontFamily,
                                                    defaultImportedFontId = snapshotBlock.customImportedFontId,
                                                    defaultOutlineWidthRatio = snapshotBlock.effectiveOutlineWidthRatio(defaultRenderConfig),
                                                    defaultLineSpacingMultiplier = snapshotBlock.customLineSpacingMultiplier
                                                        ?: defaultRenderConfig.defaultLineSpacingMultiplier,
                                                    defaultLetterSpacing = snapshotBlock.customLetterSpacing
                                                        ?: defaultRenderConfig.defaultLetterSpacing,
                                                    defaultHyphenWrap = snapshotBlock.customHyphenWrap
                                                        ?: defaultRenderConfig.defaultHyphenWrap
                                                )
                                            )
                                        }
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar(savedMsg, duration = SnackbarDuration.Short)
                                    }
                                },
                                onEditTextClick = {
                                    textEditingDraft = selectedBlock.translatedText
                                    isEditingTextContent = true
                                },
                                onFontImportFeedback = { message ->
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(message)
                                    }
                                },
                                onOpenColorPicker = { target ->
                                    colorEditTarget = target
                                    showColorPicker = true
                                },
                                onActivateEyedropper = { target ->
                                    eyedropperTarget = target
                                    eyedropperSampledColor = null
                                    isEyedropperActive = true
                                    showColorPicker = false
                                },
                                onActiveTypoAdjustBlockChange = { nextBlockId ->
                                    if (nextBlockId != null) {
                                        if (sliderDragStartSnapshot == null) {
                                            sliderDragStartSnapshot = blocks
                                        }
                                    } else {
                                        val startSnapshot = sliderDragStartSnapshot
                                        if (startSnapshot != null && startSnapshot != blocks) {
                                            blockHistory.pushSnapshot(startSnapshot)
                                        }
                                        sliderDragStartSnapshot = null
                                    }
                                    activeTypoAdjustBlockId = nextBlockId
                                }
                            )
                        } else {
                            // Subtle Guidance Hint
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.TouchApp,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = stringResource(if (isAddBoxMode) R.string.typeset_hint_add else R.string.typeset_hint_idle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Primary Confirmation Action Button only in SIDE_BY_SIDE mode
                        // (in STACKED phone mode, Save lives in TopAppBar to maximize canvas space)
                        if (paneMode == WorkspacePaneMode.SIDE_BY_SIDE) {
                            Button(
                                onClick = { saveAndClose() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = pluralStringResource(R.plurals.typeset_save_apply, blocks.size, blocks.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        val onToggleAddBoxAction: () -> Unit = {
            val next = !isAddBoxMode
            isAddBoxMode = next
            if (next) {
                isInpaintMode = false
                selectedBlockId = null
                isEyedropperActive = false
                eyedropperSampledColor = null
                showColorPicker = false
                paintSourceBlockId = null
            }
        }
        val onEnterInpaintAction: () -> Unit = {
            isInpaintMode = true
            inpaintErrorMessage = null
            selectedBlockId = null
            isAddBoxMode = false
            isEyedropperActive = false
            eyedropperSampledColor = null
            showColorPicker = false
            paintSourceBlockId = null
            if (inpaintOperation == InpaintOperation.AI_CLEAN && !canUseAiClean && canUseRestore) {
                inpaintOperation = InpaintOperation.RESTORE_ORIGINAL
            }
        }
        val onCopySelectedAction: () -> Unit = {
            val source = selectedBlock
            if (source != null) {
                RenderEditorClipboard.copy(source, sourceSessionKey = editorSessionKey)
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val copiedMsg = context.getString(R.string.typeset_block_copied_snackbar)
                coroutineScope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(copiedMsg, duration = SnackbarDuration.Short)
                }
            }
        }
        val onPasteCopiedAction: () -> Unit = {
            val spec = RenderEditorClipboard.takeNextPasteSpec(targetSessionKey = editorSessionKey)
            if (spec != null) {
                val allocatedId = EditableRenderBlock.allocateNextBlockId(blocks, nextBlockId)
                nextBlockId = allocatedId + 1
                val boundW = inpaintedBitmap.width.toFloat()
                val boundH = inpaintedBitmap.height.toFloat()
                val viewportForPlacement = visibleImageViewport.takeIf {
                    it.width() > 0f && it.height() > 0f
                } ?: if (!spec.isSameSession) {
                    android.graphics.RectF(0f, 0f, boundW, boundH)
                } else {
                    null
                }
                val pasted = spec.source.duplicateForPaste(
                    newId = allocatedId,
                    boundW = boundW,
                    boundH = boundH,
                    pasteStepIndex = spec.pasteStepIndex,
                    visibleViewportRect = viewportForPlacement,
                    forceCenterInViewport = !spec.isSameSession
                )
                commitBlockChange(blocks + pasted)
                selectedBlockId = pasted.id
                pendingNewBlockId = null
                isAddBoxMode = false
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
        val onDeleteSelectedAction: () -> Unit = {
            val deletedId = selectedBlockId
            commitBlockChange(blocks.filter { it.id != deletedId })
            if (paintSourceBlockId == deletedId) {
                paintSourceBlockId = null
                paintAppliedCount = 0
                paintUndoStack.clear()
                lastPaintedBlockId = null
            }
            selectedBlockId = null
            pendingNewBlockId = null
            isAddBoxMode = false
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                RenderEditorTopBar(
                    isCompactWidth = isCompactTopBar,
                    showToolStripInTopBar = !dockToolStripInSidePanel,
                    isInpaintMode = isInpaintMode,
                    isEyedropperActive = isEyedropperActive,
                    isPaintStyleMode = paintSourceBlock != null,
                    isApplyingInpaint = isApplyingInpaint,
                    hasOriginalBitmap = originalBitmap != null,
                    showOriginalImage = showOriginalImage,
                    canUndoBlocks = blockHistory.canUndo,
                    canRedoBlocks = blockHistory.canRedo,
                    hasBlockChanges = hasBlockChanges,
                    isAddBoxMode = isAddBoxMode,
                    canEnterInpaintMode = canEnterInpaintMode,
                    hasSelection = selectedBlock != null,
                    hasCopiedBlock = copiedClipboardBlock != null,
                    onBackClick = { handleBackNavigation() },
                    onToggleShowOriginal = { showOriginalImage = !showOriginalImage },
                    onUndoBlocks = {
                        blockHistory.undo(blocks)?.let { restored ->
                            blocks = restored
                            if (selectedBlockId != null && restored.none { it.id == selectedBlockId }) {
                                selectedBlockId = null
                            }
                        }
                    },
                    onRedoBlocks = {
                        blockHistory.redo(blocks)?.let { restored ->
                            blocks = restored
                            if (selectedBlockId != null && restored.none { it.id == selectedBlockId }) {
                                selectedBlockId = null
                            }
                        }
                    },
                    onRequestResetBlocks = { showResetBlocksDialog = true },
                    onSaveClick = { saveAndClose() },
                    onToggleAddBox = onToggleAddBoxAction,
                    onEnterInpaint = onEnterInpaintAction,
                    onOpenPresets = { showPresetsSheet = true },
                    onCopySelected = onCopySelectedAction,
                    onPasteCopied = onPasteCopiedAction,
                    onDeleteSelected = onDeleteSelectedAction
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (paneMode == WorkspacePaneMode.STACKED) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = stackedBottomMaxHeight)
                            .verticalScroll(rememberScrollState())
                    ) {
                        editorControlPanel()
                    }
                }
            }
        ) { paddingValues ->
            val canvasBoxContent: @Composable BoxScope.() -> Unit = {
                RenderEditorCanvas(
                    inpaintedBitmap = workingInpaintedUi,
                    originalBitmap = originalBitmap,
                    showOriginal = showOriginalImage,
                    blocks = blocks,
                    selectedBlockId = selectedBlockId,
                    defaultRenderConfig = defaultRenderConfig,
                    isPaintStyleMode = paintSourceBlock != null,
                    paintSourceBlockId = paintSourceBlock?.id,
                    lastPaintedBlockId = lastPaintedBlockId,
                    lastPaintedEventToken = lastPaintedEventToken,
                    onSelectBlock = { id ->
                        val source = paintSourceBlock
                        if (source != null) {
                            if (id != null && id != source.id && paintOptions.hasAnySelected()) {
                                val target = blocks.find { it.id == id }
                                if (target != null) {
                                    val painted = target.applyStyleFrom(source, paintOptions)
                                    if (painted != target) {
                                        if (paintUndoStack.size >= 20) {
                                            paintUndoStack.removeAt(0)
                                        }
                                        paintUndoStack.add(blocks)
                                        blocks = blocks.map { b -> if (b.id == id) painted else b }
                                        paintAppliedCount++
                                        lastPaintedBlockId = id
                                        lastPaintedEventToken++
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        } else {
                            selectedBlockId = id
                            if (id != null) isAddBoxMode = false
                        }
                    },
                    onDoubleTapBlock = { id ->
                        val target = blocks.find { it.id == id }
                        if (target != null) {
                            selectedBlockId = target.id
                            isAddBoxMode = false
                            textEditingDraft = target.translatedText
                            isEditingTextContent = true
                        }
                    },
                    onUpdateBlock = { updated ->
                        commitBlockChange(blocks.map { if (it.id == updated.id) updated else it })
                    },
                    isAddBoxMode = isAddBoxMode,
                    onAddNewBox = { rect ->
                        val sampledUnderlyingBg = EditableRenderBlock.samplePerimeterBackgroundColor(workingInpaintedBitmap, rect)
                        val contrastingText = if (EditableRenderBlock.isDarkColor(sampledUnderlyingBg)) android.graphics.Color.WHITE else null
                        val allocatedId = EditableRenderBlock.allocateNextBlockId(blocks, nextBlockId)
                        nextBlockId = allocatedId + 1
                        val newBlock = EditableRenderBlock.createManualBlock(
                            id = allocatedId,
                            bounds = rect,
                            customBgColor = null,
                            customTextColor = contrastingText,
                            isOutlineEnabled = !defaultRenderConfig.disableFontBorder,
                            customFontFamily = defaultRenderConfig.defaultFontFamily,
                            customImportedFontId = defaultRenderConfig.defaultImportedFontId
                        )
                        commitBlockChange(blocks + newBlock)
                        selectedBlockId = newBlock.id
                        isAddBoxMode = false
                        pendingNewBlockId = newBlock.id
                        textEditingDraft = ""
                        isEditingTextContent = true
                    },
                    isEyedropperActive = isEyedropperActive,
                    onColorSampled = { eyedropperSampledColor = it },
                    isInpaintMode = isInpaintMode,
                    inpaintOperation = inpaintOperation,
                    isInpaintEraser = isInpaintEraser,
                    inpaintBrushRadiusPx = inpaintBrushRadiusPx,
                    stagedMaskStrokes = stagedMaskStrokes,
                    onAddMaskStroke = { stroke ->
                        if (!isApplyingInpaint) {
                            stagedMaskStrokes.add(stroke)
                            undoneMaskStrokes.clear()
                            appliedRedoStack.forEach { entry ->
                                if (!entry.patchBitmap.isRecycled) runCatching { entry.patchBitmap.recycle() }
                            }
                            appliedRedoStack.clear()
                            inpaintErrorMessage = null
                        }
                    },
                    inpaintTextOverlayMode = inpaintTextOverlayMode,
                    activeLiveEditBlockId = activeTypoAdjustBlockId,
                    visibleImageViewportOut = visibleImageViewport,
                    modifier = Modifier.fillMaxSize()
                )

                if (isApplyingInpaint) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f))
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            tonalElevation = 8.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Text(
                                    text = stringResource(R.string.typeset_inpaint_applying),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            if (paneMode == WorkspacePaneMode.TABLETOP) {
                val hingeGap = (devicePosture as? DevicePosture.Tabletop)?.hingeHeightDp?.coerceAtLeast(16.dp) ?: 20.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .consumeWindowInsets(paddingValues)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        content = canvasBoxContent
                    )
                    Spacer(modifier = Modifier.height(hingeGap))
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .imePadding(),
                        tonalElevation = 4.dp,
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            editorControlPanel()
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .consumeWindowInsets(paddingValues)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        content = canvasBoxContent
                    )

                    if (paneMode == WorkspacePaneMode.SIDE_BY_SIDE) {
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Surface(
                            modifier = Modifier
                                .width(sidePanelWidth)
                                .fillMaxHeight()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Bottom + WindowInsetsSides.End
                                    )
                                )
                                .imePadding(),
                            tonalElevation = 4.dp,
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (dockToolStripInSidePanel && !isInpaintMode && !isEyedropperActive && paintSourceBlock == null) {
                                    EditorToolStrip(
                                        isAddBoxMode = isAddBoxMode,
                                        canEnterInpaintMode = canEnterInpaintMode,
                                        hasSelection = selectedBlock != null,
                                        hasCopiedBlock = copiedClipboardBlock != null,
                                        hasBlockChanges = hasBlockChanges,
                                        enabled = !isApplyingInpaint,
                                        onToggleAddBox = onToggleAddBoxAction,
                                        onEnterInpaint = onEnterInpaintAction,
                                        onOpenPresets = { showPresetsSheet = true },
                                        onRequestResetBlocks = { showResetBlocksDialog = true },
                                        onCopySelected = onCopySelectedAction,
                                        onPasteCopied = onPasteCopiedAction,
                                        onDeleteSelected = onDeleteSelectedAction
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    editorControlPanel()
                                }
                            }
                        }
                    }
                }
            }
        }

        RenderEditorModalOverlays(
            blocks = blocks,
            selectedBlock = selectedBlock,
            pendingNewBlockId = pendingNewBlockId,
            defaultRenderConfig = defaultRenderConfig,
            fontManager = fontManager,
            inspectorLanguageDetector = inspectorLanguageDetector,
            stylePresets = stylePresets,
            hasPendingInpaintStrokes = hasPendingInpaintStrokes,
            showDiscardConfirmDialog = showDiscardConfirmDialog,
            showResetBlocksDialog = showResetBlocksDialog,
            isEditingTextContent = isEditingTextContent,
            textEditingDraft = textEditingDraft,
            showColorPicker = showColorPicker,
            colorEditTarget = colorEditTarget,
            showApplyStyleSheet = showApplyStyleSheet,
            showPresetsSheet = showPresetsSheet,
            editingPreset = editingPreset,
            showSavePresetDialog = showSavePresetDialog,
            onDismissDiscardDialog = { showDiscardConfirmDialog = false },
            onSaveAndClose = { saveAndClose() },
            onDiscardAndClose = onDismiss,
            onDismissResetDialog = { showResetBlocksDialog = false },
            onConfirmResetBlocks = {
                commitBlockChange(baselineBlocks)
                nextBlockId = initialBlocks.size + 1
                selectedBlockId = null
                pendingNewBlockId = null
                isAddBoxMode = false
                paintSourceBlockId = null
                paintAppliedCount = 0
                paintUndoStack.clear()
                lastPaintedBlockId = null
                showResetBlocksDialog = false
            },
            onTextDraftChange = { textEditingDraft = it },
            onApplyTextEdit = { cleanText ->
                val target = selectedBlock ?: return@RenderEditorModalOverlays
                val updated = target.copy(translatedText = cleanText)
                commitBlockChange(blocks.map { if (it.id == updated.id) updated else it })
            },
            onCloseTextEdit = { discardPendingNew -> closeTextEditDialog(discardPendingNew) },
            onDismissColorPicker = { showColorPicker = false },
            onStartEyedropper = {
                showColorPicker = false
                eyedropperTarget = colorEditTarget
                eyedropperSampledColor = null
                isEyedropperActive = true
            },
            onColorPicked = { picked ->
                val target = selectedBlock ?: return@RenderEditorModalOverlays
                val updated = when (colorEditTarget) {
                    ColorEditTarget.BACKGROUND -> target.copy(customBgColor = picked)
                    ColorEditTarget.OUTLINE -> target.copy(
                        customOutlineColor = picked,
                        isOutlineEnabled = if (picked != null) true else target.isOutlineEnabled
                    )
                    ColorEditTarget.TEXT -> target.copy(customTextColor = picked)
                }
                commitBlockChange(blocks.map { if (it.id == updated.id) updated else it })
                showColorPicker = false
            },
            onDismissApplyStyleSheet = { showApplyStyleSheet = false },
            onApplyStyleScope = { scope, options ->
                val source = selectedBlock ?: return@RenderEditorModalOverlays
                val snapshot = blocks
                val (updated, count) = EditableRenderBlock.applyStyleToBlocks(
                    blocks = blocks,
                    source = source,
                    scope = scope,
                    options = options,
                    isVerticalPredicate = { isBlockEffectiveVertical(it, inspectorLanguageDetector) }
                )
                showApplyStyleSheet = false
                if (count > 0) {
                    commitBlockChange(updated)
                    showUndoSnackbar(
                        message = context.resources.getQuantityString(R.plurals.typeset_apply_done_snackbar, count, count),
                        snapshot = snapshot
                    )
                }
            },
            onDismissPresetsSheet = { showPresetsSheet = false },
            onApplyPreset = { preset ->
                val target = selectedBlock ?: return@RenderEditorModalOverlays
                val snapshot = blocks
                commitBlockChange(blocks.map { b -> if (b.id == target.id) b.applyPreset(preset) else b })
                showPresetsSheet = false
                showUndoSnackbar(
                    message = context.getString(R.string.typeset_preset_applied_snackbar, preset.name),
                    snapshot = snapshot
                )
            },
            onOpenSavePresetFromSheet = {
                showPresetsSheet = false
                showSavePresetDialog = true
            },
            onEditPresetFromSheet = { preset ->
                showPresetsSheet = false
                editingPreset = preset
            },
            onUpdatePresetFromCurrent = { preset ->
                val source = selectedBlock ?: return@RenderEditorModalOverlays
                val updatedPreset = source.toStylePreset(
                    id = preset.id,
                    name = preset.name,
                    includeColors = preset.includeColors
                )
                val updatedList = TypesetStylePreset.replacePreset(stylePresets, updatedPreset)
                coroutineScope.launch {
                    settingsRepository?.saveTypesetStylePresets(updatedList)
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.typeset_preset_updated_snackbar, updatedPreset.name),
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onDeletePreset = { preset ->
                val updated = stylePresets.filterNot { it.id == preset.id }
                coroutineScope.launch {
                    settingsRepository?.saveTypesetStylePresets(updated)
                }
            },
            onRestoreDefaultPresets = {
                val restored = TypesetStylePreset.restoreBuiltInDefaults(stylePresets)
                coroutineScope.launch {
                    settingsRepository?.saveTypesetStylePresets(restored)
                }
            },
            onDismissEditPreset = {
                editingPreset = null
                showPresetsSheet = true
            },
            onSaveEditedPreset = { updatedPreset ->
                val updatedList = TypesetStylePreset.replacePreset(stylePresets, updatedPreset)
                editingPreset = null
                showPresetsSheet = true
                coroutineScope.launch {
                    settingsRepository?.saveTypesetStylePresets(updatedList)
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.typeset_preset_updated_snackbar, updatedPreset.name),
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onDismissSavePreset = { showSavePresetDialog = false },
            onSaveNewPreset = { newPreset ->
                val updated = stylePresets + newPreset
                showSavePresetDialog = false
                coroutineScope.launch {
                    settingsRepository?.saveTypesetStylePresets(updated)
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.typeset_preset_saved_snackbar, newPreset.name),
                        duration = SnackbarDuration.Short
                    )
                }
            }
        )
    }
}
