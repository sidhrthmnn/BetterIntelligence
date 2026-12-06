package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cloud.CloudProviderId
import com.example.cloud.CloudSettingsState
import com.example.data.ModelEntity
import com.example.ui.screens.ModelPresentation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSwitcherSheet(
    cloudSettings: CloudSettingsState,
    installedModels: List<ModelEntity>,
    activeLocalModelId: Long?,
    onSelectCloud: (CloudProviderId, String, String) -> Unit,
    onSelectLocalModel: (ModelEntity) -> Unit,
    onOpenCloudSettings: () -> Unit,
    onOpenModelLibrary: () -> Unit,
    onDismiss: () -> Unit
) {
    val activeCloud = cloudSettings.activeCloudOrNull()
    val configuredCloud = cloudSettings.configuredProviders()
    var consent by remember { mutableStateOf<CloudChatConsent?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("model_switcher_sheet")
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Switch AI model", style = MaterialTheme.typography.titleLarge)
            Text(
                "Cloud models are optional for Better Intelligence chat. Connected apps always use local models.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyColumn(
                Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item("cloud_header") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("Cloud frontier models")
                        TextButton(onClick = { onDismiss(); onOpenCloudSettings() }) {
                            Text("Manage API keys")
                        }
                    }
                }

                if (configuredCloud.isEmpty()) {
                    item("no_cloud") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().clickable { onDismiss(); onOpenCloudSettings() }
                        ) {
                            Row(
                                Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Cloud, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text("No cloud API keys added", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Add OpenAI, Claude, Gemini, Grok, Perplexity, DeepSeek & more",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(configuredCloud, key = { "cloud_${it.provider.name}" }) { providerState ->
                        val isSelected = activeCloud?.first?.provider == providerState.provider
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("switcher_cloud_${providerState.provider.name}")
                                .clickable {
                                    consent = CloudChatConsent(
                                        providerState.provider, providerState.selectedModel, providerState.effectiveBaseUrl
                                    )
                                }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Cloud, null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "${providerState.provider.shortName} · ${providerState.selectedModel}",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (providerState.provider.supportsNativeWebSearch && cloudSettings.cloudWebSearchDefault) {
                                            Icon(Icons.Default.Public, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.secondary)
                                            Text(
                                                "Native web search",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        } else {
                                            Text(
                                                "Cloud LLM",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                if (isSelected) {
                                    Icon(Icons.Default.CheckCircle, "Active", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }

                item("local_header") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("On-device local models")
                        TextButton(onClick = { onDismiss(); onOpenModelLibrary() }) {
                            Text("Browse BI & Hub")
                        }
                    }
                }

                if (installedModels.isEmpty()) {
                    item("no_local") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().clickable { onDismiss(); onOpenModelLibrary() }
                        ) {
                            Row(
                                Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Memory, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text("No local models downloaded", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Download BI One or open Hugging Face models in Models",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    items(installedModels, key = { "local_${it.id}" }) { model ->
                        val isSelected = activeCloud == null && activeLocalModelId == model.id
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("switcher_local_${model.id}")
                                .clickable {
                                    onSelectLocalModel(model)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Memory, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        model.name,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${model.quantization} · ${ModelPresentation.size(model.fileSizeMb)} · Offline",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(Icons.Default.CheckCircle, "Active", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    consent?.let { selection ->
        CloudChatConsentDialog(
            selection = selection,
            onConfirm = {
                onSelectCloud(selection.provider, selection.model, selection.endpoint)
                consent = null
                onDismiss()
            },
            onDismiss = { consent = null }
        )
    }
}
