package com.yuu18id.mangatranslator.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily as ComposeFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.domain.model.ApiKeyStatus
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.CustomFontFamily
import com.yuu18id.mangatranslator.domain.model.CustomFontStyle
import com.yuu18id.mangatranslator.domain.model.ImportedFontInfo
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.RenderConfig
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.adaptiveSheetListMaxHeight
import com.yuu18id.mangatranslator.ui.translate.editor.StylePreviewBadge
import com.yuu18id.mangatranslator.ui.translate.editor.TypographySliderRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onNavigateBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val context = LocalContext.current

    var showClearHistoryDialog by remember { mutableStateOf(false) }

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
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
            // 1. Language & Translation Defaults
            SettingsSection(
                title = stringResource(R.string.settings_language_engine),
                icon = Icons.Default.Translate
            ) {
                SettingsDropdownItem(
                    label = stringResource(R.string.settings_default_target_lang),
                    icon = Icons.Default.Check,
                    options = remember { Language.values().toList() },
                    selectedOption = uiState.config.translator.targetLang,
                    onOptionSelected = viewModel::updateTargetLanguage,
                    optionLabel = { it.displayName }
                )

                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                SettingsDropdownItem(
                    label = stringResource(R.string.settings_default_translator),
                    icon = Icons.Default.SmartToy,
                    options = remember { TranslatorType.values().toList() },
                    selectedOption = uiState.config.translator.translatorType,
                    onOptionSelected = viewModel::updateTranslator,
                    optionLabel = { it.displayName }
                )
            }

            // 2. Custom Fonts & Default Typography
            CustomFontsSettingsSection(viewModel = viewModel, uiState = uiState)

            // 3. AI Translation Engines & Dynamic API Models
            ApiKeysSettingsSection(viewModel = viewModel, uiState = uiState)

            // 4. LLM Custom System Prompt
            CustomSystemPromptSection(viewModel = viewModel, uiState = uiState)

            // 5. Storage Management
            SettingsSection(
                title = stringResource(R.string.settings_storage),
                icon = Icons.Default.Storage
            ) {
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
                                text = stringResource(R.string.settings_storage_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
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

            // 4. About & App Info
            AboutAppSection()

            Spacer(modifier = Modifier.height(16.dp))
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
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(content = content)
        }
    }
}

@Composable
fun ApiKeysSettingsSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState
) {
    val activeProvider = uiState.config.translator.translatorType
    var expandedProvider by remember { mutableStateOf<TranslatorType?>(null) }
    var hasUserToggled by remember { mutableStateOf(false) }

    LaunchedEffect(activeProvider) {
        if (!hasUserToggled && activeProvider.requiresApiKey) {
            expandedProvider = activeProvider
        }
    }

    SettingsSection(
        title = stringResource(R.string.settings_api_keys),
        icon = Icons.Default.Key
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_api_keys_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )

            // Providers list
            val providers = remember {
                listOf(
                    Triple(TranslatorType.GROQ, "Groq", "https://console.groq.com/keys"),
                    Triple(TranslatorType.GEMINI, "Google Gemini", "https://aistudio.google.com/app/apikey"),
                    Triple(TranslatorType.OPENROUTER, "OpenRouter", "https://openrouter.ai/keys"),
                    Triple(TranslatorType.CLAUDE, "Anthropic Claude", "https://console.anthropic.com/settings/keys"),
                    Triple(TranslatorType.DEEPSEEK, "DeepSeek", "https://platform.deepseek.com/api_keys"),
                    Triple(TranslatorType.GLM, "Zhipu AI (GLM)", "https://open.bigmodel.cn/usercenter/apikeys"),
                    Triple(TranslatorType.OPENAI, "OpenAI", "https://platform.openai.com/api-keys"),
                    Triple(TranslatorType.CUSTOM, "Custom (OpenAI-Compatible)", ""),
                    Triple(TranslatorType.DEEPL, "DeepL", "https://www.deepl.com/pro-api"),
                    Triple(TranslatorType.PAPAGO, "Naver Papago", "https://developers.naver.com/main/")
                )
            }

            providers.forEach { (type, name, portalUrl) ->
                val currentKey = uiState.apiKeys[type] ?: ""
                val keyStatus = uiState.getKeyStatus(type)
                val isCurrentDefault = activeProvider == type
                val isExpanded = expandedProvider == type
                val activeModel = if (type.isLlm) {
                    (uiState.selectedModels[type] ?: "").ifBlank { type.defaultModel }
                } else null
                val cachedList = uiState.cachedModels[type] ?: emptyList()

                ProviderApiKeyCard(
                    providerType = type,
                    title = name,
                    portalUrl = portalUrl,
                    currentKey = currentKey,
                    customBaseUrl = if (type == TranslatorType.CUSTOM) uiState.customBaseUrl else "",
                    keyStatus = keyStatus,
                    activeModel = activeModel,
                    availableModels = cachedList,
                    isDefault = isCurrentDefault,
                    isExpanded = isExpanded,
                    onToggleExpand = {
                        hasUserToggled = true
                        expandedProvider = if (isExpanded) null else type
                    },
                    onDraftKeyCommit = { viewModel.saveApiKeyDraft(type, it) },
                    onDraftBaseUrlCommit = { viewModel.saveCustomBaseUrl(it) },
                    onVerify = { draftKey, draftUrl ->
                        viewModel.verifyAndFetchProvider(type, draftKey, draftUrl)
                    },
                    onModelSelected = { modelId -> viewModel.selectModel(type, modelId) }
                )
            }
        }
    }
}

