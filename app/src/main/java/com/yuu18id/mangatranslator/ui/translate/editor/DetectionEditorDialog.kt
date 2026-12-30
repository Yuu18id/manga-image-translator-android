package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.ui.theme.DevicePosture
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.rememberDevicePosture
import com.yuu18id.mangatranslator.ui.theme.resolveStackedPanelMaxHeightDp
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetectionEditorDialog(
    imageBitmap: ImageBitmap,
    initialDetections: List<Quadrilateral>,
    onDismiss: () -> Unit,
    onConfirmDetections: (List<Quadrilateral>) -> Unit
) {
    BackHandler(onBack = onDismiss)

    val initialBoxes = remember(initialDetections) {
        initialDetections.mapIndexed { idx, q -> EditableBox.fromQuadrilateral(idx + 1, q) }
    }
    var boxes by remember(initialDetections) { mutableStateOf(initialBoxes) }
    val historyStack = remember(initialDetections) { EditorHistoryStack<List<EditableBox>>() }
    var selectedBoxId by remember(initialDetections) { mutableStateOf<Int?>(null) }
    var isAddBoxMode by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var nextBoxId by remember(initialDetections) { mutableIntStateOf(initialDetections.size + 1) }

    fun applyBoxMutation(next: List<EditableBox>) {
        if (next == boxes) return
        historyStack.pushSnapshot(boxes)
        boxes = next
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            icon = { Icon(Icons.Default.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.typeset_reset_dialog_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.typeset_reset_dialog_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        applyBoxMutation(initialBoxes)
                        selectedBoxId = null
                        isAddBoxMode = false
                        showResetConfirmDialog = false
                    }
                ) {
                    Text(stringResource(R.string.action_reset))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val devicePosture = rememberDevicePosture()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val widthDp = maxWidth.value.roundToInt()
        val heightDp = maxHeight.value.roundToInt()
        val paneMode = resolveWorkspacePaneMode(
            widthDp = widthDp,
            heightDp = heightDp,
            isTabletopPosture = devicePosture is DevicePosture.Tabletop
        )
        val stackedBottomMaxHeight = resolveStackedPanelMaxHeightDp(
            containerHeightDp = heightDp,
            fraction = 0.42f,
            minDp = 88,
            maxDp = 240
        ).dp
        val sidePanelWidth = (maxWidth * 0.36f).coerceIn(250.dp, 330.dp)

        val detectionControlsContent: @Composable () -> Unit = {
            AnimatedVisibility(
                visible = selectedBoxId != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .background(Color(0xFFFFC107), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "#$selectedBoxId",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black
                            )
                        }
                        val selectedBox = boxes.find { it.id == selectedBoxId }
                        val displayAngle = selectedBox?.effectiveAngleDegrees() ?: 0f
                        Text(
                            text = stringResource(R.string.editor_selected_bubble),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (selectedBox != null && abs(displayAngle) >= 0.5f) {
                            Surface(
                                onClick = {
                                    val reset = selectedBox.resetRotation(
                                        boundW = imageBitmap.width.toFloat(),
                                        boundH = imageBitmap.height.toFloat()
                                    )
                                    applyBoxMutation(boxes.map { if (it.id == reset.id) reset else it })
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "${displayAngle.roundToInt()}°",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.RotateLeft,
                                        contentDescription = stringResource(R.string.editor_reset_rotation),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    OutlinedButton(
                        onClick = {
                            applyBoxMutation(boxes.filter { it.id != selectedBoxId })
                            selectedBoxId = null
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.action_delete),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.editor_delete_sfx),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val quads = boxes.map { it.toQuadrilateral() }
                    onConfirmDetections(quads)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(Icons.Default.Translate, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = pluralStringResource(R.plurals.editor_continue_translate, boxes.size, boxes.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.editor_review_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        IconButton(
                            enabled = historyStack.canUndo,
                            onClick = {
                                historyStack.undo(boxes)?.let { restored ->
                                    boxes = restored
                                    if (selectedBoxId != null && restored.none { it.id == selectedBoxId }) {
                                        selectedBoxId = null
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.typeset_inpaint_undo)
                            )
                        }

                        IconButton(
                            enabled = historyStack.canRedo,
                            onClick = {
                                historyStack.redo(boxes)?.let { restored ->
                                    boxes = restored
                                    if (selectedBoxId != null && restored.none { it.id == selectedBoxId }) {
                                        selectedBoxId = null
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.typeset_inpaint_redo)
                            )
                        }

                        // Toggle Add Box Mode
                        FilledIconToggleButton(
                            checked = isAddBoxMode,
                            onCheckedChange = {
                                isAddBoxMode = it
                                if (it) selectedBoxId = null
                            }
                        ) {
                            Icon(
                                imageVector = if (isAddBoxMode) Icons.Default.Check else Icons.Default.AddBox,
                                contentDescription = stringResource(R.string.editor_action_add_box)
                            )
                        }

                        // Reset to original detections
                        IconButton(
                            enabled = boxes != initialBoxes,
                            onClick = { showResetConfirmDialog = true }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.editor_action_reset))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            },
            bottomBar = {
                if (paneMode == WorkspacePaneMode.STACKED) {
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
                                .heightIn(max = stackedBottomMaxHeight)
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            detectionControlsContent()
                        }
                    }
                }
            }
        ) { paddingValues ->
            if (paneMode == WorkspacePaneMode.TABLETOP) {
                val hingeGap = (devicePosture as? DevicePosture.Tabletop)?.hingeHeightDp?.coerceAtLeast(16.dp) ?: 20.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .consumeWindowInsets(paddingValues)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        DetectionEditorCanvas(
                            imageBitmap = imageBitmap,
                            boxes = boxes,
                            selectedBoxId = selectedBoxId,
                            isAddBoxMode = isAddBoxMode,
                            onSelectBox = { id ->
                                selectedBoxId = id
                                if (id != null) isAddBoxMode = false
                            },
                            onUpdateBox = { updated ->
                                applyBoxMutation(boxes.map { if (it.id == updated.id) updated else it })
                            },
                            onAddNewBox = { rect ->
                                val newBox = EditableBox.fromRect(nextBoxId++, rect)
                                applyBoxMutation(boxes + newBox)
                                selectedBoxId = newBox.id
                                isAddBoxMode = false
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(hingeGap))
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        tonalElevation = 6.dp,
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            detectionControlsContent()
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .consumeWindowInsets(paddingValues)
                ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    // Interactive Canvas
                    DetectionEditorCanvas(
                        imageBitmap = imageBitmap,
                        boxes = boxes,
                        selectedBoxId = selectedBoxId,
                        isAddBoxMode = isAddBoxMode,
                        onSelectBox = { id ->
                            selectedBoxId = id
                            if (id != null) isAddBoxMode = false
                        },
                        onUpdateBox = { updated ->
                            applyBoxMutation(boxes.map { if (it.id == updated.id) updated else it })
                        },
                        onAddNewBox = { rect ->
                            val newBox = EditableBox.fromRect(nextBoxId++, rect)
                            applyBoxMutation(boxes + newBox)
                            selectedBoxId = newBox.id
                            isAddBoxMode = false
                        }
                    )
                }

                if (paneMode == WorkspacePaneMode.SIDE_BY_SIDE) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Surface(
                        modifier = Modifier
                            .width(sidePanelWidth)
                            .fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Bottom + WindowInsetsSides.End
                                )
                            ),
                        tonalElevation = 6.dp,
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            detectionControlsContent()
                        }
                    }
                }
            }
            }
        }
    }
}
