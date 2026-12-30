package com.yuu18id.mangatranslator.ui.batch

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.ui.theme.StatusSuccessGreen
import com.yuu18id.mangatranslator.ui.theme.resolveCenteredHorizontalPaddingDp
import kotlin.math.roundToInt

@Composable
internal fun BatchAlbumNameCard(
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
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = stringResource(R.string.album_rename_edit),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun BatchPinnedProgressHeader(
    isProcessing: Boolean,
    isAllCompleted: Boolean,
    total: Int,
    completed: Int,
    failed: Int,
    activePageNumber: Int?,
    progress: Float,
    filterCounts: BatchFilterCounts,
    selectedFilter: BatchPageFilter,
    horizontalPadding: Dp,
    onSelectFilter: (BatchPageFilter) -> Unit,
    onJumpToActive: (() -> Unit)?
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clampedProgress,
        label = "batch_overall_progress"
    )

    val surfaceBase = MaterialTheme.colorScheme.surface
    val containerColor = when {
        isProcessing -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f).compositeOver(surfaceBase)
        failed > 0 -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f).compositeOver(surfaceBase)
        isAllCompleted -> StatusSuccessGreen.copy(alpha = 0.14f).compositeOver(surfaceBase)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f).compositeOver(surfaceBase)
    }

    val indicatorColor = when {
        isProcessing -> MaterialTheme.colorScheme.primary
        failed > 0 -> MaterialTheme.colorScheme.error
        isAllCompleted -> StatusSuccessGreen
        else -> MaterialTheme.colorScheme.primary
    }

    val statusTitle = when {
        isProcessing && activePageNumber != null ->
            stringResource(R.string.batch_progress_active_page, activePageNumber)
        isProcessing -> stringResource(R.string.batch_status_in_progress)
        failed > 0 -> stringResource(R.string.batch_status_error)
        isAllCompleted -> stringResource(R.string.batch_status_all_done)
        else -> stringResource(R.string.batch_progress_partial)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = containerColor,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    isProcessing -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    failed > 0 -> Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    isAllCompleted -> Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccessGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "$completed/$total",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (onJumpToActive != null) {
                    Surface(
                        onClick = onJumpToActive,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = stringResource(R.string.batch_jump_to_active),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = filterCounts.showFilterBar,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = horizontalPadding)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BatchStatusFilterPill(
                        label = stringResource(R.string.batch_filter_all, filterCounts.all),
                        selected = selectedFilter == BatchPageFilter.ALL,
                        onClick = { onSelectFilter(BatchPageFilter.ALL) }
                    )
                    if (filterCounts.done > 0) {
                        BatchStatusFilterPill(
                            label = stringResource(R.string.batch_filter_done, filterCounts.done),
                            selected = selectedFilter == BatchPageFilter.DONE,
                            accentColor = StatusSuccessGreen,
                            onClick = { onSelectFilter(BatchPageFilter.DONE) }
                        )
                    }
                    if (filterCounts.failed > 0) {
                        BatchStatusFilterPill(
                            label = stringResource(R.string.batch_filter_failed, filterCounts.failed),
                            selected = selectedFilter == BatchPageFilter.FAILED,
                            accentColor = MaterialTheme.colorScheme.error,
                            onClick = { onSelectFilter(BatchPageFilter.FAILED) }
                        )
                    }
                    if (filterCounts.queued > 0) {
                        BatchStatusFilterPill(
                            label = stringResource(R.string.batch_filter_queued, filterCounts.queued),
                            selected = selectedFilter == BatchPageFilter.QUEUED,
                            onClick = { onSelectFilter(BatchPageFilter.QUEUED) }
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { animatedProgress },
                color = indicatorColor,
                trackColor = indicatorColor.copy(alpha = 0.18f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
            )
        }
    }
}

@Composable
private fun BatchStatusFilterPill(
    label: String,
    selected: Boolean,
    accentColor: Color? = null,
    onClick: () -> Unit
) {
    val activeBg = accentColor ?: MaterialTheme.colorScheme.primary
    val activeContent = if (accentColor != null) Color.White else MaterialTheme.colorScheme.onPrimary
    val containerColor = if (selected) {
        activeBg
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    }
    val contentColor = when {
        selected -> activeContent
        accentColor != null -> accentColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when {
        selected -> activeBg
        accentColor != null -> accentColor.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
internal fun BatchActionButtonsRow(
    isProcessing: Boolean,
    isAllCompleted: Boolean,
    totalCount: Int,
    completedCount: Int,
    failedCount: Int,
    isUltraNarrowBar: Boolean,
    onStartBatch: () -> Unit,
    onCancel: () -> Unit,
    onRetryFailed: () -> Unit,
    onReadChapter: () -> Unit,
    onNewBatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pendingCount = (totalCount - completedCount).coerceAtLeast(0)
    Row(
        modifier = modifier.fillMaxWidth(),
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

@Composable
internal fun BatchBottomActionBar(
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

            BatchActionButtonsRow(
                isProcessing = isProcessing,
                isAllCompleted = isAllCompleted,
                totalCount = totalCount,
                completedCount = completedCount,
                failedCount = failedCount,
                isUltraNarrowBar = isUltraNarrowBar,
                onStartBatch = onStartBatch,
                onCancel = onCancel,
                onRetryFailed = onRetryFailed,
                onReadChapter = onReadChapter,
                onNewBatch = onNewBatch,
                modifier = Modifier.padding(horizontal = barHorizontalPad, vertical = 12.dp)
            )
        }
    }
}

@Composable
internal fun UploadSourceOptionCard(
    icon: ImageVector,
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
