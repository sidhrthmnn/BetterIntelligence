package com.example.ui.screens

import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cloud.ActiveModelSelection
import com.example.cloud.CloudProviderId
import com.example.cloud.CloudProviderState
import com.example.ui.AiCoreViewModel
import com.example.ui.components.CloudChatConsent
import com.example.ui.components.CloudChatConsentDialog
import com.example.ui.components.DetailDisclosure
import com.example.ui.components.InsetGroup
import com.example.ui.components.ScreenCard
import com.example.ui.components.SectionLabel
import com.example.ui.components.SettingsNavigationRow
import com.example.ui.components.SettingsRowDivider
import com.example.ui.components.SettingsSwitchRow
import com.example.ui.components.StatusPill
import com.example.ui.components.StatusTone

@Composable
fun CloudModelsScreen(
    viewModel: AiCoreViewModel,
    embedded: Boolean = false
) {
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val busyProvider by viewModel.cloudBusyProvider.collectAsState()
    val activeLocal by viewModel.activeModel.collectAsState()
    val activeCloud = cloudSettings.activeCloudOrNull()
    var editingProvider by rememberSaveable { mutableStateOf<CloudProviderId?>(null) }
    var consent by remember { mutableStateOf<CloudChatConsent?>(null) }

    val configured = remember(cloudSettings, activeCloud) {
        CloudProviderId.entries
            .map { cloudSettings.providerState(it) }
            .filter { it.hasApiKey }
            .sortedByDescending { activeCloud?.first?.provider == it.provider }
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (activeCloud != null) "Active: Cloud · ${activeCloud.first.provider.shortName}"
                        else "Active: On-device model",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        if (activeCloud != null) {
                            "${activeCloud.second} serves Better Intelligence chat only. Connected apps stay on-device."
                        } else {
                            activeLocal?.name?.let { "Running $it offline on this phone." }
                                ?: "Connect a provider below or choose a local model."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (activeCloud != null) {
                    FilledTonalButton(
                        onClick = { viewModel.selectLocalMode() },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("switch_to_local_btn")
                    ) {
                        Text("Use Local")
                    }
                } else {
                    StatusPill("Offline", StatusTone.SUCCESS)
                }
            }

            SettingsRowDivider(insetIcon = false)

            SettingsSwitchRow(
                title = "Automatic cloud web search",
                subtitle = "When enabled, your configured cloud provider may send related text to its search partners. This does not affect local models.",
                checked = cloudSettings.cloudWebSearchDefault,
                onCheckedChange = viewModel::setCloudWebSearchDefault,
            )
        }

        if (configured.isNotEmpty()) {
            SectionLabel("Configured")
            InsetGroup {
                configured.forEachIndexed { index, pState ->
                    val isActive = (cloudSettings.activeSelection as? ActiveModelSelection.Cloud)?.provider == pState.provider
                    val displayedModel = if (isActive && activeCloud != null) activeCloud.second else pState.selectedModel
                    SettingsNavigationRow(
                        title = pState.provider.displayName,
                        subtitle = providerRowSubtitle(pState, displayedModel, isActive),
                        icon = providerIcon(pState.provider),
                        modifier = Modifier.testTag("cloud_provider_${pState.provider.name}"),
                        onClick = { editingProvider = pState.provider },
                    )
                    if (index < configured.lastIndex) SettingsRowDivider()
                }
            }
        }

        if (available.isNotEmpty()) {
            SectionLabel(if (configured.isEmpty()) "Choose a provider" else "Add a provider")
            InsetGroup {
                available.forEachIndexed { index, pState ->
                    SettingsNavigationRow(
                        title = pState.provider.displayName,
                        subtitle = providerRowSubtitle(pState, pState.selectedModel, isActive = false),
                        icon = providerIcon(pState.provider),
                        modifier = Modifier.testTag("cloud_provider_${pState.provider.name}"),
                        onClick = { editingProvider = pState.provider },
                    )
                    if (index < available.lastIndex) SettingsRowDivider()
                }
            }
        }
    }

    editingProvider?.let { target ->
        val pState = cloudSettings.providerState(target)
        val isActive = (cloudSettings.activeSelection as? ActiveModelSelection.Cloud)?.provider == target
        CloudProviderSetupSheet(
            providerState = pState,
            isActive = isActive,
            activeCloudModel = activeCloud?.second,
            isBusy = busyProvider == target,
            onSave = { key, model, url -> viewModel.saveCloudConfig(target, key, model, url) },
            onConnect = { key, model, url -> viewModel.connectCloudProvider(target, key, model, url) },
            onTest = { key, model, url -> viewModel.testCloudProvider(target, key, model, url) },
            onFetchModels = { key, url -> viewModel.fetchCloudProviderModels(target, key, url) },
            onUse = { model, endpoint -> consent = CloudChatConsent(target, model, endpoint) },
            onDeleteKey = { viewModel.deleteCloudApiKey(target) },
            onDismiss = { editingProvider = null },
        )
    }

    consent?.let { selection ->
        CloudChatConsentDialog(
            selection = selection,
            onConfirm = {
                viewModel.selectCloudModel(selection.provider, selection.model, selection.endpoint)
                consent = null
                editingProvider = null
            },
            onDismiss = { consent = null }
        )
    }
}

