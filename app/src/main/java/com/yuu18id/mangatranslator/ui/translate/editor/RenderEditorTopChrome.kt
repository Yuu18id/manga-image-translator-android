package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.yuu18id.mangatranslator.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RenderEditorTopBar(
    isInpaintMode: Boolean,
    isEyedropperActive: Boolean,
    isPaintStyleMode: Boolean,
    isApplyingInpaint: Boolean,
    hasOriginalBitmap: Boolean,
    showOriginalImage: Boolean,
    canUndoBlocks: Boolean,
    canRedoBlocks: Boolean,
    hasBlockChanges: Boolean,
    isAddBoxMode: Boolean,
    canEnterInpaintMode: Boolean,
    hasSelection: Boolean,
    hasCopiedBlock: Boolean,
    onBackClick: () -> Unit,
    onToggleShowOriginal: () -> Unit,
    onUndoBlocks: () -> Unit,
    onRedoBlocks: () -> Unit,
    onRequestResetBlocks: () -> Unit,
    onToggleAddBox: () -> Unit,
    onEnterInpaint: () -> Unit,
    onOpenPresets: () -> Unit,
    onCopySelected: () -> Unit,
    onPasteCopied: () -> Unit,
    onDeleteSelected: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        TopAppBar(
            title = {
                Text(
                    text = stringResource(
                        if (isInpaintMode) R.string.typeset_action_inpaint_mode
                        else R.string.typeset_title
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            },
            navigationIcon = {
                IconButton(
                    enabled = !isApplyingInpaint,
                    onClick = onBackClick
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back)
                    )
                }
            },
            actions = {
                if (hasOriginalBitmap) {
                    IconButton(onClick = onToggleShowOriginal) {
                        Icon(
                            imageVector = if (showOriginalImage) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (showOriginalImage) {
                                stringResource(R.string.typeset_show_translated)
                            } else {
                                stringResource(R.string.typeset_show_original)
                            },
                            tint = if (showOriginalImage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!isInpaintMode) {
                    IconButton(
                        enabled = canUndoBlocks && !isApplyingInpaint,
                        onClick = onUndoBlocks
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = stringResource(R.string.typeset_inpaint_undo)
                        )
                    }

                    IconButton(
                        enabled = canRedoBlocks && !isApplyingInpaint,
                        onClick = onRedoBlocks
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = stringResource(R.string.typeset_inpaint_redo)
                        )
                    }

                    IconButton(
                        enabled = hasBlockChanges,
                        onClick = onRequestResetBlocks
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_reset)
                        )
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        AnimatedVisibility(
            visible = !isInpaintMode && !isEyedropperActive && !isPaintStyleMode,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            EditorToolStrip(
                isAddBoxMode = isAddBoxMode,
                canEnterInpaintMode = canEnterInpaintMode,
                hasSelection = hasSelection,
                hasCopiedBlock = hasCopiedBlock,
                enabled = !isApplyingInpaint,
                onToggleAddBox = onToggleAddBox,
                onEnterInpaint = onEnterInpaint,
                onOpenPresets = onOpenPresets,
                onCopySelected = onCopySelected,
                onPasteCopied = onPasteCopied,
                onDeleteSelected = onDeleteSelected
            )
        }
    }
}
