package com.yuu18id.mangatranslator.ui.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryGroup
import com.yuu18id.mangatranslator.ui.theme.resolveCenteredHorizontalPaddingDp
import com.yuu18id.mangatranslator.ui.theme.resolveGalleryGridMinSizeDp
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal enum class GalleryFilter {
    ALL,
    CHAPTERS,
    SINGLES
}

internal enum class GallerySort {
    NEWEST,
    OLDEST,
    NAME_AZ
}

internal fun filterAndSortGalleryItems(
    items: List<TranslationHistoryGroup>,
    filter: GalleryFilter,
    sort: GallerySort,
    query: String,
    fallbackSingleTitle: String
): List<TranslationHistoryGroup> {
    val cleanQuery = query.trim().lowercase(Locale.ROOT)
    val filtered = items.filter { group ->
        val passesType = when (filter) {
            GalleryFilter.ALL -> true
            GalleryFilter.CHAPTERS -> group is TranslationHistoryGroup.Album
            GalleryFilter.SINGLES -> group is TranslationHistoryGroup.Single
        }
        if (!passesType) return@filter false
        if (cleanQuery.isEmpty()) return@filter true
        val title = resolveGalleryCardTitle(group, fallbackSingleTitle).lowercase(Locale.ROOT)
        val sourceCode = (group.sourceLang?.code ?: "auto").lowercase(Locale.ROOT)
        val targetCode = group.targetLang.code.lowercase(Locale.ROOT)
        val targetName = group.targetLang.displayName.lowercase(Locale.ROOT)
        title.contains(cleanQuery) ||
            sourceCode.contains(cleanQuery) ||
            targetCode.contains(cleanQuery) ||
            targetName.contains(cleanQuery)
    }
    return when (sort) {
        GallerySort.NEWEST -> filtered.sortedByDescending { it.timestamp }
        GallerySort.OLDEST -> filtered.sortedBy { it.timestamp }
        GallerySort.NAME_AZ -> filtered.sortedBy {
            resolveGalleryCardTitle(it, fallbackSingleTitle).lowercase(Locale.ROOT)
        }
    }
}

internal fun formatCompactHistoryDate(
    timestampMs: Long,
    locale: Locale,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    val itemDate = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
    val currentDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val pattern = if (itemDate.year == currentDate.year) "MMM d" else "MMM d, yyyy"
    return itemDate.format(DateTimeFormatter.ofPattern(pattern, locale))
}

internal fun resolveGalleryCardTitle(
    group: TranslationHistoryGroup,
    fallbackSingleTitle: String
): String {
    return when (group) {
        is TranslationHistoryGroup.Album -> group.title
        is TranslationHistoryGroup.Single -> group.item.batchName?.takeIf { it.isNotBlank() } ?: fallbackSingleTitle
    }
}

