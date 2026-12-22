package com.yuu18id.mangatranslator.ui.translate

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight
import com.yuu18id.mangatranslator.ui.theme.adjustViewportTransformForResize
import com.yuu18id.mangatranslator.ui.theme.computeViewportDoubleTapTransform
import com.yuu18id.mangatranslator.ui.theme.computeViewportPinchTransform
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslateScreen(
    imageUri: String? = null,
    viewModel: TranslateViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val progressState by viewModel.progressState.collectAsStateWithLifecycle()
    var lastLoadedImageUri by rememberSaveable { mutableStateOf<String?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showFullRescanDialog by remember { mutableStateOf(false) }

    if (showFullRescanDialog) {
        AlertDialog(
            onDismissRequest = { showFullRescanDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.DocumentScanner,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.translate_full_rescan_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.translate_full_rescan_dialog_msg),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (uiState.canFastRetranslate) {
                        Text(
                            text = stringResource(R.string.translate_full_rescan_dialog_tip),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showFullRescanDialog = false
                        viewModel.startTranslation()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.translate_full_rescan_confirm_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { showFullRescanDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    LaunchedEffect(imageUri) {
        if (!imageUri.isNullOrBlank()) {
            val alreadyLoaded = lastLoadedImageUri == imageUri && uiState.originalImage != null
            if (!alreadyLoaded) {
                lastLoadedImageUri = imageUri
                viewModel.setImageUri(android.net.Uri.parse(imageUri))
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val paneMode = resolveWorkspacePaneMode(
            widthDp = maxWidth.value.roundToInt(),
            heightDp = maxHeight.value.roundToInt()
        )
        val isShortStacked = paneMode == WorkspacePaneMode.STACKED && maxHeight < 620.dp
        val stackedControlsMaxHeight = (maxHeight * 0.52f).coerceAtLeast(180.dp)

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = if (uiState.translatedImage != null) {
                                stringResource(R.string.translate_edit_title)
                            } else {
                                stringResource(R.string.translate_title)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back)
                            )
                        }
                    },
                    actions = {
                        if (!progressState.isTranslating &&
                            (uiState.translatedImage != null || uiState.canFastRetranslate)
                        ) {
                            Box {
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = stringResource(R.string.translate_full_rescan)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.translate_full_rescan_menu)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.DocumentScanner,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showFullRescanDialog = true
                                        }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        ) { paddingValues ->
            val controlsContent: @Composable () -> Unit = {
                LanguageEngineSelectorBar(
                    targetLang = uiState.targetLang,
                    translatorType = uiState.translatorType,
                    isTranslating = progressState.isTranslating,
                    isReviewModeEnabled = uiState.isReviewModeEnabled,
                    showReviewToggle = uiState.translatedImage == null && !uiState.canFastRetranslate,
                    onTargetLangChanged = viewModel::setTargetLang,
                    onTranslatorTypeChanged = viewModel::setTranslatorType,
                    onToggleReviewMode = viewModel::toggleReviewMode
                )

                if (progressState.isTranslating) {
                    TranslationProgressCard(
                        stage = progressState.currentStage,
                        progress = progressState.progress,
                        message = progressState.stageMessage
                    )
                } else if (uiState.error != null) {
                    TranslationErrorBanner(
                        errorMessage = uiState.error!!,
                        showCheckpointHint = uiState.hasRetryCheckpoint,
                        onDismiss = viewModel::clearError
                    )
                }

                TranslateActionButtons(
                    isTranslating = progressState.isTranslating,
                    isReviewModeEnabled = uiState.isReviewModeEnabled,
                    hasOriginal = uiState.originalImage != null,
                    hasTranslated = uiState.translatedImage != null,
                    canFastRetranslate = uiState.canFastRetranslate,
                    onCancel = viewModel::cancelTranslation,
                    onTranslate = viewModel::startTranslation,
                    onFastRetranslate = { viewModel.retranslateTextOnly() },
                    onOpenRenderEditor = viewModel::openRenderEditor
                )
            }

            if (paneMode == WorkspacePaneMode.SIDE_BY_SIDE) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TranslateImageViewer(
                        originalImage = uiState.originalImage,
                        translatedImage = uiState.translatedImage,
                        showOriginal = uiState.showOriginal,
                        onToggleOriginal = viewModel::toggleShowOriginal,
                        modifier = Modifier
                            .weight(1.15f)
                            .fillMaxHeight()
                    )

                    Column(
                        modifier = Modifier
                            .weight(0.85f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        controlsContent()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TranslateImageViewer(
                        originalImage = uiState.originalImage,
                        translatedImage = uiState.translatedImage,
                        showOriginal = uiState.showOriginal,
                        onToggleOriginal = viewModel::toggleShowOriginal,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isShortStacked) {
                                    Modifier
                                        .heightIn(max = stackedControlsMaxHeight)
                                        .verticalScroll(rememberScrollState())
                                } else {
                                    Modifier
                                }
                            ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        controlsContent()
                    }
                }
            }
        }

        // Detection Review and Manipulation Editor (Fullscreen overlay in the Activity window)
        if (uiState.isShowingDetectionEditor && uiState.originalImage != null) {
            com.yuu18id.mangatranslator.ui.translate.editor.DetectionEditorDialog(
                imageBitmap = uiState.originalImage!!,
                initialDetections = uiState.pendingDetections,
                onDismiss = viewModel::dismissDetectionEditor,
                onConfirmDetections = { curatedBoxes ->
                    viewModel.applyEditedDetectionsAndTranslate(curatedBoxes)
                }
            )
        }

        // Render / Typesetting Review and Manipulation Editor (Fullscreen overlay in the Activity window)
        val editorBaseImage = uiState.inpaintedImage ?: uiState.translatedImage ?: uiState.originalImage
        if (uiState.isShowingRenderEditor && editorBaseImage != null) {
            com.yuu18id.mangatranslator.ui.translate.editor.RenderEditorDialog(
                originalBitmap = uiState.originalImage,
                inpaintedBitmap = editorBaseImage,
                canRunAiInpaint = uiState.inpaintedImage != null &&
                    (uiState.inpaintedImage !== uiState.translatedImage || uiState.currentTextBlocks.isEmpty()),
                initialBlocks = uiState.currentTextBlocks,
                onDismiss = viewModel::dismissRenderEditor,
                onApplyAiInpaint = viewModel::cleanInpaintRegion,
                onConfirmBlocks = { updatedBlocks, updatedInpaintedBitmap ->
                    viewModel.applyEditedRender(updatedBlocks, updatedInpaintedBitmap)
                }
            )
        }
    }
}

@Composable
fun TranslateImageViewer(
    originalImage: ImageBitmap?,
    translatedImage: ImageBitmap?,
    showOriginal: Boolean,
    onToggleOriginal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val imageBitmap = if (showOriginal) originalImage else (translatedImage ?: originalImage)
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(originalImage) {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    val latestImageBitmap by rememberUpdatedState(imageBitmap)
    val latestScale by rememberUpdatedState(scale)
    val latestOffsetX by rememberUpdatedState(offsetX)
    val latestOffsetY by rememberUpdatedState(offsetY)
    val latestContainerSize by rememberUpdatedState(containerSize)

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .onSizeChanged { newSize ->
                val prevSize = containerSize
                if (prevSize != newSize) {
                    val activeImg = latestImageBitmap
                    if (activeImg != null &&
                        prevSize.width > 0 && prevSize.height > 0 &&
                        newSize.width > 0 && newSize.height > 0 &&
                        latestScale > 1.01f
                    ) {
                        val (adjScale, adjX, adjY) = adjustViewportTransformForResize(
                            currentScale = latestScale,
                            currentOffsetX = latestOffsetX,
                            currentOffsetY = latestOffsetY,
                            oldW = prevSize.width.toFloat(),
                            oldH = prevSize.height.toFloat(),
                            newW = newSize.width.toFloat(),
                            newH = newSize.height.toFloat(),
                            imageW = activeImg.width.toFloat(),
                            imageH = activeImg.height.toFloat()
                        )
                        scale = adjScale
                        offsetX = adjX
                        offsetY = adjY
                    }
                    containerSize = newSize
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        val activeImg = latestImageBitmap ?: return@detectTapGestures
                        val cSize = latestContainerSize
                        val (nextScale, nextX, nextY) = computeViewportDoubleTapTransform(
                            currentScale = latestScale,
                            tapPosition = tapOffset,
                            containerW = cSize.width.toFloat(),
                            containerH = cSize.height.toFloat(),
                            imageW = activeImg.width.toFloat(),
                            imageH = activeImg.height.toFloat()
                        )
                        scale = nextScale
                        offsetX = nextX
                        offsetY = nextY
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var isPinchActive = false
                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        val activeImg = latestImageBitmap
                        if (!canceled && activeImg != null) {
                            val pressedCount = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (!isPinchActive && (pressedCount > 1 || abs(zoomChange - 1f) > 0.01f)) {
                                isPinchActive = true
                            }

                            val currentScale = latestScale
                            if (pressedCount > 1 || isPinchActive || currentScale > 1.01f) {
                                val cSize = latestContainerSize
                                val (nextScale, nextX, nextY) = computeViewportPinchTransform(
                                    currentScale = currentScale,
                                    currentOffsetX = latestOffsetX,
                                    currentOffsetY = latestOffsetY,
                                    zoomChange = zoomChange,
                                    panChange = panChange,
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    containerW = cSize.width.toFloat(),
                                    containerH = cSize.height.toFloat(),
                                    imageW = activeImg.width.toFloat(),
                                    imageH = activeImg.height.toFloat()
                                )
                                scale = nextScale
                                offsetX = nextX
                                offsetY = nextY
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 1.dp
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Translation Image",
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY
                        ),
                    contentScale = ContentScale.Fit
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    Text(
                        text = stringResource(R.string.translate_no_image),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Quick Comparison Pill (when translation result is ready)
            if (translatedImage != null && originalImage != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = showOriginal,
                            onClick = { if (!showOriginal) onToggleOriginal() },
                            label = { Text(stringResource(R.string.translate_toggle_original), style = MaterialTheme.typography.labelSmall) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.height(30.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        FilterChip(
                            selected = !showOriginal,
                            onClick = { if (showOriginal) onToggleOriginal() },
                            label = { Text(stringResource(R.string.translate_toggle_translated), style = MaterialTheme.typography.labelSmall) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.height(30.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageEngineSelectorBar(
    targetLang: Language,
    translatorType: TranslatorType,
    isTranslating: Boolean,
    isReviewModeEnabled: Boolean = false,
    showReviewToggle: Boolean = true,
    onTargetLangChanged: (Language) -> Unit,
    onTranslatorTypeChanged: (TranslatorType) -> Unit,
    onToggleReviewMode: () -> Unit = {}
) {
    var showTargetLangSheet by remember { mutableStateOf(false) }
    var showEngineSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Language & Engine Selection Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                val stackPills = maxWidth < 270.dp

                val targetLangPill: @Composable (Modifier) -> Unit = { pillModifier ->
                    Surface(
                        onClick = { if (!isTranslating) showTargetLangSheet = true },
                        enabled = !isTranslating,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = pillModifier
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.translate_target_lang),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = targetLang.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val enginePill: @Composable (Modifier) -> Unit = { pillModifier ->
                    Surface(
                        onClick = { if (!isTranslating) showEngineSheet = true },
                        enabled = !isTranslating,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = pillModifier
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.translate_engine),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = translatorType.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (stackPills) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        targetLangPill(Modifier.fillMaxWidth())
                        enginePill(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        targetLangPill(Modifier.weight(1f))
                        enginePill(Modifier.weight(1f))
                    }
                }
            }
        }

        // 2. Review Detection Toggle (shown when translating a new image)
        if (showReviewToggle) {
            Surface(
                onClick = onToggleReviewMode,
                enabled = !isTranslating,
                shape = RoundedCornerShape(12.dp),
                color = if (isReviewModeEnabled) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    1.dp,
                    if (isReviewModeEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (isReviewModeEnabled) Icons.Default.HighlightAlt else Icons.Default.CropFree,
                            contentDescription = null,
                            tint = if (isReviewModeEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.translate_review_mode),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isReviewModeEnabled) FontWeight.Bold else FontWeight.Medium,
                            color = if (isReviewModeEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Switch(
                        checked = isReviewModeEnabled,
                        onCheckedChange = { onToggleReviewMode() },
                        enabled = !isTranslating,
                        modifier = Modifier.scale(0.85f)
                    )
                }
            }
        }
    }

    // Modal Bottom Sheet: Target Language Selection
    if (showTargetLangSheet) {
        LanguageSelectionSheet(
            title = stringResource(R.string.translate_select_target),
            languages = Language.entries,
            selectedLanguage = targetLang,
            onSelect = {
                onTargetLangChanged(it)
                showTargetLangSheet = false
            },
            onDismiss = { showTargetLangSheet = false }
        )
    }

    // Modal Bottom Sheet: Translation Engine Selection
    if (showEngineSheet) {
        EngineSelectionSheet(
            selectedEngine = translatorType,
            engines = TranslatorType.entries,
            onSelect = {
                onTranslatorTypeChanged(it)
                showEngineSheet = false
            },
            onDismiss = { showEngineSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSelectionSheet(
    title: String,
    languages: List<Language>,
    selectedLanguage: Language,
    onSelect: (Language) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredLanguages = remember(searchQuery, languages) {
        if (searchQuery.isBlank()) languages
        else languages.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
            it.nativeName.contains(searchQuery, ignoreCase = true) ||
            it.code.contains(searchQuery, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.translate_search_language)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.45f, minDp = 120, maxDp = 360)),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredLanguages) { lang ->
                    val isSelected = lang == selectedLanguage
                    Surface(
                        onClick = { onSelect(lang) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = lang.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.nativeName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineSelectionSheet(
    selectedEngine: TranslatorType,
    engines: List<TranslatorType>,
    onSelect: (TranslatorType) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.translate_select_engine),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            val displayEngines = remember(engines) { engines.filter { it != TranslatorType.NONE && it.isSupported } }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.55f, minDp = 140, maxDp = 420))
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                displayEngines.forEach { engine ->
                    val isSelected = engine == selectedEngine
                    Surface(
                        onClick = { onSelect(engine) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = engine.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (engine.requiresApiKey) stringResource(R.string.translate_engine_requires_key) else stringResource(R.string.translate_engine_free),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TranslationProgressCard(
    stage: PipelineStage,
    progress: Float,
    message: String
) {
    val stageTitle = when (stage) {
        PipelineStage.DETECTION -> stringResource(R.string.translate_stage_detection)
        PipelineStage.OCR, PipelineStage.TEXTLINE_MERGE -> stringResource(R.string.translate_stage_ocr)
        PipelineStage.TRANSLATION -> stringResource(R.string.translate_stage_translation)
        PipelineStage.MASK_REFINEMENT, PipelineStage.INPAINTING -> stringResource(R.string.translate_stage_inpainting)
        PipelineStage.RENDERING -> stringResource(R.string.translate_stage_rendering)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stageTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
fun TranslationErrorBanner(
    errorMessage: String,
    showCheckpointHint: Boolean,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (showCheckpointHint) {
                    Text(
                        text = stringResource(R.string.translate_retry_checkpoint_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun TranslateActionButtons(
    isTranslating: Boolean,
    isReviewModeEnabled: Boolean,
    hasOriginal: Boolean,
    hasTranslated: Boolean,
    canFastRetranslate: Boolean,
    onCancel: () -> Unit,
    onTranslate: () -> Unit,
    onFastRetranslate: () -> Unit,
    onOpenRenderEditor: () -> Unit
) {
    if (isTranslating) {
        Button(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
        ) {
            Icon(Icons.Default.Close, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.action_cancel), fontWeight = FontWeight.Bold)
        }
    } else {
        if (!hasTranslated) {
            if (canFastRetranslate) {
                Button(
                    onClick = onFastRetranslate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    enabled = hasOriginal
                ) {
                    Icon(
                        imageVector = Icons.Default.Autorenew,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.translate_retry_translation),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Button(
                    onClick = onTranslate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    enabled = hasOriginal
                ) {
                    Icon(
                        imageVector = if (isReviewModeEnabled) Icons.Default.SelectAll else Icons.Default.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isReviewModeEnabled) stringResource(R.string.translate_action_review_btn) else stringResource(R.string.translate_action_btn),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            // Post-translation Action Bar: Re-translate Text (Primary) & Edit Text & Bubbles (Secondary)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackActionButtons = maxWidth < 290.dp

                val retranslateButton: @Composable (Modifier) -> Unit = { btnMod ->
                    Button(
                        onClick = {
                            if (canFastRetranslate) {
                                onFastRetranslate()
                            } else {
                                onTranslate()
                            }
                        },
                        modifier = btnMod.height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Autorenew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.translate_retranslate_text),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val editTypesetButton: @Composable (Modifier) -> Unit = { btnMod ->
                    FilledTonalButton(
                        onClick = onOpenRenderEditor,
                        modifier = btnMod.height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.EditNote,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.translate_edit_typeset),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (stackActionButtons) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        retranslateButton(Modifier.fillMaxWidth())
                        editTypesetButton(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        retranslateButton(Modifier.weight(1.2f))
                        editTypesetButton(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
