package com.yuu18id.mangatranslator.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewDay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.ui.gallery.CollectMediaExportEvents
import com.yuu18id.mangatranslator.ui.gallery.rememberMediaExportLaunchers
import com.yuu18id.mangatranslator.ui.theme.DevicePosture
import com.yuu18id.mangatranslator.ui.theme.adjustViewportTransformForResize
import com.yuu18id.mangatranslator.ui.theme.clampViewportOffset
import com.yuu18id.mangatranslator.ui.theme.computeViewportDoubleTapTransform
import com.yuu18id.mangatranslator.ui.theme.detectViewportPinchPanGestures
import com.yuu18id.mangatranslator.ui.theme.fitViewportDimensions
import com.yuu18id.mangatranslator.ui.theme.rememberDevicePosture
import com.yuu18id.mangatranslator.ui.theme.resolveWebtoonMaxWidthDp
import com.yuu18id.mangatranslator.ui.theme.supportsDualPageSpread
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

internal fun buildReaderSpreads(totalPages: Int, dualPage: Boolean): List<List<Int>> {
    if (totalPages <= 0) return emptyList()
    if (!dualPage || totalPages == 1) {
        return List(totalPages) { listOf(it) }
    }
    return buildList {
        var i = 0
        while (i < totalPages) {
            if (i + 1 < totalPages) {
                add(listOf(i, i + 1))
            } else {
                add(listOf(i))
            }
            i += 2
        }
    }
}

