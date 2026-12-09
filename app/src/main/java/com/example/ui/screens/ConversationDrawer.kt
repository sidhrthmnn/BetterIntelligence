package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
    val cloudSettings by chat.cloudSettings.collectAsState()
    val activeCloud = cloudSettings.activeCloudOrNull()
    var query by rememberSaveable { mutableStateOf("") }
    var rename by remember { mutableStateOf<ConversationEntity?>(null) }
    var delete by remember { mutableStateOf<ConversationEntity?>(null) }
    LaunchedEffect(Unit) { chat.search(query) }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.widthIn(max = 328.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Drawer Header: Wordmark + New Chat CTA + Search
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Better Intelligence", style = MaterialTheme.typography.titleLarge)
                    Text(
                        activeCloud?.let { "Cloud · ${it.first.provider.shortName} · ${it.second}" }
                            ?: "On-device workspace",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (activeCloud != null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = { chat.open(); navigate(AppTab.CHAT) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp).testTag("new_chat"),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("New chat", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(100); chat.search(query) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search conversations", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotBlank()) {
                            IconButton(onClick = { query = ""; chat.search("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Scrollable Conversation History
            val saved = conversations.filter { it.saved }.take(24)
            val recent = if (query.isBlank()) conversations.filterNot { it.saved }.take(40) else matches
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (query.isBlank() && saved.isNotEmpty()) {
                    item { DrawerHeading("Saved") }
                    items(saved, key = { "saved_${it.id}" }) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.id == state.conversationId && selected == AppTab.CHAT,
                            open = { chat.open(item.id); navigate(AppTab.CHAT) },
                            save = { chat.save(item.id, !item.saved) },
                            rename = { rename = item },
                            delete = { delete = item },
                        )
                    }
                }
                if (recent.isNotEmpty()) {
                    item { DrawerHeading(if (query.isBlank()) "Recent" else "Search results") }
                    items(recent, key = { "recent_${it.id}" }) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.id == state.conversationId && selected == AppTab.CHAT,
                            open = { chat.open(item.id); navigate(AppTab.CHAT) },
                            save = { chat.save(item.id, !item.saved) },
                            rename = { rename = item },
                            delete = { delete = item },
                        )
                    }
                } else if (query.isNotBlank()) {
                    item { DrawerHeading("No matching conversations") }
                } else if (saved.isEmpty()) {
                    item {
                        Text(
                            text = "Conversations stay private on this device.",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            ConversationDrawerFooter(selected, navigate)
        }
    }

    rename?.let { item ->
        var title by remember(item) { mutableStateOf(item.title) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("Rename chat") },
            text = { OutlinedTextField(title, { title = it.take(100) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = { chat.rename(item.id, title); rename = null }) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel") } },
        )
    }
    delete?.let { item ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Delete chat?") },
            text = { Text("This removes “${item.title}” and its messages from this device.") },
            confirmButton = { TextButton(onClick = { chat.delete(item.id); delete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DrawerHeading(text: String) = Text(
    text = text.uppercase(),
    modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

private data class DrawerDestination(
    val tab: AppTab,
    val contentDesc: String,
    val shortLabel: String,
    val icon: ImageVector,
)

private val drawerDestinations = listOf(
    DrawerDestination(AppTab.MODELS, "Models", "Models", Icons.Default.Memory),
    DrawerDestination(AppTab.CONNECT, "Connected apps", "Apps", Icons.Default.Apps),
    DrawerDestination(AppTab.SETTINGS, "Settings", "Settings", Icons.Default.Settings),
)

@Composable
internal fun ConversationDrawerFooter(selected: AppTab, navigate: (AppTab) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val scheme = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(12.dp)
        drawerDestinations.forEach { dest ->
            val isSelected = selected == dest.tab
            Surface(
                shape = shape,
                color = if (isSelected) scheme.primaryContainer else Color.Transparent,
                border = if (isSelected) BorderStroke(1.dp, scheme.primary.copy(alpha = 0.25f)) else null,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .clip(shape)
                    .testTag("nav_" + dest.tab.name)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { navigate(dest.tab) }),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = dest.icon,
                        contentDescription = dest.contentDesc,
                        modifier = Modifier.size(20.dp),
                        tint = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = dest.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    item: ConversationEntity,
    selected: Boolean,
    open: () -> Unit,
    save: () -> Unit,
    rename: () -> Unit,
    delete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .testTag("chat_history_${item.id}")
                    .clickable(onClick = open)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Text(
                    text = item.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Actions for ${item.title}",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (item.saved) "Remove from saved" else "Save chat") }, onClick = { menu = false; save() })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; delete() })
                }
            }
        }
    }
}
