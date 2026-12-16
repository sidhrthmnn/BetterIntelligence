package com.betterintelligence.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.betterintelligence.chat.ChatViewModel
import com.betterintelligence.data.ConversationEntity
import com.betterintelligence.ui.AppTab

@Composable
internal fun ConversationDrawer(chat: ChatViewModel, selected: AppTab, navigate: (AppTab) -> Unit) {
    val state by chat.composer.collectAsState()
    val conversations by chat.conversations.collectAsState()
    val matches by chat.conversationMatches.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var showAllPinned by rememberSaveable { mutableStateOf(false) }
    var rename by remember { mutableStateOf<ConversationEntity?>(null) }
    var delete by remember { mutableStateOf<ConversationEntity?>(null) }
    LaunchedEffect(query) { chat.search(query) }

    val drawerBg = MaterialTheme.colorScheme.surface
    val saved = remember(conversations) { conversations.filter { it.saved }.take(24) }
    val visiblePinned = if (showAllPinned) saved else saved.take(3)
    val recent = remember(conversations, matches, query) {
        if (query.isBlank()) conversations.filterNot { it.saved }.take(40) else matches
    }

    ModalDrawerSheet(
        drawerContainerColor = drawerBg,
        modifier = Modifier.widthIn(max = 316.dp),
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item("search_field") {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = searchOpen || query.isNotBlank(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it.take(100) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                                .testTag("drawer_search_input"),
                            shape = RoundedCornerShape(999.dp),
                            placeholder = { Text("Search chats", style = MaterialTheme.typography.bodyMedium) },
                            leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        query = ""
                                        searchOpen = false
                                    }
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Close search", modifier = Modifier.size(18.dp))
                                }
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.outline,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        )
                    }
                }

                if (!searchOpen && query.isBlank()) {
                    item("top_destinations") {
                        ConversationDrawerTopNav(
                            selected = selected,
                            onSelect = navigate,
                            modifier = Modifier.padding(bottom = 14.dp),
                        )
                    }
                }

                if (query.isBlank() && saved.isNotEmpty()) {
                    item("pinned_header") { DrawerSectionHeading("Pinned") }
                    items(visiblePinned, key = { "saved_${it.id}" }) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.id == state.conversationId && selected == AppTab.CHAT,
                            leadingChatIcon = true,
                            open = { chat.open(item.id); navigate(AppTab.CHAT) },
                            save = { chat.save(item.id, !item.saved) },
                            rename = { rename = item },
                            delete = { delete = item },
                        )
                    }
                    if (saved.size > 3) {
                        item("pinned_see_all") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { showAllPinned = !showAllPinned }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = if (showAllPinned) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = if (showAllPinned) "Show less" else "See all",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    item("pinned_spacer") { Spacer(Modifier.height(10.dp)) }
                }

                if (recent.isNotEmpty()) {
                    item("chats_header") {
                        DrawerSectionHeading(if (query.isBlank()) "Chats" else "Search results")
                    }
                    items(recent, key = { "recent_${it.id}" }) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.id == state.conversationId && selected == AppTab.CHAT,
                            leadingChatIcon = false,
                            open = { chat.open(item.id); navigate(AppTab.CHAT) },
                            save = { chat.save(item.id, !item.saved) },
                            rename = { rename = item },
                            delete = { delete = item },
                        )
                    }
                } else if (query.isNotBlank()) {
                    item("empty_search") { DrawerSectionHeading("No matching chats") }
                } else if (saved.isEmpty()) {
                    item("empty_chats") {
                        Text(
                            text = "Conversations stay private on this device.",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            ConversationDrawerBottomBar(
                selected = selected,
                searchOpen = searchOpen,
                backgroundColor = drawerBg,
                onNewChat = { chat.open(); navigate(AppTab.CHAT) },
                onToggleSearch = {
                    if (searchOpen) {
                        searchOpen = false
                        query = ""
                    } else {
                        searchOpen = true
                    }
                },
                onOpenSettings = { navigate(AppTab.SETTINGS) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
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

private data class DrawerDestination(
    val tab: AppTab,
    val label: String,
    val icon: ImageVector,
)

private val drawerPrimaryDestinations = listOf(
    DrawerDestination(AppTab.CHAT, "Home", Icons.Outlined.Home),
    DrawerDestination(AppTab.MODELS, "Models", Icons.Default.Memory),
    DrawerDestination(AppTab.CONNECT, "Connected apps", Icons.Default.GridView),
)

@Composable
internal fun ConversationDrawerTopNav(
    selected: AppTab,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        drawerPrimaryDestinations.forEach { dest ->
            val isSelected = selected == dest.tab
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) scheme.surfaceContainerHigh else Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .testTag("nav_" + dest.tab.name)
                    .semantics(mergeDescendants = true) { contentDescription = dest.label }
                    .selectable(selected = isSelected, role = Role.Tab) { onSelect(dest.tab) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(
                        imageVector = dest.icon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = scheme.onSurface,
                    )
                    Text(
                        text = dest.label,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ConversationDrawerBottomBar(
    selected: AppTab,
    searchOpen: Boolean,
    backgroundColor: Color = MaterialTheme.colorScheme.surface,
    onNewChat: () -> Unit,
    onToggleSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val settingsSelected = selected == AppTab.SETTINGS
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, backgroundColor.copy(alpha = 0.92f), backgroundColor)
                )
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = scheme.primary,
                contentColor = scheme.onPrimary,
                modifier = Modifier
                    .height(46.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .testTag("new_chat")
                    .semantics(mergeDescendants = true) {
                        contentDescription = "New chat"
                        role = Role.Button
                    }
                    .clickable(onClick = onNewChat),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(19.dp))
                    Text("New", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                }
            }

            Spacer(Modifier.weight(1f))

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(0.75.dp, scheme.outlineVariant),
                modifier = Modifier.height(46.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 40.dp)
                            .clip(CircleShape)
                            .testTag("drawer_search_btn")
                            .semantics(mergeDescendants = true) {
                                contentDescription = if (searchOpen) "Close search" else "Search conversations"
                                role = Role.Button
                            }
                            .clickable(onClick = onToggleSearch),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (searchOpen) scheme.primary else scheme.onSurface,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 40.dp)
                            .clip(CircleShape)
                            .testTag("nav_SETTINGS")
                            .semantics(mergeDescendants = true) { contentDescription = "Settings" }
                            .selectable(selected = settingsSelected, role = Role.Tab, onClick = onOpenSettings),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (settingsSelected) scheme.primary else scheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSectionHeading(text: String) = Text(
    text = text,
    modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun ConversationRow(
    item: ConversationEntity,
    selected: Boolean,
    leadingChatIcon: Boolean,
    open: () -> Unit,
    save: () -> Unit,
    rename: () -> Unit,
    delete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .testTag("chat_history_${item.id}")
                    .clickable(onClick = open)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (leadingChatIcon) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = item.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                    ),
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (selected) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Actions for ${item.title}",
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (item.saved) "Unpin chat" else "Pin chat") }, onClick = { menu = false; save() })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; delete() })
                }
            }
        }
    }
}
