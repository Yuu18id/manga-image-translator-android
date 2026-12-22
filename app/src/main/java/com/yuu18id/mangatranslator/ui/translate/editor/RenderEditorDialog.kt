package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.WrapText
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily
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
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.rendering.TextLayoutEngine
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.ImportedFontInfo
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight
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

private enum class TypesetInspectorTab {
    TEXT,
    STYLE,
    SPACING,
    EFFECTS
}

private fun isBlockEffectiveVertical(
    block: EditableRenderBlock,
    languageDetector: LanguageDetector
): Boolean {
    if (!block.isVertical) return false
    val textToRender = TextPostProcessor.processText(block.translatedText, block.originalText)
    val effectiveLang = block.language ?: languageDetector.detectScript(textToRender) ?: Language.ENG
    return effectiveLang in EDITOR_CJK_LANGUAGES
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
                                                            imageVector = Icons.Default.RotateLeft,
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
            AlertDialog(
                onDismissRequest = { showDiscardConfirmDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.typeset_unsaved_dialog_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.typeset_unsaved_dialog_msg),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (hasPendingInpaintStrokes) {
                            Text(
                                text = stringResource(R.string.typeset_unsaved_pending_strokes_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showDiscardConfirmDialog = false
                            saveAndClose()
                        }
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { showDiscardConfirmDialog = false }
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        TextButton(
                            onClick = {
                                showDiscardConfirmDialog = false
                                onDismiss()
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text(stringResource(R.string.typeset_discard_changes_btn))
                        }
                    }
                }
            )
        }

        if (showResetBlocksDialog) {
            AlertDialog(
                onDismissRequest = { showResetBlocksDialog = false },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.typeset_reset_dialog_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(stringResource(R.string.typeset_reset_dialog_msg))
                },
                confirmButton = {
                    Button(
                        onClick = {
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
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text(stringResource(R.string.action_reset))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showResetBlocksDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        // Dialog for editing translated text content
        if (isEditingTextContent && selectedBlock != null) {
            AlertDialog(
                onDismissRequest = { closeTextEditDialog(discardPendingNew = true) },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.typeset_dialog_edit_title, selectedBlock.id), style = MaterialTheme.typography.titleLarge)
                    }
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (selectedBlock.originalText.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = stringResource(R.string.typeset_ocr_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = selectedBlock.originalText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = textEditingDraft,
                            onValueChange = { textEditingDraft = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp),
                            label = { Text(stringResource(R.string.typeset_translated_label)) },
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val cleanText = TextPostProcessor.processText(textEditingDraft)
                            if (cleanText.isBlank() && pendingNewBlockId == selectedBlock.id) {
                                closeTextEditDialog(discardPendingNew = true)
                            } else {
                                val updated = selectedBlock.copy(translatedText = cleanText)
                                blocks = blocks.map { if (it.id == updated.id) updated else it }
                                closeTextEditDialog(discardPendingNew = false)
                            }
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(stringResource(R.string.action_apply))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { closeTextEditDialog(discardPendingNew = true) }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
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

@Composable
fun TypesetColorPickerDialog(
    currentColor: Int?,
    target: ColorEditTarget = ColorEditTarget.TEXT,
    autoFallbackColor: Int? = null,
    showEyedropperButton: Boolean = true,
    onDismiss: () -> Unit,
    onStartEyedropper: () -> Unit,
    onColorSelected: (Int?) -> Unit
) {
    val isBackgroundTarget = target == ColorEditTarget.BACKGROUND
    val isOutlineTarget = target == ColorEditTarget.OUTLINE
    val defaultPreviewBase = when (target) {
        ColorEditTarget.BACKGROUND -> Color.White
        ColorEditTarget.OUTLINE -> autoFallbackColor?.let { Color(it) } ?: Color.White
        ColorEditTarget.TEXT -> Color.Black
    }
    val initialColor = if (currentColor != null) Color(currentColor) else defaultPreviewBase
    var red by remember { mutableFloatStateOf(initialColor.red * 255f) }
    var green by remember { mutableFloatStateOf(initialColor.green * 255f) }
    var blue by remember { mutableFloatStateOf(initialColor.blue * 255f) }
    var isDefault by remember { mutableStateOf(currentColor == null) }

    val currentPickedColor = Color(
        red = (red / 255f).coerceIn(0f, 1f),
        green = (green / 255f).coerceIn(0f, 1f),
        blue = (blue / 255f).coerceIn(0f, 1f)
    )

    val previewColor = if (isDefault) defaultPreviewBase else currentPickedColor
    val previewColorInt = previewColor.toArgb()

    fun hexString(c: Color): String {
        val r = (c.red * 255).toInt().coerceIn(0, 255)
        val g = (c.green * 255).toInt().coerceIn(0, 255)
        val b = (c.blue * 255).toInt().coerceIn(0, 255)
        return String.format("#%02X%02X%02X", r, g, b)
    }

    var hexText by remember(currentPickedColor) { mutableStateOf(hexString(currentPickedColor)) }

    val presetColors = listOf(
        stringResource(R.string.typeset_color_black) to android.graphics.Color.BLACK,
        stringResource(R.string.typeset_color_white) to android.graphics.Color.WHITE,
        stringResource(R.string.typeset_color_red) to android.graphics.Color.rgb(229, 57, 53),
        stringResource(R.string.typeset_color_crimson) to android.graphics.Color.rgb(136, 14, 79),
        stringResource(R.string.typeset_color_orange) to android.graphics.Color.rgb(251, 140, 0),
        stringResource(R.string.typeset_color_yellow) to android.graphics.Color.rgb(253, 216, 53),
        stringResource(R.string.typeset_color_green) to android.graphics.Color.rgb(67, 160, 71),
        stringResource(R.string.typeset_color_cyan) to android.graphics.Color.rgb(0, 172, 193),
        stringResource(R.string.typeset_color_blue) to android.graphics.Color.rgb(30, 136, 229),
        stringResource(R.string.typeset_color_navy) to android.graphics.Color.rgb(13, 71, 161),
        stringResource(R.string.typeset_color_purple) to android.graphics.Color.rgb(142, 36, 170),
        stringResource(R.string.typeset_color_magenta) to android.graphics.Color.rgb(216, 27, 96)
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isBackgroundTarget) Icons.Default.FormatColorFill else Icons.Default.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        when (target) {
                            ColorEditTarget.BACKGROUND -> R.string.typeset_bg_picker_title
                            ColorEditTarget.OUTLINE -> R.string.typeset_outline_picker_title
                            ColorEditTarget.TEXT -> R.string.typeset_color_picker_title
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Live Color Preview Swatch Card
                val lum = 0.299 * (previewColor.red * 255) + 0.587 * (previewColor.green * 255) + 0.114 * (previewColor.blue * 255)
                val strokeColor = if (lum > 140) Color.Black else Color.White

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        if (isBackgroundTarget && isDefault) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FormatColorReset,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(previewColor, CircleShape)
                                    .border(2.dp, strokeColor, CircleShape)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = when {
                                    isDefault && isBackgroundTarget -> stringResource(R.string.typeset_bg_transparent)
                                    isDefault && isOutlineTarget -> stringResource(R.string.typeset_outline_color_auto)
                                    isDefault -> stringResource(R.string.typeset_color_auto)
                                    else -> hexString(previewColor)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (!(isBackgroundTarget && isDefault)) {
                                Text(
                                    text = "RGB: (${(previewColor.red * 255).toInt()}, ${(previewColor.green * 255).toInt()}, ${(previewColor.blue * 255).toInt()})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // 2. Preset Quick Color Swatches
                Text(
                    text = stringResource(R.string.typeset_color_preset),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                // Default Reset Button
                OutlinedButton(
                    onClick = {
                        isDefault = true
                        red = defaultPreviewBase.red * 255f
                        green = defaultPreviewBase.green * 255f
                        blue = defaultPreviewBase.blue * 255f
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = if (isDefault) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else ButtonDefaults.outlinedButtonColors()
                ) {
                    Icon(
                        imageVector = if (isBackgroundTarget) Icons.Default.FormatColorReset else Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(if (isBackgroundTarget) R.string.typeset_bg_transparent else R.string.typeset_color_reset_default))
                }

                // Grid of Preset Colors (2 rows of 6)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presetColors.chunked(6).forEach { rowColors ->
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowColors.forEach { (name, colorInt) ->
                                val swatchColor = Color(colorInt)
                                val isSelected = !isDefault && previewColorInt == colorInt

                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(swatchColor, CircleShape)
                                        .border(
                                            width = if (isSelected) 3.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            isDefault = false
                                            red = swatchColor.red * 255f
                                            green = swatchColor.green * 255f
                                            blue = swatchColor.blue * 255f
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = name,
                                            tint = if (colorInt == android.graphics.Color.WHITE || colorInt == android.graphics.Color.rgb(253, 216, 53)) Color.Black else Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (showEyedropperButton) {
                    HorizontalDivider()

                    // 3. Eyedropper from Image Button
                    FilledTonalButton(
                        onClick = onStartEyedropper,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Colorize, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.typeset_color_pick_from_image),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                HorizontalDivider()

                // 4. Custom Color Sliders (RGB + Hex Input)
                Text(
                    text = stringResource(R.string.typeset_color_custom),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                // Red Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Red (R)", style = MaterialTheme.typography.labelSmall, color = Color(0xFFE53935), fontWeight = FontWeight.Bold)
                        Text("${red.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = red,
                        onValueChange = {
                            isDefault = false
                            red = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE53935),
                            activeTrackColor = Color(0xFFE53935)
                        )
                    )
                }

                // Green Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Green (G)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF43A047), fontWeight = FontWeight.Bold)
                        Text("${green.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = green,
                        onValueChange = {
                            isDefault = false
                            green = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF43A047),
                            activeTrackColor = Color(0xFF43A047)
                        )
                    )
                }

                // Blue Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Blue (B)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF1E88E5), fontWeight = FontWeight.Bold)
                        Text("${blue.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = blue,
                        onValueChange = {
                            isDefault = false
                            blue = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF1E88E5),
                            activeTrackColor = Color(0xFF1E88E5)
                        )
                    )
                }

                // Hex Input Field
                OutlinedTextField(
                    value = hexText,
                    onValueChange = { input ->
                        hexText = input
                        val cleaned = input.removePrefix("#").trim()
                        if (cleaned.length == 6) {
                            try {
                                val parsed = android.graphics.Color.parseColor("#$cleaned")
                                isDefault = false
                                red = (android.graphics.Color.red(parsed)).toFloat()
                                green = (android.graphics.Color.green(parsed)).toFloat()
                                blue = (android.graphics.Color.blue(parsed)).toFloat()
                            } catch (_: Exception) {}
                        }
                    },
                    label = { Text(stringResource(R.string.typeset_color_hex)) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isDefault) {
                        onColorSelected(null)
                    } else {
                        onColorSelected(previewColorInt)
                    }
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun FontFamilyDropdown(
    selectedFontFamily: CustomFontFamily,
    selectedImportedFontId: String?,
    fontManager: FontManager?,
    onFontSelected: (CustomFontFamily, String?) -> Unit,
    onFontImportFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val importedFonts by if (fontManager != null) {
        fontManager.importedFonts.collectAsState(initial = emptyList())
    } else {
        remember { mutableStateOf(emptyList()) }
    }
    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty() && fontManager != null) {
            scope.launch {
                fontManager.importFonts(uris)
                    .onSuccess { imported ->
                        if (imported.isNotEmpty()) {
                            onFontSelected(CustomFontFamily.SYSTEM_DEFAULT, imported.first().id)
                            val msg = if (imported.size == 1) {
                                context.getString(R.string.font_import_success_single, imported.first().displayName)
                            } else {
                                context.getString(R.string.font_import_success_multi, imported.size)
                            }
                            onFontImportFeedback(msg)
                        }
                    }
                    .onFailure { err ->
                        val msg = err.message?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.font_import_error_generic)
                        onFontImportFeedback(msg)
                    }
            }
        }
    }

    val activeImported = importedFonts.firstOrNull { it.id == selectedImportedFontId }
    val activeLabel = activeImported?.displayName
        ?: fontManager?.getImportedFontDisplayName(selectedImportedFontId)
        ?: selectedFontFamily.displayName

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                width = 1.dp,
                color = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = true }
                    .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.TextFields,
                        contentDescription = stringResource(R.string.typeset_font_select),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = activeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .widthIn(min = 210.dp)
                .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.50f, minDp = 160, maxDp = 360))
        ) {
            CustomFontFamily.entries.forEach { family ->
                val isSelected = selectedImportedFontId == null && family == selectedFontFamily
                val previewComposeFamily = remember(family, fontManager) {
                    fontManager?.getTypefaceForFamily(family)
                        ?.let { ComposeFontFamily(it) }
                        ?: ComposeFontFamily.Default
                }
                DropdownMenuItem(
                    leadingIcon = {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Aa",
                                    fontFamily = previewComposeFamily,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    text = {
                        Text(
                            text = family.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onFontSelected(family, null)
                    }
                )
            }

            if (importedFonts.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                importedFonts.forEach { imported ->
                    val isSelected = selectedImportedFontId == imported.id
                    val previewComposeFamily = remember(imported.id, imported.filePath, fontManager) {
                        fontManager?.getTypefaceForImportedFont(imported.id)
                            ?.let { ComposeFontFamily(it) }
                            ?: ComposeFontFamily.Default
                    }
                    DropdownMenuItem(
                        leadingIcon = {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Aa",
                                        fontFamily = previewComposeFamily,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        text = {
                            Text(
                                text = imported.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else null,
                        onClick = {
                            expanded = false
                            onFontSelected(CustomFontFamily.SYSTEM_DEFAULT, imported.id)
                        }
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.font_import_action),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                onClick = {
                    expanded = false
                    fontPickerLauncher.launch(arrayOf("*/*"))
                }
            )
        }
    }
}

@Composable
internal fun FontStyleTogglePill(
    fontStyle: CustomFontStyle,
    onStyleChanged: (CustomFontStyle) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(2.dp)
        ) {
            val isBold = fontStyle.isBold
            val isItalic = fontStyle.isItalic

            IconButton(
                onClick = { onStyleChanged(fontStyle.withBold(!isBold)) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FormatBold,
                    contentDescription = stringResource(R.string.typeset_style_bold),
                    tint = if (isBold) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = { onStyleChanged(fontStyle.withItalic(!isItalic)) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FormatItalic,
                    contentDescription = stringResource(R.string.typeset_style_italic),
                    tint = if (isItalic) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun TextCaseTogglePill(
    isUppercase: Boolean,
    isLowercase: Boolean,
    enabled: Boolean,
    onUppercase: () -> Unit,
    onLowercase: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(2.dp)
        ) {
            TextCaseButton(
                label = "AA",
                description = stringResource(R.string.typeset_case_uppercase),
                selected = isUppercase,
                enabled = enabled,
                onClick = onUppercase
            )
            TextCaseButton(
                label = "aa",
                description = stringResource(R.string.typeset_case_lowercase),
                selected = isLowercase,
                enabled = enabled,
                onClick = onLowercase
            )
        }
    }
}

@Composable
private fun TextCaseButton(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(32.dp)
            .semantics { contentDescription = description }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp,
            maxLines = 1,
            softWrap = false,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
internal fun TextAlignmentTogglePill(
    alignment: TextAlignment,
    onAlignmentChanged: (TextAlignment) -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    cornerRadius: Dp = 12.dp
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(2.dp)
        ) {
            IconButton(
                onClick = { onAlignmentChanged(TextAlignment.LEFT) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.FormatAlignLeft,
                    contentDescription = stringResource(R.string.typeset_align_left),
                    tint = if (alignment == TextAlignment.LEFT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { onAlignmentChanged(TextAlignment.CENTER) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FormatAlignCenter,
                    contentDescription = stringResource(R.string.typeset_align_center),
                    tint = if (alignment == TextAlignment.CENTER || alignment == TextAlignment.AUTO) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { onAlignmentChanged(TextAlignment.RIGHT) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.FormatAlignRight,
                    contentDescription = stringResource(R.string.typeset_align_right),
                    tint = if (alignment == TextAlignment.RIGHT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { onAlignmentChanged(TextAlignment.JUSTIFY) },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FormatAlignJustify,
                    contentDescription = stringResource(R.string.typeset_align_justify),
                    tint = if (alignment == TextAlignment.JUSTIFY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun TypesetInspectorTabBar(
    selectedTab: TypesetInspectorTab,
    onSelectTab: (TypesetInspectorTab) -> Unit
) {
    val tabs = listOf(
        TypesetInspectorTab.TEXT to R.string.typeset_tab_text,
        TypesetInspectorTab.STYLE to R.string.typeset_tab_style,
        TypesetInspectorTab.SPACING to R.string.typeset_tab_spacing,
        TypesetInspectorTab.EFFECTS to R.string.typeset_tab_effects
    )
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { (tab, labelRes) ->
                val isSelected = selectedTab == tab
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun HyphenWrapTogglePill(
    isEnabled: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val desc = stringResource(
        if (enabled) R.string.typeset_hyphen_wrap_desc else R.string.typeset_hyphen_wrap_vertical_hint
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = when {
            !enabled -> MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
            isEnabled -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            else -> MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = 1.dp,
            color = when {
                !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                isEnabled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(12.dp))
                .toggleable(
                    value = isEnabled,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { onToggle() }
                )
                .semantics { contentDescription = desc }
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.WrapText,
                contentDescription = null,
                tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                    isEnabled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = stringResource(R.string.typeset_hyphen_wrap_short),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                color = when {
                    !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    isEnabled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
internal fun TypographySliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    isCustomized: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onReset: () -> Unit,
    trailingContent: (@Composable () -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (trailingContent != null) {
                    trailingContent()
                }

                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isCustomized && enabled) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        isCustomized -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false
                )

                if (isCustomized && enabled) {
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.typeset_reset_default_value),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        )
    }
}

@Composable
private fun OutlineTogglePill(
    isEnabled: Boolean,
    effectiveOutlineColor: Int,
    hasCustomColor: Boolean,
    onToggle: () -> Unit,
    onPickColor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val actionDescription = stringResource(
        if (isEnabled) R.string.typeset_outline_disable else R.string.typeset_outline_enable
    )
    val pickColorDescription = stringResource(R.string.typeset_outline_color_select)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isEnabled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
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
                    .toggleable(
                        value = isEnabled,
                        role = Role.Switch,
                        onValueChange = { onToggle() }
                    )
                    .semantics { contentDescription = actionDescription }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = if (isEnabled) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.typeset_outline_short),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            VerticalDivider(
                modifier = Modifier.height(18.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onPickColor)
                    .semantics { contentDescription = pickColorDescription }
            ) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .background(
                            color = Color(effectiveOutlineColor).copy(alpha = if (isEnabled) 1f else 0.45f),
                            shape = CircleShape
                        )
                        .border(
                            width = if (hasCustomColor && isEnabled) 1.5.dp else 1.dp,
                            color = if (hasCustomColor && isEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape
                        )
                )
            }
        }
    }
}

@Composable
private fun InpaintModeBottomPanel(
    operation: InpaintOperation,
    canUseAiClean: Boolean,
    canUseRestore: Boolean,
    isEraser: Boolean,
    brushRadiusPx: Float,
    minBrushRadius: Float,
    maxBrushRadius: Float,
    textOverlayMode: InpaintTextOverlayMode,
    hasStagedPaintStrokes: Boolean,
    hasAnyStagedStrokes: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isApplying: Boolean,
    errorMessage: String?,
    onSelectOperation: (InpaintOperation) -> Unit,
    onToggleEraser: (Boolean) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onCycleTextOverlay: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearStaged: () -> Unit,
    onApply: () -> Unit,
    onDoneMode: () -> Unit
) {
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
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Row 1: Operation mode (AI Clean / Restore), Brush/Eraser toggle, and Text Overlay cycle
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackInpaintRow1 = maxWidth < 340.dp

                val operationSwitcher: @Composable (Modifier) -> Unit = { switcherMod ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = switcherMod
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val isClean = operation == InpaintOperation.AI_CLEAN
                            Surface(
                                onClick = { if (canUseAiClean && !isApplying) onSelectOperation(InpaintOperation.AI_CLEAN) },
                                enabled = canUseAiClean && !isApplying,
                                shape = RoundedCornerShape(10.dp),
                                color = if (isClean) MaterialTheme.colorScheme.errorContainer else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = null,
                                        tint = when {
                                            !canUseAiClean -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            isClean -> MaterialTheme.colorScheme.onErrorContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.typeset_inpaint_tool_clean),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isClean) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        color = when {
                                            !canUseAiClean -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            isClean -> MaterialTheme.colorScheme.onErrorContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }

                            if (canUseRestore) {
                                val isRestore = operation == InpaintOperation.RESTORE_ORIGINAL
                                Surface(
                                    onClick = { if (!isApplying) onSelectOperation(InpaintOperation.RESTORE_ORIGINAL) },
                                    enabled = !isApplying,
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isRestore) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Restore,
                                            contentDescription = null,
                                            tint = if (isRestore) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.typeset_inpaint_tool_restore),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (isRestore) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isRestore) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val eraserTogglePill: @Composable (Modifier) -> Unit = { pillMod ->
                    Surface(
                        onClick = { if (!isApplying) onToggleEraser(!isEraser) },
                        enabled = !isApplying,
                        shape = RoundedCornerShape(12.dp),
                        color = if (isEraser) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isEraser) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = pillMod
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (isEraser) Icons.Default.AutoFixOff else Icons.Default.Brush,
                                contentDescription = stringResource(R.string.typeset_inpaint_tool_eraser),
                                tint = if (isEraser) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(if (isEraser) R.string.typeset_inpaint_tool_eraser else R.string.typeset_inpaint_tool_brush),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isEraser) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val overlayCyclePill: @Composable (Modifier) -> Unit = { pillMod ->
                    Surface(
                        onClick = onCycleTextOverlay,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = pillMod
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = when (textOverlayMode) {
                                    InpaintTextOverlayMode.HIDDEN -> Icons.Default.LayersClear
                                    InpaintTextOverlayMode.DIMMED -> Icons.Default.Opacity
                                    InpaintTextOverlayMode.FULL -> Icons.Default.TextFields
                                },
                                contentDescription = stringResource(R.string.typeset_inpaint_text_overlay),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(
                                    when (textOverlayMode) {
                                        InpaintTextOverlayMode.DIMMED -> R.string.typeset_inpaint_text_dim
                                        InpaintTextOverlayMode.HIDDEN -> R.string.typeset_inpaint_text_hide
                                        InpaintTextOverlayMode.FULL -> R.string.typeset_inpaint_text_show
                                    }
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (stackInpaintRow1) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        operationSwitcher(Modifier.fillMaxWidth())
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            eraserTogglePill(Modifier.weight(1f))
                            overlayCyclePill(Modifier.weight(1f))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        operationSwitcher(Modifier.weight(1f))
                        eraserTogglePill(Modifier)
                        overlayCyclePill(Modifier)
                    }
                }
            }

            // Row 2: Brush Size Slider + Visual Preview Dot
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val radiusSpan = (maxBrushRadius - minBrushRadius).coerceAtLeast(1f)
                val clampedRadius = brushRadiusPx.coerceIn(minBrushRadius, maxBrushRadius)
                val sliderProgress = sqrt(((clampedRadius - minBrushRadius) / radiusSpan).coerceIn(0f, 1f))
                val previewDp = (sliderProgress * 18f + 6f).dp
                val previewTint = when {
                    isEraser -> MaterialTheme.colorScheme.secondary
                    operation == InpaintOperation.AI_CLEAN -> Color(0xFFE53935)
                    else -> Color(0xFF00ACC1)
                }
                Box(
                    modifier = Modifier.size(26.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(previewDp)
                            .background(previewTint.copy(alpha = 0.75f), CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    )
                }

                Slider(
                    value = sliderProgress,
                    onValueChange = { t ->
                        val nextRadius = minBrushRadius + radiusSpan * (t * t)
                        onBrushRadiusChange(nextRadius.coerceIn(minBrushRadius, maxBrushRadius))
                    },
                    valueRange = 0f..1f,
                    enabled = !isApplying,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "${(brushRadiusPx * 2f).roundToInt()} px",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 48.dp)
                )
            }

            // Row 3: Undo, Redo, Clear, Done & Primary Apply CTA
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wrapActionRow = maxWidth < 330.dp

                val historyToolsRow: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onUndo,
                            enabled = canUndo,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.typeset_inpaint_undo)
                            )
                        }
                        IconButton(
                            onClick = onRedo,
                            enabled = canRedo,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.typeset_inpaint_redo)
                            )
                        }
                        TextButton(
                            onClick = onClearStaged,
                            enabled = hasAnyStagedStrokes && !isApplying,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.typeset_inpaint_clear),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }
                }

                val applyActionsRow: @Composable (Boolean) -> Unit = { fillWidth ->
                    Row(
                        modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDoneMode,
                            enabled = !isApplying,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = if (fillWidth) Modifier.weight(1f) else Modifier
                        ) {
                            Text(
                                text = stringResource(R.string.typeset_inpaint_done),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val canApply = hasStagedPaintStrokes && !isApplying &&
                            (operation != InpaintOperation.AI_CLEAN || canUseAiClean)
                        Button(
                            onClick = onApply,
                            enabled = canApply,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = if (fillWidth) Modifier.weight(1.3f) else Modifier
                        ) {
                            if (isApplying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(
                                    if (operation == InpaintOperation.AI_CLEAN) R.string.typeset_inpaint_apply_clean
                                    else R.string.typeset_inpaint_apply_restore
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (wrapActionRow) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        historyToolsRow()
                        applyActionsRow(true)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        historyToolsRow()
                        applyActionsRow(false)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorToolStrip(
    isAddBoxMode: Boolean,
    canEnterInpaintMode: Boolean,
    hasSelection: Boolean,
    enabled: Boolean,
    onToggleAddBox: () -> Unit,
    onEnterInpaint: () -> Unit,
    onOpenPresets: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EditorToolPill(
                        icon = if (isAddBoxMode) Icons.Default.Check else Icons.Default.AddBox,
                        label = stringResource(R.string.typeset_tool_add_box_short),
                        selected = isAddBoxMode,
                        enabled = enabled,
                        onClick = onToggleAddBox
                    )

                    if (canEnterInpaintMode) {
                        EditorToolPill(
                            icon = Icons.Default.Brush,
                            label = stringResource(R.string.typeset_tool_inpaint_short),
                            selected = false,
                            enabled = enabled,
                            onClick = onEnterInpaint
                        )
                    }

                    EditorToolPill(
                        icon = Icons.Default.Style,
                        label = stringResource(R.string.typeset_tool_presets_short),
                        selected = false,
                        enabled = enabled,
                        onClick = onOpenPresets
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                AnimatedVisibility(
                    visible = hasSelection,
                    enter = fadeIn() + scaleIn(initialScale = 0.92f),
                    exit = fadeOut() + scaleOut(targetScale = 0.92f)
                ) {
                    Surface(
                        onClick = onDeleteSelected,
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun EditorToolPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