internal fun spreadIndexForPage(pageIndex: Int, dualPage: Boolean, totalSpreads: Int): Int {
    if (totalSpreads <= 0) return 0
    val raw = if (dualPage) pageIndex / 2 else pageIndex
    return raw.coerceIn(0, totalSpreads - 1)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    returnToGallery: Boolean = false,
    viewModel: ReaderViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit,
    onNavigateToTranslate: (String) -> Unit = {}
) {
    BackHandler(enabled = returnToGallery, onBack = onNavigateBack)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isExporting by viewModel.isExporting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val exportLaunchers = rememberMediaExportLaunchers(
        onWriteConsentResult = viewModel::onWriteConsentResult
    )

    CollectMediaExportEvents(
        exportEvents = viewModel.exportEvents,
        exportLaunchers = exportLaunchers,
        snackbarHostState = snackbarHostState
    )

    var showUi by remember { mutableStateOf(true) }
    var showOriginal by remember { mutableStateOf(false) }
    var isPeekingOriginal by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showReaderModeSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var userDualPageOverride by remember { mutableStateOf<Boolean?>(null) }

    val devicePosture = rememberDevicePosture()
    val effectiveShowOriginal = showOriginal || isPeekingOriginal
    val effectiveMode = uiState.effectiveReaderMode
    val isWebtoonMode = effectiveMode == ReaderMode.WEBTOON
    val isRtlMode = effectiveMode == ReaderMode.MANGA_RTL

    val view = LocalView.current
    val window = remember(view, context) { context.findActivity()?.window ?: (view.context as? Activity)?.window }

    DisposableEffect(window) {
        if (window == null) {
            onDispose {}
        } else {
            val insetsController = WindowCompat.getInsetsController(window, view)
            @Suppress("DEPRECATION")
            val prevStatusColor = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) window.statusBarColor else 0
            @Suppress("DEPRECATION")
            val prevNavColor = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) window.navigationBarColor else 0
            val prevLightStatus = insetsController.isAppearanceLightStatusBars
            val prevLightNav = insetsController.isAppearanceLightNavigationBars
            val prevBehavior = insetsController.systemBarsBehavior

            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            insetsController.isAppearanceLightStatusBars = false
            insetsController.isAppearanceLightNavigationBars = false
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

            onDispose {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                insetsController.systemBarsBehavior = prevBehavior
                insetsController.isAppearanceLightStatusBars = prevLightStatus
                insetsController.isAppearanceLightNavigationBars = prevLightNav
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = prevStatusColor
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = prevNavColor
                }
            }
        }
    }

    LaunchedEffect(showUi, window) {
        val win = window ?: return@LaunchedEffect
        val insetsController = WindowCompat.getInsetsController(win, view)
        if (showUi) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val isCompactTopBar = widthDp < 360
        val isShortViewport = heightDp < 460
        val isBookPosture = devicePosture is DevicePosture.Book
        val canUseDualPage = !isWebtoonMode &&
            uiState.totalPages > 1 &&
            supportsDualPageSpread(widthDp, heightDp, isBookPosture = isBookPosture)
        val isDualPageActive = canUseDualPage && (userDualPageOverride ?: isBookPosture)
        val spreads = remember(uiState.pages.size, isDualPageActive) {
            buildReaderSpreads(uiState.pages.size, isDualPageActive)
        }
        val hingeGapDp = (devicePosture as? DevicePosture.Book)?.hingeWidthDp?.coerceAtLeast(4.dp) ?: 4.dp
        val webtoonMaxWidthDp = resolveWebtoonMaxWidthDp(widthDp).dp

        if (showReaderModeSheet) {
            ReaderModePickerSheet(
                selectedMode = uiState.preferredReaderMode,
                effectiveMode = effectiveMode,
                canUseDualPage = canUseDualPage,
                isDualPageEnabled = isDualPageActive,
                onToggleDualPage = { enabled -> userDualPageOverride = enabled },
                onSelectMode = {
                    viewModel.setReaderMode(it)
                    showReaderModeSheet = false
                },
                onDismiss = { showReaderModeSheet = false }
            )
        }

        if (showSaveDialog) {
            AlertDialog(
                onDismissRequest = { showSaveDialog = false },
                icon = { Icon(Icons.Filled.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                title = { Text(stringResource(R.string.reader_save_options_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                showSaveDialog = false
                                exportLaunchers.runWithReadPermission {
                                    viewModel.saveCurrentPage()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.gallery_save_page))
                        }
                        OutlinedButton(
                            onClick = {
                                showSaveDialog = false
                                exportLaunchers.runWithReadPermission {
                                    viewModel.saveEntireChapter()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(pluralStringResource(R.plurals.reader_save_chapter_prompt, uiState.totalPages, uiState.totalPages))
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showSaveDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        if (showDeleteDialog) {
            AlertDialog(
                onDismissRequest = { showDeleteDialog = false },
                icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                title = { Text(stringResource(R.string.reader_dialog_delete_title)) },
                text = { Text(stringResource(R.string.reader_dialog_delete_msg)) },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.deleteCurrentItem(onDeleted = onNavigateBack)
                            showDeleteDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        var scale by remember { mutableFloatStateOf(1f) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        var offsetY by remember { mutableFloatStateOf(0f) }
        val coroutineScope = rememberCoroutineScope()
        val latestUiState by rememberUpdatedState(uiState)
        val latestSpreads by rememberUpdatedState(spreads)
        val latestIsDualPage by rememberUpdatedState(isDualPageActive)

        val pagerState = rememberPagerState(
            initialPage = spreadIndexForPage(uiState.currentPageIndex, isDualPageActive, spreads.size),
            pageCount = { latestSpreads.size }
        )
        val webtoonListState = rememberLazyListState(
            initialFirstVisibleItemIndex = uiState.currentPageIndex.coerceIn(0, (uiState.pages.size - 1).coerceAtLeast(0))
        )

        // Sync pager -> ViewModel in paged modes (single or dual-page spread)
        LaunchedEffect(pagerState, isWebtoonMode, isDualPageActive) {
            if (!isWebtoonMode) {
                snapshotFlow { pagerState.currentPage }.collect { spreadIdx ->
                    val current = latestUiState
                    val firstPageInSpread = latestSpreads.getOrNull(spreadIdx)?.firstOrNull()
                    if (firstPageInSpread != null &&
                        firstPageInSpread in current.pages.indices &&
                        firstPageInSpread != current.currentPageIndex
                    ) {
                        viewModel.goToPage(firstPageInSpread)
                    }
                }
            }
        }

        // Sync vertical scroll -> ViewModel in Webtoon mode
        LaunchedEffect(webtoonListState, isWebtoonMode) {
            if (isWebtoonMode) {
                snapshotFlow { webtoonListState.firstVisibleItemIndex }.collect { page ->
                    val current = latestUiState
                    if (page in current.pages.indices && page != current.currentPageIndex) {
                        viewModel.goToPage(page)
                    }
                }
            }
        }

        LaunchedEffect(uiState.currentPageIndex, uiState.pages.getOrNull(uiState.currentPageIndex)?.id, isWebtoonMode, isDualPageActive) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
        }

        var didSnapInitialPage by remember { mutableStateOf(false) }

        // External page updates (initial deep-link, scrubber jump, layout transition, or page deletion)
        LaunchedEffect(uiState.currentPageIndex, spreads.size, isWebtoonMode, isDualPageActive) {
            if (uiState.pages.isNotEmpty()) {
                val targetPage = uiState.currentPageIndex.coerceIn(0, uiState.pages.lastIndex)
                if (isWebtoonMode) {
                    if (webtoonListState.firstVisibleItemIndex != targetPage && !webtoonListState.isScrollInProgress) {
                        webtoonListState.scrollToItem(targetPage)
                    }
                } else if (spreads.isNotEmpty()) {
                    val targetSpread = spreadIndexForPage(targetPage, isDualPageActive, spreads.size)
                    if (pagerState.currentPage != targetSpread && !pagerState.isScrollInProgress) {
                        if (!didSnapInitialPage) {
                            pagerState.scrollToPage(targetSpread)
                        } else {
                            pagerState.animateScrollToPage(targetSpread)
                        }
                    }
                }
                didSnapInitialPage = true
            }
        }

        val navigateToPageIndex: (Int) -> Unit = { target ->
            val clamped = target.coerceIn(0, (uiState.pages.size - 1).coerceAtLeast(0))
            viewModel.goToPage(clamped)
            coroutineScope.launch {
                if (isWebtoonMode) {
                    webtoonListState.animateScrollToItem(clamped)
                } else if (latestSpreads.isNotEmpty()) {
                    val spreadTarget = spreadIndexForPage(clamped, latestIsDualPage, latestSpreads.size)
                    pagerState.animateScrollToPage(spreadTarget)
                }
            }
        }

        val navigateByStep: (Int) -> Unit = { delta ->
            val step = if (isDualPageActive) delta * 2 else delta
            navigateToPageIndex(uiState.currentPageIndex + step)
        }

        val triggerShare: () -> Unit = {
            uiState.translatedImagePath?.let { path ->
                val file = File(path)
                if (file.exists()) {
                    runCatching {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = android.content.ClipData.newRawUri(null, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.action_share)))
                    }
                }
            }
        }

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White
            )
        } else if (uiState.error != null) {
            Text(
                text = uiState.error!!,
                color = Color.Red,
                modifier = Modifier.align(Alignment.Center)
            )
        } else if (uiState.pages.isNotEmpty()) {
            if (isWebtoonMode) {
                // Continuous Vertical Webtoon Reader (Centered & Width-Capped on Tablets/Foldables)
                var webtoonZoomed by remember { mutableStateOf(false) }
                LazyColumn(
                    state = webtoonListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { showUi = !showUi },
                                onDoubleTap = { webtoonZoomed = !webtoonZoomed },
                                onLongPress = { isPeekingOriginal = true }
                            )
                        }
                        .pointerInput(isPeekingOriginal) {
                            if (isPeekingOriginal) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.none { it.pressed }) {
                                            isPeekingOriginal = false
                                            break
                                        }
                                    }
                                }
                            }
                        }
                        .graphicsLayer {
                            val z = if (webtoonZoomed) 1.65f else 1f
                            scaleX = z
                            scaleY = z
                        },
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    itemsIndexed(
                        items = uiState.pages,
                        key = { _, item -> item.id }
                    ) { _, pageItem ->
                        val pageImagePath = if (effectiveShowOriginal) {
                            pageItem.thumbnailPath
                        } else {
                            pageItem.resultPath.ifBlank { pageItem.thumbnailPath }
                        }
                        if (pageImagePath.isNotBlank()) {
                            AsyncImage(
                                model = pageImagePath,
                                contentDescription = stringResource(R.string.reader_page_desc),
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier
                                    .widthIn(max = webtoonMaxWidthDp)
                                    .fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                // Paged Reader (Single Page or Dual-Page Spread for Book Mode / Wide Tablets)
                HorizontalPager(
                    state = pagerState,
                    reverseLayout = isRtlMode,
                    beyondViewportPageCount = 1,
                    userScrollEnabled = scale <= 1.01f,
                    key = { spreadIdx ->
                        spreads.getOrNull(spreadIdx)?.joinToString("_") { idx ->
                            uiState.pages.getOrNull(idx)?.id?.toString() ?: idx.toString()
                        } ?: spreadIdx.toString()
                    },
                    modifier = Modifier.fillMaxSize()
                ) { spreadIdx ->
                    val pageIndices = spreads.getOrNull(spreadIdx) ?: return@HorizontalPager
                    val isCurrentSpread = spreadIdx == pagerState.currentPage

                    if (pageIndices.size == 2) {
                        val firstItem = uiState.pages.getOrNull(pageIndices[0])
                        val secondItem = uiState.pages.getOrNull(pageIndices[1])
                        if (firstItem != null && secondItem != null) {
                            val leftItem = if (isRtlMode) secondItem else firstItem
                            val rightItem = if (isRtlMode) firstItem else secondItem
                            DualPageSpreadViewport(
                                leftItem = leftItem,
                                rightItem = rightItem,
                                showOriginal = effectiveShowOriginal,
                                hingeGap = hingeGapDp,
                                isRtl = isRtlMode,
                                onToggleUi = { showUi = !showUi },
                                onNavigateRelative = { delta ->
                                    val nextSpread = (pagerState.currentPage + delta).coerceIn(0, spreads.lastIndex)
                                    if (nextSpread != pagerState.currentPage) {
                                        spreads.getOrNull(nextSpread)?.firstOrNull()?.let(navigateToPageIndex)
                                    }
                                },
                                onPeekOriginalChange = { peeking -> isPeekingOriginal = peeking }
                            )
                        }
                    } else {
                        val pageItem = uiState.pages.getOrNull(pageIndices.first()) ?: return@HorizontalPager
                        val pageImagePath = if (effectiveShowOriginal) {
                            pageItem.thumbnailPath
                        } else {
                            pageItem.resultPath.ifBlank { pageItem.thumbnailPath }
                        }

                        ZoomableReaderPage(
                            imagePath = pageImagePath,
                            isCurrentPage = isCurrentSpread,
                            scale = if (isCurrentSpread) scale else 1f,
                            offsetX = if (isCurrentSpread) offsetX else 0f,
                            offsetY = if (isCurrentSpread) offsetY else 0f,
                            enableEdgeTapNavigation = spreads.size > 1,
                            isRtl = isRtlMode,
                            onTransformChange = { newScale, newOffsetX, newOffsetY ->
                                scale = newScale
                                offsetX = newOffsetX
                                offsetY = newOffsetY
                            },
                            onToggleUi = { showUi = !showUi },
                            onNavigateRelative = { delta ->
                                val nextSpread = (pagerState.currentPage + delta).coerceIn(0, spreads.lastIndex)
                                if (nextSpread != pagerState.currentPage) {
                                    spreads.getOrNull(nextSpread)?.firstOrNull()?.let(navigateToPageIndex)
                                }
                            },
                            onPeekOriginalChange = { peeking -> isPeekingOriginal = peeking }
                        )
                    }
                }
            }
        }

        // Subtle Peek Original Indicator while user is holding the page
        AnimatedVisibility(
            visible = isPeekingOriginal,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(top = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
            ) {
                Text(
                    text = stringResource(R.string.reader_peeking_original),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Top UI
        AnimatedVisibility(
            visible = showUi,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut() + slideOutVertically(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val modeBadgeText = buildString {
                append(
                    when (effectiveMode) {
                        ReaderMode.WEBTOON -> stringResource(R.string.reader_mode_webtoon_short)
                        ReaderMode.MANGA_RTL -> stringResource(R.string.reader_mode_rtl_short)
                        else -> stringResource(R.string.reader_mode_ltr_short)
                    }
                )
                if (isDualPageActive) {
                    append(" • 2P")
                }
            }

            val currentSpreadIndices = if (isDualPageActive) {
                val spreadIdx = spreadIndexForPage(uiState.currentPageIndex, true, spreads.size)
                spreads.getOrNull(spreadIdx).orEmpty()
            } else emptyList()

            TopAppBar(
                title = {
                    Column {
                        val titleText = when {
                            isDualPageActive && currentSpreadIndices.size == 2 -> stringResource(
                                R.string.reader_spread_indicator,
                                currentSpreadIndices[0] + 1,
                                currentSpreadIndices[1] + 1,
                                uiState.totalPages
                            )
                            uiState.totalPages > 1 -> stringResource(
                                R.string.reader_page_indicator,
                                uiState.currentPageIndex + 1,
                                uiState.totalPages
                            )
                            else -> uiState.pages.firstOrNull()?.batchName?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.gallery_single_page_title)
                        }
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (uiState.totalPages > 1) {
                            Text(
                                text = modeBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = Color.White)
                    }
                },
                actions = {
                    // Reading Mode Switcher (only relevant for multi-page chapters)
                    if (uiState.totalPages > 1) {
                        IconButton(onClick = { showReaderModeSheet = true }) {
                            Icon(
                                imageVector = if (isWebtoonMode) Icons.Default.ViewDay else Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = stringResource(R.string.reader_mode_title),
                                tint = Color.White
                            )
                        }
                    }
                    // Save to Device
                    IconButton(
                        onClick = {
                            if (!isExporting) {
                                if (uiState.totalPages > 1) {
                                    showSaveDialog = true
                                } else {
                                    exportLaunchers.runWithReadPermission {
                                        viewModel.saveCurrentPage()
                                    }
                                }
                            }
                        },
                        enabled = !isExporting
                    ) {
                        if (isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = stringResource(R.string.action_save_to_gallery),
                                tint = Color.White
                            )
                        }
                    }

                    if (isCompactTopBar) {
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.gallery_item_more_desc),
                                    tint = Color.White
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_share)) },
                                    leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        triggerShare()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.action_delete),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showDeleteDialog = true
                                    }
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = triggerShare) {
                            Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.action_share), tint = Color.White)
                        }
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete), tint = Color.White)
                        }
                    }
                },
                windowInsets = WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                ),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.72f)
                )
            )
        }

        // Bottom HUD: Snackbar + Adaptive Edit FAB + Scrubber + Segmented Original/Translated Toggle
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        if (!showUi) {
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                            )
                        } else {
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                        }
                    )
                    .padding(bottom = 8.dp)
            )

            val openEditCurrentPage: () -> Unit = {
                val currentItem = uiState.pages.getOrNull(uiState.currentPageIndex)
                if (currentItem != null) {
                    onNavigateToTranslate("history:${currentItem.id}")
                } else {
                    val path = uiState.originalImagePath
                    if (path != null) {
                        val file = File(path)
                        if (file.exists()) {
                            val uri = android.net.Uri.fromFile(file).toString()
                            onNavigateToTranslate(uri)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showUi && !uiState.isLoading && uiState.error == null && uiState.pages.isNotEmpty(),
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(end = 16.dp, bottom = if (isShortViewport) 8.dp else 12.dp)
            ) {
                if (isShortViewport) {
                    SmallFloatingActionButton(
                        onClick = openEditCurrentPage,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.reader_edit_page_btn)
                        )
                    }
                } else {
                    ExtendedFloatingActionButton(
                        onClick = openEditCurrentPage,
                        icon = { Icon(imageVector = Icons.Default.Edit, contentDescription = null) },
                        text = {
                            Text(
                                text = stringResource(R.string.reader_edit_page_btn),
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            AnimatedVisibility(
                visible = showUi,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it }
            ) {
                val useSingleRowBottomHud = isShortViewport && widthDp >= 540
                val segmentedOriginalToggle: @Composable () -> Unit = {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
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
                                        if (!showOriginal) MaterialTheme.colorScheme.primary else Color.Transparent
                                    )
                                    .clickable { showOriginal = false }
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_show_translated),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (!showOriginal) FontWeight.Bold else FontWeight.Medium,
                                    color = if (!showOriginal) MaterialTheme.colorScheme.onPrimary else Color.White.copy(alpha = 0.88f),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(
                                        if (showOriginal) MaterialTheme.colorScheme.primary else Color.Transparent
                                    )
                                    .clickable { showOriginal = true }
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_show_original),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (showOriginal) FontWeight.Bold else FontWeight.Medium,
                                    color = if (showOriginal) MaterialTheme.colorScheme.onPrimary else Color.White.copy(alpha = 0.88f),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.78f),
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (useSingleRowBottomHud) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                    )
                                )
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.totalPages > 1) {
                                IconButton(
                                    onClick = { navigateByStep(-1) },
                                    enabled = uiState.currentPageIndex > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.reader_prev_page),
                                        tint = if (uiState.currentPageIndex > 0) Color.White else Color.Gray
                                    )
                                }

                                CompositionLocalProvider(
                                    LocalLayoutDirection provides if (isRtlMode) LayoutDirection.Rtl else LayoutDirection.Ltr
                                ) {
                                    Slider(
                                        value = uiState.currentPageIndex.toFloat(),
                                        onValueChange = { raw ->
                                            val idx = raw.roundToInt().coerceIn(0, uiState.totalPages - 1)
                                            if (idx != uiState.currentPageIndex) {
                                                navigateToPageIndex(idx)
                                            }
                                        },
                                        valueRange = 0f..(uiState.totalPages - 1).coerceAtLeast(1).toFloat(),
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                IconButton(
                                    onClick = { navigateByStep(+1) },
                                    enabled = uiState.currentPageIndex < uiState.totalPages - 1
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = stringResource(R.string.reader_next_page),
                                        tint = if (uiState.currentPageIndex < uiState.totalPages - 1) Color.White else Color.Gray
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }

                            segmentedOriginalToggle()
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                    )
                                )
                                .padding(horizontal = 12.dp, vertical = if (isShortViewport) 6.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(if (isShortViewport) 4.dp else 8.dp)
                        ) {
                            if (uiState.totalPages > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    IconButton(
                                        onClick = { navigateByStep(-1) },
                                        enabled = uiState.currentPageIndex > 0
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = stringResource(R.string.reader_prev_page),
                                            tint = if (uiState.currentPageIndex > 0) Color.White else Color.Gray
                                        )
                                    }

                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides if (isRtlMode) LayoutDirection.Rtl else LayoutDirection.Ltr
                                    ) {
                                        Slider(
                                            value = uiState.currentPageIndex.toFloat(),
                                            onValueChange = { raw ->
                                                val idx = raw.roundToInt().coerceIn(0, uiState.totalPages - 1)
                                                if (idx != uiState.currentPageIndex) {
                                                    navigateToPageIndex(idx)
                                                }
                                            },
                                            valueRange = 0f..(uiState.totalPages - 1).coerceAtLeast(1).toFloat(),
                                            colors = SliderDefaults.colors(
                                                thumbColor = MaterialTheme.colorScheme.primary,
                                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                                inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                                            ),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    IconButton(
                                        onClick = { navigateByStep(+1) },
                                        enabled = uiState.currentPageIndex < uiState.totalPages - 1
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = stringResource(R.string.reader_next_page),
                                            tint = if (uiState.currentPageIndex < uiState.totalPages - 1) Color.White else Color.Gray
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                segmentedOriginalToggle()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DualPageSpreadViewport(
    leftItem: TranslationHistoryItem,
    rightItem: TranslationHistoryItem,
    showOriginal: Boolean,
    hingeGap: Dp,
    isRtl: Boolean,
    onToggleUi: () -> Unit,
    onNavigateRelative: (Int) -> Unit,
    onPeekOriginalChange: (Boolean) -> Unit
) {
    val leftPath = if (showOriginal) leftItem.thumbnailPath else leftItem.resultPath.ifBlank { leftItem.thumbnailPath }
    val rightPath = if (showOriginal) rightItem.thumbnailPath else rightItem.resultPath.ifBlank { rightItem.thumbnailPath }
    var containerWidth by remember { mutableIntStateOf(0) }
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestOnToggleUi by rememberUpdatedState(onToggleUi)
    val latestOnNavigateRelative by rememberUpdatedState(onNavigateRelative)
    val latestOnPeekOriginalChange by rememberUpdatedState(onPeekOriginalChange)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerWidth = it.width }
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { latestOnPeekOriginalChange(true) },
                    onPress = {
                        tryAwaitRelease()
                        latestOnPeekOriginalChange(false)
                    },
                    onTap = { tapOffset ->
                        val width = containerWidth.toFloat()
                        if (width > 0f) {
                            val relX = tapOffset.x / width
                            when {
                                relX < 0.24f -> latestOnNavigateRelative(if (latestIsRtl) +1 else -1)
                                relX > 0.76f -> latestOnNavigateRelative(if (latestIsRtl) -1 else +1)
                                else -> latestOnToggleUi()
                            }
                        } else {
                            latestOnToggleUi()
                        }
                    }
                )
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterEnd
        ) {
            if (leftPath.isNotBlank()) {
                AsyncImage(
                    model = leftPath,
                    contentDescription = stringResource(R.string.reader_page_desc),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(modifier = Modifier.width(hingeGap))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterStart
        ) {
            if (rightPath.isNotBlank()) {
                AsyncImage(
                    model = rightPath,
                    contentDescription = stringResource(R.string.reader_page_desc),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderModePickerSheet(
    selectedMode: ReaderMode,
    effectiveMode: ReaderMode,
    canUseDualPage: Boolean,
    isDualPageEnabled: Boolean,
    onToggleDualPage: (Boolean) -> Unit,
    onSelectMode: (ReaderMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.reader_mode_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            if (canUseDualPage) {
                Surface(
                    onClick = { onToggleDualPage(!isDualPageEnabled) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isDualPageEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        if (isDualPageEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.reader_dual_page_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.reader_dual_page_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = isDualPageEnabled,
                            onCheckedChange = onToggleDualPage
                        )
                    }
                }
            }

            val autoResolvedName = when (effectiveMode) {
                ReaderMode.WEBTOON -> stringResource(R.string.reader_mode_webtoon_short)
                ReaderMode.MANGA_RTL -> stringResource(R.string.reader_mode_rtl_short)
                else -> stringResource(R.string.reader_mode_ltr_short)
            }

            val options = listOf(
                Triple(
                    ReaderMode.AUTO,
                    stringResource(R.string.reader_mode_auto_title),
                    stringResource(R.string.reader_mode_auto_desc, autoResolvedName)
                ),
                Triple(
                    ReaderMode.WEBTOON,
                    stringResource(R.string.reader_mode_webtoon_title),
                    stringResource(R.string.reader_mode_webtoon_desc)
                ),
                Triple(
                    ReaderMode.MANGA_RTL,
                    stringResource(R.string.reader_mode_rtl_title),
                    stringResource(R.string.reader_mode_rtl_desc)
                ),
                Triple(
                    ReaderMode.COMIC_LTR,
                    stringResource(R.string.reader_mode_ltr_title),
                    stringResource(R.string.reader_mode_ltr_desc)
                )
            )

            options.forEach { (mode, title, subtitle) ->
                val isSelected = selectedMode == mode
                Surface(
                    onClick = { onSelectMode(mode) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Interactive single page viewport inside [HorizontalPager].
 *
 * Supports 3-zone edge tap navigation (RTL/LTR aware), center tap to toggle HUD,
 * long-press to peek the original raw page, double-tap zoom, and pinch-to-zoom/pan.
 */
@Composable
private fun ZoomableReaderPage(
    imagePath: String,
    isCurrentPage: Boolean,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    enableEdgeTapNavigation: Boolean,
    isRtl: Boolean,
    onTransformChange: (Float, Float, Float) -> Unit,
    onToggleUi: () -> Unit,
    onNavigateRelative: (Int) -> Unit,
    onPeekOriginalChange: (Boolean) -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageIntrinsicSize by remember(imagePath) { mutableStateOf(Size.Zero) }
    val latestIsCurrentPage by rememberUpdatedState(isCurrentPage)
    val latestScale by rememberUpdatedState(scale)
    val latestOffsetX by rememberUpdatedState(offsetX)
    val latestOffsetY by rememberUpdatedState(offsetY)
    val latestContainerSize by rememberUpdatedState(containerSize)
    val latestImageSize by rememberUpdatedState(imageIntrinsicSize)
    val latestEnableEdgeTap by rememberUpdatedState(enableEdgeTapNavigation)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestOnTransformChange by rememberUpdatedState(onTransformChange)
    val latestOnToggleUi by rememberUpdatedState(onToggleUi)
    val latestOnNavigateRelative by rememberUpdatedState(onNavigateRelative)
    val latestOnPeekOriginalChange by rememberUpdatedState(onPeekOriginalChange)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { newSize ->
                val prevSize = containerSize
                if (prevSize != newSize) {
                    if (prevSize.width > 0 && prevSize.height > 0 &&
                        newSize.width > 0 && newSize.height > 0 &&
                        latestIsCurrentPage && latestScale > 1.01f
                    ) {
                        val (adjScale, adjX, adjY) = adjustReaderTransformForResize(
                            currentScale = latestScale,
                            currentOffsetX = latestOffsetX,
                            currentOffsetY = latestOffsetY,
                            oldW = prevSize.width.toFloat(),
                            oldH = prevSize.height.toFloat(),
                            newW = newSize.width.toFloat(),
                            newH = newSize.height.toFloat(),
                            imageW = latestImageSize.width,
                            imageH = latestImageSize.height
                        )
                        latestOnTransformChange(adjScale, adjX, adjY)
                    }
                    containerSize = newSize
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (!latestIsCurrentPage) return@detectTapGestures
                        val cSize = latestContainerSize
                        val iSize = latestImageSize
                        val (nextScale, nextX, nextY) = computeReaderDoubleTapTransform(
                            currentScale = latestScale,
                            tapPosition = tapOffset,
                            containerW = cSize.width.toFloat(),
                            containerH = cSize.height.toFloat(),
                            imageW = iSize.width,
                            imageH = iSize.height
                        )
                        latestOnTransformChange(nextScale, nextX, nextY)
                    },
                    onLongPress = {
                        if (latestIsCurrentPage) {
                            latestOnPeekOriginalChange(true)
                        }
                    },
                    onPress = {
                        tryAwaitRelease()
                        latestOnPeekOriginalChange(false)
                    },
                    onTap = { tapOffset ->
                        val width = latestContainerSize.width.toFloat()
                        if (latestEnableEdgeTap && latestScale <= 1.01f && width > 0f) {
                            val relX = tapOffset.x / width
                            when {
                                relX < 0.24f -> latestOnNavigateRelative(if (latestIsRtl) +1 else -1)
                                relX > 0.76f -> latestOnNavigateRelative(if (latestIsRtl) -1 else +1)
                                else -> latestOnToggleUi()
                            }
                        } else {
                            latestOnToggleUi()
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectViewportPinchPanGestures(
                    canHandle = { latestIsCurrentPage },
                    scaleProvider = { latestScale },
                    offsetXProvider = { latestOffsetX },
                    offsetYProvider = { latestOffsetY },
                    containerSizeProvider = { latestContainerSize },
                    imageSizeProvider = { latestImageSize },
                    onTransformChange = { nextScale, nextX, nextY ->
                        latestOnTransformChange(nextScale, nextX, nextY)
                    }
                )
            }
    ) {
        if (imagePath.isNotBlank()) {
            AsyncImage(
                model = imagePath,
                contentDescription = stringResource(R.string.reader_page_desc),
                contentScale = ContentScale.Fit,
                onSuccess = { success ->
                    val s = success.painter.intrinsicSize
                    if (s.width.isFinite() && s.height.isFinite() && s.width > 0f && s.height > 0f) {
                        imageIntrinsicSize = s
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        } else {
            Text(
                text = stringResource(R.string.gallery_no_image),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

internal fun computeReaderFitDimensions(
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Pair<Float, Float> = fitViewportDimensions(containerW, containerH, imageW, imageH)

internal fun clampReaderOffset(
    offsetX: Float,
    offsetY: Float,
    scale: Float,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Offset = clampViewportOffset(offsetX, offsetY, scale, containerW, containerH, imageW, imageH)

internal fun computeReaderDoubleTapTransform(
    currentScale: Float,
    tapPosition: Offset,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float,
    targetZoomScale: Float = 2.5f
): Triple<Float, Float, Float> = computeViewportDoubleTapTransform(
    currentScale = currentScale,
    tapPosition = tapPosition,
    containerW = containerW,
    containerH = containerH,
    imageW = imageW,
    imageH = imageH,
    targetZoomScale = targetZoomScale
)

internal fun adjustReaderTransformForResize(
    currentScale: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    oldW: Float,
    oldH: Float,
    newW: Float,
    newH: Float,
    imageW: Float,
    imageH: Float,
    maxScale: Float = 5f
): Triple<Float, Float, Float> = adjustViewportTransformForResize(
    currentScale = currentScale,
    currentOffsetX = currentOffsetX,
    currentOffsetY = currentOffsetY,
    oldW = oldW,
    oldH = oldH,
    newW = newW,
    newH = newH,
    imageW = imageW,
    imageH = imageH,
    maxScale = maxScale
)
