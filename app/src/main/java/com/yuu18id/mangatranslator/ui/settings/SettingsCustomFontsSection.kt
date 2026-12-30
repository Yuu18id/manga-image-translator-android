package com.yuu18id.mangatranslator.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.ImportedFontInfo
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight
import com.yuu18id.mangatranslator.ui.translate.editor.StylePreviewBadge
import com.yuu18id.mangatranslator.ui.translate.editor.TypographySliderRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
private fun rememberAsyncPreviewFontFamily(
    vararg keys: Any?,
    loader: () -> android.graphics.Typeface?
): ComposeFontFamily {
    val currentLoader by rememberUpdatedState(loader)
    val fontFamily by produceState<ComposeFontFamily>(initialValue = ComposeFontFamily.Default, keys = keys) {
        value = withContext(Dispatchers.IO) {
            currentLoader()?.let { ComposeFontFamily(it) } ?: ComposeFontFamily.Default
        }
    }
    return fontFamily
}

@Composable
private fun FontPreviewBadge(
    previewFamily: ComposeFontFamily,
    selected: Boolean,
    sizeDp: Int = 32
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.size(sizeDp.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "Aa",
                fontFamily = previewFamily,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomFontsSettingsSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var dropdownExpanded by remember { mutableStateOf(false) }
    var showManageFontsSheet by remember { mutableStateOf(false) }
    var showDefaultTypographySheet by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }

    val defaultFamily = uiState.config.render.defaultFontFamily
    val defaultImportedId = uiState.config.render.defaultImportedFontId
    val selectedImported = uiState.importedFonts.firstOrNull { it.id == defaultImportedId }
    val selectedLabel = selectedImported?.displayName ?: defaultFamily.displayName
    val selectedTypeface by produceState<android.graphics.Typeface?>(
        initialValue = null,
        key1 = defaultFamily,
        key2 = defaultImportedId,
        key3 = selectedImported?.filePath
    ) {
        value = withContext(Dispatchers.IO) {
            if (selectedImported != null) {
                viewModel.getTypefaceForImportedFont(selectedImported.id)
            } else {
                viewModel.getTypefaceForFamily(defaultFamily)
            }
        }
    }
    val selectedPreviewFamily = remember(selectedTypeface) {
        selectedTypeface?.let { ComposeFontFamily(it) } ?: ComposeFontFamily.Default
    }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            coroutineScope.launch {
                viewModel.importCustomFonts(uris)
                    .onSuccess { imported ->
                        feedbackIsError = false
                        feedbackMessage = if (imported.size == 1) {
                            context.getString(R.string.font_import_success_single, imported.first().displayName)
                        } else {
                            context.resources.getQuantityString(R.plurals.font_import_success_multi, imported.size, imported.size)
                        }
                    }
                    .onFailure { err ->
                        feedbackIsError = true
                        feedbackMessage = err.message?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.font_import_error_generic)
                    }
            }
        }
    }

    LaunchedEffect(feedbackMessage) {
        if (feedbackMessage != null) {
            delay(4000L)
            feedbackMessage = null
        }
    }

    SettingsSection(
        title = stringResource(R.string.settings_fonts_title),
        icon = Icons.Default.TextFields
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ExposedDropdownMenuBox(
                expanded = dropdownExpanded,
                onExpandedChange = { dropdownExpanded = it }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        FontPreviewBadge(
                            previewFamily = selectedPreviewFamily,
                            selected = true,
                            sizeDp = 38
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.settings_fonts_default_label),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = selectedLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded)
                }

                ExposedDropdownMenu(
                    expanded = dropdownExpanded,
                    onDismissRequest = { dropdownExpanded = false }
                ) {
                    CustomFontFamily.entries.forEach { family ->
                        val isSelected = selectedImported == null && family == defaultFamily
                        val previewFamily = rememberAsyncPreviewFontFamily(family) {
                            viewModel.getTypefaceForFamily(family)
                        }
                        DropdownMenuItem(
                            leadingIcon = {
                                FontPreviewBadge(previewFamily = previewFamily, selected = isSelected)
                            },
                            text = {
                                Text(
                                    text = family.displayName,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                dropdownExpanded = false
                                viewModel.updateDefaultFont(family, null)
                            }
                        )
                    }

                    if (uiState.importedFonts.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        uiState.importedFonts.forEach { imported ->
                            val isSelected = selectedImported?.id == imported.id
                            val previewFamily = rememberAsyncPreviewFontFamily(imported.id, imported.filePath) {
                                viewModel.getTypefaceForImportedFont(imported.id)
                            }
                            DropdownMenuItem(
                                leadingIcon = {
                                    FontPreviewBadge(previewFamily = previewFamily, selected = isSelected)
                                },
                                text = {
                                    Text(
                                        text = imported.displayName,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else null,
                                onClick = {
                                    dropdownExpanded = false
                                    viewModel.updateDefaultFont(CustomFontFamily.SYSTEM_DEFAULT, imported.id)
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            val importedCount = uiState.importedFonts.size
            val manageSummary = when (importedCount) {
                0 -> stringResource(R.string.settings_fonts_manage_empty)
                1 -> stringResource(R.string.settings_fonts_manage_count_one)
                else -> pluralStringResource(R.plurals.settings_fonts_manage_count_many, importedCount, importedCount)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showManageFontsSheet = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_fonts_manage_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = manageSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            val renderCfg = uiState.config.render
            val outlineSummary = if (renderCfg.disableFontBorder) {
                stringResource(R.string.settings_default_typography_no_outline)
            } else {
                val oScale = TextBlock.outlineScaleFromWidthRatio(renderCfg.defaultOutlineWidthRatio)
                stringResource(R.string.settings_typography_outline_summary, String.format(Locale.US, "%.2fx", oScale))
            }
            val lineMultSummary = renderCfg.defaultLineSpacingMultiplier
                ?.let(TextBlock::clampLineSpacingMultiplier)
                ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
            val letterEmSummary = renderCfg.defaultLetterSpacing
                ?.let(TextBlock::clampLetterSpacing)
                ?: TextBlock.DEFAULT_LETTER_SPACING_EM
            val lineSummary = stringResource(
                R.string.settings_typography_line_summary,
                String.format(Locale.US, "%.2fx", lineMultSummary)
            )
            val hyphenLabel = stringResource(R.string.typeset_hyphen_wrap_short)
            val typographySummary = buildString {
                append(outlineSummary)
                append(" • ")
                append(lineSummary)
                if (abs(letterEmSummary) >= 0.005f) {
                    append(" • ")
                    append(String.format(Locale.US, "%+.2f em", letterEmSummary))
                }
                if (renderCfg.defaultHyphenWrap == true) {
                    append(" • ")
                    append(hyphenLabel)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDefaultTypographySheet = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_default_typography_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = typographySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showManageFontsSheet) {
        ManageCustomFontsBottomSheet(
            importedFonts = uiState.importedFonts,
            activeDefaultImportedId = selectedImported?.id,
            resolvePreviewFamily = { imported ->
                viewModel.getTypefaceForImportedFont(imported.id)?.let { ComposeFontFamily(it) }
                    ?: ComposeFontFamily.Default
            },
            feedbackMessage = feedbackMessage,
            feedbackIsError = feedbackIsError,
            onImportClick = { fontPickerLauncher.launch(arrayOf("*/*")) },
            onDeleteFont = { imported ->
                viewModel.deleteImportedFont(imported.id)
                feedbackIsError = false
                feedbackMessage = context.getString(R.string.font_deleted_msg, imported.displayName)
            },
            onDismiss = {
                showManageFontsSheet = false
                feedbackMessage = null
            }
        )
    }

    if (showDefaultTypographySheet) {
        DefaultTypographyBottomSheet(
            renderConfig = uiState.config.render,
            previewTypeface = selectedTypeface,
            onUpdateTypography = { disableBorder, outlineRatio, lineMult, letterEm, hyphenWrap ->
                viewModel.updateDefaultTypography(
                    disableFontBorder = disableBorder,
                    outlineWidthRatio = outlineRatio,
                    lineSpacingMultiplier = lineMult,
                    letterSpacing = letterEm,
                    hyphenWrap = hyphenWrap
                )
            },
            onResetAll = { viewModel.resetDefaultTypography() },
            onDismiss = { showDefaultTypographySheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DefaultTypographyBottomSheet(
    renderConfig: RenderConfig,
    previewTypeface: android.graphics.Typeface?,
    onUpdateTypography: (
        disableFontBorder: Boolean,
        outlineWidthRatio: Float?,
        lineSpacingMultiplier: Float?,
        letterSpacing: Float?,
        hyphenWrap: Boolean?
    ) -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var disableBorder by remember(renderConfig.disableFontBorder) {
        mutableStateOf(renderConfig.disableFontBorder)
    }
    var outlineWidthRatio by remember(renderConfig.defaultOutlineWidthRatio) {
        mutableStateOf(renderConfig.defaultOutlineWidthRatio)
    }
    var lineSpacingMultiplier by remember(renderConfig.defaultLineSpacingMultiplier) {
        mutableStateOf(renderConfig.defaultLineSpacingMultiplier)
    }
    var letterSpacing by remember(renderConfig.defaultLetterSpacing) {
        mutableStateOf(renderConfig.defaultLetterSpacing)
    }
    var hyphenWrap by remember(renderConfig.defaultHyphenWrap) {
        mutableStateOf(renderConfig.defaultHyphenWrap)
    }

    fun commit() {
        onUpdateTypography(
            disableBorder,
            outlineWidthRatio,
            lineSpacingMultiplier,
            letterSpacing,
            hyphenWrap
        )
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StylePreviewBadge(
                    fontFamily = renderConfig.defaultFontFamily,
                    importedFontId = renderConfig.defaultImportedFontId,
                    fontStyle = CustomFontStyle.NORMAL,
                    textColorInt = android.graphics.Color.BLACK,
                    bgColorInt = android.graphics.Color.WHITE,
                    outlineEnabled = !disableBorder,
                    outlineColorInt = android.graphics.Color.WHITE,
                    outlineWidthRatio = outlineWidthRatio,
                    letterSpacingEm = letterSpacing ?: TextBlock.DEFAULT_LETTER_SPACING_EM,
                    overrideTypeface = previewTypeface,
                    sizeDp = 48.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_default_typography_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.settings_default_typography_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.settings_default_outline_enabled),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp)
                )
                Switch(
                    checked = !disableBorder,
                    onCheckedChange = { enabled ->
                        disableBorder = !enabled
                        commit()
                    }
                )
            }

            val outlineScale = TextBlock.outlineScaleFromWidthRatio(outlineWidthRatio)
            val outlineCustomized = outlineWidthRatio != null
            val outlineLabel = if (!outlineCustomized) {
                "${stringResource(R.string.typeset_spacing_auto)} (1.00x)"
            } else {
                String.format(Locale.US, "%.2fx", outlineScale)
            }
            TypographySliderRow(
                label = stringResource(R.string.typeset_outline_size_label),
                valueLabel = outlineLabel,
                value = outlineScale,
                valueRange = TextBlock.MIN_OUTLINE_SCALE..TextBlock.MAX_OUTLINE_SCALE,
                enabled = !disableBorder,
                isCustomized = outlineCustomized,
                onValueChange = { rawScale ->
                    val snappedScale = ((rawScale * 20f).roundToInt() / 20f)
                        .coerceIn(TextBlock.MIN_OUTLINE_SCALE, TextBlock.MAX_OUTLINE_SCALE)
                    outlineWidthRatio = TextBlock.outlineWidthRatioFromScale(snappedScale)
                },
                onValueChangeFinished = { commit() },
                onReset = {
                    outlineWidthRatio = null
                    commit()
                }
            )

            val effectiveLine = lineSpacingMultiplier?.let(TextBlock::clampLineSpacingMultiplier)
                ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
            val lineCustomized = lineSpacingMultiplier != null
            val lineLabel = if (!lineCustomized) {
                "${stringResource(R.string.typeset_spacing_auto)} (1.18x)"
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
                    lineSpacingMultiplier = TextBlock.clampLineSpacingMultiplier(
                        (raw * 50f).roundToInt() / 50f
                    )
                },
                onValueChangeFinished = { commit() },
                onReset = {
                    lineSpacingMultiplier = null
                    commit()
                }
            )

            val effectiveLetter = letterSpacing?.let(TextBlock::clampLetterSpacing)
                ?: TextBlock.DEFAULT_LETTER_SPACING_EM
            val letterCustomized = letterSpacing != null
            val letterLabel = if (!letterCustomized) {
                "${stringResource(R.string.typeset_spacing_auto)} (0.00)"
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
                    letterSpacing = TextBlock.clampLetterSpacing(
                        (raw * 100f).roundToInt() / 100f
                    )
                },
                onValueChangeFinished = { commit() },
                onReset = {
                    letterSpacing = null
                    commit()
                }
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            selected = hyphenWrap == optionValue,
                            onClick = {
                                hyphenWrap = optionValue
                                commit()
                            }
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        disableBorder = false
                        outlineWidthRatio = null
                        lineSpacingMultiplier = null
                        letterSpacing = null
                        hyphenWrap = null
                        onResetAll()
                    }
                ) {
                    Text(stringResource(R.string.settings_reset_all_defaults))
                }
                Button(
                    onClick = {
                        commit()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.typeset_inpaint_done))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManageCustomFontsBottomSheet(
    importedFonts: List<ImportedFontInfo>,
    activeDefaultImportedId: String?,
    resolvePreviewFamily: (ImportedFontInfo) -> ComposeFontFamily,
    feedbackMessage: String?,
    feedbackIsError: Boolean,
    onImportClick: () -> Unit,
    onDeleteFont: (ImportedFontInfo) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.settings_fonts_manage_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.settings_fonts_manage_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FontFeedbackBanner(
                message = feedbackMessage,
                isError = feedbackIsError
            )

            if (importedFonts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.settings_fonts_imported_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.48f, minDp = 120, maxDp = 360)),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = importedFonts,
                        key = { it.id },
                        contentType = { "imported_font_row" }
                    ) { imported ->
                        val previewFamily by produceState<ComposeFontFamily>(
                            initialValue = ComposeFontFamily.Default,
                            key1 = imported.id,
                            key2 = imported.filePath
                        ) {
                            value = withContext(Dispatchers.IO) {
                                resolvePreviewFamily(imported)
                            }
                        }
                        ImportedFontManageRow(
                            font = imported,
                            previewFamily = previewFamily,
                            isDefault = activeDefaultImportedId == imported.id,
                            onDelete = { onDeleteFont(imported) }
                        )
                    }
                }
            }

            FilledTonalButton(
                onClick = onImportClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.font_import_action),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun ImportedFontManageRow(
    font: ImportedFontInfo,
    previewFamily: ComposeFontFamily,
    isDefault: Boolean,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FontPreviewBadge(
                previewFamily = previewFamily,
                selected = isDefault,
                sizeDp = 36
            )

            Text(
                text = font.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            if (isDefault) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = stringResource(R.string.settings_fonts_default_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = stringResource(R.string.font_delete_action),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun FontFeedbackBanner(
    message: String?,
    isError: Boolean
) {
    AnimatedVisibility(visible = message != null) {
        message?.let { msg ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
