package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.chat.*
import com.example.cloud.CloudProviderId
import com.example.data.ChatMessageEntity
import com.example.ui.components.AnswerCard
import com.example.ui.components.CloudProviderLogoTile
import com.example.ui.theme.BrandAmber
import com.example.ui.theme.BrandEmerald
import com.example.ui.theme.chatColors
import kotlinx.coroutines.launch

@Composable
internal fun ChatScreen(
    chat: ChatViewModel,
    isModelLoaded: Boolean = false,
    isModelBusy: Boolean = false,
    onOpenModels: () -> Unit,
    onOpenCloud: () -> Unit,
    onOpenSwitcher: () -> Unit = onOpenModels
) {
    val state by chat.composer.collectAsState()
    val allMessages by chat.messages.collectAsState()
    val live by chat.activity.collectAsState()
    val vision by chat.vision.collectAsState()
    val installed by chat.installedText.collectAsState()
    val cloudSettings by chat.cloudSettings.collectAsState()
    val cloudWebSearch by chat.cloudWebSearchEnabled.collectAsState()
    val activeCloud = cloudSettings.activeCloudOrNull()
    val activeLocal by chat.activeModel.collectAsState()

    val messages = remember(allMessages, state.conversationId) {
        allMessages.filter { it.conversationId == state.conversationId }
    }
    val list = key(state.conversationId) { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val colors = chatColors()
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(chat::attachment) }
    val documents = listOf("text/*", "application/csv") + if (Build.VERSION.SDK_INT >= 35) listOf("application/pdf") else emptyList()
    val speak = rememberOfflineSpeech(chat::notice)
    val context = LocalContext.current
    val speechService = remember(context) { LocalTextSpeechSupport.isPresent(context) }
    val awayFromLatest by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 120 } }
    val latestMessageId = messages.lastOrNull()?.id
    val firstMessageId = messages.firstOrNull()?.id
    var followSend by remember { mutableStateOf(false) }

    LaunchedEffect(list, followSend, latestMessageId, live?.messageId) {
        if (followSend) {
            if (latestMessageId != null) list.requestScrollToItem(0)
            if (live == null || latestMessageId == live?.messageId) followSend = false
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background).testTag("chat_screen"), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (messages.isEmpty() && live == null) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "How can I help?",
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.text,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (activeCloud != null) {
                                "Frontier cloud reasoning with live web grounding when enabled."
                            } else {
                                "Private answers, documents, and vision directly on your phone."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.secondary,
                            textAlign = TextAlign.Center,
                        )
                        if (!installed && activeCloud == null) {
                            Spacer(Modifier.height(18.dp))
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Download a local model or connect a frontier cloud API key to start.",
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(onClick = onOpenModels, shape = RoundedCornerShape(12.dp)) {
                                            Text("Browse models")
                                        }
                                        OutlinedButton(onClick = onOpenCloud, shape = RoundedCornerShape(12.dp)) {
                                            Text("Cloud API keys")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = list,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize().testTag("chat_messages"),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        items(messages.asReversed(), key = { it.id }) { message ->
                            val latest = message.id == latestMessageId && live == null
                            val previousAttachment = latest && messages.dropLast(1).lastOrNull()?.content?.contains("\n\nAttachment •") == true
                            ChatTurnRow(
                                message = message,
                                live = live?.takeIf { it.messageId == message.id },
                                latest = latest && !previousAttachment,
                                canEdit = live == null,
                                modifier = Modifier.padding(top = if (message.id == firstMessageId) 0.dp else 18.dp),
                                edit = { chat.edit(message) },
                                regenerate = { chat.regenerate(message) },
                                continueAnswer = chat::continueAnswer,
                                speak = if (speechService) speak else null,
                            )
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = awayFromLatest,
                        enter = fadeIn() + scaleIn(initialScale = 0.85f),
                        exit = fadeOut() + scaleOut(targetScale = 0.85f),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        SmallFloatingActionButton(
                            onClick = { scope.launch { list.scrollToItem(0) } },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = colors.text,
                            modifier = Modifier.testTag("chat_latest"),
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, "Jump to latest")
                        }
                    }
                }
            }
            var lastPhase by remember { mutableStateOf("") }
            LaunchedEffect(live?.phase) {
                val p = live?.phase
                if (!p.isNullOrBlank()) lastPhase = p
            }
            AnimatedVisibility(
                visible = live != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("chat_phase"),
                ) {
                    Text(
                        text = live?.phase ?: lastPhase,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.secondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
            if (state.notice.isNotBlank()) {
                Text(
                    text = state.notice,
                    color = colors.secondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 6.dp, bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (messages.isEmpty() && !keyboardOpen && live == null && state.attachment == null && state.editing == null) {
                ChatShortcuts(
                    canGenerate = installed || activeCloud != null,
                    isCloud = activeCloud != null,
                    onBrainstorm = { chat.updateDraft("Brainstorm clear approaches for ") },
                    onWrite = { chat.updateDraft("Help me write ") },
                    onSummarise = { chat.updateDraft("Summarise this document."); picker.launch(documents.toTypedArray()) },
                )
            }
            val activeModelLabel = activeCloud?.let { "${it.first.provider.shortName} · ${it.second}" }
                ?: activeLocal?.name?.substringBefore(" · ")?.trim().orEmpty().ifBlank { "Select model" }
            ChatInput(
                state = state,
                busy = live != null,
                vision = vision,
                isCloud = activeCloud != null,
                cloudSupportsWebSearch = activeCloud?.first?.provider?.supportsNativeWebSearch == true,
                cloudWebSearch = cloudWebSearch,
                cloudProvider = activeCloud?.first?.provider,
                activeModelLabel = activeModelLabel,
                hasLocalModel = activeLocal != null,
                isModelLoaded = isModelLoaded,
                isModelBusy = isModelBusy,
                chat = chat,
                onOpenSwitcher = onOpenSwitcher,
                attachDocument = { picker.launch(documents.toTypedArray()) },
                attachImage = { picker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
            ) {
                focus.clearFocus()
                followSend = true
                chat.send()
            }
        }
    }
}

@Composable
private fun ChatTurnRow(
    message: ChatMessageEntity,
    live: ChatActivity?,
    latest: Boolean,
    canEdit: Boolean,
    modifier: Modifier,
    edit: () -> Unit,
    regenerate: () -> Unit,
    continueAnswer: () -> Unit,
    speak: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val user = message.role == "user"
    val shown = live?.text ?: message.content
    val colors = chatColors()
    if (shown.isBlank()) return
    var actions by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth().testTag(if (user) "chat_user_message" else "chat_assistant_message"),
        horizontalAlignment = if (user) Alignment.End else Alignment.Start,
    ) {
        if (user) {
            Box(Modifier.widthIn(max = 312.dp)) {
                val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                Surface(
                    shape = shape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .clip(shape)
                        .background(Brush.horizontalGradient(listOf(colors.questionStart, colors.questionEnd)), shape)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = if (canEdit && !shown.contains("\n\nAttachment •")) ({ actions = true }) else null,
                            onLongClickLabel = "Edit message",
                        ),
                ) {
                    Text(
                        text = shown,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        color = colors.text,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                    DropdownMenuItem(text = { Text("Edit message") }, onClick = { actions = false; edit() })
                    DropdownMenuItem(text = { Text("Copy message") }, onClick = { actions = false; copyAnswer(context, shown) })
                }
            }
        } else {
            AnswerCard(
                message = message,
                live = live,
                latest = latest,
                regenerate = regenerate,
                continueAnswer = continueAnswer,
                speak = speak,
            )
        }
    }
}

private object LocalTextSpeechSupport {
    fun isPresent(context: Context) = context.packageManager.queryIntentServices(Intent("android.intent.action.TTS_SERVICE"), 0).isNotEmpty()
}

private fun copyAnswer(context: Context, value: String) = context.getSystemService(ClipboardManager::class.java)
    .setPrimaryClip(ClipData.newPlainText("Better Intelligence", value))

@Composable
private fun ChatShortcuts(
    canGenerate: Boolean,
    isCloud: Boolean,
    onBrainstorm: () -> Unit,
    onWrite: () -> Unit,
    onSummarise: () -> Unit
) {
    val colors = chatColors()
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        @Composable fun chip(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
            AssistChip(
                onClick = onClick,
                enabled = enabled,
                label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge) },
                leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
                shape = CircleShape,
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = colors.control,
                    labelColor = colors.text,
                    leadingIconContentColor = colors.accent,
                ),
                border = AssistChipDefaults.assistChipBorder(enabled, borderColor = colors.outline),
            )
        }
        chip(if (isCloud) "Research topic" else "Brainstorm", Icons.Default.AutoAwesome, canGenerate, onBrainstorm)
        chip("Help me write", Icons.Default.Edit, canGenerate, onWrite)
        chip("Summarise file", Icons.Default.Description, canGenerate, onSummarise)
    }
}

