package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorReset
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextAlignment
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TextFlowMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun TypesetBlockInspectorCard(
    selectedBlock: EditableRenderBlock,
    defaultRenderConfig: RenderConfig,
    fontManager: FontManager?,
    inspectorLanguageDetector: LanguageDetector,
    activeInspectorTab: TypesetInspectorTab,
    isEyedropperActive: Boolean,
    eyedropperTarget: ColorEditTarget,
    onSelectInspectorTab: (TypesetInspectorTab) -> Unit,
    onApplyEdit: (EditableRenderBlock.() -> EditableRenderBlock) -> Unit,
    onResetRotation: () -> Unit,
    onStartStylePaint: () -> Unit,
    onOpenApplyStyleSheet: () -> Unit,
    onOpenPresetsSheet: () -> Unit,
    onOpenSavePresetDialog: () -> Unit,
    onSaveBlockAsDefault: (EditableRenderBlock) -> Unit,
    onEditTextClick: () -> Unit,
    onFontImportFeedback: (String) -> Unit,
    onOpenColorPicker: (ColorEditTarget) -> Unit,
    onActivateEyedropper: (ColorEditTarget) -> Unit,
    onActiveTypoAdjustBlockChange: (Int?) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    var showStyleActionsMenu by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Header (ID Badge + Text Preview + Edit Text CTA)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "#${selectedBlock.id}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                    Text(
                        text = selectedBlock.translatedText.ifBlank { stringResource(R.string.typeset_empty_bubble) },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (abs(selectedBlock.angle) >= 0.5f) {
                        Surface(
                            onClick = onResetRotation,
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${selectedBlock.angle.roundToInt()}°",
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

                Spacer(modifier = Modifier.width(4.dp))

                Box {
                    IconButton(
                        onClick = { showStyleActionsMenu = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FormatPaint,
                            contentDescription = stringResource(R.string.typeset_style_actions_desc),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showStyleActionsMenu,
                        onDismissRequest = { showStyleActionsMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.typeset_style_action_paint)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.FormatPaint,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showStyleActionsMenu = false
                                onStartStylePaint()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.typeset_style_action_apply_page)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showStyleActionsMenu = false
                                onOpenApplyStyleSheet()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.typeset_style_action_save_preset)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.BookmarkAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showStyleActionsMenu = false
                                onOpenSavePresetDialog()
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.typeset_style_action_set_default)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showStyleActionsMenu = false
                                onSaveBlockAsDefault(selectedBlock)
                            }
                        )
                    }
                }

                FilledTonalButton(
                    onClick = {
                        onEditTextClick()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.typeset_edit_text_btn), style = MaterialTheme.typography.labelMedium)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            TypesetInspectorTabBar(
                selectedTab = activeInspectorTab,
                onSelectTab = onSelectInspectorTab
            )

            val isSelectedVertical = remember(selectedBlock) {
                isBlockEffectiveVertical(selectedBlock, inspectorLanguageDetector)
            }
            val applySelectedEdit = onApplyEdit

            when (activeInspectorTab) {
                TypesetInspectorTab.TEXT -> {
                    // Text Row A: Font Family Dropdown, Font Style (B/I) & Text Case (AA/aa)
                    // Wraps cleanly onto 2 rows on ultra-narrow cover screens (< 300dp)
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val wrapTextRowA = maxWidth < 300.dp
                        val fontDropdown: @Composable (Modifier) -> Unit = { dropMod ->
                            FontFamilyDropdown(
                                selectedFontFamily = selectedBlock.customFontFamily,
                                selectedImportedFontId = selectedBlock.customImportedFontId,
                                fontManager = fontManager,
                                onFontSelected = { family, importedId ->
                                    applySelectedEdit {
                                        copy(
                                            customFontFamily = family,
                                            customImportedFontId = importedId
                                        )
                                    }
                                },
                                onFontImportFeedback = onFontImportFeedback,
                                modifier = dropMod
                            )
                        }
                        if (wrapTextRowA) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                fontDropdown(Modifier.fillMaxWidth())
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FontStyleTogglePill(
                                        fontStyle = selectedBlock.customFontStyle,
                                        onStyleChanged = { newStyle ->
                                            applySelectedEdit { copy(customFontStyle = newStyle) }
                                        }
                                    )
                                    TextCaseTogglePill(
                                        isUppercase = selectedBlock.isAllUppercase(),
                                        isLowercase = selectedBlock.isAllLowercase(),
                                        enabled = selectedBlock.translatedText.isNotBlank(),
                                        onUppercase = { applySelectedEdit { withUppercase() } },
                                        onLowercase = { applySelectedEdit { withLowercase() } }
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                fontDropdown(Modifier.weight(1f))

                                FontStyleTogglePill(
                                    fontStyle = selectedBlock.customFontStyle,
                                    onStyleChanged = { newStyle ->
                                        applySelectedEdit { copy(customFontStyle = newStyle) }
                                    }
                                )

                                TextCaseTogglePill(
                                    isUppercase = selectedBlock.isAllUppercase(),
                                    isLowercase = selectedBlock.isAllLowercase(),
                                    enabled = selectedBlock.translatedText.isNotBlank(),
                                    onUppercase = { applySelectedEdit { withUppercase() } },
                                    onLowercase = { applySelectedEdit { withLowercase() } }
                                )
                            }
                        }
                    }

                    // Text Row B: Font Size Stepper, Text Alignment & Hyphen Word-Wrap Toggle
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = maxWidth),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            val cur = computeEffectiveFontSize(selectedBlock, defaultRenderConfig)
                                            applySelectedEdit { copy(customFontSize = (cur - 2f).coerceAtLeast(8f)) }
                                        },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.typeset_decrease_font), modifier = Modifier.size(16.dp))
                                    }

                                    Text(
                                        text = "${computeEffectiveFontSize(selectedBlock, defaultRenderConfig).toInt()} pt",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )

                                    IconButton(
                                        onClick = {
                                            val cur = computeEffectiveFontSize(selectedBlock, defaultRenderConfig)
                                            applySelectedEdit { copy(customFontSize = (cur + 2f).coerceAtMost(MAX_MANUAL_FONT_SIZE)) }
                                        },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.typeset_increase_font), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 6.dp)
                            ) {
                                TextAlignmentTogglePill(
                                    alignment = selectedBlock.customAlignment ?: TextAlignment.CENTER,
                                    onAlignmentChanged = { align ->
                                        applySelectedEdit { copy(customAlignment = align) }
                                    }
                                )

                                HyphenWrapTogglePill(
                                    isEnabled = selectedBlock.isHyphenWrapEffective(defaultRenderConfig),
                                    enabled = !isSelectedVertical,
                                    onToggle = {
                                        val next = !selectedBlock.isHyphenWrapEffective(defaultRenderConfig)
                                        applySelectedEdit { copy(customHyphenWrap = next) }
                                    }
                                )
                            }
                        }
                    }
                }

                TypesetInspectorTab.STYLE -> {
                    // Style Row A: Text Color + Eyedropper, Background Fill & Outline Toggle + Color
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val wrapStyleRowA = maxWidth < 310.dp

                        val textColorPill: @Composable (Modifier) -> Unit = { pillMod ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = pillMod
                            ) {
                                val effectiveColorInt = selectedBlock.getEffectiveTextColor()
                                val isCustomColor = selectedBlock.customTextColor != null

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 36.dp)
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                onOpenColorPicker(ColorEditTarget.TEXT)
                                            }
                                            .padding(horizontal = 5.dp, vertical = 6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .background(Color(effectiveColorInt), CircleShape)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    shape = CircleShape
                                                )
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.typeset_color_text_short),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isCustomColor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    VerticalDivider(
                                        modifier = Modifier.height(18.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                    )

                                    IconButton(
                                        onClick = {
                                            onActivateEyedropper(ColorEditTarget.TEXT)
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Colorize,
                                            contentDescription = stringResource(R.string.typeset_color_pick_from_image),
                                            tint = if (isEyedropperActive && eyedropperTarget == ColorEditTarget.TEXT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        val bgFillPill: @Composable (Modifier) -> Unit = { pillMod ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = pillMod
                            ) {
                                val bgColorInt = selectedBlock.customBgColor
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 36.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            onOpenColorPicker(ColorEditTarget.BACKGROUND)
                                        }
                                        .padding(horizontal = 5.dp, vertical = 6.dp)
                                ) {
                                    if (bgColorInt != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .background(Color(bgColorInt), CircleShape)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    shape = CircleShape
                                                )
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.FormatColorReset,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.typeset_bg_fill_short),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (bgColorInt != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        val outlinePill: @Composable (Modifier) -> Unit = { pillMod ->
                            OutlineTogglePill(
                                isEnabled = selectedBlock.isOutlineEnabled,
                                effectiveOutlineColor = selectedBlock.getEffectiveStrokeColor(),
                                hasCustomColor = selectedBlock.customOutlineColor != null,
                                onToggle = {
                                    applySelectedEdit { copy(isOutlineEnabled = !selectedBlock.isOutlineEnabled) }
                                },
                                onPickColor = {
                                    onOpenColorPicker(ColorEditTarget.OUTLINE)
                                },
                                modifier = pillMod
                            )
                        }

                        if (wrapStyleRowA) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    textColorPill(Modifier.weight(1.15f))
                                    bgFillPill(Modifier.weight(0.85f))
                                }
                                outlinePill(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                textColorPill(Modifier.weight(1.10f))
                                bgFillPill(Modifier.weight(0.74f))
                                outlinePill(Modifier.weight(1.16f))
                            }
                        }
                    }

                    // Style Row B: Outline Size Slider
                    val outlineScale = selectedBlock.effectiveOutlineScale(defaultRenderConfig)
                    val defaultOutlineScale = TextBlock.outlineScaleFromWidthRatio(defaultRenderConfig.defaultOutlineWidthRatio)
                    val outlineCustomized = selectedBlock.customOutlineWidthRatio != null
                    val outlineValueLabel = if (!outlineCustomized) {
                        "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultOutlineScale)})"
                    } else {
                        String.format(Locale.US, "%.2fx", outlineScale)
                    }
                    TypographySliderRow(
                        label = stringResource(R.string.typeset_outline_size_label),
                        valueLabel = outlineValueLabel,
                        value = outlineScale,
                        valueRange = TextBlock.MIN_OUTLINE_SCALE..TextBlock.MAX_OUTLINE_SCALE,
                        enabled = selectedBlock.isOutlineEnabled,
                        isCustomized = outlineCustomized,
                        onValueChange = { rawScale ->
                            onActiveTypoAdjustBlockChange(selectedBlock.id)
                            val snappedScale = ((rawScale * 20f).roundToInt() / 20f)
                                .coerceIn(TextBlock.MIN_OUTLINE_SCALE, TextBlock.MAX_OUTLINE_SCALE)
                            val ratio = TextBlock.outlineWidthRatioFromScale(snappedScale)
                            applySelectedEdit { copy(customOutlineWidthRatio = ratio) }
                        },
                        onValueChangeFinished = { onActiveTypoAdjustBlockChange(null) },
                        onReset = {
                            onActiveTypoAdjustBlockChange(null)
                            applySelectedEdit { copy(customOutlineWidthRatio = null) }
                        }
                    )
                }

                TypesetInspectorTab.SPACING -> {
                    // Spacing Row A: Line / Column Spacing Slider
                    val lineSpacing = selectedBlock.effectiveLineSpacingMultiplier(defaultRenderConfig)
                    val defaultLineSpacing = defaultRenderConfig.defaultLineSpacingMultiplier
                        ?.let(TextBlock::clampLineSpacingMultiplier)
                        ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
                    val lineCustomized = selectedBlock.customLineSpacingMultiplier != null
                    val lineLabel = if (isSelectedVertical) {
                        stringResource(R.string.typeset_vertical_line_spacing_label)
                    } else {
                        stringResource(R.string.typeset_line_spacing_label)
                    }
                    val lineValueText = if (!lineCustomized) {
                        "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2fx", defaultLineSpacing)})"
                    } else {
                        String.format(Locale.US, "%.2fx", lineSpacing)
                    }
                    TypographySliderRow(
                        label = lineLabel,
                        valueLabel = lineValueText,
                        value = lineSpacing,
                        valueRange = TextBlock.MIN_LINE_SPACING_MULTIPLIER..TextBlock.MAX_LINE_SPACING_MULTIPLIER,
                        enabled = true,
                        isCustomized = lineCustomized,
                        onValueChange = { rawMultiplier ->
                            onActiveTypoAdjustBlockChange(selectedBlock.id)
                            val snapped = TextBlock.clampLineSpacingMultiplier(
                                (rawMultiplier * 50f).roundToInt() / 50f
                            )
                            applySelectedEdit { copy(customLineSpacingMultiplier = snapped) }
                        },
                        onValueChangeFinished = { onActiveTypoAdjustBlockChange(null) },
                        onReset = {
                            onActiveTypoAdjustBlockChange(null)
                            applySelectedEdit { copy(customLineSpacingMultiplier = null) }
                        }
                    )

                    // Spacing Row B: Letter / Char Spacing Slider
                    val letterSpacing = selectedBlock.effectiveLetterSpacing(defaultRenderConfig)
                    val defaultLetterSpacing = defaultRenderConfig.defaultLetterSpacing
                        ?.let(TextBlock::clampLetterSpacing)
                        ?: TextBlock.DEFAULT_LETTER_SPACING_EM
                    val letterCustomized = selectedBlock.customLetterSpacing != null
                    val letterLabel = if (isSelectedVertical) {
                        stringResource(R.string.typeset_vertical_letter_spacing_label)
                    } else {
                        stringResource(R.string.typeset_letter_spacing_label)
                    }
                    val letterValueText = if (!letterCustomized) {
                        "${stringResource(R.string.typeset_spacing_auto)} (${String.format(Locale.US, "%.2f", defaultLetterSpacing)})"
                    } else {
                        String.format(Locale.US, "%+.2f em", letterSpacing)
                    }
                    TypographySliderRow(
                        label = letterLabel,
                        valueLabel = letterValueText,
                        value = letterSpacing,
                        valueRange = TextBlock.MIN_LETTER_SPACING_EM..TextBlock.MAX_LETTER_SPACING_EM,
                        enabled = true,
                        isCustomized = letterCustomized,
                        onValueChange = { rawEm ->
                            onActiveTypoAdjustBlockChange(selectedBlock.id)
                            val snapped = TextBlock.clampLetterSpacing(
                                (rawEm * 100f).roundToInt() / 100f
                            )
                            applySelectedEdit { copy(customLetterSpacing = snapped) }
                        },
                        onValueChangeFinished = { onActiveTypoAdjustBlockChange(null) },
                        onReset = {
                            onActiveTypoAdjustBlockChange(null)
                            applySelectedEdit { copy(customLetterSpacing = null) }
                        }
                    )
                }

                TypesetInspectorTab.EFFECTS -> {
                    val currentFlow = selectedBlock.effectiveFlowMode()
                    FlowModeSelectorRow(
                        flowMode = currentFlow,
                        onFlowModeSelected = { nextFlow ->
                            applySelectedEdit { copy(customFlowMode = nextFlow) }
                        }
                    )

                    // SFX Row 2: Procedural Chaos / Jitter Slider + Seed Reroll
                    val jitterValue = selectedBlock.effectiveJitterAmount()
                    val jitterCustomized = selectedBlock.customJitterAmount != null && jitterValue > 0.001f
                    val jitterLabel = if (jitterValue <= 0.001f) {
                        stringResource(R.string.typeset_jitter_off)
                    } else {
                        "${(jitterValue * 100f).roundToInt()}%"
                    }
                    TypographySliderRow(
                        label = stringResource(R.string.typeset_jitter_label),
                        valueLabel = jitterLabel,
                        value = jitterValue,
                        valueRange = TextBlock.MIN_JITTER_AMOUNT..TextBlock.MAX_JITTER_AMOUNT,
                        enabled = true,
                        isCustomized = jitterCustomized || selectedBlock.customJitterSeed != null,
                        onValueChange = { raw ->
                            onActiveTypoAdjustBlockChange(selectedBlock.id)
                            val snapped = TextBlock.clampJitterAmount((raw * 20f).roundToInt() / 20f)
                            applySelectedEdit {
                                copy(customJitterAmount = if (snapped <= 0.001f) null else snapped)
                            }
                        },
                        onValueChangeFinished = { onActiveTypoAdjustBlockChange(null) },
                        onReset = {
                            onActiveTypoAdjustBlockChange(null)
                            applySelectedEdit {
                                copy(customJitterAmount = null, customJitterSeed = null)
                            }
                        },
                        trailingContent = {
                            IconButton(
                                onClick = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    applySelectedEdit { rerollJitterSeed() }
                                },
                                enabled = jitterValue > 0.001f || currentFlow == TextFlowMode.CASCADE,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Casino,
                                    contentDescription = stringResource(R.string.typeset_jitter_reroll),
                                    tint = if (jitterValue > 0.001f || currentFlow == TextFlowMode.CASCADE) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}
