package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.chat.ChatViewModel
import com.example.data.MemorySnippetEntity
import com.example.ui.components.DetailDisclosure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WebSearchSettings(chat: ChatViewModel) {
    val enabled by chat.webEnabled.collectAsState()
    val providers = chat.providers
    var braveSet by remember { mutableStateOf(false) }
    var brave by remember { mutableStateOf("") }
    var searx by remember { mutableStateOf(providers.searx) }
    var wiki by remember { mutableStateOf(providers.wikipedia) }
    var mwmbl by remember { mutableStateOf(providers.mwmbl) }
    var status by remember { mutableStateOf("") }
    var savingKey by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(providers) { braveSet = withContext(Dispatchers.IO) { providers.hasBrave() } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSwitch("Allow web search", "Public searches send query terms to search providers. Chats and files stay on this device.",
            enabled, chat::setWebEnabled)
        HorizontalDivider()
        Text("Auto checks current facts when needed. Choose Local only in the composer to keep a chat offline.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DetailDisclosure("Search providers", "Automatic fallback when a provider is unavailable") {
            Text("Exa and BI’s public source index are available without setup.", style = MaterialTheme.typography.bodySmall)
            SettingsSwitch("Wikipedia", "Encyclopedia links for background and reference.", wiki) {
                wiki = it; providers.setWikipedia(it); chat.clearResearch()
            }
            SettingsSwitch("Mwmbl", "Anonymous web search with a usage limit.", mwmbl) {
                mwmbl = it; providers.setMwmbl(it); chat.clearResearch()
            }
            OutlinedTextField(searx, { searx = it.take(256) }, label = { Text("SearXNG HTTPS address") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            TextButton(onClick = {
                status = runCatching { providers.setSearx(searx); chat.clearResearch(); "SearXNG settings saved." }
                    .getOrElse { "Enter a public HTTPS address without query parameters." }
            }) { Text("Save address") }
            OutlinedTextField(brave, { brave = it.take(256) }, label = { Text(if (braveSet) "Replace Brave API key" else "Brave API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            Row {
                TextButton(enabled = brave.isNotBlank() && !savingKey, onClick = {
                    val value = brave
                    savingKey = true; brave = ""
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { providers.storeBrave(value) }.isSuccess }
                        if (saved) { braveSet = true; chat.clearResearch() }
                        status = if (saved) "Brave key saved on this device." else "The key could not be saved."
                        savingKey = false
                    }
                }) { Text("Save key") }
                if (braveSet) TextButton(enabled = !savingKey, onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { providers.storeBrave("") }
                        braveSet = false; chat.clearResearch(); status = "Brave key removed."
                    }
                }) { Text("Remove key") }
            }
        }
        TextButton(onClick = { chat.clearResearch(); status = "Temporary search data cleared." }) { Text("Clear temporary search data") }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun MemorySettings(chat: ChatViewModel) {
    val enabled by chat.memoryEnabled.collectAsState()
    val entries by chat.memories.collectAsState()
    val clients by chat.memoryClients.collectAsState()
    val grants by chat.memoryGrants.collectAsState()
    var editing by remember { mutableStateOf<MemorySnippetEntity?>(null) }
    var open by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf<MemorySnippetEntity?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
        item {
            SettingsSwitch("Personalise chats", "Use relevant saved notes as local context.", enabled, chat::setMemoryEnabled)
            TextButton(onClick = { editing = null; open = true }) { Text("Add private memory") }
            HorizontalDivider()
        }
        items(entries, key = { it.id }) { entry ->
            ListItem(headlineContent = { Text(entry.title) }, supportingContent = {
                Text((if (entry.sourceApp == "Private chat") "Private" else entry.category) + " · " + if (entry.isActive) "Enabled" else "Paused")
            }, trailingContent = { TextButton(onClick = { editing = entry; open = true }) { Text("Manage") } })
        }
    }
    if (open) {
        val item = editing
        var title by remember(item) { mutableStateOf(item?.title.orEmpty()) }
        var content by remember(item) { mutableStateOf(item?.content.orEmpty()) }
        AlertDialog(onDismissRequest = { open = false }, title = { Text(if (item == null) "Add memory" else "Manage memory") },
            text = { Column(Modifier.heightIn(max = 370.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(100) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(content, { content = it.take(2000) }, label = { Text("Note") }, minLines = 2)
                if (item != null) Row {
                    TextButton(onClick = { chat.toggleMemory(item); open = false }) { Text(if (item.isActive) "Pause" else "Enable") }
                    TextButton(onClick = { delete = item; open = false }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                if (item != null && clients.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Share this memory", style = MaterialTheme.typography.titleSmall)
                    clients.forEach { client ->
                        SettingsSwitch(client.appName, "Can read this memory", grants.any { it.packageName == client.packageName && it.memoryId == item.id }) {
                            chat.shareMemory(client.packageName, item.id, it)
                        }
                    }
                }
            } }, confirmButton = { TextButton(enabled = title.isNotBlank() && content.isNotBlank(),
                onClick = { chat.addMemory(item, title, content); open = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
    }
    delete?.let { item -> AlertDialog(onDismissRequest = { delete = null }, title = { Text("Delete this memory?") },
        confirmButton = { TextButton(onClick = { chat.deleteMemory(item); delete = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { delete = null }) { Text("Cancel") } }) }
}

@Composable
internal fun TransferSettings(chat: ChatViewModel) {
    val state by chat.composer.collectAsState()
    var paste by remember { mutableStateOf(false) }
    var document by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { chat.importHistory(it) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("In Neuron, open History, choose a conversation, then select Export conversation. Copy its JSON or choose a saved export file here.",
            style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { paste = true }) { Text("Paste exported JSON") }
        TextButton(onClick = { pick.launch(arrayOf("application/json", "text/plain")) }) { Text("Choose JSON file") }
        if (state.notice.isNotBlank()) Text(state.notice, style = MaterialTheme.typography.bodySmall)
    }
    if (paste) AlertDialog(onDismissRequest = { paste = false; document = "" }, title = { Text("Import from Neuron") },
        text = { OutlinedTextField(document, { document = it.take(2 * 1024 * 1024) }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Exported JSON") }, minLines = 3, maxLines = 6) },
        confirmButton = { TextButton(enabled = document.isNotBlank(), onClick = {
            chat.importHistory(document); document = ""; paste = false
        }) { Text("Import") } }, dismissButton = { TextButton(onClick = { paste = false; document = "" }) { Text("Cancel") } })
}

@Composable
private fun SettingsSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