@Composable
fun ProviderApiKeyCard(
    providerType: TranslatorType,
    title: String,
    portalUrl: String,
    currentKey: String,
    customBaseUrl: String,
    keyStatus: ApiKeyStatus,
    activeModel: String?,
    availableModels: List<AiModelInfo>,
    isDefault: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onDraftKeyCommit: (String) -> Unit,
    onDraftBaseUrlCommit: (String) -> Unit,
    onVerify: (draftKey: String, draftBaseUrl: String) -> Unit,
    onModelSelected: (String) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var localKey by remember(providerType) { mutableStateOf(currentKey) }
    var isKeyFieldFocused by remember(providerType) { mutableStateOf(false) }
    var localBaseUrl by remember(providerType) { mutableStateOf(customBaseUrl) }
    var isBaseUrlFocused by remember(providerType) { mutableStateOf(false) }

    LaunchedEffect(currentKey) {
        if (!isKeyFieldFocused && currentKey != localKey.trim()) {
            localKey = currentKey
        }
    }
    LaunchedEffect(customBaseUrl) {
        if (providerType == TranslatorType.CUSTOM && !isBaseUrlFocused && customBaseUrl != localBaseUrl.trim()) {
            localBaseUrl = customBaseUrl
        }
    }

    val latestSavedKey by rememberUpdatedState(currentKey)
    val latestLocalKey by rememberUpdatedState(localKey)
    val latestSavedUrl by rememberUpdatedState(customBaseUrl)
    val latestLocalUrl by rememberUpdatedState(localBaseUrl)

    LaunchedEffect(localKey) {
        delay(450)
        val trimmed = localKey.trim()
        if (trimmed != latestSavedKey.trim()) {
            onDraftKeyCommit(trimmed)
        }
    }
    if (providerType == TranslatorType.CUSTOM) {
        LaunchedEffect(localBaseUrl) {
            delay(450)
            val trimmed = localBaseUrl.trim()
            if (trimmed != latestSavedUrl.trim()) {
                onDraftBaseUrlCommit(trimmed)
            }
        }
    }

    DisposableEffect(isExpanded) {
        onDispose {
            val trimmedKey = latestLocalKey.trim()
            if (trimmedKey != latestSavedKey.trim()) {
                onDraftKeyCommit(trimmedKey)
            }
            if (providerType == TranslatorType.CUSTOM) {
                val trimmedUrl = latestLocalUrl.trim()
                if (trimmedUrl != latestSavedUrl.trim()) {
                    onDraftBaseUrlCommit(trimmedUrl)
                }
            }
        }
    }

    val successGreen = Color(0xFF2E7D32)
    val pendingAmber = Color(0xFFED6C02)
    val isPapagoSaved = providerType == TranslatorType.PAPAGO &&
        localKey.isNotBlank() &&
        keyStatus.state != ApiKeyVerificationState.INVALID

    val statusDotColor = when {
        isPapagoSaved -> successGreen
        keyStatus.state == ApiKeyVerificationState.VERIFIED -> successGreen
        keyStatus.state == ApiKeyVerificationState.INVALID -> MaterialTheme.colorScheme.error
        keyStatus.state == ApiKeyVerificationState.UNVERIFIED -> pendingAmber
        keyStatus.state == ApiKeyVerificationState.VERIFYING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    val headerSubtitleText = when {
        keyStatus.state == ApiKeyVerificationState.VERIFYING -> stringResource(R.string.settings_verifying_status)
        keyStatus.state == ApiKeyVerificationState.INVALID -> keyStatus.message ?: stringResource(R.string.settings_key_unverified)
        isPapagoSaved -> stringResource(R.string.settings_key_saved)
        keyStatus.state == ApiKeyVerificationState.VERIFIED -> {
            val base = stringResource(R.string.settings_key_verified)
            if (!activeModel.isNullOrBlank()) "$base • $activeModel" else base
        }
        keyStatus.state == ApiKeyVerificationState.UNVERIFIED -> {
            if (providerType == TranslatorType.CUSTOM && localKey.isBlank()) {
                val prompt = stringResource(R.string.settings_custom_endpoint_unverified)
                if (!activeModel.isNullOrBlank()) "$prompt • $activeModel" else prompt
            } else {
                val saved = stringResource(R.string.settings_key_unverified)
                if (!activeModel.isNullOrBlank()) "$saved • $activeModel" else saved
            }
        }
        else -> stringResource(R.string.settings_key_none)
    }

    val headerSubtitleColor = when {
        isPapagoSaved -> successGreen
        keyStatus.state == ApiKeyVerificationState.VERIFIED -> successGreen
        keyStatus.state == ApiKeyVerificationState.INVALID -> MaterialTheme.colorScheme.error
        keyStatus.state == ApiKeyVerificationState.UNVERIFIED -> pendingAmber
        keyStatus.state == ApiKeyVerificationState.VERIFYING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isDefault) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        tonalElevation = if (isDefault) 2.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (keyStatus.state == ApiKeyVerificationState.VERIFYING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = statusDotColor,
                            modifier = Modifier.size(10.dp)
                        ) {}
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isDefault) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.primary
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_key_active),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = headerSubtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = headerSubtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (portalUrl.isNotBlank()) {
                        IconButton(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(portalUrl))
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = stringResource(R.string.settings_get_key),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (isExpanded) stringResource(R.string.action_collapse) else stringResource(R.string.action_expand),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                val isVerifying = keyStatus.state == ApiKeyVerificationState.VERIFYING
                val canVerify = !isVerifying && (localKey.isNotBlank() || providerType == TranslatorType.CUSTOM)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (providerType == TranslatorType.CUSTOM) {
                        OutlinedTextField(
                            value = localBaseUrl,
                            onValueChange = { localBaseUrl = it },
                            label = { Text(stringResource(R.string.settings_custom_base_url)) },
                            placeholder = { Text(stringResource(R.string.settings_custom_base_url_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isBaseUrlFocused = it.isFocused }
                        )
                    }

                    ApiKeyInputField(
                        label = if (providerType == TranslatorType.CUSTOM) "API Key (Optional)" else "$title API Key",
                        placeholder = if (providerType == TranslatorType.PAPAGO) {
                            stringResource(R.string.settings_papago_hint)
                        } else {
                            stringResource(R.string.settings_paste_key_hint)
                        },
                        value = localKey,
                        onValueChange = { localKey = it },
                        onFocusChange = { isKeyFieldFocused = it },
                        onClear = {
                            localKey = ""
                            onDraftKeyCommit("")
                        },
                        onImeDone = {
                            focusManager.clearFocus()
                            if (providerType.supportsKeyVerification && canVerify) {
                                onVerify(localKey.trim(), localBaseUrl.trim())
                            } else {
                                onDraftKeyCommit(localKey.trim())
                            }
                        }
                    )

                    if (providerType.supportsKeyVerification) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val (statusIcon, statusTint, statusLabel) = when (keyStatus.state) {
                                    ApiKeyVerificationState.VERIFIED -> Triple(
                                        Icons.Default.CheckCircle,
                                        successGreen,
                                        if (providerType.isLlm && availableModels.isNotEmpty()) {
                                            "${stringResource(R.string.settings_key_verified)} • ${stringResource(R.string.settings_model_count_chip, availableModels.size)}"
                                        } else {
                                            stringResource(R.string.settings_key_verified)
                                        }
                                    )
                                    ApiKeyVerificationState.INVALID -> Triple(
                                        Icons.Default.ErrorOutline,
                                        MaterialTheme.colorScheme.error,
                                        keyStatus.message ?: stringResource(R.string.settings_key_unverified)
                                    )
                                    ApiKeyVerificationState.VERIFYING -> Triple(
                                        Icons.Default.Sync,
                                        MaterialTheme.colorScheme.primary,
                                        stringResource(R.string.settings_verifying_status)
                                    )
                                    ApiKeyVerificationState.UNVERIFIED -> Triple(
                                        Icons.Default.Info,
                                        pendingAmber,
                                        stringResource(R.string.settings_verify_prompt)
                                    )
                                    ApiKeyVerificationState.UNSET -> Triple(
                                        Icons.Default.KeyOff,
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                        stringResource(R.string.settings_key_none)
                                    )
                                }

                                Icon(
                                    imageVector = statusIcon,
                                    contentDescription = null,
                                    tint = statusTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusTint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            FilledTonalButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onVerify(localKey.trim(), localBaseUrl.trim())
                                },
                                enabled = canVerify,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (keyStatus.state == ApiKeyVerificationState.VERIFIED) {
                                            Icons.Default.Sync
                                        } else {
                                            Icons.Default.VerifiedUser
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.settings_verify_btn),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    } else if (providerType == TranslatorType.PAPAGO && localKey.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val isInvalidFormat = keyStatus.state == ApiKeyVerificationState.INVALID
                            Icon(
                                imageVector = if (isInvalidFormat) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (isInvalidFormat) MaterialTheme.colorScheme.error else successGreen,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (isInvalidFormat) {
                                    stringResource(R.string.settings_papago_format_error)
                                } else {
                                    stringResource(R.string.settings_key_saved)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isInvalidFormat) MaterialTheme.colorScheme.error else successGreen
                            )
                        }
                    }

                    if (providerType.isLlm) {
                        DynamicModelSelector(
                            providerType = providerType,
                            currentModel = activeModel ?: providerType.defaultModel,
                            availableModels = availableModels,
                            isFetching = isVerifying,
                            onModelSelected = onModelSelected,
                            onRefreshModels = {
                                focusManager.clearFocus()
                                onVerify(localKey.trim(), localBaseUrl.trim())
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ApiKeyInputField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onClear: () -> Unit,
    onImeDone: () -> Unit
) {
    var passwordVisible by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onImeDone() }),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { onFocusChange(it.isFocused) },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) {
                    IconButton(onClick = onClear) {
                        Icon(
                            Icons.Default.Clear,
                            contentDescription = stringResource(R.string.settings_clear_key),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                val icon = if (passwordVisible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = icon,
                        contentDescription = stringResource(if (passwordVisible) R.string.settings_hide_key else R.string.settings_show_key),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SettingsDropdownItem(
    label: String,
    icon: ImageVector,
    options: List<T>,
    selectedOption: T,
    onOptionSelected: (T) -> Unit,
    optionLabel: (T) -> String
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor()
                .clickable { expanded = true }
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
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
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
                        text = optionLabel(selectedOption),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
        }

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                val isSelected = option == selectedOption
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optionLabel(option),
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    onClick = {
                        onOptionSelected(option)
                        expanded = false
                    },
                    leadingIcon = if (isSelected) {
                        { Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                    } else null
                )
            }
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
                label = "GitHub Repository",
                trailingIcon = Icons.AutoMirrored.Filled.OpenInNew,
                trailingIconSize = 16.dp,
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Yuu18id/manga-image-translator-android"))
                    context.startActivity(intent)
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
                .padding(horizontal = 12.dp, vertical = 8.dp),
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

@Composable
fun CustomSystemPromptSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState
) {
    val isCustomActive = uiState.config.translator.useCustomSystemPrompt
    val currentSavedPrompt = uiState.config.translator.systemPrompt

    var localCustomText by remember(isCustomActive) {
        mutableStateOf(
            if (currentSavedPrompt.isNotBlank()) {
                currentSavedPrompt
            } else if (isCustomActive) {
                LlmPromptConfig.getDefaultTemplate()
            } else {
                ""
            }
        )
    }

    SettingsSection(
        title = stringResource(R.string.settings_prompt_section_title),
        icon = Icons.Default.Psychology
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Row with Title, Subtitle, and Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_prompt_switch_label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(
                            if (isCustomActive) R.string.settings_prompt_switch_active_desc
                            else R.string.settings_prompt_switch_inactive_desc
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = isCustomActive,
                    onCheckedChange = { isChecked ->
                        viewModel.setUseCustomSystemPrompt(isChecked)
                        if (isChecked && currentSavedPrompt.isBlank()) {
                            val template = LlmPromptConfig.getDefaultTemplate()
                            localCustomText = template
                            viewModel.updateCustomSystemPrompt(template)
                        }
                    }
                )
            }

            // Custom Prompt Editor (Smoothly expands when Switch is ON)
            AnimatedVisibility(
                visible = isCustomActive,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(
                        modifier = Modifier.padding(bottom = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )

                    OutlinedTextField(
                        value = localCustomText,
                        onValueChange = {
                            localCustomText = it
                            viewModel.updateCustomSystemPrompt(it)
                        },
                        label = { Text(stringResource(R.string.settings_prompt_input_label)) },
                        placeholder = { Text(stringResource(R.string.settings_prompt_input_placeholder)) },
                        minLines = 4,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text(
                        text = stringResource(R.string.settings_prompt_placeholder_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                val template = LlmPromptConfig.getDefaultTemplate()
                                localCustomText = template
                                viewModel.updateCustomSystemPrompt(template)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.settings_prompt_load_template),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }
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
    val selectedTypeface = remember(defaultFamily, defaultImportedId, uiState.importedFonts) {
        if (selectedImported != null) {
            viewModel.getTypefaceForImportedFont(selectedImported.id)
        } else {
            viewModel.getTypefaceForFamily(defaultFamily)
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
                            context.getString(R.string.font_import_success_multi, imported.size)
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
            kotlinx.coroutines.delay(4000L)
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
                        .menuAnchor()
                        .clickable { dropdownExpanded = true }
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
                        val previewFamily = remember(family) {
                            viewModel.getTypefaceForFamily(family)?.let { ComposeFontFamily(it) }
                                ?: ComposeFontFamily.Default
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
                            val previewFamily = remember(imported.id, imported.filePath) {
                                viewModel.getTypefaceForImportedFont(imported.id)?.let { ComposeFontFamily(it) }
                                    ?: ComposeFontFamily.Default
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
                else -> stringResource(R.string.settings_fonts_manage_count_many, importedCount)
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
                "O ${String.format(Locale.US, "%.2fx", oScale)}"
            }
            val lineMultSummary = renderCfg.defaultLineSpacingMultiplier
                ?.let(TextBlock::clampLineSpacingMultiplier)
                ?: TextBlock.DEFAULT_LINE_SPACING_MULTIPLIER
            val letterEmSummary = renderCfg.defaultLetterSpacing
                ?.let(TextBlock::clampLetterSpacing)
                ?: TextBlock.DEFAULT_LETTER_SPACING_EM
            val typographySummary = buildString {
                append(outlineSummary)
                append(" • L ")
                append(String.format(Locale.US, "%.2fx", lineMultSummary))
                if (abs(letterEmSummary) >= 0.005f) {
                    append(" • ")
                    append(String.format(Locale.US, "%+.2f em", letterEmSummary))
                }
                if (renderCfg.defaultHyphenWrap == true) {
                    append(" • Split -")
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = adaptiveSheetListMaxHeight(fraction = 0.48f, minDp = 120, maxDp = 360))
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    importedFonts.forEach { imported ->
                        key(imported.id) {
                            val previewFamily = remember(imported.id, imported.filePath) {
                                resolvePreviewFamily(imported)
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
