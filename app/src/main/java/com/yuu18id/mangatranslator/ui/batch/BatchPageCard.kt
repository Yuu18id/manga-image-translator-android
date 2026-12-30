package com.yuu18id.mangatranslator.ui.batch

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.BatchPageItem
import com.yuu18id.mangatranslator.domain.model.BatchPageStatus
import com.yuu18id.mangatranslator.domain.model.PipelineStage
import com.yuu18id.mangatranslator.ui.theme.StatusSuccessGreen
import java.io.File

@Composable
fun BatchPageCard(
    item: BatchPageItem,
    index: Int,
    totalCount: Int,
    isProcessingActive: Boolean,
    showRemoveButton: Boolean = true,
    allowReorder: Boolean = true,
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
            File(item.resultPath)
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

    val surfaceBase = MaterialTheme.colorScheme.surface
    val cardContainerColor = when (item.status) {
        BatchPageStatus.PROCESSING ->
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f).compositeOver(surfaceBase)
        BatchPageStatus.COMPLETED -> MaterialTheme.colorScheme.surfaceContainerLow
        BatchPageStatus.FAILED ->
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f).compositeOver(surfaceBase)
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val cardBorderColor = when (item.status) {
        BatchPageStatus.PROCESSING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        BatchPageStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpenPage != null) Modifier.clickable(onClick = onOpenPage) else Modifier),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = cardContainerColor),
        border = BorderStroke(1.dp, cardBorderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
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
                val showInlinePageNumber = item.status == BatchPageStatus.COMPLETED ||
                    item.status == BatchPageStatus.PROCESSING ||
                    item.status == BatchPageStatus.FAILED
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (showInlinePageNumber) {
                        Text(
                            text = "#${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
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
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_typeset), style = MaterialTheme.typography.labelSmall)
                    }
                    if (showRemoveButton) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_remove),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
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
                        modifier = Modifier.height(38.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_remove),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    if (allowReorder) {
                        IconButton(
                            onClick = onMoveUp,
                            enabled = index > 0,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.action_move_up), modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onMoveDown,
                            enabled = index < totalCount - 1,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = stringResource(R.string.action_move_down), modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_remove),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
