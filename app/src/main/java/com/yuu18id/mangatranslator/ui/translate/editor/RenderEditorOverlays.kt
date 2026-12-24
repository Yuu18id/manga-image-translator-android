package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.rendering.FontManager
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TypesetStylePreset
import java.util.UUID

@Composable
internal fun RenderEditorModalOverlays(
    blocks: List<EditableRenderBlock>,
    selectedBlock: EditableRenderBlock?,
    pendingNewBlockId: Int?,
    defaultRenderConfig: RenderConfig,
    fontManager: FontManager?,
    inspectorLanguageDetector: LanguageDetector,
    stylePresets: List<TypesetStylePreset>,
    hasPendingInpaintStrokes: Boolean,
    showDiscardConfirmDialog: Boolean,
    showResetBlocksDialog: Boolean,
    isEditingTextContent: Boolean,
    textEditingDraft: String,
    showColorPicker: Boolean,
    colorEditTarget: ColorEditTarget,
    showApplyStyleSheet: Boolean,
    showPresetsSheet: Boolean,
    editingPreset: TypesetStylePreset?,
    showSavePresetDialog: Boolean,
    onDismissDiscardDialog: () -> Unit,
    onSaveAndClose: () -> Unit,
    onDiscardAndClose: () -> Unit,
    onDismissResetDialog: () -> Unit,
    onConfirmResetBlocks: () -> Unit,
    onTextDraftChange: (String) -> Unit,
    onApplyTextEdit: (String) -> Unit,
    onCloseTextEdit: (discardPendingNew: Boolean) -> Unit,
    onDismissColorPicker: () -> Unit,
    onStartEyedropper: () -> Unit,
    onColorPicked: (Int?) -> Unit,
    onDismissApplyStyleSheet: () -> Unit,
    onApplyStyleScope: (StyleApplyScope, StyleApplyOptions) -> Unit,
    onDismissPresetsSheet: () -> Unit,
    onApplyPreset: (TypesetStylePreset) -> Unit,
    onOpenSavePresetFromSheet: () -> Unit,
    onEditPresetFromSheet: (TypesetStylePreset) -> Unit,
    onUpdatePresetFromCurrent: (TypesetStylePreset) -> Unit,
    onDeletePreset: (TypesetStylePreset) -> Unit,
    onRestoreDefaultPresets: () -> Unit,
    onDismissEditPreset: () -> Unit,
    onSaveEditedPreset: (TypesetStylePreset) -> Unit,
    onDismissSavePreset: () -> Unit,
    onSaveNewPreset: (TypesetStylePreset) -> Unit
) {
    if (showDiscardConfirmDialog) {
        RenderEditorDiscardDialog(
            hasPendingInpaintStrokes = hasPendingInpaintStrokes,
            onDismiss = onDismissDiscardDialog,
            onSaveAndClose = {
                onDismissDiscardDialog()
                onSaveAndClose()
            },
            onDiscard = {
                onDismissDiscardDialog()
                onDiscardAndClose()
            }
        )
    }

    if (showResetBlocksDialog) {
        RenderEditorResetDialog(
            onDismiss = onDismissResetDialog,
            onConfirmReset = onConfirmResetBlocks
        )
    }

    if (isEditingTextContent && selectedBlock != null) {
        RenderEditorTextEditDialog(
            block = selectedBlock,
            textEditingDraft = textEditingDraft,
            onDraftChange = onTextDraftChange,
            onApply = {
                val cleanText = TextPostProcessor.processText(textEditingDraft)
                if (cleanText.isBlank() && pendingNewBlockId == selectedBlock.id) {
                    onCloseTextEdit(true)
                } else {
                    onApplyTextEdit(cleanText)
                    onCloseTextEdit(false)
                }
            },
            onDismiss = { onCloseTextEdit(true) }
        )
    }

    if (showColorPicker && selectedBlock != null) {
        val autoContrastStroke = TextBlock.computeContrastingStrokeColor(selectedBlock.getEffectiveTextColor())
        TypesetColorPickerDialog(
            currentColor = when (colorEditTarget) {
                ColorEditTarget.BACKGROUND -> selectedBlock.customBgColor
                ColorEditTarget.OUTLINE -> selectedBlock.customOutlineColor
                ColorEditTarget.TEXT -> selectedBlock.customTextColor
            },
            target = colorEditTarget,
            autoFallbackColor = if (colorEditTarget == ColorEditTarget.OUTLINE) autoContrastStroke else null,
            onDismiss = onDismissColorPicker,
            onStartEyedropper = onStartEyedropper,
            onColorSelected = onColorPicked
        )
    }

    if (showApplyStyleSheet && selectedBlock != null) {
        ApplyStyleBottomSheet(
            sourceBlock = selectedBlock,
            allBlocks = blocks,
            isVerticalPredicate = { isBlockEffectiveVertical(it, inspectorLanguageDetector) },
            onDismiss = onDismissApplyStyleSheet,
            onApply = onApplyStyleScope
        )
    }

    if (showPresetsSheet) {
        StylePresetsBottomSheet(
            presets = stylePresets,
            hasSelectedBlock = selectedBlock != null,
            fontManager = fontManager,
            defaultRenderConfig = defaultRenderConfig,
            onDismiss = onDismissPresetsSheet,
            onApplyPreset = onApplyPreset,
            onSaveCurrentClick = onOpenSavePresetFromSheet,
            onEditPreset = onEditPresetFromSheet,
            onUpdatePresetFromCurrent = onUpdatePresetFromCurrent,
            onDeletePreset = onDeletePreset,
            onRestoreDefaults = onRestoreDefaultPresets
        )
    }

    if (editingPreset != null) {
        EditStylePresetBottomSheet(
            preset = editingPreset,
            fontManager = fontManager,
            defaultRenderConfig = defaultRenderConfig,
            onDismiss = onDismissEditPreset,
            onSave = onSaveEditedPreset
        )
    }

    if (showSavePresetDialog && selectedBlock != null) {
        SaveStylePresetDialog(
            defaultName = stringResource(R.string.typeset_save_preset_default_name, stylePresets.size + 1),
            onDismiss = onDismissSavePreset,
            onSave = { name, includeColors ->
                val newPreset = selectedBlock.toStylePreset(
                    id = "custom_${UUID.randomUUID()}",
                    name = name,
                    includeColors = includeColors
                )
                onSaveNewPreset(newPreset)
            }
        )
    }
}
