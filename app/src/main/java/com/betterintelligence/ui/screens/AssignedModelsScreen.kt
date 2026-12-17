package com.betterintelligence.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.betterintelligence.chat.PlannerModel
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShortText
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.betterintelligence.chat.PlannerCatalog
import com.betterintelligence.chat.Role
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import kotlinx.coroutines.launch

private val Role.symbol: ImageVector get() = when (this) {
    Role.PLANNER -> Icons.Outlined.AccountTree
    Role.WRITE -> Icons.Outlined.Edit
    Role.POLISH -> Icons.Outlined.Spellcheck
    Role.CODE -> Icons.Outlined.Code
    Role.TRANSLATE -> Icons.Outlined.Translate
    Role.SUMMARY -> Icons.AutoMirrored.Outlined.ShortText
    Role.DOCUMENT -> Icons.Outlined.Description
    Role.IMAGE -> Icons.Outlined.ImageSearch
    Role.DRAW -> Icons.Outlined.Brush
    Role.VIDEO -> Icons.Outlined.Videocam
    Role.FILM -> Icons.Outlined.Movie
    Role.TRANSCRIBE -> Icons.Outlined.Subtitles
    Role.LISTEN -> Icons.Outlined.GraphicEq
}

@Composable
internal fun AssignmentCard(
    title: String, subtitle: String, icon: ImageVector, tag: String,
    highlight: Boolean = false, selected: Boolean = false, click: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = click, shape = RoundedCornerShape(if (highlight) 26.dp else 20.dp),
        color = if (highlight || selected) colors.primaryContainer.copy(alpha = .32f) else colors.surfaceContainer,
        border = if (highlight || selected) BorderStroke(1.dp, colors.primary.copy(alpha = .34f)) else null,
        modifier = Modifier.fillMaxWidth().testTag(tag)
    ) {
        Row(
            Modifier.heightIn(min = 70.dp).padding(horizontal = 18.dp, vertical = if (highlight) 22.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(icon, null, Modifier.size(if (highlight) 28.dp else 23.dp), tint = if (highlight) colors.primary else colors.onSurface)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = if (highlight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium, color = colors.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (selected) Icon(Icons.Outlined.Check, "Assigned", tint = colors.primary)
            else Icon(Icons.Outlined.ChevronRight, null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(text, Modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun AssignedModelsScreen(vm: AiCoreViewModel) {
    val models by vm.allModels.collectAsState()
    val cloud by vm.cloudSettings.collectAsState()
    val summaries = remember(models, cloud) {
        Role.entries.associateWith { role ->
            val options = PlannerCatalog.choices(role, models, cloud)
            val id = cloud.plannerAssignments[role.name]
            options.find { it.id == id }?.label ?: when {
                id != null -> "Model unavailable · Choose another"
                options.isEmpty() -> "No compatible models"
                role == Role.PLANNER -> "Choose a text model"
                role.text && "PLANNER" in cloud.plannerAssignments -> "Handled by Planner"
                else -> "Assign a model"
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("assigned_models"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            AssignmentCard("Planner", summaries.getValue(Role.PLANNER), Role.PLANNER.symbol,
                "assign_PLANNER", highlight = true) { vm.editAssignment(Role.PLANNER) }
        }
        item {
            Text("Select Planner in chat to coordinate these tasks. Choose a model below for any task you want to delegate.",
                Modifier.padding(horizontal = 6.dp, vertical = 5.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Role.entries.drop(1).groupBy { it.section }.forEach { (title, roles) ->
            item { GroupTitle(title) }
            items(roles, key = { it.name }) { role ->
                AssignmentCard(role.title, summaries.getValue(role), role.symbol, "assign_${role.name}") { vm.editAssignment(role) }
            }
        }
        item { GroupTitle("Advanced") }
        item {
            AssignmentCard("On-device defaults", "Local tasks, voices, embeddings and fallbacks",
                Icons.Outlined.Tune, "local_defaults") { vm.selectTab(AppTab.LOCAL_DEFAULTS) }
        }
    }
}

@Composable
internal fun PlannerPermissionDialog(
    role: Role, model: PlannerModel, onCancel: () -> Unit, onAllow: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Allow cloud access for ${role.title}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(model.label, style = MaterialTheme.typography.titleMedium)
                Text(model.endpoint, style = MaterialTheme.typography.bodySmall)
                Text(role.cloudPermissionText)
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("Always allow") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
internal fun RolePickerScreen(vm: AiCoreViewModel, role: Role) {
    val models by vm.allModels.collectAsState()
    val cloud by vm.cloudSettings.collectAsState()
    val options = remember(role, models, cloud) { PlannerCatalog.choices(role, models, cloud) }
    val current = cloud.plannerAssignments[role.name]
    var pending by remember(role, options, current) { mutableStateOf<PlannerModel?>(null) }
    pending?.let { model ->
        PlannerPermissionDialog(role, model, onCancel = { pending = null }, onAllow = {
            pending = null
            vm.assign(role, model.id, allowCloud = true)
        })
    }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val matches = options.filter { it.label.contains(query.trim(), ignoreCase = true) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(role.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(when (role) {
                Role.PLANNER -> "A text model that decides which tasks to delegate and answers other questions itself."
                Role.VIDEO -> "Attach a short MP4 up to 6 MB in Planner chat."
                Role.TRANSCRIBE, Role.LISTEN -> "Attach a mono 16 kHz PCM WAV clip up to 12 seconds."
                Role.DRAW, Role.FILM -> "Create from a text prompt. You’ll confirm before each paid request."
                else -> "Choose the model Planner should use for this task."
            }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (role.creation && cloud.providerState(CloudProviderId.XAI).let { it.configured && it.effectiveBaseUrl == it.provider.defaultBaseUrl }) {
            item {
                OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    scope.launch {
                        try { status = vm.refreshCreationModels() } finally { checking = false }
                    }
                }) { Text(if (checking) "Checking…" else "Check Grok models") }
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (options.isEmpty()) {
            item {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(role.symbol, null)
                        Text("No compatible models", style = MaterialTheme.typography.titleMedium)
                        Text(role.suggestion, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!role.creation && role != Role.VIDEO) {
                            TextButton(onClick = { vm.selectTab(AppTab.MODELS) }) { Text("Browse local models") }
                        }
                        TextButton(onClick = { vm.selectTab(AppTab.CLOUD_APIS) }) { Text("Manage cloud providers") }
                    }
                }
            }
        }
        if (options.size > 8) item {
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, placeholder = { Text("Search models") })
        }
        if (options.isNotEmpty() && matches.isEmpty()) item { Text("No matching models") }
        if (current != null) item {
            val approved = cloud.plannerApprovals[role.name] == current
            TextButton(onClick = { vm.assign(role, null) }) {
                Text(if (approved) "Remove assignment and revoke access" else "Remove assignment")
            }
        }
        matches.groupBy { it.provider }.forEach { (provider, group) ->
            item { GroupTitle(provider?.let { "Cloud · ${it.shortName}" } ?: "On this phone") }
            items(group, key = { it.id }) { model ->
                AssignmentCard(model.name, provider?.let { model.endpoint } ?: "On-device",
                    if (provider == null) Icons.Outlined.PhoneAndroid else Icons.Outlined.Cloud,
                    "role_option_${role.name}", selected = model.id == current) {
                    when {
                        provider == null -> vm.assign(role, model.id)
                        model.id == current && cloud.plannerApprovals[role.name] == current -> vm.navigateBack()
                        else -> pending = model
                    }
                }
            }
        }
    }
}
