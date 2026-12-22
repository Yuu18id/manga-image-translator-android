package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintPatchHistoryEntry
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTouchUpHelper
import com.yuu18id.mangatranslator.data.ml.inpainting.StagedMaskStroke
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MAX_MANUAL_FONT_SIZE = 160f

private val EDITOR_CJK_LANGUAGES = setOf(Language.JPN, Language.CHS, Language.CHT, Language.KOR)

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
    val hasBlockChanges = remember(blocks, baselineBlocks) {
        EditableRenderBlock.hasVisualChanges(blocks, baselineBlocks)
    }
    var showResetBlocksDialog by remember { mutableStateOf(false) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }
    var nextBlockId by remember(initialBlocks) { mutableIntStateOf(initialBlocks.size + 1) }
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
    val inspectorLanguageDetector = remember { LanguageDetector() }

    LaunchedEffect(selectedBlockId, activeInspectorTab) {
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
                runCatching { cur.recycle() }
            }
        }
    }

    var showStyleActionsMenu by remember { mutableStateOf(false) }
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
    var lastBlocksSnapshot by remember { mutableStateOf<List<EditableRenderBlock>?>(null) }
    val paintSourceBlock = paintSourceBlockId?.let { id -> blocks.find { it.id == id } }
    val hapticFeedback = LocalHapticFeedback.current

    val currentBaselineBlocks by rememberUpdatedState(baselineBlocks)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnConfirmBlocks by rememberUpdatedState(onConfirmBlocks)

    val hasInpaintChanges = currentRevision != 0 || hasEvictedUndoHistory
    val hasPendingInpaintStrokes = stagedMaskStrokes.any { !it.isEraser }
    val hasAnyUnsavedChanges = hasBlockChanges || hasInpaintChanges || hasPendingInpaintStrokes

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
                lastBlocksSnapshot = null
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val paneMode = resolveWorkspacePaneMode(
            widthDp = maxWidth.value.roundToInt(),
            heightDp = maxHeight.value.roundToInt()
        )
        val stackedBottomMaxHeight = (maxHeight * 0.48f).coerceAtLeast(180.dp)
        val sidePanelWidth = (maxWidth * 0.40f).coerceIn(270.dp, 360.dp)

        val editorControlPanel: @Composable () -> Unit = {
            if (isEyedropperActive) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        tonalElevation = 8.dp,
                        shadowElevation = 12.dp,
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val sampleCol = eyedropperSampledColor ?: when (eyedropperTarget) {
                                    ColorEditTarget.BACKGROUND -> selectedBlock?.customBgColor ?: android.graphics.Color.WHITE
                                    ColorEditTarget.OUTLINE -> selectedBlock?.getEffectiveStrokeColor() ?: android.graphics.Color.WHITE
                                    ColorEditTarget.TEXT -> selectedBlock?.getEffectiveTextColor() ?: android.graphics.Color.BLACK
                                }
                                val sampleColorObj = Color(sampleCol)
                                val lum = 0.299 * (sampleColorObj.red * 255) + 0.587 * (sampleColorObj.green * 255) + 0.114 * (sampleColorObj.blue * 255)
                                val strokeColor = if (lum > 140) Color.Black else Color.White

                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(sampleColorObj, CircleShape)
                                        .border(2.dp, strokeColor, CircleShape)
                                )

                                Column(modifier = Modifier.weight(1f)) {
                                    val hexStr = String.format("#%06X", (0xFFFFFF and sampleCol))
                                    Text(
                                        text = hexStr,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.typeset_eyedropper_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        isEyedropperActive = false
                                        eyedropperSampledColor = null
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_cancel))
                                }

                                Button(
                                    onClick = {
                                        if (eyedropperSampledColor != null && selectedBlock != null) {
                                            val updated = when (eyedropperTarget) {
                                                ColorEditTarget.BACKGROUND -> selectedBlock.copy(customBgColor = eyedropperSampledColor)
                                                ColorEditTarget.OUTLINE -> selectedBlock.copy(
                                                    customOutlineColor = eyedropperSampledColor,
                                                    isOutlineEnabled = true
                                                )
                                                ColorEditTarget.TEXT -> selectedBlock.copy(customTextColor = eyedropperSampledColor)
                                            }
                                            blocks = blocks.map { if (it.id == updated.id) updated else it }
                                        }
                                        isEyedropperActive = false
                                        eyedropperSampledColor = null
                                    },
                                    modifier = Modifier.weight(1.5f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.typeset_eyedropper_apply))
                                }
                            }
                        }
                    }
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
                                    try {
                                        val entry = appliedUndoStack.removeAt(appliedUndoStack.lastIndex)
                                        val res = withContext(Dispatchers.Default) {
                                            InpaintTouchUpHelper.applyPatchToBitmap(
                                                baseBitmap = workingInpaintedBitmap,
                                                rect = entry.dirtyRect,
                                                patchBitmap = entry.patchBitmap
                                            )
                                        }
                                        if (!entry.patchBitmap.isRecycled) {
                                            runCatching { entry.patchBitmap.recycle() }
                                        }
                                        appliedRedoStack.add(
                                            InpaintPatchHistoryEntry(res.dirtyRect, res.beforePatch)
                                        )
                                        currentRevision--
                                        commitWorkingBitmapUpdate(res.updatedBitmap)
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
                                    try {
                                        val entry = appliedRedoStack.removeAt(appliedRedoStack.lastIndex)
                                        val res = withContext(Dispatchers.Default) {
                                            InpaintTouchUpHelper.applyPatchToBitmap(
                                                baseBitmap = workingInpaintedBitmap,
                                                rect = entry.dirtyRect,
                                                patchBitmap = entry.patchBitmap
                                            )
                                        }
                                        if (!entry.patchBitmap.isRecycled) {
                                            runCatching { entry.patchBitmap.recycle() }
                                        }
                                        currentRevision++
                                        commitWorkingBitmapUpdate(
                                            nextBitmap = res.updatedBitmap,
                                            pushUndoEntry = InpaintPatchHistoryEntry(res.dirtyRect, res.beforePatch),
                                            clearRedo = false
                                        )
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
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Row 1: Header (ID Badge + Text Preview + Edit Text CTA)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = "#${selectedBlock.id}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onPrimary
                                                    )
                                                }
                                            }
                                            Text(
                                                text = selectedBlock.translatedText.ifBlank { stringResource(R.string.typeset_empty_bubble) },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (abs(selectedBlock.angle) >= 0.5f) {
                                                Surface(
                                                    onClick = {
                                                        val reset = selectedBlock.resetRotation(
                                                            boundW = inpaintedBitmap.width.toFloat(),
                                                            boundH = inpaintedBitmap.height.toFloat()
                                                        )
                                                        blocks = blocks.map { if (it.id == reset.id) reset else it }
                                                    },
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = MaterialTheme.colorScheme.secondaryContainer
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = "${selectedBlock.angle.roundToInt()}°",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                                        )
                                                        Icon(
                                                            imageVector = Icons.AutoMirrored.Filled.RotateLeft,
                                                            contentDescription = stringResource(R.string.editor_reset_rotation),
                                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(4.dp))

                                        Box {
                                            IconButton(
                                                onClick = { showStyleActionsMenu = true },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.FormatPaint,
                                                    contentDescription = stringResource(R.string.typeset_style_actions_desc),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(19.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = showStyleActionsMenu,
                                                onDismissRequest = { showStyleActionsMenu = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.typeset_style_action_paint)) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Default.FormatPaint,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showStyleActionsMenu = false
                                                        paintSourceBlockId = selectedBlock.id
                                                        paintAppliedCount = 0
                                                        paintUndoStack.clear()
                                                        lastPaintedBlockId = null
                                                        lastBlocksSnapshot = null
                                                        isAddBoxMode = false
                                                        isEyedropperActive = false
                                                        eyedropperSampledColor = null
                                                        showColorPicker = false
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.typeset_style_action_apply_page)) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Default.Layers,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showStyleActionsMenu = false
                                                        showApplyStyleSheet = true
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.typeset_style_action_presets)) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Default.Style,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showStyleActionsMenu = false
                                                        showPresetsSheet = true
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.typeset_style_action_save_preset)) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Default.BookmarkAdd,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showStyleActionsMenu = false
                                                        showSavePresetDialog = true
                                                    }
                                                )
                                                HorizontalDivider()
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.typeset_style_action_set_default)) },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Default.Tune,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    },
                                                    onClick = {
                                                        showStyleActionsMenu = false
                                                        val snapshotBlock = selectedBlock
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
                                                    }
                                                )
                                            }
                                        }

                                        FilledTonalButton(
                                            onClick = {
                                                textEditingDraft = selectedBlock.translatedText
                                                isEditingTextContent = true
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(stringResource(R.string.typeset_edit_text_btn), style = MaterialTheme.typography.labelMedium)
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    TypesetInspectorTabBar(
                                        selectedTab = activeInspectorTab,
                                        onSelectTab = { activeInspectorTab = it }
                                    )

                                    val isSelectedVertical = remember(selectedBlock) {
                                        isBlockEffectiveVertical(selectedBlock, inspectorLanguageDetector)
                                    }
                                    val applySelectedEdit: (EditableRenderBlock.() -> EditableRenderBlock) -> Unit = { transform ->
                                        val updated = selectedBlock.transform()
                                        blocks = blocks.map { if (it.id == updated.id) updated else it }
                                    }

                                    when (activeInspectorTab) {
                                        TypesetInspectorTab.TEXT -> {
                                            // Text Row A: Font Family Dropdown, Font Style (B/I) & Text Case (AA/aa)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                FontFamilyDropdown(
                                                    selectedFontFamily = selectedBlock.customFontFamily,
                                                    selectedImportedFontId = selectedBlock.customImportedFontId,
                                                    fontManager = fontManager,
                                                    onFontSelected = { family, importedId ->
                                                        applySelectedEdit {
                                                            copy(
                                                                customFontFamily = family,
                                                                customImportedFontId = importedId
                                                            )
                                                        }
                                                    },
                                                    onFontImportFeedback = { message ->
                                                        coroutineScope.launch {
                                                            snackbarHostState.showSnackbar(message)
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )

                                                FontStyleTogglePill(
                                                    fontStyle = selectedBlock.customFontStyle,
                                                    onStyleChanged = { newStyle ->
                                                        applySelectedEdit { copy(customFontStyle = newStyle) }
                                                    }
                                                )

                                                TextCaseTogglePill(
                                                    isUppercase = selectedBlock.isAllUppercase(),
                                                    isLowercase = selectedBlock.isAllLowercase(),
                                                    enabled = selectedBlock.translatedText.isNotBlank(),
                                                    onUppercase = { applySelectedEdit { withUppercase() } },
                                                    onLowercase = { applySelectedEdit { withLowercase() } }
                                                )
                                            }

                                            // Text Row B: Font Size Stepper, Text Alignment & Hyphen Word-Wrap Toggle
                                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier
                                                        .horizontalScroll(rememberScrollState())
                                                        .widthIn(min = maxWidth),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Surface(
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = MaterialTheme.colorScheme.surface,
                                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                        ) {
                                                            IconButton(
                                                                onClick = {
                                                                    val cur = computeEffectiveFontSize(selectedBlock, defaultRenderConfig)
                                                                    applySelectedEdit { copy(customFontSize = (cur - 2f).coerceAtLeast(8f)) }
                                                                },
                                                                modifier = Modifier.size(32.dp)
                                                            ) {
                                                                Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.typeset_decrease_font), modifier = Modifier.size(16.dp))
                                                            }

                                                            Text(
                                                                text = "${computeEffectiveFontSize(selectedBlock, defaultRenderConfig).toInt()} pt",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 4.dp)
                                                            )

                                                            IconButton(
                                                                onClick = {
                                                                    val cur = computeEffectiveFontSize(selectedBlock, defaultRenderConfig)
                                                                    applySelectedEdit { copy(customFontSize = (cur + 2f).coerceAtMost(MAX_MANUAL_FONT_SIZE)) }
                                                                },
                                                                modifier = Modifier.size(32.dp)
                                                            ) {
                                                                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.typeset_increase_font), modifier = Modifier.size(16.dp))
                                                            }
                                                        }
                                                    }

                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        modifier = Modifier.padding(start = 6.dp)
                                                    ) {
                                                        TextAlignmentTogglePill(
                                                            alignment = selectedBlock.customAlignment ?: TextAlignment.CENTER,
                                                            onAlignmentChanged = { align ->
                                                                applySelectedEdit { copy(customAlignment = align) }
                                                            }
                                                        )

                                                        HyphenWrapTogglePill(
                                                            isEnabled = selectedBlock.isHyphenWrapEffective(defaultRenderConfig),
                                                            enabled = !isSelectedVertical,
                                                            onToggle = {
                                                                val next = !selectedBlock.isHyphenWrapEffective(defaultRenderConfig)
                                                                applySelectedEdit { copy(customHyphenWrap = next) }
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        TypesetInspectorTab.STYLE -> {
                                            // Style Row A: Text Color + Eyedropper, Background Fill & Outline Toggle + Color
                                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                                val wrapStyleRowA = maxWidth < 310.dp

                                                val textColorPill: @Composable (Modifier) -> Unit = { pillMod ->
                                                    Surface(
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = MaterialTheme.colorScheme.surface,
                                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                        modifier = pillMod
                                                    ) {
                                                        val effectiveColorInt = selectedBlock.getEffectiveTextColor()
                                                        val isCustomColor = selectedBlock.customTextColor != null

                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .heightIn(min = 36.dp)
                                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                                        ) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.Center,
                                                                modifier = Modifier
                                                                    .weight(1f)
                                                                    .clip(RoundedCornerShape(8.dp))
                                                                    .clickable {
                                                                        colorEditTarget = ColorEditTarget.TEXT
                                                                        showColorPicker = true
                                                                    }
                                                                    .padding(horizontal = 5.dp, vertical = 6.dp)
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(14.dp)
                                                                        .background(Color(effectiveColorInt), CircleShape)
                                                                        .border(
                                                                            width = 1.dp,
                                                                            color = MaterialTheme.colorScheme.outline,
                                                                            shape = CircleShape
                                                                        )
                                                                )
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text(
                                                                    text = stringResource(R.string.typeset_color_text_short),
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    maxLines = 1,
                                                                    softWrap = false,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    color = if (isCustomColor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }

                                                            VerticalDivider(
                                                                modifier = Modifier.height(18.dp),
                                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                                            )

                                                            IconButton(
                                                                onClick = {
                                                                    eyedropperTarget = ColorEditTarget.TEXT
                                                                    eyedropperSampledColor = null
                                                                    isEyedropperActive = true
                                                                    showColorPicker = false
                                                                },
                                                                modifier = Modifier.size(30.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Default.Colorize,
                                                                    contentDescription = stringResource(R.string.typeset_color_pick_from_image),
                                                                    tint = if (isEyedropperActive && eyedropperTarget == ColorEditTarget.TEXT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                val bgFillPill: @Composable (Modifier) -> Unit = { pillMod ->
                                                    Surface(
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = MaterialTheme.colorScheme.surface,
                                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                        modifier = pillMod
                                                    ) {
                                                        val bgColorInt = selectedBlock.customBgColor
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.Center,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .heightIn(min = 36.dp)
                                                                .clip(RoundedCornerShape(12.dp))
                                                                .clickable {
                                                                    colorEditTarget = ColorEditTarget.BACKGROUND
                                                                    showColorPicker = true
                                                                }
                                                                .padding(horizontal = 5.dp, vertical = 6.dp)
                                                        ) {
                                                            if (bgColorInt != null) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(14.dp)
                                                                        .background(Color(bgColorInt), CircleShape)
                                                                        .border(
                                                                            width = 1.dp,
                                                                            color = MaterialTheme.colorScheme.outline,
                                                                            shape = CircleShape
                                                                        )
                                                                )
                                                            } else {
                                                                Icon(
                                                                    imageVector = Icons.Default.FormatColorReset,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                            }
                                                            Spacer(modifier = Modifier.width(4.dp))
                                                            Text(
                                                                text = stringResource(R.string.typeset_bg_fill_short),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1,
                                                                softWrap = false,
                                                                overflow = TextOverflow.Ellipsis,
                                                                color = if (bgColorInt != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }

                                                val outlinePill: @Composable (Modifier) -> Unit = { pillMod ->
                                                    OutlineTogglePill(
                                                        isEnabled = selectedBlock.isOutlineEnabled,
                                                        effectiveOutlineColor = selectedBlock.getEffectiveStrokeColor(),
                                                        hasCustomColor = selectedBlock.customOutlineColor != null,
                                                        onToggle = {
                                                            applySelectedEdit { copy(isOutlineEnabled = !selectedBlock.isOutlineEnabled) }
                                                        },
                                                        onPickColor = {
                                                            colorEditTarget = ColorEditTarget.OUTLINE
                                                            showColorPicker = true
                                                        },
                                                        modifier = pillMod
                                                    )
                                                }

                                                if (wrapStyleRowA) {
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            textColorPill(Modifier.weight(1.15f))
                                                            bgFillPill(Modifier.weight(0.85f))
                                                        }
                                                        outlinePill(Modifier.fillMaxWidth())
                                                    }
                                                } else {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        textColorPill(Modifier.weight(1.10f))
                                                        bgFillPill(Modifier.weight(0.74f))
                                                        outlinePill(Modifier.weight(1.16f))
                                                    }
                                                }
                                            }

                                            // Style Row B: Outline Size Slider
                                            val outlineScale = selectedBlock.effectiveOutlineScale(defaultRenderConfig)
                                            val defaultOutlineScale = TextBlock.outlineScaleFromWidthRatio(defaultRenderConfig.defaultOutlineWidthRatio)
                                            val outlineCustomized = selectedBlock.customOutlineWidthRatio != null
                                            val outlineValueLabel = if (!outlineCustomized) {
                                                "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultOutlineScale)})"
                                            } else {
                                                String.format(Locale.US, "%.2fx", outlineScale)
                                            }
                                            TypographySliderRow(
                                                label = stringResource(R.string.typeset_outline_size_label),
                                                valueLabel = outlineValueLabel,
                                                value = outlineScale,
                                                valueRange = TextBlock.MIN_OUTLINE_SCALE..TextBlock.MAX_OUTLINE_SCALE,
                                                enabled = selectedBlock.isOutlineEnabled,
                                                isCustomized = outlineCustomized,
                                                onValueChange = { rawScale ->
                                                    activeTypoAdjustBlockId = selectedBlock.id
                                                    val snappedScale = ((rawScale * 20f).roundToInt() / 20f)
                                                        .coerceIn(TextBlock.MIN_OUTLINE_SCALE, TextBlock.MAX_OUTLINE_SCALE)
                                                    val ratio = TextBlock.outlineWidthRatioFromScale(snappedScale)
                                                    applySelectedEdit { copy(customOutlineWidthRatio = ratio) }
                                                },
                                                onValueChangeFinished = { activeTypoAdjustBlockId = null },
                                                onReset = {
                                                    activeTypoAdjustBlockId = null
                                                    applySelectedEdit { copy(customOutlineWidthRatio = null) }
                                                }
                                            )
                                        }

                                        TypesetInspectorTab.SPACING -> {
                                            // Spacing Row A: Line / Column Spacing Slider
                                            val lineSpacing = selectedBlock.effectiveLineSpacingMultiplier(defaultRenderConfig)
                                            val defaultLineSpacing = defaultRenderConfig.defaultLineSpacingMultiplier
                                                ?.let(TextBlock::clampLineSpacingMultiplier)
                                                ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
                                            val lineCustomized = selectedBlock.customLineSpacingMultiplier != null
                                            val lineLabel = if (isSelectedVertical) {
                                                stringResource(R.string.typeset_vertical_line_spacing_label)
                                            } else {
                                                stringResource(R.string.typeset_line_spacing_label)
                                            }
                                            val lineValueText = if (!lineCustomized) {
                                                "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultLineSpacing)})"
                                            } else {
                                                String.format(Locale.US, "%.2fx", lineSpacing)
                                            }
                                            TypographySliderRow(
                                                label = lineLabel,
                                                valueLabel = lineValueText,
                                                value = lineSpacing,
                                                valueRange = TextBlock.MIN_LINE_SPACING_MULTIPLIER..TextBlock.MAX_LINE_SPACING_MULTIPLIER,
                                                enabled = true,
                                                isCustomized = lineCustomized,
                                                onValueChange = { rawMultiplier ->
                                                    activeTypoAdjustBlockId = selectedBlock.id
                                                    val snapped = TextBlock.clampLineSpacingMultiplier(
                                                        (rawMultiplier * 50f).roundToInt() / 50f
                                                    )
                                                    applySelectedEdit { copy(customLineSpacingMultiplier = snapped) }
                                                },
                                                onValueChangeFinished = { activeTypoAdjustBlockId = null },
                                                onReset = {
                                                    activeTypoAdjustBlockId = null
                                                    applySelectedEdit { copy(customLineSpacingMultiplier = null) }
                                                }
                                            )

                                            // Spacing Row B: Letter / Char Spacing Slider
                                            val letterSpacing = selectedBlock.effectiveLetterSpacing(defaultRenderConfig)
                                            val defaultLetterSpacing = defaultRenderConfig.defaultLetterSpacing
                                                ?.let(TextBlock::clampLetterSpacing)
                                                ?: TextBlock.DEFAULT_LETTER_SPACING_EM
                                            val letterCustomized = selectedBlock.customLetterSpacing != null
                                            val letterLabel = if (isSelectedVertical) {
                                                stringResource(R.string.typeset_vertical_letter_spacing_label)
                                            } else {
                                                stringResource(R.string.typeset_letter_spacing_label)
                                            }
                                            val letterValueText = if (!letterCustomized) {
                                                "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2f", defaultLetterSpacing)})"
                                            } else {
                                                String.format(Locale.US, "%+.2f em", letterSpacing)
                                            }
                                            TypographySliderRow(
                                                label = letterLabel,
                                                valueLabel = letterValueText,
                                                value = letterSpacing,
                                                valueRange = TextBlock.MIN_LETTER_SPACING_EM..TextBlock.MAX_LETTER_SPACING_EM,
                                                enabled = true,
                                                isCustomized = letterCustomized,
                                                onValueChange = { rawEm ->
                                                    activeTypoAdjustBlockId = selectedBlock.id
                                                    val snapped = TextBlock.clampLetterSpacing(
                                                        (rawEm * 100f).roundToInt() / 100f
                                                    )
                                                    applySelectedEdit { copy(customLetterSpacing = snapped) }
                                                },
                                                onValueChangeFinished = { activeTypoAdjustBlockId = null },
                                                onReset = {
                                                    activeTypoAdjustBlockId = null
                                                    applySelectedEdit { copy(customLetterSpacing = null) }
                                                }
                                            )
                                        }

                                        TypesetInspectorTab.EFFECTS -> {
                                            val currentFlow = selectedBlock.effectiveFlowMode()
                                            FlowModeSelectorRow(
                                                flowMode = currentFlow,
                                                onFlowModeSelected = { nextFlow ->
                                                    applySelectedEdit { copy(customFlowMode = nextFlow) }
                                                }
                                            )

                                            // SFX Row 2: Procedural Chaos / Jitter Slider + Seed Reroll
                                            val jitterValue = selectedBlock.effectiveJitterAmount()
                                            val jitterCustomized = selectedBlock.customJitterAmount != null && jitterValue > 0.001f
                                            val jitterLabel = if (jitterValue <= 0.001f) {
                                                stringResource(R.string.typeset_jitter_off)
                                            } else {
                                                "${(jitterValue * 100f).roundToInt()}%"
                                            }
                                            TypographySliderRow(
                                                label = stringResource(R.string.typeset_jitter_label),
                                                valueLabel = jitterLabel,
                                                value = jitterValue,
                                                valueRange = TextBlock.MIN_JITTER_AMOUNT..TextBlock.MAX_JITTER_AMOUNT,
                                                enabled = true,
                                                isCustomized = jitterCustomized || selectedBlock.customJitterSeed != null,
                                                onValueChange = { raw ->
                                                    activeTypoAdjustBlockId = selectedBlock.id
                                                    val snapped = TextBlock.clampJitterAmount((raw * 20f).roundToInt() / 20f)
                                                    applySelectedEdit {
                                                        copy(customJitterAmount = if (snapped <= 0.001f) null else snapped)
                                                    }
                                                },
                                                onValueChangeFinished = { activeTypoAdjustBlockId = null },
                                                onReset = {
                                                    activeTypoAdjustBlockId = null
                                                    applySelectedEdit {
                                                        copy(customJitterAmount = null, customJitterSeed = null)
                                                    }
                                                },
                                                trailingContent = {
                                                    IconButton(
                                                        onClick = {
                                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            applySelectedEdit { rerollJitterSeed() }
                                                        },
                                                        enabled = jitterValue > 0.001f || currentFlow == TextFlowMode.CASCADE,
                                                        modifier = Modifier.size(24.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Casino,
                                                            contentDescription = stringResource(R.string.typeset_jitter_reroll),
                                                            tint = if (jitterValue > 0.001f || currentFlow == TextFlowMode.CASCADE) {
                                                                MaterialTheme.colorScheme.primary
                                                            } else {
                                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                                            },
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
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

                        // Primary Confirmation Action Button
                        Button(
                            onClick = { saveAndClose() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.typeset_save_apply, blocks.size),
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

        Scaffold(
            topBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(
                                    if (isInpaintMode) R.string.typeset_action_inpaint_mode
                                    else R.string.typeset_title
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                enabled = !isApplyingInpaint,
                                onClick = { handleBackNavigation() }
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.action_back)
                                )
                            }
                        },
                        actions = {
                            if (originalBitmap != null) {
                                IconButton(
                                    onClick = { showOriginalImage = !showOriginalImage }
                                ) {
                                    Icon(
                                        imageVector = if (showOriginalImage) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = if (showOriginalImage) stringResource(R.string.typeset_show_translated) else stringResource(R.string.typeset_show_original),
                                        tint = if (showOriginalImage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (!isInpaintMode) {
                                IconButton(
                                    enabled = hasBlockChanges,
                                    onClick = { showResetBlocksDialog = true }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = stringResource(R.string.action_reset)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )

                    AnimatedVisibility(
                        visible = !isInpaintMode && !isEyedropperActive && paintSourceBlock == null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        EditorToolStrip(
                            isAddBoxMode = isAddBoxMode,
                            canEnterInpaintMode = canEnterInpaintMode,
                            hasSelection = selectedBlock != null,
                            enabled = !isApplyingInpaint,
                            onToggleAddBox = {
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
                            },
                            onEnterInpaint = {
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
                            },
                            onOpenPresets = { showPresetsSheet = true },
                            onDeleteSelected = {
                                val deletedId = selectedBlockId
                                blocks = blocks.filter { it.id != deletedId }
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
                        )
                    }
                }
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
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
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
                    onUpdateBlock = { updated ->
                        blocks = blocks.map { if (it.id == updated.id) updated else it }
                    },
                    isAddBoxMode = isAddBoxMode,
                    onAddNewBox = { rect ->
                        val sampledBg = EditableRenderBlock.samplePerimeterBackgroundColor(workingInpaintedBitmap, rect)
                        val contrastingText = if (EditableRenderBlock.isDarkColor(sampledBg)) android.graphics.Color.WHITE else null
                        val newBlock = EditableRenderBlock.createManualBlock(
                            id = nextBlockId++,
                            bounds = rect,
                            customBgColor = sampledBg,
                            customTextColor = contrastingText,
                            isOutlineEnabled = !defaultRenderConfig.disableFontBorder,
                            customFontFamily = defaultRenderConfig.defaultFontFamily,
                            customImportedFontId = defaultRenderConfig.defaultImportedFontId
                        )
                        blocks = blocks + newBlock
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
                            inpaintErrorMessage = null
                        }
                    },
                    inpaintTextOverlayMode = inpaintTextOverlayMode,
                    activeLiveEditBlockId = activeTypoAdjustBlockId,
                    modifier = Modifier.fillMaxSize()
                )

                if (isApplyingInpaint) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f))
                            .clickable(enabled = false) {},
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
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        ) {
                            editorControlPanel()
                        }
                    }
                }
            }
        }

        if (showDiscardConfirmDialog) {
            RenderEditorDiscardDialog(
                hasPendingInpaintStrokes = hasPendingInpaintStrokes,
                onDismiss = { showDiscardConfirmDialog = false },
                onSaveAndClose = {
                    showDiscardConfirmDialog = false
                    saveAndClose()
                },
                onDiscard = {
                    showDiscardConfirmDialog = false
                    onDismiss()
                }
            )
        }

        if (showResetBlocksDialog) {
            RenderEditorResetDialog(
                onDismiss = { showResetBlocksDialog = false },
                onConfirmReset = {
                    blocks = baselineBlocks
                    nextBlockId = initialBlocks.size + 1
                    selectedBlockId = null
                    pendingNewBlockId = null
                    isAddBoxMode = false
                    paintSourceBlockId = null
                    paintAppliedCount = 0
                    paintUndoStack.clear()
                    lastPaintedBlockId = null
                    lastBlocksSnapshot = null
                    showResetBlocksDialog = false
                }
            )
        }

        if (isEditingTextContent && selectedBlock != null) {
            RenderEditorTextEditDialog(
                block = selectedBlock,
                textEditingDraft = textEditingDraft,
                onDraftChange = { textEditingDraft = it },
                onApply = {
                    val cleanText = TextPostProcessor.processText(textEditingDraft)
                    if (cleanText.isBlank() && pendingNewBlockId == selectedBlock.id) {
                        closeTextEditDialog(discardPendingNew = true)
                    } else {
                        val updated = selectedBlock.copy(translatedText = cleanText)
                        blocks = blocks.map { if (it.id == updated.id) updated else it }
                        closeTextEditDialog(discardPendingNew = false)
                    }
                },
                onDismiss = { closeTextEditDialog(discardPendingNew = true) }
            )
        }

        if (showColorPicker && selectedBlock != null) {
            val autoContrastStroke = TextBlock.computeContrastingStrokeColor(selectedBlock.getEffectiveTextColor())
            TypesetColorPickerDialog(
                currentColor = when (colorEditTarget) {
                    ColorEditTarget.BACKGROUND -> selectedBlock.customBgColor
                    ColorEditTarget.OUTLINE -> selectedBlock.customOutlineColor
                    ColorEditTarget.TEXT -> selectedBlock.customTextColor
                },
                target = colorEditTarget,
                autoFallbackColor = if (colorEditTarget == ColorEditTarget.OUTLINE) autoContrastStroke else null,
                onDismiss = { showColorPicker = false },
                onStartEyedropper = {
                    showColorPicker = false
                    eyedropperTarget = colorEditTarget
                    eyedropperSampledColor = null
                    isEyedropperActive = true
                },
                onColorSelected = { picked ->
                    val updated = when (colorEditTarget) {
                        ColorEditTarget.BACKGROUND -> selectedBlock.copy(customBgColor = picked)
                        ColorEditTarget.OUTLINE -> selectedBlock.copy(
                            customOutlineColor = picked,
                            isOutlineEnabled = if (picked != null) true else selectedBlock.isOutlineEnabled
                        )
                        ColorEditTarget.TEXT -> selectedBlock.copy(customTextColor = picked)
                    }
                    blocks = blocks.map { if (it.id == updated.id) updated else it }
                    showColorPicker = false
                }
            )
        }

        if (showApplyStyleSheet && selectedBlock != null) {
            ApplyStyleBottomSheet(
                sourceBlock = selectedBlock,
                allBlocks = blocks,
                isVerticalPredicate = { isBlockEffectiveVertical(it, inspectorLanguageDetector) },
                onDismiss = { showApplyStyleSheet = false },
                onApply = { scope, options ->
                    val snapshot = blocks
                    val (updated, count) = EditableRenderBlock.applyStyleToBlocks(
                        blocks = blocks,
                        source = selectedBlock,
                        scope = scope,
                        options = options,
                        isVerticalPredicate = { isBlockEffectiveVertical(it, inspectorLanguageDetector) }
                    )
                    showApplyStyleSheet = false
                    if (count > 0) {
                        blocks = updated
                        lastBlocksSnapshot = snapshot
                        showUndoSnackbar(
                            message = context.getString(R.string.typeset_apply_done_snackbar, count),
                            snapshot = snapshot
                        )
                    }
                }
            )
        }

        if (showPresetsSheet) {
            StylePresetsBottomSheet(
                presets = stylePresets,
                hasSelectedBlock = selectedBlock != null,
                fontManager = fontManager,
                defaultRenderConfig = defaultRenderConfig,
                onDismiss = { showPresetsSheet = false },
                onApplyPreset = { preset ->
                    val target = selectedBlock ?: return@StylePresetsBottomSheet
                    val snapshot = blocks
                    blocks = blocks.map { b -> if (b.id == target.id) b.applyPreset(preset) else b }
                    lastBlocksSnapshot = snapshot
                    showPresetsSheet = false
                    showUndoSnackbar(
                        message = context.getString(R.string.typeset_preset_applied_snackbar, preset.name),
                        snapshot = snapshot
                    )
                },
                onSaveCurrentClick = {
                    showPresetsSheet = false
                    showSavePresetDialog = true
                },
                onEditPreset = { preset ->
                    showPresetsSheet = false
                    editingPreset = preset
                },
                onUpdatePresetFromCurrent = { preset ->
                    val source = selectedBlock ?: return@StylePresetsBottomSheet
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
                onRestoreDefaults = {
                    val restored = TypesetStylePreset.restoreBuiltInDefaults(stylePresets)
                    coroutineScope.launch {
                        settingsRepository?.saveTypesetStylePresets(restored)
                    }
                }
            )
        }

        val currentEditingPreset = editingPreset
        if (currentEditingPreset != null) {
            EditStylePresetBottomSheet(
                preset = currentEditingPreset,
                fontManager = fontManager,
                defaultRenderConfig = defaultRenderConfig,
                onDismiss = {
                    editingPreset = null
                    showPresetsSheet = true
                },
                onSave = { updatedPreset ->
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
                }
            )
        }

        if (showSavePresetDialog && selectedBlock != null) {
            SaveStylePresetDialog(
                defaultName = stringResource(R.string.typeset_save_preset_default_name, stylePresets.size + 1),
                onDismiss = { showSavePresetDialog = false },
                onSave = { name, includeColors ->
                    val newPreset = selectedBlock.toStylePreset(
                        id = "custom_${UUID.randomUUID()}",
                        name = name,
                        includeColors = includeColors
                    )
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
}
