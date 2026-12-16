package com.betterintelligence.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.ui.screens.ModelPresentation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSwitcherSheet(
    cloudSettings: CloudSettingsState,
    planner: com.betterintelligence.chat.PlannerModel?,
    onSelectPlanner: () -> Unit,
    onAssignments: () -> Unit,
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
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier.testTag("model_switcher_sheet")
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Switch model", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Choose the model used for Better Intelligence chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LazyColumn(
                Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item("planner") {
                    InsetGroup {
                        SettingsNavigationRow(
                            title = "Planner",
                            subtitle = planner?.label ?: "Set up assigned models",
                            icon = Icons.Default.AccountTree,
                            trailingIcon = if (cloudSettings.plannerActive && planner != null) Icons.Default.CheckCircle else Icons.Default.ChevronRight,
                            modifier = Modifier.testTag("switcher_planner"),
                            onClick = {
                                onDismiss()
                                if (planner == null) onAssignments() else onSelectPlanner()
                            }
                        )
                    }
                }
                item("cloud_header") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("Cloud")
                        TextButton(
                            onClick = { onDismiss(); onOpenCloudSettings() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Manage API keys")
                        }
                    }
                }

                item("cloud_group") {
                    InsetGroup {
                        if (configuredCloud.isEmpty()) {
                            SettingsNavigationRow(
                                title = "Add a cloud API key",
                                subtitle = "OpenAI, Claude, Gemini, Grok, Perplexity & more",
                                icon = Icons.Default.Cloud,
                                onClick = { onDismiss(); onOpenCloudSettings() }
                            )
                        } else {
                            configuredCloud.forEachIndexed { index, providerState ->
                                val isSelected = activeCloud?.first?.provider == providerState.provider
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                            else Color.Transparent
                                        )
                                        .testTag("switcher_cloud_${providerState.provider.name}")
                                        .clickable {
                                            consent = CloudChatConsent(
                                                providerState.provider,
                                                providerState.selectedModel,
                                                providerState.effectiveBaseUrl
                                            )
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CloudProviderLogoTile(providerState.provider, size = 36.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "${providerState.provider.shortName} · ${providerState.selectedModel}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (providerState.provider.supportsNativeWebSearch && cloudSettings.cloudWebSearchDefault) {
                                                Icon(
                                                    Icons.Default.Public,
                                                    null,
                                                    Modifier.size(13.dp),
                                                    tint = MaterialTheme.colorScheme.secondary
                                                )
                                                Text(
                                                    "Web search enabled",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.secondary
                                                )
                                            } else {
                                                Text(
                                                    providerState.provider.displayName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (index < configuredCloud.lastIndex) SettingsRowDivider()
                            }
                        }
                    }
                }

                item("local_header") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("On-device")
                        TextButton(
                            onClick = { onDismiss(); onOpenModelLibrary() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Browse library")
                        }
                    }
                }

                item("local_group") {
                    InsetGroup {
                        if (installedModels.isEmpty()) {
                            SettingsNavigationRow(
                                title = "No local models downloaded",
                                subtitle = "Download BI One or Hugging Face models",
                                icon = Icons.Default.Memory,
                                onClick = { onDismiss(); onOpenModelLibrary() }
                            )
                        } else {
                            installedModels.forEachIndexed { index, model ->
                                val isSelected = !cloudSettings.plannerActive && activeCloud == null && activeLocalModelId == model.id
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                            else Color.Transparent
                                        )
                                        .testTag("switcher_local_${model.id}")
                                        .clickable {
                                            onSelectLocalModel(model)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier.size(36.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.Memory,
                                                null,
                                                Modifier.size(19.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            model.name.substringBefore(" · "),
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
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (index < installedModels.lastIndex) SettingsRowDivider()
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