@Composable
private fun ChatInput(
    state: ChatComposerState,
    busy: Boolean,
    vision: Boolean,
    isCloud: Boolean,
    cloudSupportsWebSearch: Boolean,
    cloudWebSearch: Boolean,
    cloudProvider: CloudProviderId?,
    activeModelLabel: String,
    hasLocalModel: Boolean,
    isModelLoaded: Boolean,
    isModelBusy: Boolean,
    chat: ChatViewModel,
    onOpenSwitcher: () -> Unit,
    attachDocument: () -> Unit,
    attachImage: () -> Unit,
    send: () -> Unit,
) {
    val colors = chatColors()
    var attachMenu by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val voice = rememberOfflineVoice(chat::notice) { text ->
        chat.updateDraft(listOf(state.draft.trimEnd(), text).filter(String::isNotBlank).joinToString(" "))
    }

    val enabled = busy || !state.readingAttachment && (state.draft.isNotBlank() || state.attachment != null)

    Surface(
        color = colors.control,
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, colors.outline),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("chat_composer"),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            if (state.editing != null || state.attachment != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.editing != null) {
                        Text("Editing message", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.accent)
                        TextButton(onClick = chat::cancelEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("Cancel")
                        }
                    }
                    state.attachment?.let { attachment ->
                        InputChip(
                            selected = true,
                            onClick = { preview = true },
                            label = { Text(attachment.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
            if (state.readingAttachment) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp))
            }

            TextField(
                value = state.draft,
                onValueChange = chat::updateDraft,
                placeholder = {
                    Text(
                        if (isCloud) "Ask ${cloudProvider?.shortName ?: "Cloud AI"}…" else "Message Better Intelligence…",
                        color = colors.secondary,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                enabled = !busy,
                textStyle = MaterialTheme.typography.bodyLarge,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().testTag("chat_input"),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedTextColor = colors.text,
                    unfocusedTextColor = colors.text,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    cursorColor = colors.accent,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box {
                        IconButton(
                            onClick = { attachMenu = true },
                            enabled = !busy && !state.readingAttachment,
                            modifier = Modifier.size(38.dp).clip(CircleShape).background(colors.plus).testTag("chat_attach_btn"),
                        ) {
                            Icon(Icons.Default.Add, "Attach document or photo", Modifier.size(20.dp), tint = colors.text)
                        }
                        DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                            if (vision) {
                                DropdownMenuItem(
                                    text = { Text("Attach image") },
                                    leadingIcon = { Icon(Icons.Default.Image, null) },
                                    onClick = { attachMenu = false; attachImage() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Attach document") },
                                leadingIcon = { Icon(Icons.Default.Description, null) },
                                onClick = { attachMenu = false; attachDocument() }
                            )
                        }
                    }

                    val dotColor = when {
                        isCloud -> colors.accent
                        isModelBusy -> colors.accent
                        isModelLoaded -> BrandEmerald
                        !hasLocalModel -> BrandAmber
                        else -> colors.secondary
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.plus,
                        border = BorderStroke(1.dp, if (isCloud) colors.accent.copy(alpha = 0.4f) else colors.outline),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .widthIn(max = 210.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .testTag("chat_model_pill")
                            .clickable(enabled = !busy, onClick = onOpenSwitcher),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (cloudProvider != null) {
                                CloudProviderLogoTile(cloudProvider, size = 20.dp)
                            } else {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                            }
                            Text(
                                text = activeModelLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(Icons.Default.ExpandMore, null, Modifier.size(15.dp), tint = colors.secondary)
                        }
                    }

                    if (isCloud && cloudSupportsWebSearch && state.attachment == null) {
                        Surface(
                            shape = CircleShape,
                            color = if (cloudWebSearch) colors.questionStart else colors.plus,
                            border = BorderStroke(1.dp, if (cloudWebSearch) colors.accent.copy(alpha = 0.45f) else colors.outline),
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .testTag("chat_mode_chip")
                                .clickable(enabled = !busy, onClick = chat::toggleChatWebSearch),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = if (cloudWebSearch) "Web search enabled" else "Enable web search",
                                    modifier = Modifier.size(17.dp),
                                    tint = if (cloudWebSearch) colors.accent else colors.secondary,
                                )
                            }
                        }
                    }
                }

                if (voice.available) {
                    IconButton(onClick = voice.toggle, enabled = !busy, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = if (voice.listening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (voice.listening) "Stop listening" else "Dictate on device",
                            tint = if (voice.listening) colors.accent else colors.secondary,
                        )
                    }
                }

                IconButton(
                    onClick = if (busy) chat::stop else send,
                    enabled = enabled,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (enabled) Brush.linearGradient(listOf(colors.sendStart, colors.sendEnd))
                            else Brush.linearGradient(listOf(colors.plus, colors.plus))
                        )
                        .testTag("chat_send"),
                ) {
                    Icon(
                        imageVector = if (busy) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                        contentDescription = if (busy) "Stop response" else "Send message",
                        modifier = Modifier.size(19.dp),
                        tint = if (enabled) colors.sendTint else colors.secondary.copy(alpha = 0.6f),
                    )
                }
            }
        }
    }

    state.attachment?.takeIf { preview }?.let { attachment ->
        AlertDialog(
            onDismissRequest = { preview = false },
            title = { Text(attachment.name) },
            text = {
                when (attachment) {
                    is ChatAttachment.Document -> Text(
                        attachment.text.take(1500),
                        Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    )
                    is ChatAttachment.Image -> {
                        val bitmap = remember(attachment) { BitmapFactory.decodeByteArray(attachment.bytes, 0, attachment.bytes.size) }
                        bitmap?.let { Image(it.asImageBitmap(), "Attached image", Modifier.fillMaxWidth().heightIn(max = 260.dp)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { preview = false }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { preview = false; chat.removeAttachment() }) { Text("Remove") } },
        )
    }
}
