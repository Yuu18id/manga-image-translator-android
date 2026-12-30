package com.yuu18id.mangatranslator.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ReaderMode
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.WorkspacePaneMode
import com.yuu18id.mangatranslator.ui.theme.resolveWorkspacePaneMode
import com.yuu18id.mangatranslator.ui.translate.EngineSelectionSheet
import com.yuu18id.mangatranslator.ui.translate.LanguageSelectionSheet
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    initialFocusedProvider: TranslatorType? = null,
    viewModel: SettingsViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()

    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showTargetLangSheet by remember { mutableStateOf(false) }
    var showEngineSheet by remember { mutableStateOf(false) }
    var showReaderModeSheet by remember { mutableStateOf(false) }
    var focusedProvider by remember(initialFocusedProvider) { mutableStateOf(initialFocusedProvider) }

    if (showTargetLangSheet) {
        LanguageSelectionSheet(
            title = stringResource(R.string.translate_select_target),
            languages = Language.entries,
            selectedLanguage = uiState.config.translator.targetLang,
            onSelect = {
                viewModel.updateTargetLanguage(it)
                showTargetLangSheet = false
            },
            onDismiss = { showTargetLangSheet = false }
        )
    }

    if (showEngineSheet) {
        EngineSelectionSheet(
            selectedEngine = uiState.config.translator.translatorType,
            engines = TranslatorType.supportedEntries,
            providerStatuses = uiState.providerStatuses,
            onSelect = {
                viewModel.updateTranslator(it)
                if (it.requiresApiKey) {
                    focusedProvider = it
                }
                showEngineSheet = false
            },
            onConfigureApiKey = { provider ->
                focusedProvider = provider
                showEngineSheet = false
            },
            onDismiss = { showEngineSheet = false }
        )
    }

    if (showReaderModeSheet) {
        SettingsReaderModeSheet(
            selectedMode = uiState.readerMode,
            onSelect = {
                viewModel.updateReaderMode(it)
                showReaderModeSheet = false
            },
            onDismiss = { showReaderModeSheet = false }
        )
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.settings_dialog_clear_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.settings_dialog_clear_msg)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearHistory()
                        showClearHistoryDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.action_clear_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        val languageEngineSection: @Composable () -> Unit = {
            SettingsSection(
                title = stringResource(R.string.settings_language_engine),
                icon = Icons.Default.Translate
            ) {
                SettingsSelectorRow(
                    label = stringResource(R.string.settings_default_target_lang),
                    value = "${uiState.config.translator.targetLang.displayName} (${uiState.config.translator.targetLang.nativeName})",
                    icon = Icons.Default.Language,
                    onClick = { showTargetLangSheet = true }
                )

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                val currentEngine = uiState.config.translator.translatorType
                SettingsSelectorRow(
                    label = stringResource(R.string.settings_default_translator),
                    value = if (currentEngine == TranslatorType.NONE) {
                        stringResource(R.string.translate_engine_clean_only_title)
                    } else {
                        currentEngine.displayName
                    },
                    icon = Icons.Default.SmartToy,
                    onClick = { showEngineSheet = true }
                )
            }
        }

        val apiKeysBlock: @Composable () -> Unit = {
            ApiKeysSettingsSection(
                viewModel = viewModel,
                uiState = uiState,
                initialFocusedProvider = focusedProvider
            )
        }

        val appearanceReadingBlock: @Composable () -> Unit = {
            SettingsSection(
                title = stringResource(R.string.settings_appearance_reading),
                icon = Icons.Default.Palette
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val themeOptions = listOf(
                            AppThemeMode.SYSTEM to R.string.settings_theme_system,
                            AppThemeMode.LIGHT to R.string.settings_theme_light,
                            AppThemeMode.DARK to R.string.settings_theme_dark
                        )
                        themeOptions.forEach { (mode, labelRes) ->
                            val isSelected = uiState.themeMode == mode
                            Surface(
                                onClick = { viewModel.updateThemeMode(mode) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 42.dp)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(labelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                SettingsSelectorRow(
                    label = stringResource(R.string.settings_default_reader_mode),
                    value = stringResource(
                        when (uiState.readerMode) {
                            ReaderMode.AUTO -> R.string.reader_mode_auto_title
                            ReaderMode.WEBTOON -> R.string.reader_mode_webtoon_title
                            ReaderMode.MANGA_RTL -> R.string.reader_mode_rtl_title
                            ReaderMode.COMIC_LTR -> R.string.reader_mode_ltr_title
                        }
                    ),
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    onClick = { showReaderModeSheet = true }
                )
            }
        }

        val fontsBlock: @Composable () -> Unit = {
            CustomFontsSettingsSection(viewModel = viewModel, uiState = uiState)
        }

        val promptBlock: @Composable () -> Unit = {
            CustomSystemPromptSection(viewModel = viewModel, uiState = uiState)
        }

        val storageBlock: @Composable () -> Unit = {
            SettingsSection(
                title = stringResource(R.string.settings_storage),
                icon = Icons.Default.Storage
            ) {
                val formattedSize = remember(uiState.storageBytesUsed) {
                    SettingsViewModel.formatStorageSize(uiState.storageBytesUsed)
                }
                val storageDetail = if (uiState.storagePageCount > 0) {
                    "$formattedSize • ${pluralStringResource(R.plurals.batch_page_count, uiState.storagePageCount, uiState.storagePageCount)}"
                } else {
                    stringResource(R.string.settings_storage_empty)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showClearHistoryDialog = true }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.settings_clear_history_btn),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "$storageDetail • ${stringResource(R.string.settings_storage_subtitle)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            val widthDp = maxWidth.value.roundToInt()
            val heightDp = maxHeight.value.roundToInt()
            val isTwoColumn = widthDp >= 640 &&
                resolveWorkspacePaneMode(widthDp = widthDp, heightDp = heightDp) == WorkspacePaneMode.SIDE_BY_SIDE

            if (isTwoColumn) {
                // 2-Column Landscape / Foldable / Tablet Settings:
                // Left = General (Language, Appearance, Fonts, Storage, About)
                // Right = AI Providers (API Keys & Custom System Prompt)
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(scrollState)
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        languageEngineSection()
                        appearanceReadingBlock()
                        fontsBlock()
                        storageBlock()
                        AboutAppSection()
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        apiKeysBlock()
                        promptBlock()
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        languageEngineSection()
                        apiKeysBlock()
                        appearanceReadingBlock()
                        fontsBlock()
                        promptBlock()
                        storageBlock()
                        AboutAppSection()
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSelectorRow(
    label: String,
    value: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsReaderModeSheet(
    selectedMode: ReaderMode,
    onSelect: (ReaderMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_default_reader_mode),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            val options = listOf(
                Triple(ReaderMode.AUTO, R.string.reader_mode_auto_title, R.string.settings_reader_mode_auto_desc),
                Triple(ReaderMode.WEBTOON, R.string.reader_mode_webtoon_title, R.string.reader_mode_webtoon_desc),
                Triple(ReaderMode.MANGA_RTL, R.string.reader_mode_rtl_title, R.string.reader_mode_rtl_desc),
                Triple(ReaderMode.COMIC_LTR, R.string.reader_mode_ltr_title, R.string.reader_mode_ltr_desc)
            )
            options.forEach { (mode, titleRes, descRes) ->
                val isSelected = mode == selectedMode
                Surface(
                    onClick = { onSelect(mode) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(titleRes),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(content = content)
        }
    }
}

@Composable
fun AboutAppSection() {
    val context = LocalContext.current
    var showLicensesSheet by remember { mutableStateOf(false) }

    if (showLicensesSheet) {
        OpenSourceLicensesBottomSheet(
            onDismiss = { showLicensesSheet = false }
        )
    }

    SettingsSection(
        title = stringResource(R.string.settings_about),
        icon = Icons.Default.Info
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.settings_version, com.yuu18id.mangatranslator.BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.settings_developed_by, "Yuu18id"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            AboutActionRow(
                icon = Icons.Default.Code,
                label = stringResource(R.string.settings_github_repo),
                trailingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                trailingIconSize = 16.dp,
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Yuu18id/manga-image-translator-android"))
                    runCatching { context.startActivity(intent) }
                }
            )

            AboutActionRow(
                icon = Icons.Default.Description,
                label = stringResource(R.string.settings_open_source_licenses),
                trailingIcon = Icons.Default.ChevronRight,
                trailingIconSize = 18.dp,
                onClick = { showLicensesSheet = true }
            )
        }
    }
}

@Composable
private fun AboutActionRow(
    icon: ImageVector,
    label: String,
    trailingIcon: ImageVector,
    trailingIconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                modifier = Modifier.size(trailingIconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