internal fun resolveGalleryCardMeta(
    group: TranslationHistoryGroup,
    dateText: String
): String {
    val sourceCode = group.sourceLang?.code ?: "AUTO"
    return "$sourceCode \u2192 ${group.targetLang.code} \u00B7 $dateText"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel = hiltViewModel(),
    onNavigateBack: (() -> Unit)? = null,
    onNavigateToHome: (() -> Unit)? = null,
    onNavigateToReader: (String) -> Unit,
    onNavigateToTranslate: (String) -> Unit = {},
    onNavigateToSettings: (() -> Unit)? = null
) {
    val items by viewModel.galleryItems.collectAsStateWithLifecycle()
    val exportingKeys by viewModel.exportingKeys.collectAsStateWithLifecycle()
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    val isSelectionMode by remember { derivedStateOf { selectedKeys.isNotEmpty() } }
    val snackbarHostState = remember { SnackbarHostState() }
    val exportLaunchers = rememberMediaExportLaunchers(
        onWriteConsentResult = viewModel::onWriteConsentResult
    )

    CollectMediaExportEvents(
        exportEvents = viewModel.exportEvents,
        exportLaunchers = exportLaunchers,
        snackbarHostState = snackbarHostState
    )

    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(GalleryFilter.ALL) }
    var selectedSort by remember { mutableStateOf(GallerySort.NEWEST) }

    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var itemToRename by remember { mutableStateOf<TranslationHistoryGroup?>(null) }
    var itemToDelete by remember { mutableStateOf<TranslationHistoryGroup?>(null) }
    var renameInputText by remember { mutableStateOf("") }

    val fallbackSingleTitle = stringResource(R.string.gallery_single_page_title)
    val displayedItems = remember(items, selectedFilter, selectedSort, searchQuery, fallbackSingleTitle) {
        filterAndSortGalleryItems(
            items = items,
            filter = selectedFilter,
            sort = selectedSort,
            query = searchQuery,
            fallbackSingleTitle = fallbackSingleTitle
        )
    }

    val chapterCount = remember(items) { items.count { it is TranslationHistoryGroup.Album } }
    val singleCount = remember(items) { items.count { it is TranslationHistoryGroup.Single } }

    // Intercept back button when in selection or search mode
    BackHandler(enabled = isSelectionMode || showSearchBar) {
        if (isSelectionMode) {
            selectedKeys = emptySet()
        } else {
            showSearchBar = false
            searchQuery = ""
        }
    }

    // Rename Album or Single Page Dialog
    val renameTarget = itemToRename
    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { itemToRename = null },
            icon = { Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = {
                Text(
                    stringResource(
                        if (renameTarget is TranslationHistoryGroup.Album) R.string.album_rename_edit
                        else R.string.gallery_rename_single_title
                    )
                )
            },
            text = {
                OutlinedTextField(
                    value = renameInputText,
                    onValueChange = { renameInputText = it },
                    label = {
                        Text(
                            stringResource(
                                if (renameTarget is TranslationHistoryGroup.Album) R.string.album_name_label
                                else R.string.gallery_rename_single_label
                            )
                        )
                    },
                    placeholder = { Text(stringResource(R.string.album_rename_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = renameInputText.isNotBlank(),
                    onClick = {
                        when (renameTarget) {
                            is TranslationHistoryGroup.Album ->
                                viewModel.renameAlbum(renameTarget.batchId, renameInputText)
                            is TranslationHistoryGroup.Single ->
                                viewModel.renameSingleItem(renameTarget.item.id, renameInputText)
                        }
                        itemToRename = null
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToRename = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Batch Delete Dialog
    if (showBatchDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(pluralStringResource(R.plurals.gallery_dialog_delete_title, selectedKeys.size, selectedKeys.size)) },
            text = { Text(stringResource(R.string.gallery_dialog_delete_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        val idsToDelete = items.filter { it.key in selectedKeys }.flatMap { it.allIds }
                        viewModel.deleteSelectedItems(idsToDelete)
                        selectedKeys = emptySet()
                        showBatchDeleteDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Single Item / Album Delete Dialog
    val deleteTarget = itemToDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(pluralStringResource(R.plurals.gallery_dialog_delete_title, 1, 1)) },
            text = { Text(stringResource(R.string.gallery_dialog_delete_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteSelectedItems(deleteTarget.allIds)
                        selectedKeys = selectedKeys - deleteTarget.key
                        itemToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = pluralStringResource(R.plurals.gallery_selected_count, selectedKeys.size, selectedKeys.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { selectedKeys = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            selectedKeys = if (selectedKeys.size == displayedItems.size) {
                                emptySet()
                            } else {
                                displayedItems.map { it.key }.toSet()
                            }
                        }) {
                            Icon(Icons.Default.SelectAll, contentDescription = stringResource(R.string.action_select_all))
                        }
                        val isAnyExporting = exportingKeys.isNotEmpty()
                        IconButton(
                            onClick = {
                                val keysToSave = selectedKeys
                                selectedKeys = emptySet()
                                exportLaunchers.runWithReadPermission {
                                    viewModel.saveSelectedItems(keysToSave)
                                }
                            },
                            enabled = !isAnyExporting
                        ) {
                            if (isAnyExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = stringResource(R.string.gallery_save_selected),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(onClick = { showBatchDeleteDialog = true }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.gallery_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        if (onNavigateBack != null) {
                            IconButton(onClick = onNavigateBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                            }
                        }
                    },
                    actions = {
                        if (items.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) searchQuery = ""
                                }
                            ) {
                                Icon(
                                    imageVector = if (showSearchBar) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = stringResource(R.string.gallery_search_desc)
                                )
                            }
                        }

                        if (onNavigateToSettings != null) {
                            IconButton(onClick = onNavigateToSettings) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = stringResource(R.string.nav_settings)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        }
    ) { innerPadding ->
        if (items.isEmpty()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                val isShortLandscape = maxWidth > maxHeight && maxHeight < 460.dp
                if (isShortLandscape) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        modifier = Modifier
                            .widthIn(max = 580.dp)
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(64.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.gallery_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.gallery_empty_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (onNavigateToHome != null) {
                                Spacer(modifier = Modifier.height(6.dp))
                                FilledTonalButton(onClick = onNavigateToHome) {
                                    Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.gallery_empty_cta))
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
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(72.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.gallery_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.gallery_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (onNavigateToHome != null) {
                            Spacer(modifier = Modifier.height(18.dp))
                            FilledTonalButton(onClick = onNavigateToHome) {
                                Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.gallery_empty_cta))
                            }
                        }
                    }
                }
            }
        } else {
            val layoutDirection = LocalLayoutDirection.current
            val insetStart = innerPadding.calculateStartPadding(layoutDirection)
            val insetEnd = innerPadding.calculateEndPadding(layoutDirection)

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val availableWidthDp = (maxWidth - insetStart - insetEnd).value.roundToInt()
                val availableHeightDp = maxHeight.value.roundToInt()
                val mergeSearchAndFilters = availableWidthDp >= 560 && availableHeightDp < 480
                val horizontalPad = resolveCenteredHorizontalPaddingDp(
                    containerWidthDp = availableWidthDp,
                    maxContentWidthDp = 1200,
                    minEdgePaddingDp = 12
                ).dp

                val filterChipsRow: @Composable (Modifier, PaddingValues) -> Unit = { rowMod, contentPadding ->
                    Row(
                        modifier = rowMod
                            .horizontalScroll(rememberScrollState())
                            .padding(contentPadding),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = selectedFilter == GalleryFilter.ALL,
                            onClick = { selectedFilter = GalleryFilter.ALL },
                            label = { Text(stringResource(R.string.gallery_filter_all, items.size)) }
                        )
                        if (chapterCount > 0) {
                            FilterChip(
                                selected = selectedFilter == GalleryFilter.CHAPTERS,
                                onClick = { selectedFilter = GalleryFilter.CHAPTERS },
                                label = { Text(stringResource(R.string.gallery_filter_chapters, chapterCount)) }
                            )
                        }
                        if (singleCount > 0) {
                            FilterChip(
                                selected = selectedFilter == GalleryFilter.SINGLES,
                                onClick = { selectedFilter = GalleryFilter.SINGLES },
                                label = { Text(stringResource(R.string.gallery_filter_singles, singleCount)) }
                            )
                        }
                        AssistChip(
                            onClick = {
                                selectedSort = when (selectedSort) {
                                    GallerySort.NEWEST -> GallerySort.OLDEST
                                    GallerySort.OLDEST -> GallerySort.NAME_AZ
                                    GallerySort.NAME_AZ -> GallerySort.NEWEST
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    stringResource(
                                        when (selectedSort) {
                                            GallerySort.NEWEST -> R.string.gallery_sort_newest
                                            GallerySort.OLDEST -> R.string.gallery_sort_oldest
                                            GallerySort.NAME_AZ -> R.string.gallery_sort_name
                                        }
                                    )
                                )
                            }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = insetStart,
                            end = insetEnd,
                            top = innerPadding.calculateTopPadding()
                        )
                ) {
                    if (!isSelectionMode) {
                        if (mergeSearchAndFilters && showSearchBar) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = horizontalPad, top = 4.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(stringResource(R.string.gallery_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.action_close))
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(0.45f)
                                )
                                filterChipsRow(
                                    Modifier.weight(0.55f),
                                    PaddingValues(end = horizontalPad)
                                )
                            }
                        } else {
                            AnimatedVisibility(visible = showSearchBar) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(stringResource(R.string.gallery_search_hint)) },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.action_close))
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = horizontalPad, vertical = 6.dp)
                                )
                            }
                            filterChipsRow(
                                Modifier.fillMaxWidth(),
                                PaddingValues(horizontal = horizontalPad, vertical = 4.dp)
                            )
                        }
                    }

                    if (displayedItems.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.gallery_no_matches_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(
                                    onClick = {
                                        searchQuery = ""
                                        selectedFilter = GalleryFilter.ALL
                                    }
                                ) {
                                    Text(stringResource(R.string.gallery_clear_filters))
                                }
                            }
                        }
                    } else {
                        val gridMinSizeDp = resolveGalleryGridMinSizeDp(availableWidthDp)
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = gridMinSizeDp.dp),
                            contentPadding = PaddingValues(
                                start = horizontalPad,
                                end = horizontalPad,
                                top = 6.dp,
                                bottom = innerPadding.calculateBottomPadding() + 16.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            items(
                                items = displayedItems,
                                key = { it.key },
                                contentType = { if (it is TranslationHistoryGroup.Album) "album" else "single" }
                            ) { item ->
                                val isSelected by remember(item.key) { derivedStateOf { selectedKeys.contains(item.key) } }
                                val isItemExporting = exportingKeys.contains(item.key)

                                GalleryHistoryCard(
                                    group = item,
                                    isSelected = isSelected,
                                    isSelectionMode = isSelectionMode,
                                    isExporting = isItemExporting,
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedKeys = if (isSelected) selectedKeys - item.key else selectedKeys + item.key
                                        } else {
                                            when (item) {
                                                is TranslationHistoryGroup.Single -> onNavigateToReader(item.item.id.toString())
                                                is TranslationHistoryGroup.Album -> {
                                                    val idsArg = item.pageItems.map { it.id }.joinToString(",")
                                                    onNavigateToReader(idsArg)
                                                }
                                            }
                                        }
                                    },
                                    onLongClick = {
                                        if (!isSelectionMode) {
                                            selectedKeys = setOf(item.key)
                                        }
                                    },
                                    onSave = {
                                        exportLaunchers.runWithReadPermission {
                                            when (item) {
                                                is TranslationHistoryGroup.Single -> viewModel.saveSingleItem(item.item)
                                                is TranslationHistoryGroup.Album -> viewModel.saveAlbum(item)
                                            }
                                        }
                                    },
                                    onReTranslate = {
                                        if (item is TranslationHistoryGroup.Single) {
                                            onNavigateToTranslate("history:${item.item.id}")
                                        }
                                    },
                                    onRename = {
                                        itemToRename = item
                                        renameInputText = when (item) {
                                            is TranslationHistoryGroup.Album -> item.title
                                            is TranslationHistoryGroup.Single -> item.item.batchName.orEmpty()
                                        }
                                    },
                                    onDelete = {
                                        itemToDelete = item
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal data class HistoryCardDisplayText(
    val title: String,
    val meta: String
)

internal val HistoryCardShape = RoundedCornerShape(12.dp)

@Composable
internal fun rememberHistoryCardDisplayText(
    group: TranslationHistoryGroup
): HistoryCardDisplayText {
    val locale = LocalConfiguration.current.locales.let {
        if (!it.isEmpty) it[0] else Locale.getDefault()
    } ?: Locale.getDefault()
    val dateString = remember(group.timestamp, locale) {
        formatCompactHistoryDate(group.timestamp, locale)
    }
    val singleFallbackTitle = stringResource(R.string.gallery_single_page_title)
    val title = remember(group, singleFallbackTitle) {
        resolveGalleryCardTitle(group, singleFallbackTitle)
    }
    val meta = remember(group, dateString) {
        resolveGalleryCardMeta(group, dateString)
    }
    return HistoryCardDisplayText(title = title, meta = meta)
}

@Composable
internal fun historyCardColors(isSelected: Boolean = false): CardColors {
    return CardDefaults.cardColors(
        containerColor = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        }
    )
}

@Composable
internal fun historyCardBorderStroke(isSelected: Boolean = false): BorderStroke {
    return BorderStroke(
        width = if (isSelected) 2.dp else 1.dp,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        }
    )
}

