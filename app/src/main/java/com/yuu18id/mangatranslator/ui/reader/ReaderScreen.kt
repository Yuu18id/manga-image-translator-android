package com.yuu18id.mangatranslator.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.ui.gallery.rememberMediaExportLaunchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    translationId: String? = null,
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

    LaunchedEffect(Unit) {
        viewModel.exportEvents.collect { event ->
            when (event) {
                is ReaderExportEvent.Success -> {
                    val msg = if (event.count == 1) {
                        context.getString(R.string.gallery_save_success_single)
                    } else {
                        context.getString(R.string.gallery_save_success_multiple, event.count)
                    }
                    snackbarHostState.showSnackbar(msg)
                }
                is ReaderExportEvent.NeedsWriteConsent -> {
                    exportLaunchers.launchWriteConsent(event.intentSender)
                }
                ReaderExportEvent.ConsentDenied -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_replace_denied))
                }
                ReaderExportEvent.ReadPermissionRequired -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_read_permission_required))
                }
                ReaderExportEvent.OverwriteBlockedByProtectedFile -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_protected_overwrite_blocked))
                }
                is ReaderExportEvent.Error -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    var showUi by remember { mutableStateOf(true) }
    var showOriginal by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }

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
                    WindowCompat.setDecorFitsSystemWindows(window, true)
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
                        Text(stringResource(R.string.reader_save_chapter_prompt, uiState.totalPages))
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

    val pagerState = rememberPagerState(
        initialPage = uiState.currentPageIndex.coerceIn(0, (uiState.pages.size - 1).coerceAtLeast(0)),
        pageCount = { latestUiState.pages.size }
    )

    // Two-way sync: Swipe in HorizontalPager -> ReaderViewModel & reset zoom when active page changes
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            val current = latestUiState
            if (page in current.pages.indices && page != current.currentPageIndex) {
                viewModel.goToPage(page)
            }
        }
    }

    LaunchedEffect(uiState.currentPageIndex, uiState.pages.getOrNull(uiState.currentPageIndex)?.id) {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    var didSnapInitialPage by remember { mutableStateOf(false) }

    // External page updates (e.g. initial deep-link page or page deletion clamping currentPageIndex)
    LaunchedEffect(uiState.currentPageIndex, uiState.pages.size) {
        if (uiState.pages.isNotEmpty()) {
            val target = uiState.currentPageIndex.coerceIn(0, uiState.pages.lastIndex)
            if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
                if (!didSnapInitialPage) {
                    pagerState.scrollToPage(target)
                } else {
                    pagerState.animateScrollToPage(target)
                }
            }
            didSnapInitialPage = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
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
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                // Allow seamless horizontal swipe whenever page is at 1x zoom; lock pager while zoomed so 1-finger pan works.
                userScrollEnabled = scale <= 1.01f,
                key = { idx -> uiState.pages.getOrNull(idx)?.id ?: idx },
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val pageItem = uiState.pages[pageIndex]
                val pageImagePath = if (showOriginal) {
                    pageItem.thumbnailPath
                } else {
                    pageItem.resultPath.ifBlank { pageItem.thumbnailPath }
                }
                val isCurrentPage = pageIndex == pagerState.currentPage

                ZoomableReaderPage(
                    imagePath = pageImagePath,
                    isCurrentPage = isCurrentPage,
                    scale = if (isCurrentPage) scale else 1f,
                    offsetX = if (isCurrentPage) offsetX else 0f,
                    offsetY = if (isCurrentPage) offsetY else 0f,
                    onTransformChange = { newScale, newOffsetX, newOffsetY ->
                        scale = newScale
                        offsetX = newOffsetX
                        offsetY = newOffsetY
                    },
                    onToggleUi = { showUi = !showUi }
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
            TopAppBar(
                title = {
                    if (uiState.totalPages > 1) {
                        Text(
                            text = stringResource(R.string.reader_page_indicator, uiState.currentPageIndex + 1, uiState.totalPages),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White
                        )
                    } else {
                        Text("")
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = Color.White)
                    }
                },
                actions = {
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
                    IconButton(onClick = {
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
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.action_share), tint = Color.White)
                    }
                    IconButton(onClick = { showDeleteDialog = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete), tint = Color.White)
                    }
                },
                windowInsets = WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                ),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.65f)
                )
            )
        }

        // Bottom HUD: coordinated Snackbar + Standard Edit & Re-Translate FAB + BottomAppBar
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

            AnimatedVisibility(
                visible = showUi && !uiState.isLoading && uiState.error == null && uiState.pages.isNotEmpty(),
                enter = fadeIn() + scaleIn(initialScale = 0.85f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(end = 16.dp, bottom = 16.dp)
            ) {
                FloatingActionButton(
                    onClick = {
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
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResource(R.string.translate_edit_title)
                    )
                }
            }

            // Bottom UI with Page Navigation & Original Switch
            AnimatedVisibility(
                visible = showUi,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it }
            ) {
                BottomAppBar(
                    windowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    ),
                    containerColor = Color.Black.copy(alpha = 0.65f),
                    contentColor = Color.White
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Previous Page Button (animated via HorizontalPager)
                        if (uiState.totalPages > 1) {
                            IconButton(
                                onClick = {
                                    val prev = (pagerState.currentPage - 1).coerceAtLeast(0)
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(prev)
                                    }
                                },
                                enabled = uiState.currentPageIndex > 0
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.reader_prev_page),
                                    tint = if (uiState.currentPageIndex > 0) Color.White else Color.Gray,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(32.dp))
                        }

                        // Original Toggle Switch
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.reader_show_translated),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (!showOriginal) MaterialTheme.colorScheme.primary else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(
                                checked = showOriginal,
                                onCheckedChange = { showOriginal = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.primary,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.primary,
                                    checkedTrackColor = Color.Gray,
                                    uncheckedTrackColor = Color.Gray
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.reader_show_original),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (showOriginal) MaterialTheme.colorScheme.primary else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }

                        // Next Page Button (animated via HorizontalPager)
                        if (uiState.totalPages > 1) {
                            IconButton(
                                onClick = {
                                    val next = (pagerState.currentPage + 1).coerceAtMost((uiState.pages.size - 1).coerceAtLeast(0))
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(next)
                                    }
                                },
                                enabled = uiState.currentPageIndex < uiState.totalPages - 1
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.reader_next_page),
                                    tint = if (uiState.currentPageIndex < uiState.totalPages - 1) Color.White else Color.Gray,
                                    modifier = Modifier.size(26.dp).graphicsLayer { rotationZ = 180f }
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(32.dp))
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
 * Leaves unzoomed 1-finger horizontal drags unconsumed so [HorizontalPager] handles swipes natively,
 * while intercepting 2-finger pinch-to-zoom and zoomed-in 1-finger panning cleanly within bounds.
 */
