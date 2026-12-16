package com.betterintelligence.ui.screens

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.components.CloudProviderLogoTile
import com.betterintelligence.ui.components.DetailDisclosure
import com.betterintelligence.ui.components.InsetGroup
import com.betterintelligence.ui.components.ScreenCard
import com.betterintelligence.ui.components.SectionLabel
import com.betterintelligence.ui.components.SettingsNavigationRow
import com.betterintelligence.ui.components.SettingsRowDivider
import com.betterintelligence.ui.components.SettingsSwitchRow
import com.betterintelligence.ui.components.StatusPill
import com.betterintelligence.ui.components.StatusTone

@Composable
fun CloudModelsScreen(
    viewModel: AiCoreViewModel,
    embedded: Boolean = false
) {
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    CloudModelsOverviewContent(
        cloudSettings = cloudSettings,
        embedded = embedded,
        onSetWebSearch = viewModel::setCloudWebSearchDefault,
        onOpenProvider = viewModel::openCloudProvider,
    )
}

@Composable
internal fun CloudModelsOverviewContent(
    cloudSettings: CloudSettingsState,
    embedded: Boolean = false,
    onSetWebSearch: (Boolean) -> Unit,
    onOpenProvider: (CloudProviderId) -> Unit,
) {
    val configured = remember(cloudSettings) {
        CloudProviderId.entries
            .map { cloudSettings.providerState(it) }
            .filter { it.hasApiKey }
    }
    val available = remember(cloudSettings) {
        CloudProviderId.entries
            .map { cloudSettings.providerState(it) }
            .filter { !it.hasApiKey }
    }

    val columnModifier = if (embedded) {
        Modifier.fillMaxWidth().testTag("cloud_models_section")
    } else {
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("cloud_models_screen")
    }

    Column(columnModifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenCard {
            SettingsSwitchRow(
                title = "Cloud web search",
                subtitle = "Allow supported cloud models to search the web for current answers.",
                checked = cloudSettings.cloudWebSearchDefault,
                onCheckedChange = onSetWebSearch,
                switchModifier = Modifier.testTag("cloud_web_search_switch"),
            )
        }

        if (configured.isNotEmpty()) {
            SectionLabel("Configured")
            InsetGroup {
                configured.forEachIndexed { index, pState ->
                    CloudProviderNavigationRow(
                        state = pState,
                        modelId = pState.selectedModel,
                        onClick = { onOpenProvider(pState.provider) },
                    )
                    if (index < configured.lastIndex) SettingsRowDivider()
                }
            }
        }

        if (available.isNotEmpty()) {
            SectionLabel(if (configured.isEmpty()) "Choose a provider" else "Add a provider")
            InsetGroup {
                available.forEachIndexed { index, pState ->
                    CloudProviderNavigationRow(
                        state = pState,
                        onClick = { onOpenProvider(pState.provider) },
                    )
                    if (index < available.lastIndex) SettingsRowDivider()
                }
            }
        }
    }
}

@Composable
internal fun CloudProviderNavigationRow(
    state: CloudProviderState,
    modelId: String = state.selectedModel,
    isActive: Boolean = false,
    onClick: () -> Unit,
) {
    SettingsNavigationRow(
        title = state.provider.displayName,
        subtitle = providerRowSubtitle(state, modelId, isActive),
        leadingContent = { CloudProviderLogoTile(state.provider) },
        modifier = Modifier.testTag("cloud_provider_" + state.provider.name),
        onClick = onClick,
    )
}

private fun providerRowSubtitle(
    state: CloudProviderState,
    modelId: String,
    @Suppress("UNUSED_PARAMETER") isActive: Boolean
): String {
    val provider = state.provider
    if (state.hasApiKey) {
        return buildList {
            if (modelId.isNotBlank()) add(modelId)
            if (provider.supportsNativeWebSearch) add("Web search")
        }.joinToString(" · ").ifBlank { "Ready" }
    }
    if (provider.requiresCustomUrl) return "Any OpenAI-compatible HTTPS API"
    return buildList {
        if (provider.defaultModel.isNotBlank()) add(provider.defaultModel)
        if (provider.supportsNativeWebSearch) add("Web search")
        if (provider.supportsVision) add("Vision")
    }.joinToString(" · ")
}

@Composable
internal fun CloudProviderSetupScreen(
    viewModel: AiCoreViewModel,
    provider: CloudProviderId?,
) {
    if (provider == null) {
        LaunchedEffect(Unit) { viewModel.navigateBack() }
        return
    }
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val busyProvider by viewModel.cloudBusyProvider.collectAsState()
    val providerState = cloudSettings.providerState(provider)

    CloudProviderSetupContent(
        providerState = providerState,
        isBusy = busyProvider == provider,
        onSaveAndConnect = { key, model, url -> viewModel.connectCloudProvider(provider, key, model, url) },
        onSaveUrl = { url -> viewModel.saveCloudConfig(provider, null, providerState.selectedModel, url) },
        onTest = { key, model, url -> viewModel.testCloudProvider(provider, key, model, url) },
        onChangeModel = { viewModel.openCloudModelPicker(provider) },
        onDeleteKey = { viewModel.deleteCloudApiKey(provider) },
    )
}

