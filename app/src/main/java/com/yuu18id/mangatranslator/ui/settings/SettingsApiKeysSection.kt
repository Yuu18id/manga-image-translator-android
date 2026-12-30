package com.yuu18id.mangatranslator.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.translation.model.AiModelInfo
import com.yuu18id.mangatranslator.data.translation.prompt.LlmPromptConfig
import com.yuu18id.mangatranslator.domain.model.ApiKeyStatus
import com.yuu18id.mangatranslator.domain.model.ApiKeyVerificationState
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.ui.theme.StatusSuccessGreen
import com.yuu18id.mangatranslator.ui.theme.StatusWarningAmber
import kotlinx.coroutines.delay

@Composable
fun ApiKeysSettingsSection(
    viewModel: SettingsViewModel,
    uiState: SettingsUiState,
    initialFocusedProvider: TranslatorType? = null
) {
    val activeProvider = uiState.config.translator.translatorType
    var expandedProvider by remember { mutableStateOf<TranslatorType?>(null) }
    var hasUserToggled by remember { mutableStateOf(false) }
    var showAllProviders by remember { mutableStateOf(false) }

    LaunchedEffect(initialFocusedProvider, activeProvider) {
        if (initialFocusedProvider != null && initialFocusedProvider.requiresApiKey) {
            expandedProvider = initialFocusedProvider
            hasUserToggled = true
        } else if (!hasUserToggled && activeProvider.requiresApiKey) {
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

            if (uiState.hasUnencryptedKeyWarning) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.settings_key_unencrypted_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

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

            val (primaryProviders, otherProviders) = remember(
                providers,
                activeProvider,
                initialFocusedProvider,
                expandedProvider,
                uiState.apiKeys,
                uiState.savedVerifications
            ) {
                val featured = providers.filter { (type, _, _) ->
                    type == activeProvider ||
                        type == initialFocusedProvider ||
                        type == expandedProvider ||
                        !uiState.apiKeys[type].isNullOrBlank() ||
                        uiState.savedVerifications[type]?.state == ApiKeyVerificationState.VERIFIED
                }
                val initialFeatured = if (featured.isNotEmpty()) {
                    featured
                } else {
                    // Default highlight: top 2 popular AI providers so Settings stays scannable
                    providers.filter { (type, _, _) ->
                        type == TranslatorType.GEMINI || type == TranslatorType.GROQ
                    }
                }
                val featuredTypes = initialFeatured.map { it.first }.toSet()
                initialFeatured to providers.filter { (type, _, _) -> type !in featuredTypes }
            }

            val visibleProviders = if (showAllProviders) {
                primaryProviders + otherProviders
            } else {
                primaryProviders
            }

            visibleProviders.forEach { (type, name, portalUrl) ->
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

            if (otherProviders.isNotEmpty()) {
                OutlinedButton(
                    onClick = { showAllProviders = !showAllProviders },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = if (showAllProviders) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (showAllProviders) {
                            stringResource(R.string.settings_hide_other_providers)
                        } else {
                            stringResource(R.string.settings_show_other_providers, otherProviders.size)
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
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

    val successGreen = StatusSuccessGreen
    val pendingAmber = StatusWarningAmber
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
        color = if (isDefault) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isDefault) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        ),
        tonalElevation = 0.dp,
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
                            modifier = Modifier.size(44.dp)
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
                        modifier = Modifier.size(44.dp)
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
                        label = if (providerType == TranslatorType.CUSTOM) {
                            stringResource(R.string.settings_api_key_optional_label)
                        } else {
                            stringResource(R.string.settings_provider_api_key_label, title)
                        },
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
                                            "${stringResource(R.string.settings_key_verified)} • ${pluralStringResource(R.plurals.settings_model_count_chip, availableModels.size, availableModels.size)}"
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

    LaunchedEffect(localCustomText, isCustomActive) {
        if (!isCustomActive || localCustomText == currentSavedPrompt) return@LaunchedEffect
        delay(350L)
        viewModel.updateCustomSystemPrompt(localCustomText)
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
