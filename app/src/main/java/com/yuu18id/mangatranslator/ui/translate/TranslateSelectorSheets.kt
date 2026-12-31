package com.yuu18id.mangatranslator.ui.translate

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.HighlightAlt
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessInfo
import com.yuu18id.mangatranslator.domain.model.ProviderReadinessState
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.StatusSuccessGreen
import com.yuu18id.mangatranslator.ui.theme.StatusWarningAmber
import com.yuu18id.mangatranslator.ui.theme.statusWarningContainerColor
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageEngineSelectorBar(
    targetLang: Language,
    translatorType: TranslatorType,
    isTranslating: Boolean,
    isReviewModeEnabled: Boolean = false,
    showReviewToggle: Boolean = true,
    providerStatuses: Map<TranslatorType, ProviderReadinessInfo> = emptyMap(),
    onTargetLangChanged: (Language) -> Unit,
    onTranslatorTypeChanged: (TranslatorType) -> Unit,
    onConfigureApiKey: ((TranslatorType) -> Unit)? = null,
    onToggleReviewMode: () -> Unit = {}
) {
    var showTargetLangSheet by remember { mutableStateOf(false) }
    var showEngineSheet by remember { mutableStateOf(false) }
    val selectedStatus = providerStatuses[translatorType]
    val controlsAlpha by animateFloatAsState(
        targetValue = if (isTranslating) 0.45f else 1f,
        label = "translate_controls_dim"
    )

    LaunchedEffect(isTranslating) {
        if (isTranslating) {
            showTargetLangSheet = false
            showEngineSheet = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(controlsAlpha),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Language & Engine Selection Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                val stackPills = maxWidth < 270.dp

                val targetLangPill: @Composable (Modifier) -> Unit = { pillModifier ->
                    Surface(
                        onClick = { if (!isTranslating) showTargetLangSheet = true },
                        enabled = !isTranslating,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = pillModifier
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.translate_target_lang),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = targetLang.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val enginePill: @Composable (Modifier) -> Unit = { pillModifier ->
                    val statusDotColor = when (selectedStatus?.state) {
                        ProviderReadinessState.FREE,
                        ProviderReadinessState.VERIFIED -> StatusSuccessGreen
                        ProviderReadinessState.SAVED_UNVERIFIED,
                        ProviderReadinessState.NEEDS_KEY -> StatusWarningAmber
                        ProviderReadinessState.INVALID -> MaterialTheme.colorScheme.error
                        ProviderReadinessState.CLEAN_ONLY -> MaterialTheme.colorScheme.tertiary
                        null -> null
                    }
                    Surface(
                        onClick = { if (!isTranslating) showEngineSheet = true },
                        enabled = !isTranslating,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (selectedStatus?.state == ProviderReadinessState.NEEDS_KEY ||
                                selectedStatus?.state == ProviderReadinessState.INVALID
                            ) {
                                StatusWarningAmber.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            }
                        ),
                        modifier = pillModifier
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.translate_engine),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (statusDotColor != null) {
                                        Surface(
                                            shape = CircleShape,
                                            color = statusDotColor,
                                            modifier = Modifier.size(7.dp)
                                        ) {}
                                    }
                                }
                                Text(
                                    text = if (translatorType == TranslatorType.NONE) {
                                        stringResource(R.string.translate_engine_clean_only_short)
                                    } else {
                                        translatorType.displayName
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (stackPills) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        targetLangPill(Modifier.fillMaxWidth())
                        enginePill(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        targetLangPill(Modifier.weight(1f))
                        enginePill(Modifier.weight(1f))
                    }
                }
            }
        }

        // Inline quick setup nudge if selected provider needs an API key
        if (onConfigureApiKey != null &&
            (selectedStatus?.state == ProviderReadinessState.NEEDS_KEY ||
                selectedStatus?.state == ProviderReadinessState.INVALID)
        ) {
            Surface(
                onClick = { if (!isTranslating) onConfigureApiKey(translatorType) },
                enabled = !isTranslating,
                shape = RoundedCornerShape(12.dp),
                color = statusWarningContainerColor(),
                border = BorderStroke(1.dp, StatusWarningAmber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = StatusWarningAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.translate_provider_needs_key_banner, translatorType.displayName),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.translate_configure_key_cta),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 2. Review Detection Toggle (shown when translating a new image)
        if (showReviewToggle) {
            Surface(
                onClick = onToggleReviewMode,
                enabled = !isTranslating,
                shape = RoundedCornerShape(12.dp),
                color = if (isReviewModeEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    1.dp,
                    if (isReviewModeEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (isReviewModeEnabled) Icons.Default.HighlightAlt else Icons.Default.CropFree,
                            contentDescription = null,
                            tint = if (isReviewModeEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = stringResource(R.string.translate_review_mode),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isReviewModeEnabled) FontWeight.Bold else FontWeight.Medium,
                                color = if (isReviewModeEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.translate_review_mode_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isReviewModeEnabled) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Switch(
                        checked = isReviewModeEnabled,
                        onCheckedChange = { onToggleReviewMode() },
                        enabled = !isTranslating,
                        modifier = Modifier.scale(0.85f)
                    )
                }
            }
        }
    }

    // Modal Bottom Sheet: Target Language Selection
    if (showTargetLangSheet) {
        LanguageSelectionSheet(
            title = stringResource(R.string.translate_select_target),
            languages = Language.entries,
            selectedLanguage = targetLang,
            onSelect = {
                onTargetLangChanged(it)
                showTargetLangSheet = false
            },
            onDismiss = { showTargetLangSheet = false }
        )
    }

    // Modal Bottom Sheet: Translation Engine Selection
    if (showEngineSheet) {
        EngineSelectionSheet(
            selectedEngine = translatorType,
            engines = TranslatorType.supportedEntries,
            providerStatuses = providerStatuses,
            onSelect = {
                onTranslatorTypeChanged(it)
                showEngineSheet = false
            },
            onConfigureApiKey = onConfigureApiKey?.let { configure ->
                { provider ->
                    showEngineSheet = false
                    configure(provider)
                }
            },
            onDismiss = { showEngineSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSelectionSheet(
    title: String,
    languages: List<Language>,
    selectedLanguage: Language,
    onSelect: (Language) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    val filteredLanguages = remember(searchQuery, languages) {
        if (searchQuery.isBlank()) languages
        else languages.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.nativeName.contains(searchQuery, ignoreCase = true) ||
                it.code.contains(searchQuery, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.translate_search_language)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.45f, minDp = 120, maxDp = 360)),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filteredLanguages) { lang ->
                    val isSelected = lang == selectedLanguage
                    Surface(
                        onClick = { onSelect(lang) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = lang.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.nativeName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineSelectionSheet(
    selectedEngine: TranslatorType,
    engines: List<TranslatorType>,
    providerStatuses: Map<TranslatorType, ProviderReadinessInfo> = emptyMap(),
    includeCleanOnly: Boolean = true,
    onSelect: (TranslatorType) -> Unit,
    onConfigureApiKey: ((TranslatorType) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val supported = remember(engines, includeCleanOnly) {
        engines.filter { it.isSupported && (includeCleanOnly || it != TranslatorType.NONE) }
    }
    val readyEngines = remember(supported, providerStatuses) {
        supported.filter { type ->
            if (type == TranslatorType.NONE) false
            else {
                val info = providerStatuses[type]
                !type.requiresApiKey || (info != null && info.isReadyToTranslate)
            }
        }
    }
    val unconfiguredEngines = remember(supported, providerStatuses) {
        supported.filter { type ->
            type != TranslatorType.NONE &&
                type.requiresApiKey &&
                (providerStatuses[type]?.isReadyToTranslate != true)
        }
    }
    val cleanOnlyEngine = remember(supported) {
        supported.firstOrNull { it == TranslatorType.NONE }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.translate_select_engine),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.62f, minDp = 160, maxDp = 460))
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (readyEngines.isNotEmpty()) {
                    EngineSectionHeader(stringResource(R.string.engine_group_ready))
                    readyEngines.forEach { engine ->
                        EngineOptionRow(
                            engine = engine,
                            isSelected = engine == selectedEngine,
                            statusInfo = providerStatuses[engine],
                            onSelect = { onSelect(engine) },
                            onConfigureApiKey = onConfigureApiKey
                        )
                    }
                }

                if (unconfiguredEngines.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    EngineSectionHeader(stringResource(R.string.engine_group_api_providers))
                    unconfiguredEngines.forEach { engine ->
                        EngineOptionRow(
                            engine = engine,
                            isSelected = engine == selectedEngine,
                            statusInfo = providerStatuses[engine],
                            onSelect = { onSelect(engine) },
                            onConfigureApiKey = onConfigureApiKey
                        )
                    }
                }

                if (cleanOnlyEngine != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    EngineSectionHeader(stringResource(R.string.engine_group_scanlation))
                    EngineOptionRow(
                        engine = cleanOnlyEngine,
                        isSelected = cleanOnlyEngine == selectedEngine,
                        statusInfo = providerStatuses[cleanOnlyEngine]
                            ?: ProviderReadinessInfo(cleanOnlyEngine, ProviderReadinessState.CLEAN_ONLY),
                        onSelect = { onSelect(cleanOnlyEngine) },
                        onConfigureApiKey = null
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
    )
}

@Composable
private fun EngineOptionRow(
    engine: TranslatorType,
    isSelected: Boolean,
    statusInfo: ProviderReadinessInfo?,
    onSelect: () -> Unit,
    onConfigureApiKey: ((TranslatorType) -> Unit)?
) {
    val state = statusInfo?.state ?: when {
        engine == TranslatorType.NONE -> ProviderReadinessState.CLEAN_ONLY
        !engine.requiresApiKey -> ProviderReadinessState.FREE
        else -> ProviderReadinessState.NEEDS_KEY
    }
    val titleText = if (engine == TranslatorType.NONE) {
        stringResource(R.string.translate_engine_clean_only_title)
    } else {
        engine.displayName
    }
    val subtitleText = when (state) {
        ProviderReadinessState.FREE -> stringResource(R.string.translate_engine_free)
        ProviderReadinessState.CLEAN_ONLY -> stringResource(R.string.translate_engine_clean_only_desc)
        ProviderReadinessState.VERIFIED -> {
            val ready = stringResource(R.string.translate_engine_ready)
            statusInfo?.activeModel?.takeIf { it.isNotBlank() }?.let { "$ready • $it" } ?: ready
        }
        ProviderReadinessState.SAVED_UNVERIFIED -> {
            val saved = stringResource(R.string.settings_key_unverified)
            statusInfo?.activeModel?.takeIf { it.isNotBlank() }?.let { "$saved • $it" } ?: saved
        }
        ProviderReadinessState.INVALID -> stringResource(R.string.translate_engine_invalid_key)
        ProviderReadinessState.NEEDS_KEY -> stringResource(R.string.translate_engine_requires_key)
    }
    val subtitleColor = when {
        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
        state == ProviderReadinessState.FREE || state == ProviderReadinessState.VERIFIED -> StatusSuccessGreen
        state == ProviderReadinessState.INVALID -> MaterialTheme.colorScheme.error
        state == ProviderReadinessState.SAVED_UNVERIFIED -> StatusWarningAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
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
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (onConfigureApiKey != null &&
                    engine.requiresApiKey &&
                    (state == ProviderReadinessState.NEEDS_KEY || state == ProviderReadinessState.INVALID)
                ) {
                    TextButton(
                        onClick = { onConfigureApiKey(engine) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.translate_setup_key_short),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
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
