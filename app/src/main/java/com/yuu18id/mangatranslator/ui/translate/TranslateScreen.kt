package com.yuu18id.mangatranslator.ui.translate

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.gallery.CollectMediaExportEvents
import com.yuu18id.mangatranslator.ui.gallery.rememberMediaExportLaunchers
import com.yuu18id.mangatranslator.ui.theme.DevicePosture
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.adjustViewportTransformForResize
import com.yuu18id.mangatranslator.ui.theme.computeViewportDoubleTapTransform
import com.yuu18id.mangatranslator.ui.theme.detectViewportPinchPanGestures
import com.yuu18id.mangatranslator.ui.theme.rememberDevicePosture
import com.yuu18id.mangatranslator.ui.theme.resolveStackedPanelMaxHeightDp
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslateScreen(
    imageUri: String? = null,
    viewModel: TranslateViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {},
    onNavigateToSettings: (TranslatorType?) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val progressState by viewModel.progressState.collectAsStateWithLifecycle()
    val isExporting by viewModel.isExporting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val exportLaunchers = rememberMediaExportLaunchers(
        onWriteConsentResult = viewModel::onWriteConsentResult
    )

    CollectMediaExportEvents(
        exportEvents = viewModel.exportEvents,
        exportLaunchers = exportLaunchers,
        snackbarHostState = snackbarHostState
    )

    var lastLoadedImageUri by rememberSaveable { mutableStateOf<String?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showFullRescanDialog by remember { mutableStateOf(false) }

    val nextImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { pickedUri: Uri? ->
        if (pickedUri != null) {
            lastLoadedImageUri = pickedUri.toString()
            viewModel.setImageUri(pickedUri)
        }
    }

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
                viewModel.setImageUri(Uri.parse(imageUri))
            }
        }
    }

    val devicePosture = rememberDevicePosture()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val isCompactTopBar = widthDp < 360
        val paneMode = resolveWorkspacePaneMode(
            widthDp = widthDp,
            heightDp = heightDp,
            isTabletopPosture = devicePosture is DevicePosture.Tabletop
        )
        val isShortStacked = paneMode == WorkspacePaneMode.STACKED && maxHeight < 620.dp
        val stackedControlsMaxHeight = resolveStackedPanelMaxHeightDp(
            containerHeightDp = heightDp,
            fraction = 0.48f,
            minDp = 110,
            maxDp = 320
        ).dp

        val triggerShare: () -> Unit = {
            coroutineScope.launch {
                val file = viewModel.prepareShareableTranslatedFile() ?: return@launch
                runCatching {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.provider",
                        file
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/*"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = android.content.ClipData.newRawUri(null, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(
                        Intent.createChooser(intent, context.getString(R.string.action_share))
                    )
                }
            }
        }
        val triggerPickAnother: () -> Unit = {
            nextImagePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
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
                        if (!progressState.isTranslating && uiState.translatedImage != null) {
                            // Direct Save to Device
                            IconButton(
                                onClick = {
                                    if (!isExporting) {
                                        exportLaunchers.runWithReadPermission {
                                            viewModel.saveTranslatedImage()
                                        }
                                    }
                                },
                                enabled = !isExporting
                            ) {
                                if (isExporting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = stringResource(R.string.action_save_to_gallery)
                                    )
                                }
                            }

                            if (!isCompactTopBar) {
                                // Direct Share
                                IconButton(onClick = triggerShare) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = stringResource(R.string.action_share)
                                    )
                                }
                            }
                        }

                        if (!progressState.isTranslating && !isCompactTopBar) {
                            IconButton(onClick = triggerPickAnother) {
                                Icon(
                                    imageVector = Icons.Default.AddPhotoAlternate,
                                    contentDescription = stringResource(R.string.translate_pick_another_image)
                                )
                            }
                        }

                        val hasOverflowActions = !progressState.isTranslating &&
                            (isCompactTopBar || uiState.translatedImage != null || uiState.canFastRetranslate)
                        if (hasOverflowActions) {
                            Box {
                                IconButton(onClick = { showOverflowMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = stringResource(R.string.gallery_item_more_desc)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    if (isCompactTopBar && uiState.translatedImage != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_share)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.Share, contentDescription = null)
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                triggerShare()
                                            }
                                        )
                                    }
                                    if (isCompactTopBar) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.translate_pick_another_image)) },
                                            leadingIcon = {
                                                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                triggerPickAnother()
                                            }
                                        )
                                    }
                                    if (uiState.translatedImage != null || uiState.canFastRetranslate) {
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
                    providerStatuses = uiState.providerStatuses,
                    onTargetLangChanged = viewModel::setTargetLang,
                    onTranslatorTypeChanged = viewModel::setTranslatorType,
                    onConfigureApiKey = { provider -> onNavigateToSettings(provider) },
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
                        activeProvider = uiState.translatorType,
                        onConfigureApiKey = if (uiState.translatorType.requiresApiKey) {
                            { onNavigateToSettings(uiState.translatorType) }
                        } else null,
                        onUseFreeGoogle = { viewModel.switchToGoogleAndRetry() },
                        onDismiss = viewModel::clearError
                    )
                }

                TranslateActionButtons(
                    isTranslating = progressState.isTranslating,
                    isReviewModeEnabled = uiState.isReviewModeEnabled,
                    hasOriginal = uiState.originalImage != null,
                    hasTranslated = uiState.translatedImage != null,
                    canFastRetranslate = uiState.canFastRetranslate,
                    hasPendingSelectionChange = uiState.hasPendingSelectionChange,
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
            } else if (paneMode == WorkspacePaneMode.TABLETOP) {
                val hingeGap = (devicePosture as? DevicePosture.Tabletop)?.hingeHeightDp?.coerceAtLeast(16.dp) ?: 20.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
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
                    Spacer(modifier = Modifier.height(hingeGap))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(max = 720.dp)
                            .fillMaxWidth()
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
                    contentDescription = stringResource(R.string.translate_image_desc),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        },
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
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(
                                    if (showOriginal) MaterialTheme.colorScheme.primary else Color.Transparent
                                )
                                .clickable { if (!showOriginal) onToggleOriginal() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.translate_toggle_original),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (showOriginal) FontWeight.Bold else FontWeight.Medium,
                                color = if (showOriginal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(
                                    if (!showOriginal) MaterialTheme.colorScheme.primary else Color.Transparent
                                )
                                .clickable { if (showOriginal) onToggleOriginal() }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.translate_toggle_translated),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (!showOriginal) FontWeight.Bold else FontWeight.Medium,
                                color = if (!showOriginal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}