private fun providerIcon(provider: CloudProviderId) = when (provider) {
    CloudProviderId.OPENROUTER -> Icons.Default.Hub
    CloudProviderId.CUSTOM -> Icons.Default.Dns
    else -> Icons.Default.Cloud
}

private fun providerRowSubtitle(state: CloudProviderState, modelId: String, isActive: Boolean): String {
    val provider = state.provider
    if (state.hasApiKey) {
        val status = if (isActive) "Active" else "Ready"
        return buildList {
            add(status)
            if (modelId.isNotBlank()) add(modelId)
            if (provider.supportsNativeWebSearch) add("Web search")
        }.joinToString(" · ")
    }
    if (provider.requiresCustomUrl) return "Any OpenAI-compatible HTTPS API"
    return buildList {
        if (provider.defaultModel.isNotBlank()) add(provider.defaultModel)
        if (provider.supportsNativeWebSearch) add("Web search")
        if (provider.supportsVision) add("Vision")
    }.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CloudProviderSetupSheet(
    providerState: CloudProviderState,
    isActive: Boolean,
    activeCloudModel: String?,
    isBusy: Boolean,
    onSave: (String?, String, String) -> Unit,
    onConnect: (String?, String, String) -> Unit,
    onTest: (String?, String, String) -> Unit,
    onFetchModels: (String?, String) -> Unit,
    onUse: (String, String) -> Unit,
    onDeleteKey: () -> Unit,
    onDismiss: () -> Unit,
) {
    val provider = providerState.provider
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var revealKey by remember(provider) { mutableStateOf(false) }
    var modelInput by remember(provider, providerState.selectedModel) {
        mutableStateOf(providerState.selectedModel)
    }
    var urlInput by remember(provider, providerState.customBaseUrl) {
        mutableStateOf(providerState.customBaseUrl)
    }
    var modelQuery by remember(provider) { mutableStateOf("") }

    val statusTone = when {
        isActive -> StatusTone.PRIMARY
        providerState.hasApiKey -> StatusTone.SUCCESS
        else -> StatusTone.NEUTRAL
    }
    val statusLabel = when {
        isActive -> "Active"
        providerState.hasApiKey -> "Saved"
        else -> "Not set"
    }

    val modelOptions = remember(providerState.availableModels, modelInput) {
        (providerState.availableModels + listOf(modelInput.trim()).filter { it.isNotBlank() }).distinct()
    }
    val filteredModels = remember(modelOptions, modelQuery) {
        val q = modelQuery.trim()
        if (q.isEmpty()) modelOptions.take(24)
        else modelOptions.filter { it.contains(q, ignoreCase = true) }.take(24)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("cloud_setup_sheet_${provider.name}")
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(provider.displayName, style = MaterialTheme.typography.titleLarge)
                    StatusPill(statusLabel, statusTone, leadingDot = true)
                }
                if (provider.apiKeyUrl.isNotBlank()) {
                    FilledTonalButton(
                        onClick = { runCatching { uriHandler.openUri(provider.apiKeyUrl) } },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("cloud_get_key_${provider.name}")
                    ) {
                        Text("Get API key", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp))
                    }
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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

                if (!providerState.hasApiKey || apiKeyInput.isNotBlank() || urlInput.trim() != providerState.customBaseUrl) {
                    FilledTonalButton(
                        enabled = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey) &&
                            (!provider.requiresCustomUrl || urlInput.isNotBlank()),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            val entered = apiKeyInput.takeIf { it.isNotBlank() }
                            onConnect(entered, modelInput, urlInput)
                            if (entered != null) apiKeyInput = ""
                        },
                        modifier = Modifier.fillMaxWidth().testTag("cloud_save_${provider.name}")
                    ) {
                        Text(if (provider.supportsFetchModels) "Save & load models" else "Save key")
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Model", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            text = if (providerState.fetchedModels.isNotEmpty()) "Live · ${providerState.fetchedModels.size}"
                            else "Latest presets",
                            tone = if (providerState.fetchedModels.isNotEmpty()) StatusTone.PRIMARY else StatusTone.NEUTRAL,
                        )
                    }
                    if (provider.supportsFetchModels && (providerState.hasApiKey || apiKeyInput.isNotBlank())) {
                        TextButton(
                            enabled = !isBusy,
                            onClick = {
                                val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                onFetchModels(entered, urlInput)
                                if (entered != null) apiKeyInput = ""
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Refresh")
                        }
                    }
                }

                if (modelOptions.size > 6) {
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
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (filteredModels.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        filteredModels.forEach { candidate ->
                            FilterChip(
                                selected = modelInput.trim() == candidate,
                                onClick = { modelInput = candidate },
                                label = {
                                    Text(
                                        candidate,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                shape = RoundedCornerShape(999.dp)
                            )
                        }
                    }
                } else if (modelQuery.isNotBlank()) {
                    Text(
                        "No models match \"$modelQuery\". Enter any ID under Advanced below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val trimmedModel = modelInput.trim()
                val alreadyActive = isActive && trimmedModel == activeCloudModel
                Button(
                    enabled = !isBusy && (providerState.hasApiKey || apiKeyInput.isNotBlank()) &&
                        trimmedModel.isNotBlank() && (!provider.requiresCustomUrl || urlInput.isNotBlank()),
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        val entered = apiKeyInput.takeIf { it.isNotBlank() }
                        if (entered != null || trimmedModel != providerState.selectedModel || urlInput.trim() != providerState.customBaseUrl) {
                            onSave(entered, trimmedModel, urlInput)
                            if (entered != null) apiKeyInput = ""
                        }
                        onUse(trimmedModel, urlInput.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl })
                    },
                    modifier = Modifier.fillMaxWidth().testTag("cloud_use_${provider.name}")
                ) {
                    Text(if (alreadyActive) "Active in chat" else "Use in chat", fontWeight = FontWeight.SemiBold)
                }

                DetailDisclosure("Advanced", "Custom model ID, endpoint & connection test") {
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it.take(128) },
                        label = { Text("Model ID") },
                        placeholder = { Text(provider.defaultModel.ifBlank { "e.g. gpt-6.2-sol" }) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_model_input_${provider.name}")
                    )

                    if (!provider.requiresCustomUrl) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it.take(256) },
                            label = { Text("Custom HTTPS base URL (optional)") },
                            placeholder = { Text(provider.defaultBaseUrl) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            enabled = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey) &&
                                trimmedModel.isNotBlank() && (!provider.requiresCustomUrl || urlInput.isNotBlank()),
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                onTest(entered, trimmedModel, urlInput)
                                if (entered != null) apiKeyInput = ""
                            }
                        ) {
                            Text("Test connection")
                        }

                        if (providerState.hasApiKey) {
                            TextButton(
                                enabled = !isBusy,
                                onClick = {
                                    apiKeyInput = ""
                                    onDeleteKey()
                                }
                            ) {
                                Text("Remove key", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                if (isBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                if (providerState.lastStatus.isNotBlank()) {
                    val isError = providerState.lastStatus.contains("fail", true) ||
                        providerState.lastStatus.contains("invalid", true) ||
                        providerState.lastStatus.contains("error", true) ||
                        providerState.lastStatus.contains("couldn't", true) ||
                        providerState.lastStatus.contains("enter ", true) ||
                        providerState.lastStatus.contains("must be", true)
                    Text(
                        providerState.lastStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
