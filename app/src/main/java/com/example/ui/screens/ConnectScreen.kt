package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.example.data.ClientAppPolicyEntity
import com.example.data.ConnectedAppPermissions
import com.example.tasks.TaskModels
import com.example.tasks.TaskType
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.ui.components.DetailDisclosure
import com.example.ui.components.ScreenCard
import com.example.ui.components.SectionLabel
import com.example.ui.components.StatusPill
import com.example.ui.components.StatusTone

@Composable
fun ConnectScreen(viewModel: AiCoreViewModel) {
    val policies by viewModel.clientPolicies.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val active by viewModel.activeModel.collectAsState()
    val loading by viewModel.modelLoadCount.collectAsState()
    val preparation by viewModel.preparation.collectAsState()
    val work by viewModel.clientWork.collectAsState()
    val activity by viewModel.taskActivity.collectAsState(initial = emptyList())
    val models by viewModel.allModels.collectAsState()
    val installed = remember(models) { models.filter { it.isInstalled } }
    val preparing = loading > 0 || preparation.preparing || work?.phase in setOf("LOADING", "LOADING_MODEL")
    val status = when {
        preparing -> "Loading local AI"
        work != null || telemetry.isRunning -> "Working on a request"
        telemetry.isModelLoaded -> "Ready"
        preparation.phase == "LOW_MEMORY" -> "More free memory needed"
        active != null -> "Ready to load when needed"
        else -> "Choose a model"
    }
    val statusTone = when {
        preparing -> StatusTone.PRIMARY
        work != null || telemetry.isRunning -> StatusTone.PRIMARY
        telemetry.isModelLoaded || active != null -> StatusTone.SUCCESS
        preparation.phase == "LOW_MEMORY" -> StatusTone.WARNING
        else -> StatusTone.NEUTRAL
    }
    val pending = policies.filter { !it.isWhitelisted && !it.isBlocked }
    val connected = policies.filter { it.isWhitelisted && !it.isBlocked }
    val blocked = policies.filter { it.isBlocked }

    LazyColumn(
        Modifier.fillMaxSize().testTag("connect_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Connected runtime", style = MaterialTheme.typography.titleMedium)
                        Text(
                            active?.name?.substringBefore(" · ") ?: "No active model selected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(text = status, tone = statusTone, leadingDot = true)
                }
                if (active == null && !preparing && work == null && !telemetry.isModelLoaded) {
                    FilledTonalButton(
                        onClick = { viewModel.selectTab(AppTab.MODELS) },
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Open Models") }
                }
            }
        }
        if (pending.isNotEmpty()) item { SectionLabel("Requests") }
        items(pending, key = { it.packageName }) { AppAccessCard(it, viewModel, installed, false, null) }
        if (connected.isNotEmpty()) item { SectionLabel("Allowed") }
        items(connected, key = { it.packageName }) { policy ->
            val last = activity.firstOrNull { it.callingPackage == policy.packageName }
            AppAccessCard(policy, viewModel, installed, work?.packageName == policy.packageName, last?.status)
        }
        if (blocked.isNotEmpty()) item { SectionLabel("Blocked") }
        items(blocked, key = { it.packageName }) { AppAccessCard(it, viewModel, installed, false, null) }
        if (policies.isEmpty()) item {
            ScreenCard {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        Modifier.size(40.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Apps, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("No connection requests", Modifier.testTag("no_connected_apps"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Choose Better Intelligence in a compatible app and request an AI action.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            DetailDisclosure("Connection help") {
                Text(
                    "Open the other app, select Better Intelligence, then run an AI action. Review its request here.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "After reinstalling Better Intelligence, repeat these steps to grant access again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppAccessCard(
    policy: ClientAppPolicyEntity,
    viewModel: AiCoreViewModel,
    installedModels: List<com.example.data.ModelEntity>,
    running: Boolean,
    lastStatus: String?
) {
    var expanded by rememberSaveable(policy.packageName) { mutableStateOf(false) }
    val textModels = installedModels.filter { TaskType.TEXT_GENERATION in TaskModels.capabilities(it) }
    val connected = policy.isWhitelisted && !policy.isBlocked
    val fullAccess = ConnectedAppPermissions.isFull(policy)
    val context = LocalContext.current
    val icon by produceState<android.graphics.Bitmap?>(null, policy.packageName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(policy.packageName).toBitmap(48, 48)
            }.getOrNull()
        }
    }
    ScreenCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon != null) {
                    Image(icon!!.asImageBitmap(), null, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                } else {
                    Surface(
                        Modifier.size(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Apps, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(policy.appName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val (badgeText, badgeTone) = when {
                        policy.isBlocked -> "Blocked" to StatusTone.ERROR
                        running -> "Using local AI" to StatusTone.PRIMARY
                        fullAccess -> "Connected" to StatusTone.SUCCESS
                        connected -> "Limited access" to StatusTone.WARNING
                        else -> "Awaiting approval" to StatusTone.WARNING
                    }
                    StatusPill(text = badgeText, tone = badgeTone, leadingDot = running)
                }
                if (connected || policy.isBlocked) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("manage_app_${policy.packageName}"),
                    ) {
                        Text(if (expanded) "Done" else "Manage")
                    }
                }
            }
            if (!policy.isBlocked) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Allow app access", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Text and media AI, structured results, app context, and access to read or write eligible shared memories. Each model download still needs approval.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = connected,
                        onCheckedChange = { viewModel.setClientAllAccess(policy, it) },
                        modifier = Modifier.testTag("all_permissions_${policy.packageName}").semantics {
                            contentDescription = "Allow app access for ${policy.appName}"
                        },
                    )
                }
                if (connected && !fullAccess) {
                    Text(
                        "Previous limited access is still on. To grant all permissions, turn access off, then back on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (connected) {
                val model = textModels.find { it.id == policy.primaryModelId }?.name?.substringBefore(" · ")
                if (policy.allowInference) {
                    Text(
                        model ?: "Automatic model",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (lastStatus != null && expanded) {
                    Text(
                        "Last request · ${lastStatus.lowercase().replace('_', ' ')}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (expanded && (connected || policy.isBlocked)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(policy.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (connected) {
                    ModelSelectionRow(
                        label = "Preferred text model",
                        selectedId = policy.primaryModelId,
                        models = textModels,
                        onSelect = { viewModel.updateClientPrimaryModel(policy, it) }
                    )
                    ModelSelectionRow(
                        label = "Fallback text model",
                        selectedId = policy.fallbackModelId,
                        models = textModels,
                        onSelect = { viewModel.updateClientFallbackModel(policy, it) }
                    )
                    Text("Requests per minute: ${policy.rateLimitPerMin}", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = policy.rateLimitPerMin.toFloat().coerceIn(1f, 120f),
                        onValueChange = { viewModel.updatePolicyRateLimit(policy, it.toInt()) },
                        valueRange = 1f..120f,
                        steps = 118
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { viewModel.toggleClientBlocked(policy.packageName, !policy.isBlocked) }) {
                        Text(if (policy.isBlocked) "Unblock app" else "Block app")
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelSelectionRow(
    label: String,
    selectedId: Long?,
    models: List<com.example.data.ModelEntity>,
    onSelect: (Long?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val currentName = if (selectedId == null) "Default" else (models.find { it.id == selectedId }?.name?.substringBefore(" · ") ?: "Default")
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Box {
            TextButton(onClick = { expanded = true }) { Text(currentName) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text("Default") }, onClick = { onSelect(null); expanded = false })
                models.forEach { model ->
                    DropdownMenuItem(
                        text = { Text(model.name.substringBefore(" · ")) },
                        onClick = { onSelect(model.id); expanded = false }
                    )
                }
            }
        }
    }
}
