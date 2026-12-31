package com.yuu18id.mangatranslator.ui.batch

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.BatchFolderNoticeType
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.resolveCenteredHorizontalPaddingDp
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import com.yuu18id.mangatranslator.ui.translate.LanguageEngineSelectorBar
import com.yuu18id.mangatranslator.ui.translate.editor.DetectionEditorDialog
import com.yuu18id.mangatranslator.ui.translate.editor.RenderEditorDialog
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchScreen(
    viewModel: BatchViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit,
    onNavigateToSettings: (TranslatorType?) -> Unit = {},
    onOpenChapterReader: (historyIds: List<Long>, initialPageIndex: Int, replaceWithGallery: Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val providerStatuses by viewModel.providerStatuses.collectAsStateWithLifecycle()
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

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // Proceed with foreground batch translation regardless of notification grant outcome.
        viewModel.startBatchTranslation()
    }

    val startBatchWithNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startBatchTranslation()
        }
    }

    var showClearDialog by remember { mutableStateOf(false) }
    var showRenameAlbumDialog by remember { mutableStateOf(false) }
    var albumNameInput by remember { mutableStateOf("") }
    var showSourcePickerSheet by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf(BatchPageFilter.ALL) }
    var pendingJumpPageId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    val filterCounts = remember(uiState.pages) { computeBatchFilterCounts(uiState.pages) }
    val effectiveFilter = resolveEffectiveBatchFilter(selectedFilter, filterCounts)
    LaunchedEffect(effectiveFilter) {
        if (selectedFilter != effectiveFilter) {
            selectedFilter = effectiveFilter
        }
    }
    val filteredPages = remember(uiState.pages, effectiveFilter) {
        filterBatchPages(uiState.pages, effectiveFilter)
    }

    val showPinnedProgress = uiState.isProcessing || uiState.completedCount > 0 || uiState.failedCount > 0
    val showFilterBar = filterCounts.showFilterBar
    val showLanguageBar = !uiState.isAllCompleted
    val showAlbumCard = true
    val activePageIndex = uiState.currentProcessingIndex.takeIf {
        uiState.isProcessing && it in uiState.pages.indices
    }
    val activePageId = activePageIndex?.let { uiState.pages[it].id }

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

    LaunchedEffect(uiState.error) {
        val errorMessage = uiState.error ?: return@LaunchedEffect
        viewModel.clearError()
        snackbarHostState.showSnackbar(errorMessage)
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val paneMode = resolveWorkspacePaneMode(widthDp = widthDp, heightDp = heightDp)
        val isSideBySide = paneMode == WorkspacePaneMode.SIDE_BY_SIDE
        val isShortPortrait = !isSideBySide && heightDp < 640
        val pinProgressZone = !isSideBySide && showPinnedProgress
        val pinSetupZone = !isSideBySide && !showPinnedProgress && !isShortPortrait
        val putSetupInPortraitList = !isSideBySide && !pinSetupZone
        val effectiveHeaderItemCount = if (putSetupInPortraitList) {
            (if (showLanguageBar) 1 else 0) + (if (showAlbumCard) 1 else 0)
        } else {
            0
        }

        LaunchedEffect(pendingJumpPageId, filteredPages, effectiveHeaderItemCount, uiState.pages) {
            val targetId = pendingJumpPageId ?: return@LaunchedEffect
            if (uiState.pages.none { it.id == targetId }) {
                pendingJumpPageId = null
                return@LaunchedEffect
            }
            val targetListIndex = resolveBatchLazyListTargetIndex(
                filteredPages = filteredPages,
                targetPageId = targetId,
                headerItemCount = effectiveHeaderItemCount
            )
            if (targetListIndex != null) {
                listState.animateScrollToItem(targetListIndex)
                pendingJumpPageId = null
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.batch_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (uiState.pages.isNotEmpty()) {
                                val countLabel = pluralStringResource(
                                    R.plurals.batch_page_count,
                                    uiState.pages.size,
                                    uiState.pages.size
                                )
                                val topBarSubtitle = if (uiState.currentBatchName.isNotBlank()) {
                                    "$countLabel • ${uiState.currentBatchName}"
                                } else {
                                    countLabel
                                }
                                Text(
                                    text = topBarSubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = handleNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        if (uiState.pages.isNotEmpty() && !uiState.isProcessing && !uiState.isAllCompleted) {
                            IconButton(
                                onClick = openUploadSourceChooser,
                                enabled = !uiState.isScanningFolder
                            ) {
                                if (uiState.isScanningFolder) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.AddPhotoAlternate,
                                        contentDescription = stringResource(R.string.batch_add_pages)
                                    )
                                }
                            }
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
                // In stacked portrait mode show the full-width bottom action bar;
                // in side-by-side landscape/tablet mode the action buttons live inside the left setup pane.
                if (uiState.pages.isNotEmpty() && !isSideBySide) {
                    BatchBottomActionBar(
                        isProcessing = uiState.isProcessing,
                        isAllCompleted = uiState.isAllCompleted,
                        totalCount = uiState.pages.size,
                        completedCount = uiState.completedCount,
                        failedCount = uiState.failedCount,
                        onStartBatch = startBatchWithNotificationPermission,
                        onCancel = viewModel::cancelBatchTranslation,
                        onRetryFailed = startBatchWithNotificationPermission,
                        onReadChapter = { openReader(0) },
                        onNewBatch = viewModel::clearAll
                    )
                }
            }
        ) { paddingValues ->
            if (uiState.pages.isEmpty()) {
                val isLandscapeEmpty = widthDp > heightDp && heightDp < 520
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLandscapeEmpty) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            modifier = Modifier
                                .widthIn(max = 640.dp)
                                .padding(horizontal = 24.dp, vertical = 16.dp)
                        ) {
                            Surface(
                                modifier = Modifier.size(72.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoLibrary,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.batch_empty_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.batch_empty_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = openUploadSourceChooser,
                                    enabled = !uiState.isScanningFolder,
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(32.dp)
                        ) {
                            Surface(
                                modifier = Modifier.size(80.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoLibrary,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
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

                val jumpToActiveCallback: (() -> Unit)? = activePageId?.let { targetId ->
                    {
                        if (filteredPages.none { it.item.id == targetId }) {
                            selectedFilter = BatchPageFilter.ALL
                        }
                        pendingJumpPageId = targetId
                    }
                }

                if (isSideBySide) {
                    // 2-Pane Landscape / Foldable / Tablet Layout:
                    // Left pane = setup controls, progress, filters & primary action buttons
                    // Right pane = full-height scrollable page queue
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(0.44f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.isScanningFolder) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (showLanguageBar) {
                                    LanguageEngineSelectorBar(
                                        targetLang = uiState.targetLang,
                                        translatorType = uiState.translatorType,
                                        isTranslating = uiState.isProcessing,
                                        isReviewModeEnabled = uiState.isReviewModeEnabled,
                                        showReviewToggle = true,
                                        providerStatuses = providerStatuses,
                                        onTargetLangChanged = viewModel::setTargetLang,
                                        onTranslatorTypeChanged = viewModel::setTranslatorType,
                                        onConfigureApiKey = onNavigateToSettings,
                                        onToggleReviewMode = viewModel::toggleReviewMode
                                    )
                                }

                                if (showAlbumCard) {
                                    BatchAlbumNameCard(
                                        albumName = uiState.currentBatchName,
                                        canEdit = !uiState.isProcessing,
                                        onEditAlbumName = {
                                            albumNameInput = uiState.currentBatchName
                                            showRenameAlbumDialog = true
                                        }
                                    )
                                }

                                if (showPinnedProgress) {
                                    BatchProgressCard(
                                        isProcessing = uiState.isProcessing,
                                        isAllCompleted = uiState.isAllCompleted,
                                        total = uiState.pages.size,
                                        completed = uiState.completedCount,
                                        failed = uiState.failedCount,
                                        activePageNumber = activePageIndex?.plus(1),
                                        progress = uiState.overallProgress,
                                        onJumpToActive = jumpToActiveCallback
                                    )
                                }
                            }

                            // Anchored action buttons at bottom of left pane
                            BatchActionButtonsRow(
                                isProcessing = uiState.isProcessing,
                                isAllCompleted = uiState.isAllCompleted,
                                totalCount = uiState.pages.size,
                                completedCount = uiState.completedCount,
                                failedCount = uiState.failedCount,
                                isUltraNarrowBar = widthDp * 0.44f < 320f,
                                onStartBatch = startBatchWithNotificationPermission,
                                onCancel = viewModel::cancelBatchTranslation,
                                onRetryFailed = startBatchWithNotificationPermission,
                                onReadChapter = { openReader(0) },
                                onNewBatch = viewModel::clearAll
                            )
                        }

                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Column(
                            modifier = Modifier
                                .weight(0.56f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BatchStatusFilterBar(
                                filterCounts = filterCounts,
                                selectedFilter = effectiveFilter,
                                contentPadding = PaddingValues(top = 2.dp),
                                onSelectFilter = { selectedFilter = it }
                            )

                            LazyColumn(
                                state = listState,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                items(
                                    items = filteredPages,
                                    key = { entry -> entry.item.id },
                                    contentType = { "batch_page_card" }
                                ) { entry ->
                                    val index = entry.originalIndex
                                    val item = entry.item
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
                                        allowReorder = effectiveFilter == BatchPageFilter.ALL,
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
                } else {
                    // Stacked Portrait Phone Layout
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

                        Column(modifier = Modifier.fillMaxSize()) {
                            if (uiState.isScanningFolder) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            if (pinProgressZone) {
                                // Fixed Monitor Zone during/after batch processing:
                                // keeps rounded BatchProgressCard (not a full-bleed banner) + FilterBar always visible
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = if (showFilterBar) 6.dp else 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    BatchProgressCard(
                                        isProcessing = uiState.isProcessing,
                                        isAllCompleted = uiState.isAllCompleted,
                                        total = uiState.pages.size,
                                        completed = uiState.completedCount,
                                        failed = uiState.failedCount,
                                        activePageNumber = activePageIndex?.plus(1),
                                        progress = uiState.overallProgress,
                                        onJumpToActive = jumpToActiveCallback,
                                        modifier = Modifier.padding(horizontal = horizontalPad)
                                    )
                                    if (showFilterBar) {
                                        BatchStatusFilterBar(
                                            filterCounts = filterCounts,
                                            selectedFilter = effectiveFilter,
                                            contentPadding = PaddingValues(horizontal = horizontalPad),
                                            onSelectFilter = { selectedFilter = it }
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                )
                            } else if (pinSetupZone && (showLanguageBar || showAlbumCard)) {
                                // Fixed Setup Zone before batch processing starts (on normal/tall portrait screens):
                                // clearly separates session parameters from the scrollable page queue below
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = horizontalPad, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (showLanguageBar) {
                                        LanguageEngineSelectorBar(
                                            targetLang = uiState.targetLang,
                                            translatorType = uiState.translatorType,
                                            isTranslating = uiState.isProcessing,
                                            isReviewModeEnabled = uiState.isReviewModeEnabled,
                                            showReviewToggle = true,
                                            providerStatuses = providerStatuses,
                                            onTargetLangChanged = viewModel::setTargetLang,
                                            onTranslatorTypeChanged = viewModel::setTranslatorType,
                                            onConfigureApiKey = onNavigateToSettings,
                                            onToggleReviewMode = viewModel::toggleReviewMode
                                        )
                                    }
                                    if (showAlbumCard) {
                                        BatchAlbumNameCard(
                                            albumName = uiState.currentBatchName,
                                            canEdit = !uiState.isProcessing,
                                            onEditAlbumName = {
                                                albumNameInput = uiState.currentBatchName
                                                showRenameAlbumDialog = true
                                            }
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                )
                            }

                            LazyColumn(
                                state = listState,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                if (putSetupInPortraitList) {
                                    if (showLanguageBar) {
                                        item(key = "batch_language_engine_bar") {
                                            Column(modifier = Modifier.padding(horizontal = horizontalPad)) {
                                                LanguageEngineSelectorBar(
                                                    targetLang = uiState.targetLang,
                                                    translatorType = uiState.translatorType,
                                                    isTranslating = uiState.isProcessing,
                                                    isReviewModeEnabled = uiState.isReviewModeEnabled,
                                                    showReviewToggle = true,
                                                    providerStatuses = providerStatuses,
                                                    onTargetLangChanged = viewModel::setTargetLang,
                                                    onTranslatorTypeChanged = viewModel::setTranslatorType,
                                                    onConfigureApiKey = onNavigateToSettings,
                                                    onToggleReviewMode = viewModel::toggleReviewMode
                                                )
                                                Spacer(modifier = Modifier.height(2.dp))
                                            }
                                        }
                                    }

                                    if (showAlbumCard) {
                                        item(key = "batch_album_name_card") {
                                            Box(modifier = Modifier.padding(horizontal = horizontalPad)) {
                                                BatchAlbumNameCard(
                                                    albumName = uiState.currentBatchName,
                                                    canEdit = !uiState.isProcessing,
                                                    onEditAlbumName = {
                                                        albumNameInput = uiState.currentBatchName
                                                        showRenameAlbumDialog = true
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                items(
                                    items = filteredPages,
                                    key = { entry -> entry.item.id },
                                    contentType = { "batch_page_card" }
                                ) { entry ->
                                    val index = entry.originalIndex
                                    val item = entry.item
                                    val completedIdx = if (item.status == BatchPageStatus.COMPLETED && item.historyId != null) {
                                        completedHistoryIndexById[item.historyId] ?: -1
                                    } else {
                                        -1
                                    }
                                    Box(modifier = Modifier.padding(horizontal = horizontalPad)) {
                                        BatchPageCard(
                                            item = item,
                                            index = index,
                                            totalCount = uiState.pages.size,
                                            isProcessingActive = uiState.isProcessing,
                                            showRemoveButton = !uiState.isAllCompleted,
                                            allowReorder = effectiveFilter == BatchPageFilter.ALL,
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
