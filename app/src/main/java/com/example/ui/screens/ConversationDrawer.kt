package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.chat.ChatViewModel
import com.example.data.ConversationEntity
import com.example.ui.AppTab

@Composable
internal fun ConversationDrawer(chat: ChatViewModel, selected: AppTab, navigate: (AppTab) -> Unit) {
    val state by chat.composer.collectAsState()
    val conversations by chat.conversations.collectAsState()
    val matches by chat.conversationMatches.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var rename by remember { mutableStateOf<ConversationEntity?>(null) }
    var delete by remember { mutableStateOf<ConversationEntity?>(null) }
    LaunchedEffect(Unit) { chat.search(query) }
    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surface, modifier = Modifier.widthIn(max = 350.dp)) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Text("Better Intelligence", Modifier.padding(start = 12.dp, top = 12.dp, bottom = 10.dp),
                    style = MaterialTheme.typography.titleLarge)
                NavigationDrawerItem(label = { Text("New chat") }, selected = false,
                    icon = { Icon(Icons.Default.Add, null) }, onClick = { chat.open(); navigate(AppTab.CHAT) },
                    modifier = Modifier.testTag("new_chat"))
                OutlinedTextField(query, { query = it.take(100); chat.search(query) }, Modifier.fillMaxWidth().padding(6.dp),
                    placeholder = { Text("Search conversations") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
            }
            listOf(Triple(AppTab.MODELS, "Models", Icons.Default.Memory), Triple(AppTab.CONNECT, "Connected apps", Icons.Default.Apps),
                Triple(AppTab.SETTINGS, "Settings", Icons.Default.Settings)).forEach { (tab, label, icon) ->
                item { NavigationDrawerItem(label = { Text(label) }, selected = selected == tab,
                    icon = { Icon(icon, null) }, onClick = { navigate(tab) }, modifier = Modifier.testTag("nav_${tab.name}")) }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            val saved = conversations.filter { it.saved }.take(24)
            val recent = if (query.isBlank()) conversations.filterNot { it.saved }.take(40) else matches
            if (query.isBlank() && saved.isNotEmpty()) {
                item { DrawerHeading("Saved") }
                items(saved, key = { "saved_${it.id}" }) { item -> ConversationRow(item, item.id == state.conversationId,
                    { chat.open(item.id); navigate(AppTab.CHAT) }, { chat.save(item.id, !item.saved) }, { rename = item }, { delete = item }) }
            }
            if (recent.isNotEmpty()) item { DrawerHeading(if (query.isBlank()) "Recent" else "Search results") }
            items(recent, key = { "recent_${it.id}" }) { item -> ConversationRow(item, item.id == state.conversationId,
                { chat.open(item.id); navigate(AppTab.CHAT) }, { chat.save(item.id, !item.saved) }, { rename = item }, { delete = item }) }
            if (query.isNotBlank() && recent.isEmpty()) item { DrawerHeading("No matching conversations") }
        }
    }
    rename?.let { item ->
        var title by remember(item) { mutableStateOf(item.title) }
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("Rename chat") },
            text = { OutlinedTextField(title, { title = it.take(100) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { chat.rename(item.id, title); rename = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel") } })
    }
    delete?.let { item -> AlertDialog(onDismissRequest = { delete = null }, title = { Text("Delete chat?") },
        text = { Text("This removes “${item.title}” and its messages from this device.") },
        confirmButton = { TextButton(onClick = { chat.delete(item.id); delete = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { delete = null }) { Text("Cancel") } }) }
}

@Composable
private fun DrawerHeading(text: String) = Text(text, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ConversationRow(item: ConversationEntity, selected: Boolean, open: () -> Unit, save: () -> Unit, rename: () -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavigationDrawerItem(label = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            selected = selected, onClick = open, modifier = Modifier.weight(1f).testTag("chat_history_${item.id}"))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Actions for ${item.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (item.saved) "Remove from saved" else "Save chat") }, onClick = { menu = false; save() })
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename() })
                DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; delete() })
            }
        }
    }
}
