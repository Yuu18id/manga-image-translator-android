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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatColorReset
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import java.util.Locale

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
                            pluralStringResource(R.plurals.typeset_paint_applied_count, appliedCount, appliedCount)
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
                    text = pluralStringResource(R.plurals.typeset_apply_confirm_btn, targetCount, targetCount),
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

