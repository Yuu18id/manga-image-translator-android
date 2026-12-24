package com.yuu18id.mangatranslator.ui.translate

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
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
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.adjustViewportTransformForResize
import com.yuu18id.mangatranslator.ui.theme.computeViewportDoubleTapTransform
import com.yuu18id.mangatranslator.ui.theme.detectViewportPinchPanGestures
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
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
                detectViewportPinchPanGestures(
                    scaleProvider = { latestScale },
                    offsetXProvider = { latestOffsetX },
                    offsetYProvider = { latestOffsetY },
                    containerSizeProvider = { latestContainerSize },
                    imageSizeProvider = {
                        latestImageBitmap?.let { Size(it.width.toFloat(), it.height.toFloat()) }
                    },
                    onTransformChange = { nextScale, nextX, nextY ->
                        scale = nextScale
                        offsetX = nextX
                        offsetY = nextY
                    }
                )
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
