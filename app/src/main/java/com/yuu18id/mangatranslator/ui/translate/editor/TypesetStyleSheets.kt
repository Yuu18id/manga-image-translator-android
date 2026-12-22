package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorReset
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun StylePreviewBadge(
    fontFamily: CustomFontFamily,
    importedFontId: String?,
    fontStyle: CustomFontStyle,
    textColorInt: Int,
    bgColorInt: Int?,
    outlineEnabled: Boolean,
    outlineColorInt: Int,
    outlineWidthRatio: Float?,
    letterSpacingEm: Float,
    jitterAmount: Float = 0f,
    flowMode: TextFlowMode = TextFlowMode.NORMAL,
    fontManager: FontManager? = null,
    overrideTypeface: android.graphics.Typeface? = null,
    sizeDp: Dp = 44.dp
) {
    val composeFontFamily = remember(fontFamily, importedFontId, fontStyle, fontManager, overrideTypeface) {
        (overrideTypeface ?: fontManager?.getTypefaceForLanguage(
            language = Language.ENG,
            fontStyle = fontStyle,
            fontFamily = fontFamily,
            importedFontId = importedFontId
        ))?.let { ComposeFontFamily(it) } ?: ComposeFontFamily.Default
    }
    val previewBg = bgColorInt?.let { Color(it) } ?: MaterialTheme.colorScheme.surfaceVariant
    val fontSizeSp = 17.sp
    val strokePx = if (outlineEnabled) {
        TextBlock.computeEffectiveStrokeWidth(20f, outlineWidthRatio).coerceIn(1.5f, 10f)
    } else {
        0f
    }
    val baseStyle = TextStyle(
        fontFamily = composeFontFamily,
        fontSize = fontSizeSp,
        fontWeight = if (fontStyle.isBold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (fontStyle.isItalic) FontStyle.Italic else FontStyle.Normal,
        letterSpacing = letterSpacingEm.coerceIn(-0.14f, 0.25f).em
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp)
            .clip(RoundedCornerShape(10.dp))
            .background(previewBg)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
    ) {
        val safeJitter = TextBlock.clampJitterAmount(jitterAmount)
        if (safeJitter <= 0.001f && flowMode == TextFlowMode.NORMAL) {
            if (outlineEnabled && strokePx > 0f) {
                Text(
                    text = "Aa",
                    style = baseStyle.copy(
                        color = Color(outlineColorInt),
                        drawStyle = Stroke(
                            width = strokePx,
                            join = StrokeJoin.Round,
                            cap = StrokeCap.Round
                        )
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
            Text(
                text = "Aa",
                style = baseStyle.copy(color = Color(textColorInt)),
                maxLines = 1,
                softWrap = false
            )
        } else {
            val leftRot = when {
                safeJitter > 0.001f -> -9f * safeJitter
                flowMode == TextFlowMode.ARCH -> -8f
                flowMode == TextFlowMode.WAVE -> -6f
                else -> -3f
            }
            val rightRot = when {
                safeJitter > 0.001f -> 10f * safeJitter
                flowMode == TextFlowMode.ARCH -> 8f
                flowMode == TextFlowMode.WAVE -> 6f
                else -> 3f
            }
            val leftShiftY = when (flowMode) {
                TextFlowMode.CASCADE -> (-4.5).dp
                TextFlowMode.WAVE -> (-2).dp
                else -> (-1.5f * safeJitter).dp
            }
            val rightShiftY = when (flowMode) {
                TextFlowMode.CASCADE -> 4.5.dp
                TextFlowMode.WAVE -> 2.dp
                else -> (1.5f * safeJitter).dp
            }
            val leftShiftX = if (flowMode == TextFlowMode.CASCADE) (-3).dp else 0.dp
            val rightShiftX = if (flowMode == TextFlowMode.CASCADE) 3.dp else 0.dp
            val glyphStyle = baseStyle.copy(fontSize = if (flowMode == TextFlowMode.CASCADE) 14.sp else fontSizeSp)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = leftShiftX, y = leftShiftY)
                        .graphicsLayer { rotationZ = leftRot }
                ) {
                    if (outlineEnabled && strokePx > 0f) {
                        Text(
                            text = "A",
                            style = glyphStyle.copy(
                                color = Color(outlineColorInt),
                                drawStyle = Stroke(width = strokePx, join = StrokeJoin.Round, cap = StrokeCap.Round)
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(
                        text = "A",
                        style = glyphStyle.copy(color = Color(textColorInt)),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .offset(x = rightShiftX, y = rightShiftY)
                        .graphicsLayer { rotationZ = rightRot }
                ) {
                    if (outlineEnabled && strokePx > 0f) {
                        Text(
                            text = "a",
                            style = glyphStyle.copy(
                                color = Color(outlineColorInt),
                                drawStyle = Stroke(width = strokePx, join = StrokeJoin.Round, cap = StrokeCap.Round)
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Text(
                        text = "a",
                        style = glyphStyle.copy(color = Color(textColorInt)),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
internal fun FlowModeSelectorRow(
    flowMode: TextFlowMode,
    onFlowModeSelected: (TextFlowMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        TextFlowMode.NORMAL to stringResource(R.string.typeset_flow_normal),
        TextFlowMode.ARCH to stringResource(R.string.typeset_flow_arch),
        TextFlowMode.WAVE to stringResource(R.string.typeset_flow_wave),
        TextFlowMode.CASCADE to stringResource(R.string.typeset_flow_cascade)
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = stringResource(R.string.typeset_sfx_flow_label),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = maxWidth)
            ) {
                Row(
                    modifier = Modifier.padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    options.forEach { (optionMode, label) ->
                        val isSelected = flowMode == optionMode
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .widthIn(min = 64.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent
                                )
                                .clickable { onFlowModeSelected(optionMode) }
                                .padding(horizontal = 8.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StylePaintBottomPanel(
    sourceBlock: EditableRenderBlock,
    options: StyleApplyOptions,
    appliedCount: Int,
    canUndo: Boolean,
    fontManager: FontManager?,
    defaultRenderConfig: RenderConfig,
    onOptionsChange: (StyleApplyOptions) -> Unit,
    onUndo: () -> Unit,
    onDone: () -> Unit
) {
    val textColor = sourceBlock.getEffectiveTextColor()
    val strokeColor = sourceBlock.getEffectiveStrokeColor(textColor)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StylePreviewBadge(
                    fontFamily = sourceBlock.customFontFamily,
                    importedFontId = sourceBlock.customImportedFontId,
                    fontStyle = sourceBlock.customFontStyle,
                    textColorInt = textColor,
                    bgColorInt = sourceBlock.customBgColor,
                    outlineEnabled = sourceBlock.isOutlineEnabled,
                    outlineColorInt = strokeColor,
                    outlineWidthRatio = sourceBlock.effectiveOutlineWidthRatio(defaultRenderConfig),
                    letterSpacingEm = sourceBlock.effectiveLetterSpacing(defaultRenderConfig),
                    jitterAmount = sourceBlock.effectiveJitterAmount(),
                    flowMode = sourceBlock.effectiveFlowMode(),
                    fontManager = fontManager,
                    sizeDp = 40.dp
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FormatPaint,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.typeset_paint_title, sourceBlock.id),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (appliedCount > 0) {
                            stringResource(R.string.typeset_paint_applied_count, appliedCount)
                        } else {
                            stringResource(R.string.typeset_paint_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.typeset_action_undo)
                    )
                }

                Button(
                    onClick = onDone,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(stringResource(R.string.typeset_inpaint_done))
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_font_style),
                    selected = options.fontAndStyle,
                    onClick = { onOptionsChange(options.copy(fontAndStyle = !options.fontAndStyle)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_colors),
                    selected = options.colors,
                    onClick = { onOptionsChange(options.copy(colors = !options.colors)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_outline_toggle),
                    selected = options.outlineEnabled,
                    onClick = { onOptionsChange(options.copy(outlineEnabled = !options.outlineEnabled)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_outline_size),
                    selected = options.outlineSize,
                    onClick = { onOptionsChange(options.copy(outlineSize = !options.outlineSize)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_line_spacing),
                    selected = options.lineSpacing,
                    onClick = { onOptionsChange(options.copy(lineSpacing = !options.lineSpacing)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_letter_spacing),
                    selected = options.letterSpacing,
                    onClick = { onOptionsChange(options.copy(letterSpacing = !options.letterSpacing)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_alignment),
                    selected = options.alignment,
                    onClick = { onOptionsChange(options.copy(alignment = !options.alignment)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_hyphen_wrap),
                    selected = options.hyphenWrap,
                    onClick = { onOptionsChange(options.copy(hyphenWrap = !options.hyphenWrap)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_flow),
                    selected = options.flowMode,
                    onClick = { onOptionsChange(options.copy(flowMode = !options.flowMode)) }
                )
                StyleAttrChip(
                    label = stringResource(R.string.typeset_opt_jitter),
                    selected = options.jitter,
                    onClick = { onOptionsChange(options.copy(jitter = !options.jitter)) }
                )
            }
        }
    }
}

@Composable
private fun StyleAttrChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false
            )
        },
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                )
            }
        } else null
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ApplyStyleBottomSheet(
    sourceBlock: EditableRenderBlock,
    allBlocks: List<EditableRenderBlock>,
    isVerticalPredicate: (EditableRenderBlock) -> Boolean,
    onDismiss: () -> Unit,
    onApply: (StyleApplyScope, StyleApplyOptions) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var scope by remember { mutableStateOf(StyleApplyScope.ALL_OTHER) }
    var options by remember { mutableStateOf(StyleApplyOptions()) }

    val allOtherCount = remember(allBlocks, sourceBlock.id) {
        allBlocks.count { EditableRenderBlock.matchesApplyScope(it, sourceBlock, StyleApplyScope.ALL_OTHER, isVerticalPredicate(it)) }
    }
    val sameFontCount = remember(allBlocks, sourceBlock.id, sourceBlock.customFontFamily, sourceBlock.customImportedFontId) {
        allBlocks.count { EditableRenderBlock.matchesApplyScope(it, sourceBlock, StyleApplyScope.SAME_FONT, isVerticalPredicate(it)) }
    }
    val horizontalCount = remember(allBlocks, sourceBlock.id) {
        allBlocks.count { EditableRenderBlock.matchesApplyScope(it, sourceBlock, StyleApplyScope.HORIZONTAL_ONLY, isVerticalPredicate(it)) }
    }
    val targetCount = when (scope) {
        StyleApplyScope.ALL_OTHER -> allOtherCount
        StyleApplyScope.SAME_FONT -> sameFontCount
        StyleApplyScope.HORIZONTAL_ONLY -> horizontalCount
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.typeset_apply_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.typeset_apply_scope_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = scope == StyleApplyScope.ALL_OTHER,
                        onClick = { scope = StyleApplyScope.ALL_OTHER },
                        label = { Text(stringResource(R.string.typeset_apply_scope_all, allOtherCount)) }
                    )
                    FilterChip(
                        selected = scope == StyleApplyScope.SAME_FONT,
                        onClick = { scope = StyleApplyScope.SAME_FONT },
                        label = { Text(stringResource(R.string.typeset_apply_scope_same_font, sameFontCount)) }
                    )
                    FilterChip(
                        selected = scope == StyleApplyScope.HORIZONTAL_ONLY,
                        onClick = { scope = StyleApplyScope.HORIZONTAL_ONLY },
                        label = { Text(stringResource(R.string.typeset_apply_scope_horizontal, horizontalCount)) }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.typeset_apply_attrs_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_outline_size),
                        selected = options.outlineSize,
                        onClick = { options = options.copy(outlineSize = !options.outlineSize) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_line_spacing),
                        selected = options.lineSpacing,
                        onClick = { options = options.copy(lineSpacing = !options.lineSpacing) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_letter_spacing),
                        selected = options.letterSpacing,
                        onClick = { options = options.copy(letterSpacing = !options.letterSpacing) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_hyphen_wrap),
                        selected = options.hyphenWrap,
                        onClick = { options = options.copy(hyphenWrap = !options.hyphenWrap) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_outline_toggle),
                        selected = options.outlineEnabled,
                        onClick = { options = options.copy(outlineEnabled = !options.outlineEnabled) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_font_style),
                        selected = options.fontAndStyle,
                        onClick = { options = options.copy(fontAndStyle = !options.fontAndStyle) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_alignment),
                        selected = options.alignment,
                        onClick = { options = options.copy(alignment = !options.alignment) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_colors),
                        selected = options.colors,
                        onClick = { options = options.copy(colors = !options.colors) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_flow),
                        selected = options.flowMode,
                        onClick = { options = options.copy(flowMode = !options.flowMode) }
                    )
                    StyleAttrChip(
                        label = stringResource(R.string.typeset_opt_jitter),
                        selected = options.jitter,
                        onClick = { options = options.copy(jitter = !options.jitter) }
                    )
                }
            }

            Text(
                text = stringResource(R.string.typeset_save_preset_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = { onApply(scope, options) },
                enabled = targetCount > 0 && options.hasAnySelected(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    text = stringResource(R.string.typeset_apply_confirm_btn, targetCount),
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StylePresetsBottomSheet(
    presets: List<TypesetStylePreset>,
    hasSelectedBlock: Boolean,
    fontManager: FontManager?,
    defaultRenderConfig: RenderConfig,
    onDismiss: () -> Unit,
    onApplyPreset: (TypesetStylePreset) -> Unit,
    onSaveCurrentClick: () -> Unit,
    onEditPreset: (TypesetStylePreset) -> Unit,
    onUpdatePresetFromCurrent: (TypesetStylePreset) -> Unit,
    onDeletePreset: (TypesetStylePreset) -> Unit,
    onRestoreDefaults: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val needsRestore = remember(presets) { TypesetStylePreset.hasModifiedOrMissingBuiltIn(presets) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Style,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.typeset_presets_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (needsRestore) {
                        TextButton(onClick = onRestoreDefaults) {
                            Icon(
                                imageVector = Icons.Default.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.typeset_presets_restore_defaults))
                        }
                    }
                    if (hasSelectedBlock) {
                        TextButton(onClick = onSaveCurrentClick) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.typeset_presets_save_current))
                        }
                    }
                }
            }

            if (!hasSelectedBlock) {
                Text(
                    text = stringResource(R.string.typeset_presets_select_bubble_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (presets.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.typeset_presets_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.48f, minDp = 150, maxDp = 360)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(presets, key = { it.id }) { preset ->
                        val family = preset.resolvedFontFamily()
                        val style = preset.resolvedFontStyle()
                        val importedName = preset.importedFontId?.let { fontManager?.getImportedFontDisplayName(it) }
                        val previewTextColor = if (preset.includeColors && preset.textColor != null) {
                            preset.textColor
                        } else {
                            AndroidColor.BLACK
                        }
                        val previewOutlineEnabled = preset.outlineEnabled ?: !defaultRenderConfig.disableFontBorder
                        val previewOutlineColor = if (preset.includeColors && preset.outlineColor != null) {
                            preset.outlineColor
                        } else {
                            TextBlock.computeContrastingStrokeColor(previewTextColor)
                        }
                        val outlineScale = TextBlock.outlineScaleFromWidthRatio(
                            preset.outlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio
                        )
                        val lineMult = preset.lineSpacingMultiplier
                            ?: defaultRenderConfig.defaultLineSpacingMultiplier
                            ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
                        val presetFlow = preset.resolvedFlowMode() ?: TextFlowMode.NORMAL
                        val presetJitter = preset.jitterAmount?.let(TextBlock::clampJitterAmount) ?: 0f
                        val fontLabel = importedName ?: family.displayName
                        val summaryParts = buildList {
                            add(fontLabel)
                            if (style.isBold) add("B")
                            if (style.isItalic) add("I")
                            when (presetFlow) {
                                TextFlowMode.ARCH -> add(stringResource(R.string.typeset_flow_arch))
                                TextFlowMode.WAVE -> add(stringResource(R.string.typeset_flow_wave))
                                TextFlowMode.CASCADE -> add(stringResource(R.string.typeset_flow_cascade))
                                TextFlowMode.NORMAL -> {}
                            }
                            if (presetJitter > 0.001f) {
                                add("J ${(presetJitter * 100f).roundToInt()}%")
                            }
                            if (previewOutlineEnabled) {
                                add("O ${String.format(Locale.US, "%.2fx", outlineScale)}")
                            } else {
                                add(stringResource(R.string.settings_default_typography_no_outline))
                            }
                            add("L ${String.format(Locale.US, "%.2fx", lineMult)}")
                            if (preset.hyphenWrap == true) add("Split -")
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = hasSelectedBlock) { onApplyPreset(preset) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                StylePreviewBadge(
                                    fontFamily = family,
                                    importedFontId = preset.importedFontId,
                                    fontStyle = style,
                                    textColorInt = previewTextColor,
                                    bgColorInt = if (preset.includeColors) preset.bgColor else null,
                                    outlineEnabled = previewOutlineEnabled,
                                    outlineColorInt = previewOutlineColor,
                                    outlineWidthRatio = preset.outlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio,
                                    letterSpacingEm = preset.letterSpacing ?: defaultRenderConfig.defaultLetterSpacing ?: 0f,
                                    jitterAmount = presetJitter,
                                    flowMode = presetFlow,
                                    fontManager = fontManager,
                                    sizeDp = 44.dp
                                )

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = summaryParts.joinToString("  "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                var rowMenuExpanded by remember(preset.id) { mutableStateOf(false) }
                                Box {
                                    IconButton(
                                        onClick = { rowMenuExpanded = true },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = stringResource(R.string.typeset_preset_more_desc),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = rowMenuExpanded,
                                        onDismissRequest = { rowMenuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.typeset_preset_action_edit)) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Edit,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                rowMenuExpanded = false
                                                onEditPreset(preset)
                                            }
                                        )
                                        if (hasSelectedBlock) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.typeset_preset_action_update_from_bubble)) },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = Icons.Default.Sync,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                },
                                                onClick = {
                                                    rowMenuExpanded = false
                                                    onUpdatePresetFromCurrent(preset)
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
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                rowMenuExpanded = false
                                                onDeletePreset(preset)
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
    }
}

@Composable
internal fun SaveStylePresetDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onSave: (name: String, includeColors: Boolean) -> Unit
) {
    var nameDraft by remember { mutableStateOf(defaultName) }
    var includeColors by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.typeset_save_preset_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { if (it.length <= 32) nameDraft = it },
                    label = { Text(stringResource(R.string.typeset_save_preset_name_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.typeset_save_preset_include_colors),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(
                        checked = includeColors,
                        onCheckedChange = { includeColors = it }
                    )
                }

                Text(
                    text = stringResource(R.string.typeset_save_preset_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = nameDraft.trim().ifBlank { defaultName }
                    onSave(trimmed, includeColors)
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditStylePresetBottomSheet(
    preset: TypesetStylePreset,
    fontManager: FontManager?,
    defaultRenderConfig: RenderConfig,
    onDismiss: () -> Unit,
    onSave: (TypesetStylePreset) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val builtInDefault = remember(preset.id) { TypesetStylePreset.builtInDefaultFor(preset.id) }
    var draft by remember(preset.id) { mutableStateOf(preset) }
    var activeColorTarget by remember { mutableStateOf<ColorEditTarget?>(null) }
    var fontFeedback by remember { mutableStateOf<String?>(null) }

    val draftFamily = draft.resolvedFontFamily()
    val draftStyle = draft.resolvedFontStyle()
    val draftAlignment = draft.resolvedAlignment() ?: TextAlignment.CENTER
    val previewTextColor = if (draft.includeColors && draft.textColor != null) {
        draft.textColor!!
    } else {
        AndroidColor.BLACK
    }
    val previewOutlineEnabled = draft.outlineEnabled ?: !defaultRenderConfig.disableFontBorder
    val previewOutlineColor = if (draft.includeColors && draft.outlineColor != null) {
        draft.outlineColor!!
    } else {
        TextBlock.computeContrastingStrokeColor(previewTextColor)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StylePreviewBadge(
                    fontFamily = draftFamily,
                    importedFontId = draft.importedFontId,
                    fontStyle = draftStyle,
                    textColorInt = previewTextColor,
                    bgColorInt = if (draft.includeColors) draft.bgColor else null,
                    outlineEnabled = previewOutlineEnabled,
                    outlineColorInt = previewOutlineColor,
                    outlineWidthRatio = draft.outlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio,
                    letterSpacingEm = draft.letterSpacing ?: defaultRenderConfig.defaultLetterSpacing ?: 0f,
                    jitterAmount = draft.jitterAmount ?: 0f,
                    flowMode = draft.resolvedFlowMode() ?: TextFlowMode.NORMAL,
                    fontManager = fontManager,
                    sizeDp = 48.dp
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.typeset_edit_preset_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = draft.name.ifBlank { preset.name },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (builtInDefault != null && draft != builtInDefault) {
                    TextButton(onClick = { draft = builtInDefault }) {
                        Icon(
                            imageVector = Icons.Default.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_reset))
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { if (it.length <= 32) draft = draft.copy(name = it) },
                    label = { Text(stringResource(R.string.typeset_save_preset_name_label)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FontFamilyDropdown(
                        selectedFontFamily = draftFamily,
                        selectedImportedFontId = draft.importedFontId,
                        fontManager = fontManager,
                        onFontSelected = { family, importedId ->
                            draft = draft.copy(
                                fontFamily = family.name,
                                importedFontId = importedId
                            )
                        },
                        onFontImportFeedback = { fontFeedback = it },
                        modifier = Modifier.weight(1f)
                    )
                    FontStyleTogglePill(
                        fontStyle = draftStyle,
                        onStyleChanged = { draft = draft.copy(fontStyle = it.name) }
                    )
                }

                if (!fontFeedback.isNullOrBlank()) {
                    Text(
                        text = fontFeedback!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.typeset_alignment_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    TextAlignmentTogglePill(
                        alignment = draftAlignment,
                        onAlignmentChanged = { draft = draft.copy(alignment = it.name) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.typeset_opt_outline_toggle),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Switch(
                        checked = previewOutlineEnabled,
                        onCheckedChange = { enabled ->
                            draft = draft.copy(outlineEnabled = enabled)
                        }
                    )
                }

                val defaultOutlineScale = TextBlock.outlineScaleFromWidthRatio(defaultRenderConfig.defaultOutlineWidthRatio)
                val outlineScale = TextBlock.outlineScaleFromWidthRatio(
                    draft.outlineWidthRatio ?: defaultRenderConfig.defaultOutlineWidthRatio
                )
                val outlineCustomized = draft.outlineWidthRatio != null
                val outlineLabel = if (!outlineCustomized) {
                    "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultOutlineScale)})"
                } else {
                    String.format(Locale.US, "%.2fx", outlineScale)
                }
                TypographySliderRow(
                    label = stringResource(R.string.typeset_outline_size_label),
                    valueLabel = outlineLabel,
                    value = outlineScale,
                    valueRange = TextBlock.MIN_OUTLINE_SCALE..TextBlock.MAX_OUTLINE_SCALE,
                    enabled = previewOutlineEnabled,
                    isCustomized = outlineCustomized,
                    onValueChange = { rawScale ->
                        val snappedScale = ((rawScale * 20f).roundToInt() / 20f)
                            .coerceIn(TextBlock.MIN_OUTLINE_SCALE, TextBlock.MAX_OUTLINE_SCALE)
                        draft = draft.copy(outlineWidthRatio = TextBlock.outlineWidthRatioFromScale(snappedScale))
                    },
                    onValueChangeFinished = {},
                    onReset = { draft = draft.copy(outlineWidthRatio = null) }
                )

                val defaultLine = defaultRenderConfig.defaultLineSpacingMultiplier
                    ?.let(TextBlock::clampLineSpacingMultiplier)
                    ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
                val effectiveLine = draft.lineSpacingMultiplier?.let(TextBlock::clampLineSpacingMultiplier)
                    ?: defaultLine
                val lineCustomized = draft.lineSpacingMultiplier != null
                val lineLabel = if (!lineCustomized) {
                    "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultLine)})"
                } else {
                    String.format(Locale.US, "%.2fx", effectiveLine)
                }
                TypographySliderRow(
                    label = stringResource(R.string.typeset_line_spacing_label),
                    valueLabel = lineLabel,
                    value = effectiveLine,
                    valueRange = TextBlock.MIN_LINE_SPACING_MULTIPLIER..TextBlock.MAX_LINE_SPACING_MULTIPLIER,
                    enabled = true,
                    isCustomized = lineCustomized,
                    onValueChange = { raw ->
                        val snapped = TextBlock.clampLineSpacingMultiplier((raw * 50f).roundToInt() / 50f)
                        draft = draft.copy(lineSpacingMultiplier = snapped)
                    },
                    onValueChangeFinished = {},
                    onReset = { draft = draft.copy(lineSpacingMultiplier = null) }
                )

                val defaultLetter = defaultRenderConfig.defaultLetterSpacing
                    ?.let(TextBlock::clampLetterSpacing)
                    ?: TextBlock.DEFAULT_LETTER_SPACING_EM
                val effectiveLetter = draft.letterSpacing?.let(TextBlock::clampLetterSpacing)
                    ?: defaultLetter
                val letterCustomized = draft.letterSpacing != null
                val letterLabel = if (!letterCustomized) {
                    "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2f", defaultLetter)})"
                } else {
                    String.format(Locale.US, "%+.2f em", effectiveLetter)
                }
                TypographySliderRow(
                    label = stringResource(R.string.typeset_letter_spacing_label),
                    valueLabel = letterLabel,
                    value = effectiveLetter,
                    valueRange = TextBlock.MIN_LETTER_SPACING_EM..TextBlock.MAX_LETTER_SPACING_EM,
                    enabled = true,
                    isCustomized = letterCustomized,
                    onValueChange = { raw ->
                        val snapped = TextBlock.clampLetterSpacing((raw * 100f).roundToInt() / 100f)
                        draft = draft.copy(letterSpacing = snapped)
                    },
                    onValueChangeFinished = {},
                    onReset = { draft = draft.copy(letterSpacing = null) }
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.settings_default_hyphen_wrap_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val hyphenOptions = listOf(
                        null to stringResource(R.string.settings_default_hyphen_auto),
                        true to stringResource(R.string.settings_default_hyphen_on),
                        false to stringResource(R.string.settings_default_hyphen_off)
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        hyphenOptions.forEachIndexed { index, (optionValue, label) ->
                            SegmentedButton(
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = hyphenOptions.size
                                ),
                                selected = draft.hyphenWrap == optionValue,
                                onClick = { draft = draft.copy(hyphenWrap = optionValue) }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                FlowModeSelectorRow(
                    flowMode = draft.resolvedFlowMode() ?: TextFlowMode.NORMAL,
                    onFlowModeSelected = { selectedFlow ->
                        draft = draft.copy(flowMode = selectedFlow.name)
                    }
                )

                val effectivePresetJitter = draft.jitterAmount?.let(TextBlock::clampJitterAmount) ?: 0f
                val presetJitterCustomized = draft.jitterAmount != null && effectivePresetJitter > 0.001f
                val presetJitterLabel = if (effectivePresetJitter <= 0.001f) {
                    stringResource(R.string.typeset_jitter_off)
                } else {
                    "${(effectivePresetJitter * 100f).roundToInt()}%"
                }
                TypographySliderRow(
                    label = stringResource(R.string.typeset_jitter_label),
                    valueLabel = presetJitterLabel,
                    value = effectivePresetJitter,
                    valueRange = TextBlock.MIN_JITTER_AMOUNT..TextBlock.MAX_JITTER_AMOUNT,
                    enabled = true,
                    isCustomized = presetJitterCustomized,
                    onValueChange = { rawJitter ->
                        val snapped = TextBlock.clampJitterAmount((rawJitter * 20f).roundToInt() / 20f)
                        draft = draft.copy(jitterAmount = if (snapped <= 0.001f) null else snapped)
                    },
                    onValueChangeFinished = {},
                    onReset = { draft = draft.copy(jitterAmount = null) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.typeset_save_preset_include_colors),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(
                        checked = draft.includeColors,
                        onCheckedChange = { enabled ->
                            draft = draft.copy(includeColors = enabled)
                        }
                    )
                }

                if (draft.includeColors) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PresetColorChip(
                            label = stringResource(R.string.typeset_color_text_short),
                            colorInt = draft.textColor,
                            onClick = { activeColorTarget = ColorEditTarget.TEXT },
                            modifier = Modifier.weight(1f)
                        )
                        PresetColorChip(
                            label = stringResource(R.string.typeset_bg_fill_short),
                            colorInt = draft.bgColor,
                            onClick = { activeColorTarget = ColorEditTarget.BACKGROUND },
                            modifier = Modifier.weight(1f)
                        )
                        PresetColorChip(
                            label = stringResource(R.string.typeset_outline_label),
                            colorInt = draft.outlineColor,
                            onClick = { activeColorTarget = ColorEditTarget.OUTLINE },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val trimmed = draft.name.trim().ifBlank { preset.name }
                        onSave(
                            draft.copy(
                                name = trimmed,
                                textColor = if (draft.includeColors) draft.textColor else null,
                                bgColor = if (draft.includeColors) draft.bgColor else null,
                                outlineColor = if (draft.includeColors) draft.outlineColor else null
                            )
                        )
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.action_apply))
                }
            }
        }
    }

    val colorTarget = activeColorTarget
    if (colorTarget != null) {
        TypesetColorPickerDialog(
            currentColor = when (colorTarget) {
                ColorEditTarget.TEXT -> draft.textColor
                ColorEditTarget.BACKGROUND -> draft.bgColor
                ColorEditTarget.OUTLINE -> draft.outlineColor
            },
            target = colorTarget,
            autoFallbackColor = if (colorTarget == ColorEditTarget.OUTLINE) {
                TextBlock.computeContrastingStrokeColor(draft.textColor ?: AndroidColor.BLACK)
            } else null,
            showEyedropperButton = false,
            onDismiss = { activeColorTarget = null },
            onStartEyedropper = {},
            onColorSelected = { picked ->
                draft = when (colorTarget) {
                    ColorEditTarget.TEXT -> draft.copy(textColor = picked)
                    ColorEditTarget.BACKGROUND -> draft.copy(bgColor = picked)
                    ColorEditTarget.OUTLINE -> draft.copy(outlineColor = picked)
                }
                activeColorTarget = null
            }
        )
    }
}

@Composable
private fun PresetColorChip(
    label: String,
    colorInt: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            if (colorInt != null) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .background(Color(colorInt), CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.FormatColorReset,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
