package com.yuu18id.mangatranslator.ui.batch

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.ui.theme.StatusSuccessGreen
import com.yuu18id.mangatranslator.domain.model.BatchFolderNoticeType
import com.yuu18id.mangatranslator.domain.model.BatchPageItem
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.ui.theme.resolveCenteredHorizontalPaddingDp
import com.yuu18id.mangatranslator.ui.translate.LanguageEngineSelectorBar
import com.yuu18id.mangatranslator.ui.translate.editor.DetectionEditorDialog
import com.yuu18id.mangatranslator.ui.translate.editor.RenderEditorDialog
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchScreen(
    viewModel: BatchViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit,
    onOpenChapterReader: (historyIds: List<Long>, initialPageIndex: Int, replaceWithGallery: Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val handleNavigateBack: () -> Unit = {
        viewModel.markCompletedSessionClosing()
        onNavigateBack()
    }

    val openReader: (Int) -> Unit = { initialPageIndex ->
        val completedIds = uiState.pages.mapNotNull { it.historyId }
        if (completedIds.isNotEmpty()) {
            val replaceWithGallery = uiState.isAllCompleted
            if (replaceWithGallery) {
                viewModel.markCompletedSessionClosing()
            }
            onOpenChapterReader(completedIds, initialPageIndex.coerceIn(0, completedIds.lastIndex), replaceWithGallery)
        }
    }

    BackHandler(onBack = handleNavigateBack)

    // Clear any scheduled completed session on re-entry (fast tap) OR once exit transition finishes.
    LaunchedEffect(Unit) {
        viewModel.consumePendingCompletedReset()
    }
    DisposableEffect(Unit) {
        onDispose {
            viewModel.consumePendingCompletedReset()
        }
    }

    val multiImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.addImages(uris)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            viewModel.addFolder(treeUri)
        }
    }

    var showClearDialog by remember { mutableStateOf(false) }
    var showRenameAlbumDialog by remember { mutableStateOf(false) }
    var albumNameInput by remember { mutableStateOf("") }
    var showSourcePickerSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.folderNotice) {
        val notice = uiState.folderNotice ?: return@LaunchedEffect
        val folderLabel = notice.folderName ?: context.getString(R.string.batch_source_folder_fallback_name)
        val message = when (notice.type) {
            BatchFolderNoticeType.ADDED_FROM_FOLDER -> context.resources.getQuantityString(R.plurals.batch_folder_added_msg, notice.count, notice.count, folderLabel)
            BatchFolderNoticeType.FOLDER_EMPTY -> context.getString(R.string.batch_folder_empty_msg)
            BatchFolderNoticeType.FOLDER_ALL_DUPLICATES -> context.getString(R.string.batch_folder_duplicates_msg)
            BatchFolderNoticeType.FOLDER_SCAN_FAILED -> context.getString(R.string.batch_folder_failed_msg)
        }
        viewModel.clearFolderNotice()
        snackbarHostState.showSnackbar(message)
    }

    val openUploadSourceChooser: () -> Unit = {
        if (!uiState.isScanningFolder && !uiState.isProcessing) {
            showSourcePickerSheet = true
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.batch_clear_dialog_title)) },
            text = { Text(stringResource(R.string.batch_clear_dialog_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAll()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_clear_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showRenameAlbumDialog) {
        AlertDialog(
            onDismissRequest = { showRenameAlbumDialog = false },
            icon = { Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.album_rename_edit)) },
            text = {
                OutlinedTextField(
                    value = albumNameInput,
                    onValueChange = { albumNameInput = it },
                    label = { Text(stringResource(R.string.album_name_label)) },
                    placeholder = { Text(stringResource(R.string.album_rename_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = albumNameInput.isNotBlank(),
                    onClick = {
                        viewModel.updateAlbumName(albumNameInput)
                        showRenameAlbumDialog = false
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameAlbumDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.batch_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = handleNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        if (uiState.pages.isNotEmpty() && !uiState.isProcessing && !uiState.isAllCompleted) {
                            IconButton(onClick = viewModel::sortByFileName) {
                                Icon(Icons.Default.SortByAlpha, contentDescription = stringResource(R.string.batch_sort_filename))
                            }
                            IconButton(onClick = { showClearDialog = true }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_clear_all))
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (uiState.pages.isNotEmpty()) {
                    BatchBottomActionBar(
                        isProcessing = uiState.isProcessing,
                        isAllCompleted = uiState.isAllCompleted,
                        totalCount = uiState.pages.size,
                        completedCount = uiState.completedCount,
                        failedCount = uiState.failedCount,
                        onStartBatch = viewModel::startBatchTranslation,
                        onCancel = viewModel::cancelBatchTranslation,
                        onRetryFailed = viewModel::startBatchTranslation,
                        onReadChapter = { openReader(0) },
                        onNewBatch = viewModel::clearAll
                    )
                }
            },
            floatingActionButton = {
                if (!uiState.isProcessing && uiState.pages.isNotEmpty() && !uiState.isAllCompleted) {
                    FloatingActionButton(
                        onClick = openUploadSourceChooser,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                        )
                    ) {
                        if (uiState.isScanningFolder) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        } else {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = stringResource(R.string.batch_add_pages))
                        }
                    }
                }
            }
        ) { paddingValues ->
            if (uiState.pages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(80.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PhotoLibrary,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.batch_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.batch_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = openUploadSourceChooser,
                            enabled = !uiState.isScanningFolder,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                        ) {
                            if (uiState.isScanningFolder) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.batch_scanning_folder))
                            } else {
                                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.batch_select_pages))
                            }
                        }
                    }
                }
            } else {
                val completedHistoryIndexById = remember(uiState.pages) {
                    buildMap {
                        var idx = 0
                        for (page in uiState.pages) {
                            val hid = page.historyId ?: continue
                            if (hid !in this) {
                                put(hid, idx++)
                            }
                        }
                    }
                }

                // Keep setup/progress header scrollable inside LazyColumn so short landscape or
                // split-screen windows never starve the page list.
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    val horizontalPad = resolveCenteredHorizontalPaddingDp(
                        containerWidthDp = maxWidth.value.roundToInt(),
                        maxContentWidthDp = 840,
                        minEdgePaddingDp = 16
                    ).dp

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(
                            start = horizontalPad,
                            end = horizontalPad,
                            top = 4.dp,
                            bottom = if (uiState.isAllCompleted) 16.dp else 80.dp
                        ),
                        modifier = Modifier.fillMaxSize()
                    ) {
                    if (!uiState.isAllCompleted) {
                        item(key = "batch_language_engine_bar") {
                            Column {
                                LanguageEngineSelectorBar(
                                    targetLang = uiState.targetLang,
                                    translatorType = uiState.translatorType,
                                    isTranslating = uiState.isProcessing,
                                    isReviewModeEnabled = uiState.isReviewModeEnabled,
                                    showReviewToggle = true,
                                    onTargetLangChanged = viewModel::setTargetLang,
                                    onTranslatorTypeChanged = viewModel::setTranslatorType,
                                    onToggleReviewMode = viewModel::toggleReviewMode
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }

                    if (uiState.isScanningFolder) {
                        item(key = "batch_folder_scanning") {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    item(key = "batch_album_name_card") {
                        BatchAlbumNameCard(
                            albumName = uiState.currentBatchName,
                            canEdit = !uiState.isProcessing,
                            onEditAlbumName = {
                                albumNameInput = uiState.currentBatchName
                                showRenameAlbumDialog = true
                            }
                        )
                    }

                    if (uiState.isProcessing || uiState.completedCount > 0 || uiState.failedCount > 0) {
                        item(key = "batch_progress_banner") {
                            Column {
                                BatchProgressBanner(
                                    isProcessing = uiState.isProcessing,
                                    total = uiState.pages.size,
                                    completed = uiState.completedCount,
                                    failed = uiState.failedCount,
                                    progress = uiState.overallProgress
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }

                    itemsIndexed(
                        items = uiState.pages,
                        key = { _, item -> item.id },
                        contentType = { _, _ -> "batch_page_card" }
                    ) { index, item ->
                        val completedIdx = if (item.status == BatchPageStatus.COMPLETED && item.historyId != null) {
                            completedHistoryIndexById[item.historyId] ?: -1
                        } else {
                            -1
                        }
                        BatchPageCard(
                            item = item,
                            index = index,
                            totalCount = uiState.pages.size,
                            isProcessingActive = uiState.isProcessing,
                            showRemoveButton = !uiState.isAllCompleted,
                            onOpenPage = if (completedIdx >= 0 && !uiState.isProcessing) {
                                { openReader(completedIdx) }
                            } else null,
                            onMoveUp = { viewModel.movePageUp(index) },
                            onMoveDown = { viewModel.movePageDown(index) },
                            onDelete = { viewModel.removePage(item.id) },
                            onEditTypeset = { viewModel.openRenderEditor(index) },
                            onRetry = { viewModel.startBatchTranslation(index) }
                        )
                    }
                }
                }
            }
        }

        // Upload Source Chooser Bottom Sheet (Folder vs Gallery)
        if (showSourcePickerSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSourcePickerSheet = false },
                sheetState = sheetState
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.batch_upload_source_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackCards = maxWidth < 310.dp
                        val folderCard: @Composable (Modifier) -> Unit = { cardMod ->
                            UploadSourceOptionCard(
                                icon = Icons.Default.FolderOpen,
                                title = stringResource(R.string.batch_source_folder_title),
                                onClick = {
                                    showSourcePickerSheet = false
                                    folderPicker.launch(null)
                                },
                                modifier = cardMod
                            )
                        }
                        val galleryCard: @Composable (Modifier) -> Unit = { cardMod ->
                            UploadSourceOptionCard(
                                icon = Icons.Default.PhotoLibrary,
                                title = stringResource(R.string.batch_source_gallery_title),
                                onClick = {
                                    showSourcePickerSheet = false
                                    multiImagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = cardMod
                            )
                        }
                        if (stackCards) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                folderCard(Modifier.fillMaxWidth())
                                galleryCard(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                folderCard(Modifier.weight(1f).fillMaxHeight())
                                galleryCard(Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }
            }
        }

        // Detection Review Dialog (Pops up when Review Mode is active during batch)
        if (uiState.isShowingDetectionEditor && uiState.reviewImageBitmap != null) {
            DetectionEditorDialog(
                imageBitmap = uiState.reviewImageBitmap!!,
                initialDetections = uiState.pendingDetections,
                onDismiss = viewModel::dismissDetectionEditor,
                onConfirmDetections = viewModel::confirmDetections
            )
        }

        // Render Typeset Editor Dialog (Pops up when user edits typeset of any completed page)
        if (uiState.isShowingRenderEditor && uiState.renderEditorInpaintedBitmap != null) {
            RenderEditorDialog(
                originalBitmap = uiState.renderEditorOriginalBitmap,
                inpaintedBitmap = uiState.renderEditorInpaintedBitmap!!,
                canRunAiInpaint = true,
                initialBlocks = uiState.renderEditorBlocks,
                onDismiss = viewModel::dismissRenderEditor,
                onApplyAiInpaint = viewModel::cleanInpaintRegion,
                onConfirmBlocks = viewModel::applyEditedRender
            )
        }
    }
}

@Composable
private fun BatchAlbumNameCard(
    albumName: String,
    canEdit: Boolean,
    onEditAlbumName: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (albumName.isNotBlank()) Icons.Default.Folder else Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = stringResource(R.string.album_name_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = albumName.ifBlank { stringResource(R.string.batch_title) },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (canEdit) {
                FilledTonalIconButton(
                    onClick = onEditAlbumName,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResource(R.string.album_rename_edit),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun BatchProgressBanner(
    isProcessing: Boolean,
    total: Int,
    completed: Int,
    failed: Int,
    progress: Float
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isProcessing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        isProcessing -> stringResource(R.string.batch_status_in_progress)
                        failed > 0 -> stringResource(R.string.batch_status_error)
                        completed >= total && total > 0 -> stringResource(R.string.batch_status_all_done)
                        else -> stringResource(R.string.batch_status_queued)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = "$completed / $total",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun BatchBottomActionBar(
    isProcessing: Boolean,
    isAllCompleted: Boolean,
    totalCount: Int,
    completedCount: Int,
    failedCount: Int,
    onStartBatch: () -> Unit,
    onCancel: () -> Unit,
    onRetryFailed: () -> Unit,
    onReadChapter: () -> Unit,
    onNewBatch: () -> Unit
) {
    val pendingCount = (totalCount - completedCount).coerceAtLeast(0)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
        ) {
            val containerWidthDp = maxWidth.value.roundToInt()
            val isUltraNarrowBar = maxWidth < 340.dp
            val barHorizontalPad = resolveCenteredHorizontalPaddingDp(
                containerWidthDp = containerWidthDp,
                maxContentWidthDp = 840,
                minEdgePaddingDp = 16
            ).dp

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = barHorizontalPad, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val secondaryModifier = if (isUltraNarrowBar) Modifier.weight(0.95f) else Modifier
                val primaryModifier = Modifier.weight(if (isUltraNarrowBar) 1.25f else 1f)
                when {
                    isProcessing -> {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 13.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_cancel),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    isAllCompleted -> {
                        OutlinedButton(
                            onClick = onNewBatch,
                            modifier = secondaryModifier,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 13.dp)
                        ) {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.batch_new_batch),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = onReadChapter,
                            modifier = primaryModifier,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = pluralStringResource(R.plurals.batch_read_chapter, completedCount, completedCount),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    failedCount > 0 -> {
                        if (completedCount > 0) {
                            OutlinedButton(
                                onClick = onReadChapter,
                                modifier = secondaryModifier,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 13.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.batch_preview_done, completedCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Button(
                            onClick = onRetryFailed,
                            modifier = primaryModifier,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.batch_retry_failed, failedCount),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    pendingCount > 0 -> {
                        if (completedCount > 0) {
                            OutlinedButton(
                                onClick = onReadChapter,
                                modifier = secondaryModifier,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 13.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.batch_preview_done, completedCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Button(
                            onClick = onStartBatch,
                            modifier = primaryModifier,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)
                        ) {
                            Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = pluralStringResource(R.plurals.batch_start_btn, pendingCount, pendingCount),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BatchPageCard(
    item: BatchPageItem,
    index: Int,
    totalCount: Int,
    isProcessingActive: Boolean,
    showRemoveButton: Boolean = true,
    onOpenPage: (() -> Unit)? = null,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onEditTypeset: () -> Unit,
    onRetry: () -> Unit = {}
) {
    val context = LocalContext.current
    val imageSource = remember(item.uriString, item.resultPath, item.status) {
        if (item.status == BatchPageStatus.COMPLETED && !item.resultPath.isNullOrBlank()) {
            java.io.File(item.resultPath)
        } else {
            Uri.parse(item.uriString)
        }
    }
    val imageRequest = remember(imageSource) {
        ImageRequest.Builder(context)
            .data(imageSource)
            .crossfade(true)
            .size(160, 220)
            .build()
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpenPage != null) Modifier.clickable(onClick = onOpenPage) else Modifier),
        colors = CardDefaults.cardColors(
            containerColor = when (item.status) {
                BatchPageStatus.PROCESSING -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                BatchPageStatus.COMPLETED -> MaterialTheme.colorScheme.surfaceVariant
                BatchPageStatus.FAILED -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                else -> MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Page Number Badge
            Surface(
                shape = CircleShape,
                color = when (item.status) {
                    BatchPageStatus.COMPLETED -> StatusSuccessGreen
                    BatchPageStatus.PROCESSING -> MaterialTheme.colorScheme.primary
                    BatchPageStatus.FAILED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.secondaryContainer
                },
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (item.status == BatchPageStatus.COMPLETED) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    } else if (item.status == BatchPageStatus.PROCESSING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else if (item.status == BatchPageStatus.FAILED) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    } else {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Thumbnail
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 60.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Info Column
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))

                val statusText = when (item.status) {
                    BatchPageStatus.IDLE, BatchPageStatus.QUEUED -> stringResource(R.string.batch_status_queued)
                    BatchPageStatus.PROCESSING -> when (item.currentStage) {
                        PipelineStage.DETECTION -> stringResource(R.string.translate_stage_detection)
                        PipelineStage.OCR, PipelineStage.TEXTLINE_MERGE -> stringResource(R.string.translate_stage_ocr)
                        PipelineStage.TRANSLATION -> stringResource(R.string.translate_stage_translation)
                        PipelineStage.MASK_REFINEMENT, PipelineStage.INPAINTING -> stringResource(R.string.translate_stage_inpainting)
                        PipelineStage.RENDERING -> stringResource(R.string.translate_stage_rendering)
                    }
                    BatchPageStatus.COMPLETED -> stringResource(R.string.batch_status_done)
                    BatchPageStatus.FAILED -> item.errorMessage ?: stringResource(R.string.batch_status_failed)
                    BatchPageStatus.CANCELLED -> stringResource(R.string.translate_cancelled)
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = when (item.status) {
                        BatchPageStatus.COMPLETED -> StatusSuccessGreen
                        BatchPageStatus.PROCESSING -> MaterialTheme.colorScheme.primary
                        BatchPageStatus.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (item.status == BatchPageStatus.PROCESSING) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { item.progress },
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                }
            }

            // Actions: Edit Typeset for completed pages, Retry for failed, Reorder & Delete for pending pages
            if (!isProcessingActive && item.status != BatchPageStatus.PROCESSING) {
                if (item.status == BatchPageStatus.COMPLETED) {
                    FilledTonalButton(
                        onClick = onEditTypeset,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_typeset), style = MaterialTheme.typography.labelSmall)
                    }
                    if (showRemoveButton) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        }
                    }
                } else if (item.status == BatchPageStatus.FAILED) {
                    FilledTonalButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    }
                } else {
                    IconButton(
                        onClick = onMoveUp,
                        enabled = index > 0,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.action_move_up), modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = index < totalCount - 1,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = stringResource(R.string.action_move_down), modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadSourceOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        tonalElevation = 1.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
