package com.betterintelligence.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.betterintelligence.chat.ChatViewModel
import com.betterintelligence.data.MemorySnippetEntity
import com.betterintelligence.ui.components.ScreenCard
import com.betterintelligence.ui.components.SectionLabel
import com.betterintelligence.ui.components.SettingsRowDivider
import com.betterintelligence.ui.components.SettingsSwitchRow
import com.betterintelligence.ui.components.StatusPill
import com.betterintelligence.ui.components.StatusTone

@Composable
internal fun MemorySettings(chat: ChatViewModel) {
    val enabled by chat.memoryEnabled.collectAsState()
    val entries by chat.memories.collectAsState()
    val clients by chat.memoryClients.collectAsState()
    val grants by chat.memoryGrants.collectAsState()
    var editing by remember { mutableStateOf<MemorySnippetEntity?>(null) }
    var open by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf<MemorySnippetEntity?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionLabel("Personalisation") }
        item {
            ScreenCard {
                SettingsSwitchRow(
                    title = "Personalise chats",
                    subtitle = "Use relevant saved notes as local context.",
                    checked = enabled,
                    onCheckedChange = chat::setMemoryEnabled,
                )
                SettingsRowDivider(insetIcon = false)
                FilledTonalButton(
                    onClick = { editing = null; open = true },
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Add private memory") }
            }
        }
        item { SectionLabel("Saved memories") }
        if (entries.isEmpty()) {
            item {
                ScreenCard {
                    Text("No saved memories yet", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Add private notes you want Better Intelligence to remember across local chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                ScreenCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.title, style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill(
                                    text = if (entry.sourceApp == "Private chat") "Private" else entry.category,
                                    tone = StatusTone.NEUTRAL
                                )
                                StatusPill(
                                    text = if (entry.isActive) "Enabled" else "Paused",
                                    tone = if (entry.isActive) StatusTone.SUCCESS else StatusTone.WARNING
                                )
                            }
                        }
                        TextButton(onClick = { editing = entry; open = true }) { Text("Manage") }
                    }
                }
            }
        }
    }
    if (open) {
        val item = editing
        var title by remember(item) { mutableStateOf(item?.title.orEmpty()) }
        var content by remember(item) { mutableStateOf(item?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(if (item == null) "Add memory" else "Manage memory") },
            text = {
                Column(Modifier.heightIn(max = 370.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(12.dp))
                    OutlinedTextField(content, { content = it.take(2000) }, label = { Text("Note") }, minLines = 2, shape = RoundedCornerShape(12.dp))
                    if (item != null) {
                        Row {
                            TextButton(onClick = { chat.toggleMemory(item); open = false }) { Text(if (item.isActive) "Pause" else "Enable") }
                            TextButton(onClick = { delete = item; open = false }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    if (item != null && clients.isNotEmpty()) {
                        SettingsRowDivider(insetIcon = false)
                        Text("Share this memory", style = MaterialTheme.typography.titleSmall)
                        clients.forEach { client ->
                            SettingsSwitchRow(
                                title = client.appName,
                                subtitle = "Can read this memory",
                                checked = grants.any { it.packageName == client.packageName && it.memoryId == item.id },
                                onCheckedChange = { chat.shareMemory(client.packageName, item.id, it) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() && content.isNotBlank(),
                    onClick = { chat.addMemory(item, title, content); open = false }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }
        )
    }
    delete?.let { item ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Delete this memory?") },
            confirmButton = { TextButton(onClick = { chat.deleteMemory(item); delete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
internal fun TransferSettings(chat: ChatViewModel) {
    val state by chat.composer.collectAsState()
    var paste by remember { mutableStateOf(false) }
    var document by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { chat.importHistory(it) } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionLabel("Transfer")
        ScreenCard {
            Text("Import Neuron conversations", style = MaterialTheme.typography.titleMedium)
            Text(
                "In Neuron, open History, choose a conversation, then select Export conversation. Copy its JSON or choose a saved export file here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { paste = true }, shape = RoundedCornerShape(12.dp)) { Text("Paste exported JSON") }
                OutlinedButton(
                    onClick = { pick.launch(arrayOf("application/json", "text/plain")) },
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Choose JSON file") }
            }
            if (state.notice.isNotBlank()) {
                Text(state.notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (paste) {
        AlertDialog(
            onDismissRequest = { paste = false; document = "" },
            title = { Text("Import from Neuron") },
            text = {
                OutlinedTextField(
                    document,
                    { document = it.take(2 * 1024 * 1024) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Exported JSON") },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                TextButton(
                    enabled = document.isNotBlank(),
                    onClick = { chat.importHistory(document); document = ""; paste = false }
                ) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { paste = false; document = "" }) { Text("Cancel") } }
        )
    }
}
