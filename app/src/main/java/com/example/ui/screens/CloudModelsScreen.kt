package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.ui.components.ScreenCard
import com.example.ui.components.SectionLabel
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
    var consent by remember { mutableStateOf<CloudChatConsent?>(null) }

    val columnModifier = if (embedded) {
        Modifier.fillMaxWidth().testTag("cloud_models_section")
    } else {
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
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
                                ?: "Choose a cloud model below or select a local model."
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Automatic cloud web search", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "When enabled, your configured cloud provider may send related text to its search partners. This does not affect local models.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = cloudSettings.cloudWebSearchDefault,
                    onCheckedChange = viewModel::setCloudWebSearchDefault
                )
            }
        }

        SectionLabel("Frontier API providers")

        CloudProviderId.entries.forEach { provider ->
            val pState = cloudSettings.providerState(provider)
            val isActive = (cloudSettings.activeSelection as? ActiveModelSelection.Cloud)?.provider == provider
            CloudProviderCard(
                providerState = pState,
                isActive = isActive,
                isBusy = busyProvider == provider,
                onSave = { key, model, url -> viewModel.saveCloudConfig(provider, key, model, url) },
                onTest = { key, model, url -> viewModel.testCloudProvider(provider, key, model, url) },
                onFetchModels = { key, url -> viewModel.fetchCloudProviderModels(provider, key, url) },
                onUse = { model, endpoint -> consent = CloudChatConsent(provider, model, endpoint) },
                onDeleteKey = { viewModel.deleteCloudApiKey(provider) }
            )
        }
    }
    consent?.let { selection ->
        CloudChatConsentDialog(
            selection = selection,
            onConfirm = {
                viewModel.selectCloudModel(selection.provider, selection.model, selection.endpoint)
                consent = null
            },
            onDismiss = { consent = null }
        )
    }
}

@Composable
private fun CloudProviderCard(
    providerState: CloudProviderState,
    isActive: Boolean,
    isBusy: Boolean,
    onSave: (String?, String, String) -> Unit,
    onTest: (String?, String, String) -> Unit,
    onFetchModels: (String?, String) -> Unit,
    onUse: (String, String) -> Unit,
    onDeleteKey: () -> Unit
) {
    val provider = providerState.provider
    var expanded by remember(provider) { mutableStateOf(isActive) }
    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var revealKey by remember(provider) { mutableStateOf(false) }
    var modelInput by remember(provider, providerState.selectedModel) {
        mutableStateOf(providerState.selectedModel)
    }
    var urlInput by remember(provider, providerState.customBaseUrl) {
        mutableStateOf(providerState.customBaseUrl)
    }

    val tone = when {
        isActive -> StatusTone.PRIMARY
        providerState.hasApiKey -> StatusTone.SUCCESS
        else -> StatusTone.NEUTRAL
    }
    val statusLabel = when {
        isActive -> "Active"
        providerState.hasApiKey -> "Saved"
        else -> "Not set"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth().testTag("cloud_provider_${provider.name}")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(provider.displayName, style = MaterialTheme.typography.titleMedium)
                        StatusPill(statusLabel, tone)
                    }
                    val capabilitySummary = buildList {
                        if (providerState.selectedModel.isNotBlank()) add(providerState.selectedModel)
                        if (provider.supportsNativeWebSearch) add("Web search")
                        if (provider.supportsVision) add("Vision")
                    }.joinToString(" · ")
                    if (capabilitySummary.isNotBlank()) {
                        Text(
                            capabilitySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = {
                            Text(
                                if (providerState.hasApiKey) "Replace API key (stored in keystore)"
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
                            IconButton(onClick = { revealKey = !revealKey }) {
                                Icon(
                                    if (revealKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (revealKey) "Hide key" else "Show key"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_key_input_${provider.name}")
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
                    } else {
                        DetailDisclosure("Endpoint override", providerState.effectiveBaseUrl) {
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
                    }

                    val modelOptions = (providerState.availableModels + listOf(modelInput).filter { it.isNotBlank() }).distinct()
                    if (modelOptions.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            modelOptions.take(16).forEach { candidate ->
                                FilterChip(
                                    selected = modelInput.trim() == candidate,
                                    onClick = { modelInput = candidate },
                                    label = { Text(candidate, style = MaterialTheme.typography.labelMedium) },
                                    shape = RoundedCornerShape(999.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it.take(128) },
                        label = { Text("Model ID") },
                        placeholder = { Text(provider.defaultModel.ifBlank { "e.g. gpt-4.1" }) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_model_input_${provider.name}")
                    )

                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            enabled = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey),
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                onSave(entered, modelInput, urlInput)
                                if (entered != null) apiKeyInput = ""
                            },
                            modifier = Modifier.testTag("cloud_save_${provider.name}")
                        ) {
                            Text("Save")
                        }

                        OutlinedButton(
                            enabled = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey),
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                onTest(entered, modelInput, urlInput)
                                if (entered != null) apiKeyInput = ""
                            }
                        ) {
                            Text("Test")
                        }

                        if (provider.supportsFetchModels) {
                            OutlinedButton(
                                enabled = !isBusy && (apiKeyInput.isNotBlank() || providerState.hasApiKey),
                                shape = RoundedCornerShape(10.dp),
                                onClick = {
                                    val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                    onFetchModels(entered, urlInput)
                                    if (entered != null) apiKeyInput = ""
                                }
                            ) {
                                Text("Fetch models")
                            }
                        }

                        Button(
                            enabled = !isBusy && (providerState.hasApiKey || apiKeyInput.isNotBlank()) &&
                                modelInput.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            onClick = {
                                val entered = apiKeyInput.takeIf { it.isNotBlank() }
                                if (entered != null || modelInput.trim() != providerState.selectedModel || urlInput.trim() != providerState.customBaseUrl) {
                                    onSave(entered, modelInput, urlInput)
                                    if (entered != null) apiKeyInput = ""
                                }
                                onUse(modelInput.trim(), urlInput.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl })
                            },
                            modifier = Modifier.testTag("cloud_use_${provider.name}")
                        ) {
                            Text(if (isActive) "Active" else "Use in chat", fontWeight = FontWeight.SemiBold)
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

                    if (isBusy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }

                    if (providerState.lastStatus.isNotBlank()) {
                        val isError = providerState.lastStatus.contains("fail", true) ||
                            providerState.lastStatus.contains("invalid", true) ||
                            providerState.lastStatus.contains("error", true) ||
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
}