@Composable
internal fun CloudProviderSetupContent(
    providerState: CloudProviderState,
    isBusy: Boolean,
    onSaveAndConnect: (String?, String, String) -> Unit,
    onSaveUrl: (String) -> Unit,
    onTest: (String?, String, String) -> Unit,
    onChangeModel: () -> Unit,
    onDeleteKey: () -> Unit,
) {
    val provider = providerState.provider
    val context = LocalContext.current
    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var revealKey by remember(provider) { mutableStateOf(false) }
    var urlInput by remember(provider, providerState.customBaseUrl) {
        mutableStateOf(providerState.customBaseUrl)
    }

    val urlChanged = urlInput.trim() != providerState.customBaseUrl
    val hasEffectiveUrl = !provider.requiresCustomUrl || urlInput.isNotBlank()
    val canSave = !isBusy && hasEffectiveUrl &&
        (apiKeyInput.isNotBlank() || (providerState.hasApiKey && urlChanged))
    val canTest = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey) &&
        providerState.selectedModel.isNotBlank() && hasEffectiveUrl

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("cloud_provider_setup_screen_${provider.name}"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CloudProviderLogoTile(provider, size = 38.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(provider.displayName, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (provider.supportsNativeWebSearch) "Supports live web search" else "Direct HTTPS API",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill(
                text = if (providerState.hasApiKey) "Saved" else "Not set",
                tone = if (providerState.hasApiKey) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                leadingDot = true,
            )
        }

        ScreenCard {
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                label = {
                    Text(
                        if (providerState.hasApiKey) "Replace saved API key"
                        else "${provider.shortName} API key (${provider.keyPlaceholder})"
                    )
                },
                placeholder = {
                    if (providerState.hasApiKey) Text("••••••••••••••• (saved on device)")
                },
                singleLine = true,
                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val pasted = context.getSystemService(ClipboardManager::class.java)
                                    ?.primaryClip
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)
                                    ?.coerceToText(context)
                                    ?.toString()
                                    ?.trim()
                                    .orEmpty()
                                if (pasted.isNotEmpty()) apiKeyInput = pasted
                            },
                            modifier = Modifier.testTag("cloud_paste_key_${provider.name}")
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Paste API key")
                        }
                        IconButton(onClick = { revealKey = !revealKey }) {
                            Icon(
                                if (revealKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (revealKey) "Hide key" else "Show key"
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("cloud_key_input_${provider.name}")
            )

            Text(
                "Encrypted on-device with Android Keystore.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (provider.requiresCustomUrl) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it.take(256) },
                    label = { Text("OpenAI-compatible HTTPS base URL") },
                    placeholder = { Text("https://api.example.com/v1") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("cloud_url_input_${provider.name}")
                )
            }

            Button(
                enabled = canSave,
                shape = RoundedCornerShape(12.dp),
                onClick = {
                    val entered = apiKeyInput.takeIf { it.isNotBlank() }
                    onSaveAndConnect(entered, providerState.selectedModel, urlInput)
                    if (entered != null) apiKeyInput = ""
                },
                modifier = Modifier.fillMaxWidth().testTag("cloud_save_${provider.name}")
            ) {
                Text(if (provider.supportsFetchModels) "Save & load models" else "Save key")
            }
        }

        InsetGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isBusy, onClick = onChangeModel)
                    .testTag("cloud_change_model_${provider.name}")
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Selected model",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        StatusPill(
                            text = if (providerState.fetchedModels.isNotEmpty()) {
                                "Live · ${providerState.fetchedModels.size}"
                            } else {
                                "Presets"
                            },
                            tone = if (providerState.fetchedModels.isNotEmpty()) StatusTone.PRIMARY else StatusTone.NEUTRAL
                        )
                    }
                    Text(
                        text = providerState.selectedModel.ifBlank { "Choose a model" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "Change",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                enabled = canTest,
                shape = RoundedCornerShape(10.dp),
                onClick = {
                    val entered = apiKeyInput.takeIf { it.isNotBlank() }
                    onTest(entered, providerState.selectedModel, urlInput)
                    if (entered != null) apiKeyInput = ""
                },
                modifier = Modifier.testTag("cloud_test_${provider.name}")
            ) {
                Text("Test connection")
            }
            Spacer(Modifier.weight(1f))
            if (providerState.hasApiKey) {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        apiKeyInput = ""
                        onDeleteKey()
                    },
                    modifier = Modifier.testTag("cloud_remove_key_${provider.name}")
                ) {
                    Text("Remove key", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        if (!provider.requiresCustomUrl) {
            DetailDisclosure(
                title = "Custom endpoint",
                summary = urlInput.trim().ifBlank { "Default (${provider.shortName})" }
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it.take(256) },
                    label = { Text("Custom HTTPS base URL (optional)") },
                    placeholder = { Text(provider.defaultBaseUrl) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("cloud_url_input_${provider.name}")
                )
                if (urlChanged) {
                    OutlinedButton(
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        onClick = { onSaveUrl(urlInput) }
                    ) {
                        Text("Save endpoint")
                    }
                }
            }
        }

        AnimatedVisibility(visible = isBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (providerState.lastStatus.isNotBlank()) {
            Text(
                providerState.lastStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (isCloudErrorMessage(providerState.lastStatus)) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }
    }
}

@Composable
internal fun CloudModelPickerScreen(
    viewModel: AiCoreViewModel,
    provider: CloudProviderId?,
) {
    if (provider == null) {
        LaunchedEffect(Unit) { viewModel.navigateBack() }
        return
    }
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val busyProvider by viewModel.cloudBusyProvider.collectAsState()
    val providerState = cloudSettings.providerState(provider)

    CloudModelPickerContent(
        providerState = providerState,
        isBusy = busyProvider == provider,
        onSelectModel = { chosen ->
            if (viewModel.selectProviderModel(provider, chosen)) {
                viewModel.navigateBack()
            }
        },
    )
}

@Composable
internal fun CloudModelPickerContent(
    providerState: CloudProviderState,
    isBusy: Boolean,
    onSelectModel: (String) -> Unit,
) {
    val provider = providerState.provider
    var customModelInput by remember(provider) { mutableStateOf("") }
    var modelQuery by remember(provider) { mutableStateOf("") }

    val modelOptions = remember(providerState.availableModels) {
        providerState.availableModels
    }
    val filteredModels = remember(modelOptions, modelQuery) {
        val q = modelQuery.trim()
        if (q.isEmpty()) modelOptions
        else modelOptions.filter { it.contains(q, ignoreCase = true) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .testTag("cloud_model_picker_screen_${provider.name}")
    ) {
        AnimatedVisibility(visible = isBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item("custom_model") {
                ScreenCard {
                    Text("Custom model ID", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customModelInput,
                            onValueChange = { customModelInput = it.take(128) },
                            placeholder = {
                                Text(
                                    provider.defaultModel.ifBlank { "e.g. gpt-6.2-sol" },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    val clean = customModelInput.trim()
                                    if (clean.isNotEmpty()) onSelectModel(clean)
                                }
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).testTag("cloud_custom_model_input_${provider.name}")
                        )
                        FilledTonalButton(
                            onClick = {
                                val clean = customModelInput.trim()
                                if (clean.isNotEmpty()) onSelectModel(clean)
                            },
                            enabled = customModelInput.trim().isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            modifier = Modifier.testTag("cloud_custom_model_apply_${provider.name}")
                        ) {
                            Text("Apply")
                        }
                    }
                }
            }

            if (modelOptions.size > 6) {
                item("search_models") {
                    OutlinedTextField(
                        value = modelQuery,
                        onValueChange = { modelQuery = it.take(64) },
                        placeholder = { Text("Search ${modelOptions.size} models…") },
                        leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (modelQuery.isNotBlank()) {
                                IconButton(onClick = { modelQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_model_search_${provider.name}")
                    )
                }
            }

            item("models_header") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel("Models")
                    StatusPill(
                        text = if (providerState.fetchedModels.isNotEmpty()) {
                            "Live · ${providerState.fetchedModels.size}"
                        } else {
                            "Latest presets"
                        },
                        tone = if (providerState.fetchedModels.isNotEmpty()) StatusTone.PRIMARY else StatusTone.NEUTRAL,
                    )
                }
            }

            if (filteredModels.isEmpty()) {
                item("empty_models") {
                    ScreenCard {
                        Text(
                            if (modelQuery.isNotBlank()) {
                                "No models match \"${modelQuery.trim()}\". Enter a custom model ID above and tap Apply."
                            } else {
                                "Enter a custom model ID above and tap Apply, or load models from your endpoint."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(filteredModels, key = { it }) { candidate ->
                    val selected = providerState.selectedModel == candidate
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_model_option_$candidate")
                            .clickable { onSelectModel(candidate) }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = candidate,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isCloudErrorMessage(status: String): Boolean =
    status.contains("fail", true) ||
        status.contains("invalid", true) ||
        status.contains("error", true) ||
        status.contains("couldn't", true) ||
        status.contains("enter ", true) ||
        status.contains("must be", true)