@Composable
internal fun HistoryCoverArtwork(
    coverPath: String,
    isAlbum: Boolean,
    pageCount: Int,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.75f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (coverPath.isNotBlank()) {
            val imageRequest = remember(context, coverPath) {
                ImageRequest.Builder(context)
                    .data(File(coverPath))
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.gallery_no_image),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            )
        }

        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                SelectionIndicator(isSelected = isSelected)
            }
        } else if (isAlbum) {
            HistoryAlbumBadge(
                pageCount = pageCount,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            )
        }
    }
}

@Composable
internal fun HistoryAlbumBadge(
    pageCount: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.Black.copy(alpha = 0.58f),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(11.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = pluralStringResource(R.plurals.gallery_album_badge, pageCount, pageCount),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = Color.White,
                    fontWeight = FontWeight.Medium
                )
            )
        }
    }
}

@Composable
internal fun HistoryCardSummaryText(
    title: String,
    meta: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryHistoryCard(
    group: TranslationHistoryGroup,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    isExporting: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onSave: () -> Unit,
    onReTranslate: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val displayText = rememberHistoryCardDisplayText(group)
    var showCardMenu by remember { mutableStateOf(false) }

    Card(
        shape = HistoryCardShape,
        colors = historyCardColors(isSelected = isSelected),
        border = historyCardBorderStroke(isSelected = isSelected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HistoryCoverArtwork(
                coverPath = group.coverPath,
                isAlbum = group is TranslationHistoryGroup.Album,
                pageCount = (group as? TranslationHistoryGroup.Album)?.pageCount ?: 0,
                isSelected = isSelected,
                isSelectionMode = isSelectionMode
            )

            // Calm Metadata & Overflow Menu Footer Outside Artwork
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HistoryCardSummaryText(
                    title = displayText.title,
                    meta = displayText.meta,
                    modifier = Modifier.weight(1f)
                )

                if (!isSelectionMode) {
                    if (isExporting) {
                        Box(
                            modifier = Modifier.size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Box {
                            IconButton(
                                onClick = { showCardMenu = true },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.gallery_item_more_desc),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showCardMenu,
                                onDismissRequest = { showCardMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (group is TranslationHistoryGroup.Album) {
                                                    R.string.gallery_save_album
                                                } else {
                                                    R.string.action_save_to_gallery
                                                }
                                            )
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                    },
                                    onClick = {
                                        showCardMenu = false
                                        onSave()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (group is TranslationHistoryGroup.Album) {
                                                    R.string.gallery_menu_rename_album
                                                } else {
                                                    R.string.gallery_menu_rename_single
                                                }
                                            )
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Edit, contentDescription = null)
                                    },
                                    onClick = {
                                        showCardMenu = false
                                        onRename()
                                    }
                                )
                                if (group is TranslationHistoryGroup.Single) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.gallery_retranslate_btn)) },
                                        leadingIcon = {
                                            Icon(Icons.Default.Translate, contentDescription = null)
                                        },
                                        onClick = {
                                            showCardMenu = false
                                            onReTranslate()
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.action_delete),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showCardMenu = false
                                        onDelete()
                                    }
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
private fun SelectionIndicator(isSelected: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f),
        border = if (!isSelected) BorderStroke(1.5.dp, Color.White) else null,
        modifier = Modifier.size(24.dp)
    ) {
        if (isSelected) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = stringResource(R.string.gallery_selected_badge),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