@Composable
private fun ZoomableReaderPage(
    imagePath: String,
    isCurrentPage: Boolean,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    onTransformChange: (Float, Float, Float) -> Unit,
    onToggleUi: () -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageIntrinsicSize by remember(imagePath) { mutableStateOf(Size.Zero) }
    val latestIsCurrentPage by rememberUpdatedState(isCurrentPage)
    val latestScale by rememberUpdatedState(scale)
    val latestOffsetX by rememberUpdatedState(offsetX)
    val latestOffsetY by rememberUpdatedState(offsetY)
    val latestContainerSize by rememberUpdatedState(containerSize)
    val latestImageSize by rememberUpdatedState(imageIntrinsicSize)
    val latestOnTransformChange by rememberUpdatedState(onTransformChange)
    val latestOnToggleUi by rememberUpdatedState(onToggleUi)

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
                    onTap = {
                        latestOnToggleUi()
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
                        if (!canceled) {
                            val pressedCount = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (!isPinchActive && (pressedCount > 1 || abs(zoomChange - 1f) > 0.01f)) {
                                isPinchActive = true
                            }

                            val currentScale = latestScale
                            val shouldHandle = pressedCount > 1 || isPinchActive || currentScale > 1.01f
                            if (shouldHandle) {
                                val cSize = latestContainerSize
                                val iSize = latestImageSize
                                val (nextScale, nextX, nextY) = computeReaderPinchTransform(
                                    currentScale = currentScale,
                                    currentOffsetX = latestOffsetX,
                                    currentOffsetY = latestOffsetY,
                                    zoomChange = zoomChange,
                                    panChange = panChange,
                                    centroid = event.calculateCentroid(useCurrent = false),
                                    containerW = cSize.width.toFloat(),
                                    containerH = cSize.height.toFloat(),
                                    imageW = iSize.width,
                                    imageH = iSize.height
                                )
                                latestOnTransformChange(nextScale, nextX, nextY)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        if (imagePath.isNotBlank()) {
            AsyncImage(
                model = imagePath,
                contentDescription = "Manga Page",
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
): Pair<Float, Float> {
    if (containerW <= 0f || containerH <= 0f) return 0f to 0f
    if (imageW <= 0f || imageH <= 0f) return containerW to containerH
    val baseScale = min(containerW / imageW, containerH / imageH)
    return (imageW * baseScale) to (imageH * baseScale)
}

internal fun clampReaderOffset(
    offsetX: Float,
    offsetY: Float,
    scale: Float,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Offset {
    val (fitW, fitH) = computeReaderFitDimensions(containerW, containerH, imageW, imageH)
    val maxX = max(0f, (fitW * scale - containerW) / 2f)
    val maxY = max(0f, (fitH * scale - containerH) / 2f)
    return Offset(
        x = offsetX.coerceIn(-maxX, maxX),
        y = offsetY.coerceIn(-maxY, maxY)
    )
}

internal fun computeReaderPinchTransform(
    currentScale: Float,
    currentOffsetX: Float,
    currentOffsetY: Float,
    zoomChange: Float,
    panChange: Offset,
    centroid: Offset,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float,
    maxScale: Float = 5f
): Triple<Float, Float, Float> {
    val safeScale = currentScale.coerceAtLeast(1f)
    val newScale = (safeScale * zoomChange).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val centerX = containerW / 2f
    val centerY = containerH / 2f
    val scaleFactor = newScale / safeScale
    val unclampedX = (currentOffsetX - (centroid.x - centerX)) * scaleFactor + (centroid.x - centerX) + panChange.x
    val unclampedY = (currentOffsetY - (centroid.y - centerY)) * scaleFactor + (centroid.y - centerY) + panChange.y
    val clamped = clampReaderOffset(unclampedX, unclampedY, newScale, containerW, containerH, imageW, imageH)
    return Triple(newScale, clamped.x, clamped.y)
}

internal fun computeReaderDoubleTapTransform(
    currentScale: Float,
    tapPosition: Offset,
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float,
    targetZoomScale: Float = 2.5f
): Triple<Float, Float, Float> {
    if (currentScale > 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val unclampedX = -(tapPosition.x - containerW / 2f) * (targetZoomScale - 1f)
    val unclampedY = -(tapPosition.y - containerH / 2f) * (targetZoomScale - 1f)
    val clamped = clampReaderOffset(unclampedX, unclampedY, targetZoomScale, containerW, containerH, imageW, imageH)
    return Triple(targetZoomScale, clamped.x, clamped.y)
}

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
): Triple<Float, Float, Float> {
    if (oldW <= 0f || oldH <= 0f || newW <= 0f || newH <= 0f) {
        return Triple(currentScale, currentOffsetX, currentOffsetY)
    }
    if (currentScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val (oldFitW, _) = computeReaderFitDimensions(oldW, oldH, imageW, imageH)
    val (newFitW, _) = computeReaderFitDimensions(newW, newH, imageW, imageH)
    if (oldFitW <= 0f || newFitW <= 0f) {
        return Triple(currentScale, currentOffsetX, currentOffsetY)
    }
    val prevRenderedW = oldFitW * currentScale
    val newScale = (prevRenderedW / newFitW).coerceIn(1f, maxScale)
    if (newScale <= 1.01f) {
        return Triple(1f, 0f, 0f)
    }
    val ratio = (newFitW * newScale) / prevRenderedW
    val clamped = clampReaderOffset(
        offsetX = currentOffsetX * ratio,
        offsetY = currentOffsetY * ratio,
        scale = newScale,
        containerW = newW,
        containerH = newH,
        imageW = imageW,
        imageH = imageH
    )
    return Triple(newScale, clamped.x, clamped.y)
}
