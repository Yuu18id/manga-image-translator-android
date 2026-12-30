package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintOperation
import com.yuu18id.mangatranslator.data.ml.inpainting.InpaintTextOverlayMode
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
internal fun InpaintModeBottomPanel(
    operation: InpaintOperation,
    canUseAiClean: Boolean,
    canUseRestore: Boolean,
    isEraser: Boolean,
    brushRadiusPx: Float,
    minBrushRadius: Float,
    maxBrushRadius: Float,
    textOverlayMode: InpaintTextOverlayMode,
    hasStagedPaintStrokes: Boolean,
    hasAnyStagedStrokes: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isApplying: Boolean,
    errorMessage: String?,
    onSelectOperation: (InpaintOperation) -> Unit,
    onToggleEraser: (Boolean) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onCycleTextOverlay: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearStaged: () -> Unit,
    onApply: () -> Unit,
    onDoneMode: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Row 1: Operation mode (AI Clean / Restore), Brush/Eraser toggle, and Text Overlay cycle
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackInpaintRow1 = maxWidth < 340.dp

                val operationSwitcher: @Composable (Modifier) -> Unit = { switcherMod ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = switcherMod
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isClean = operation == InpaintOperation.AI_CLEAN
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (isClean) MaterialTheme.colorScheme.errorContainer else Color.Transparent)
                                    .clickable(enabled = canUseAiClean && !isApplying) {
                                        onSelectOperation(InpaintOperation.AI_CLEAN)
                                    }
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = null,
                                        tint = when {
                                            !canUseAiClean -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            isClean -> MaterialTheme.colorScheme.onErrorContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.typeset_inpaint_tool_clean),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isClean) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        color = when {
                                            !canUseAiClean -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            isClean -> MaterialTheme.colorScheme.onErrorContainer
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }

                            if (canUseRestore) {
                                val isRestore = operation == InpaintOperation.RESTORE_ORIGINAL
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (isRestore) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                        .clickable(enabled = !isApplying) {
                                            onSelectOperation(InpaintOperation.RESTORE_ORIGINAL)
                                        }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Restore,
                                            contentDescription = null,
                                            tint = if (isRestore) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.typeset_inpaint_tool_restore),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (isRestore) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isRestore) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val eraserTogglePill: @Composable (Modifier) -> Unit = { pillMod ->
                    Surface(
                        onClick = { if (!isApplying) onToggleEraser(!isEraser) },
                        enabled = !isApplying,
                        shape = RoundedCornerShape(12.dp),
                        color = if (isEraser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isEraser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = pillMod
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (isEraser) Icons.Default.AutoFixOff else Icons.Default.Brush,
                                contentDescription = stringResource(
                                    if (isEraser) R.string.typeset_inpaint_tool_eraser else R.string.typeset_inpaint_tool_brush
                                ),
                                tint = if (isEraser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(if (isEraser) R.string.typeset_inpaint_tool_eraser else R.string.typeset_inpaint_tool_brush),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isEraser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val overlayCyclePill: @Composable (Modifier) -> Unit = { pillMod ->
                    Surface(
                        onClick = onCycleTextOverlay,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = pillMod
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = when (textOverlayMode) {
                                    InpaintTextOverlayMode.HIDDEN -> Icons.Default.LayersClear
                                    InpaintTextOverlayMode.DIMMED -> Icons.Default.Opacity
                                    InpaintTextOverlayMode.FULL -> Icons.Default.TextFields
                                },
                                contentDescription = stringResource(R.string.typeset_inpaint_text_overlay),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(
                                    when (textOverlayMode) {
                                        InpaintTextOverlayMode.DIMMED -> R.string.typeset_inpaint_text_dim
                                        InpaintTextOverlayMode.HIDDEN -> R.string.typeset_inpaint_text_hide
                                        InpaintTextOverlayMode.FULL -> R.string.typeset_inpaint_text_show
                                    }
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (stackInpaintRow1) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        operationSwitcher(Modifier.fillMaxWidth())
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            eraserTogglePill(Modifier.weight(1f))
                            overlayCyclePill(Modifier.weight(1f))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        operationSwitcher(Modifier.weight(1f))
                        eraserTogglePill(Modifier)
                        overlayCyclePill(Modifier)
                    }
                }
            }

            // Row 2: Brush Size Slider + Visual Preview Dot
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val radiusSpan = (maxBrushRadius - minBrushRadius).coerceAtLeast(1f)
                val clampedRadius = brushRadiusPx.coerceIn(minBrushRadius, maxBrushRadius)
                val sliderProgress = sqrt(((clampedRadius - minBrushRadius) / radiusSpan).coerceIn(0f, 1f))
                val previewDp = (sliderProgress * 18f + 6f).dp
                val previewTint = when {
                    isEraser -> MaterialTheme.colorScheme.secondary
                    operation == InpaintOperation.AI_CLEAN -> Color(0xFFE53935)
                    else -> Color(0xFF00ACC1)
                }
                Box(
                    modifier = Modifier.size(26.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(previewDp)
                            .background(previewTint.copy(alpha = 0.75f), CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    )
                }

                Slider(
                    value = sliderProgress,
                    onValueChange = { t ->
                        val nextRadius = minBrushRadius + radiusSpan * (t * t)
                        onBrushRadiusChange(nextRadius.coerceIn(minBrushRadius, maxBrushRadius))
                    },
                    valueRange = 0f..1f,
                    enabled = !isApplying,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "${(brushRadiusPx * 2f).roundToInt()} px",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 48.dp)
                )
            }

            // Row 3: Undo, Redo, Clear, Done & Primary Apply CTA
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wrapActionRow = maxWidth < 330.dp

                val historyToolsRow: @Composable () -> Unit = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onUndo,
                            enabled = canUndo,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.typeset_inpaint_undo)
                            )
                        }
                        IconButton(
                            onClick = onRedo,
                            enabled = canRedo,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.typeset_inpaint_redo)
                            )
                        }
                        TextButton(
                            onClick = onClearStaged,
                            enabled = hasAnyStagedStrokes && !isApplying,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.typeset_inpaint_clear),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }
                }

                val applyActionsRow: @Composable (Boolean) -> Unit = { fillWidth ->
                    Row(
                        modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDoneMode,
                            enabled = !isApplying,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = if (fillWidth) Modifier.weight(1f) else Modifier
                        ) {
                            Text(
                                text = stringResource(R.string.typeset_inpaint_done),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val canApply = hasStagedPaintStrokes && !isApplying &&
                            (operation != InpaintOperation.AI_CLEAN || canUseAiClean)
                        Button(
                            onClick = onApply,
                            enabled = canApply,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = if (fillWidth) Modifier.weight(1.3f) else Modifier
                        ) {
                            if (isApplying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(
                                    if (operation == InpaintOperation.AI_CLEAN) R.string.typeset_inpaint_apply_clean
                                    else R.string.typeset_inpaint_apply_restore
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (wrapActionRow) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        historyToolsRow()
                        applyActionsRow(true)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        historyToolsRow()
                        applyActionsRow(false)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditorToolStrip(
    isAddBoxMode: Boolean,
    canEnterInpaintMode: Boolean,
    hasSelection: Boolean,
    hasCopiedBlock: Boolean,
    hasBlockChanges: Boolean = false,
    enabled: Boolean,
    onToggleAddBox: () -> Unit,
    onEnterInpaint: () -> Unit,
    onOpenPresets: () -> Unit,
    onRequestResetBlocks: () -> Unit = {},
    onCopySelected: () -> Unit,
    onPasteCopied: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EditorToolPill(
                        icon = if (isAddBoxMode) Icons.Default.Check else Icons.Default.AddBox,
                        label = stringResource(R.string.typeset_tool_add_box_short),
                        selected = isAddBoxMode,
                        enabled = enabled,
                        onClick = onToggleAddBox
                    )

                    if (canEnterInpaintMode) {
                        EditorToolPill(
                            icon = Icons.Default.Brush,
                            label = stringResource(R.string.typeset_tool_inpaint_short),
                            selected = false,
                            enabled = enabled,
                            onClick = onEnterInpaint
                        )
                    }

                    EditorToolPill(
                        icon = Icons.Default.Style,
                        label = stringResource(R.string.typeset_tool_presets_short),
                        selected = false,
                        enabled = enabled,
                        onClick = onOpenPresets
                    )

                    if (hasBlockChanges) {
                        EditorToolPill(
                            icon = Icons.Default.Refresh,
                            label = stringResource(R.string.action_reset),
                            selected = false,
                            enabled = enabled,
                            onClick = onRequestResetBlocks
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AnimatedVisibility(
                        visible = hasSelection,
                        enter = fadeIn() + scaleIn(initialScale = 0.92f),
                        exit = fadeOut() + scaleOut(targetScale = 0.92f)
                    ) {
                        Surface(
                            onClick = onCopySelected,
                            enabled = enabled,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.typeset_action_copy),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = hasCopiedBlock,
                        enter = fadeIn() + scaleIn(initialScale = 0.92f),
                        exit = fadeOut() + scaleOut(targetScale = 0.92f)
                    ) {
                        Surface(
                            onClick = onPasteCopied,
                            enabled = enabled,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = stringResource(R.string.typeset_action_paste),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = hasSelection,
                        enter = fadeIn() + scaleIn(initialScale = 0.92f),
                        exit = fadeOut() + scaleOut(targetScale = 0.92f)
                    ) {
                        Surface(
                            onClick = onDeleteSelected,
                            enabled = enabled,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun EditorToolPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
