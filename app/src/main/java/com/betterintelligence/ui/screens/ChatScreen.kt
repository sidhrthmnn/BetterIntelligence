package com.betterintelligence.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.betterintelligence.chat.*
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.ui.components.AnswerCard
import com.betterintelligence.ui.components.CloudProviderLogoTile
import com.betterintelligence.ui.theme.BrandAmber
import com.betterintelligence.ui.theme.BrandEmerald
import com.betterintelligence.ui.theme.chatColors
import kotlinx.coroutines.launch
import java.util.Calendar

private fun timeOfDayGreeting(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Pair<String, String> = when (hour) {
    in 5..11 -> "Good morning" to "What’s on your mind?"
    in 12..16 -> "Good afternoon" to "What’s on your mind?"
    in 17..20 -> "Good evening" to "What’s on your mind?"
    else -> "Good evening" to "What’s on your mind tonight?"
}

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
    val approval by chat.handoff.collectAsState()
    approval?.let { request ->
        if (!request.role.creation) {
            PlannerPermissionDialog(request.role, request.model,
                onCancel = { chat.confirmHandoff(request, false) },
                onAllow = { chat.confirmHandoff(request, true) })
        } else AlertDialog(
            onDismissRequest = { chat.confirmHandoff(request, false) },
            title = { Text(request.role.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(request.model.label, style = MaterialTheme.typography.titleMedium)
                    Text(request.model.endpoint, style = MaterialTheme.typography.bodySmall)
                    Text(request.description)
                }
            },
            confirmButton = { TextButton(onClick = { chat.confirmHandoff(request, true) }) {
                Text("Generate")
            } },
            dismissButton = { TextButton(onClick = { chat.confirmHandoff(request, false) }) { Text("Cancel") } }
        )
    }
    val models by chat.allModels.collectAsState()
    val roles = remember(models, cloudSettings) {
        if (!cloudSettings.plannerActive) emptySet() else com.betterintelligence.chat.Role.entries.filter {
            com.betterintelligence.chat.PlannerCatalog.assigned(it, models, cloudSettings) != null
        }.map { it.name }.toSet()
    }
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
                    val emptyInteraction = remember { MutableInteractionSource() }
                    val (greetingTitle, greetingSubtitle) = remember { timeOfDayGreeting() }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .clickable(interactionSource = emptyInteraction, indication = null) { focus.clearFocus() }
                            .padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = greetingTitle,
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.text,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = greetingSubtitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal),
                            color = colors.secondary,
                            textAlign = TextAlign.Center,
                        )
                        if (!installed && activeCloud == null) {
                            Spacer(Modifier.height(24.dp))
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "Download a local model or connect a cloud API key to start.",
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(onClick = onOpenModels, shape = RoundedCornerShape(999.dp)) {
                                            Text("Browse models")
                                        }
                                        OutlinedButton(onClick = onOpenCloud, shape = RoundedCornerShape(999.dp)) {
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
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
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
            val modelName = if (cloudSettings.plannerActive) "Planner" else activeCloud?.second
                ?: activeLocal?.name?.substringBefore(" · ")?.trim().orEmpty().ifBlank { "Select model" }
            val modelDetail = when {
                cloudSettings.plannerActive -> when {
                    "PLANNER" !in roles -> "Needs setup"
                    cloudSettings.plannerAssignments.values.any { !it.startsWith("local:") } -> "Cloud enabled"
                    else -> "Local"
                }
                activeCloud != null && cloudWebSearch && activeCloud.first.provider.supportsNativeWebSearch ->
                    "${activeCloud.first.provider.shortName} · Web"
                activeCloud != null -> activeCloud.first.provider.shortName
                activeLocal != null -> if (isModelLoaded) "Ready" else "Local"
                else -> ""
            }
            ChatInput(
                state = state,
                busy = live != null,
                vision = vision,
                isCloud = activeCloud != null,
                plannerActive = cloudSettings.plannerActive,
                cloudSupportsWebSearch = activeCloud?.first?.provider?.supportsNativeWebSearch == true,
                cloudWebSearch = cloudWebSearch,
                cloudProvider = activeCloud?.first?.provider,
                modelName = modelName,
                modelDetail = modelDetail,
                hasLocalModel = activeLocal != null,
                isModelLoaded = isModelLoaded,
                isModelBusy = isModelBusy,
                chat = chat,
                onOpenSwitcher = onOpenSwitcher,
                attachAudio = if ("TRANSCRIBE" in roles || "LISTEN" in roles) ({
                    picker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/wave"))
                }) else null,
                attachVideo = if ("VIDEO" in roles) ({ picker.launch(arrayOf("video/mp4")) }) else null,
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
                    color = colors.questionStart,
                    border = BorderStroke(0.75.dp, colors.outline.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .clip(shape)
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
private fun ChatInput(
    state: ChatComposerState,
    busy: Boolean,
    vision: Boolean,
    isCloud: Boolean,
    plannerActive: Boolean,
    cloudSupportsWebSearch: Boolean,
    cloudWebSearch: Boolean,
    cloudProvider: CloudProviderId?,
    modelName: String,
    modelDetail: String,
    hasLocalModel: Boolean,
    isModelLoaded: Boolean,
    isModelBusy: Boolean,
    chat: ChatViewModel,
    onOpenSwitcher: () -> Unit,
    attachDocument: () -> Unit,
    attachImage: () -> Unit,
    attachAudio: (() -> Unit)? = null,
    attachVideo: (() -> Unit)? = null,
    send: () -> Unit,
) {
    var preview by remember { mutableStateOf(false) }
    val voice = rememberOfflineVoice(chat::notice) { text ->
        chat.updateDraft(listOf(state.draft.trimEnd(), text).filter(String::isNotBlank).joinToString(" "))
    }

    ChatComposerBar(
        draft = state.draft,
        onDraftChange = chat::updateDraft,
        busy = busy,
        readingAttachment = state.readingAttachment,
        isEditing = state.editing != null,
        attachment = state.attachment,
        onCancelEdit = chat::cancelEdit,
        onPreviewAttachment = { preview = true },
        vision = vision,
        isCloud = isCloud,
        plannerActive = plannerActive,
        cloudSupportsWebSearch = cloudSupportsWebSearch,
        cloudWebSearch = cloudWebSearch,
        cloudProvider = cloudProvider,
        modelName = modelName,
        modelDetail = modelDetail,
        hasLocalModel = hasLocalModel,
        isModelLoaded = isModelLoaded,
        isModelBusy = isModelBusy,
        voiceAvailable = voice.available,
        voiceListening = voice.listening,
        onToggleVoice = voice.toggle,
        onToggleWebSearch = chat::toggleChatWebSearch,
        onOpenSwitcher = onOpenSwitcher,
        attachDocument = attachDocument,
        attachImage = attachImage,
        attachAudio = attachAudio,
        attachVideo = attachVideo,
        onStop = chat::stop,
        onSend = send,
    )

    state.attachment?.takeIf { preview }?.let { attachment ->
        AlertDialog(
            onDismissRequest = { preview = false },
            title = { Text(attachment.name) },
            text = {
                when (attachment) {
                    is ChatAttachment.Clip -> Text(if (attachment.video) "MP4 video" else "WAV audio")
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

@Composable
internal fun ChatComposerBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    busy: Boolean,
    readingAttachment: Boolean,
    isEditing: Boolean,
    attachment: ChatAttachment?,
    onCancelEdit: () -> Unit,
    onPreviewAttachment: () -> Unit,
    vision: Boolean,
    isCloud: Boolean,
    cloudSupportsWebSearch: Boolean,
    cloudWebSearch: Boolean,
    cloudProvider: CloudProviderId?,
    modelName: String,
    modelDetail: String,
    hasLocalModel: Boolean,
    isModelLoaded: Boolean,
    isModelBusy: Boolean,
    voiceAvailable: Boolean,
    voiceListening: Boolean,
    onToggleVoice: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onOpenSwitcher: () -> Unit,
    attachDocument: () -> Unit,
    attachImage: () -> Unit,
    attachAudio: (() -> Unit)? = null,
    attachVideo: (() -> Unit)? = null,
    onStop: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    plannerActive: Boolean = false,
) {
    val colors = chatColors()
    var isFocused by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    val expanded = plannerActive || isFocused || draft.isNotBlank() || attachment != null || isEditing || busy
    val enabled = busy || !readingAttachment && (draft.isNotBlank() || attachment != null)
    val cornerRadius by animateDpAsState(if (expanded) 26.dp else 28.dp, label = "composer_radius")

    @Composable
    fun AttachButton(buttonSizeDp: Int) {
        Box {
            IconButton(
                onClick = { attachMenu = true },
                enabled = !busy && !readingAttachment,
                modifier = Modifier.size(buttonSizeDp.dp).testTag("chat_attach_btn"),
            ) {
                Icon(Icons.Default.Add, "Attach document or photo", Modifier.size(22.dp), tint = colors.text)
            }
            DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                attachAudio?.let { open ->
                    DropdownMenuItem(text = { Text("Attach WAV · up to 12 seconds") }, onClick = { attachMenu = false; open() })
                }
                attachVideo?.let { open ->
                    DropdownMenuItem(text = { Text("Attach MP4 · up to 6 MB") }, onClick = { attachMenu = false; open() })
                }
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
    }

    Surface(
        color = colors.control,
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(0.75.dp, if (expanded) colors.outline else colors.outline.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("chat_composer"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
        ) {
            if (isEditing || attachment != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isEditing) {
                        Text("Editing message", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.accent)
                        TextButton(onClick = onCancelEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("Cancel")
                        }
                    }
                    attachment?.let { att ->
                        InputChip(
                            selected = true,
                            onClick = onPreviewAttachment,
                            label = { Text(att.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
            if (readingAttachment) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (expanded) 16.dp else 6.dp,
                        vertical = if (expanded) 10.dp else 4.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!expanded) {
                    AttachButton(buttonSizeDp = 40)
                }

                key("persistent_input_box") {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .padding(vertical = if (expanded) 4.dp else 8.dp),
                        contentAlignment = if (expanded) Alignment.CenterStart else Alignment.Center,
                    ) {
                        BasicTextField(
                            value = draft,
                            onValueChange = onDraftChange,
                            enabled = !busy,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = colors.text,
                                textAlign = if (expanded) TextAlign.Start else TextAlign.Center,
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            maxLines = 5,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onFocusChanged { isFocused = it.isFocused }
                                .testTag("chat_input"),
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = if (expanded) Alignment.CenterStart else Alignment.Center,
                                ) {
                                    if (draft.isEmpty()) {
                                        Text(
                                            text = if (expanded && isCloud) {
                                                "Ask ${cloudProvider?.shortName ?: "Cloud AI"}"
                                            } else {
                                                "Ask Better Intelligence"
                                            },
                                            color = colors.secondary,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                        )
                    }
                }

                if (!expanded) {
                    if (voiceAvailable) {
                        IconButton(onClick = onToggleVoice, enabled = !busy, modifier = Modifier.size(40.dp)) {
                            Icon(
                                imageVector = if (voiceListening) Icons.Default.Stop else Icons.Default.Mic,
                                contentDescription = if (voiceListening) "Stop listening" else "Dictate on device",
                                modifier = Modifier.size(21.dp),
                                tint = if (voiceListening) colors.accent else colors.text,
                            )
                        }
                    } else {
                        Spacer(Modifier.width(40.dp))
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AttachButton(buttonSizeDp = 38)

                    val dotColor = when {
                        isCloud -> colors.accent
                        isModelBusy -> colors.accent
                        isModelLoaded -> BrandEmerald
                        !hasLocalModel -> BrandAmber
                        else -> colors.secondary
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(10.dp))
                            .testTag("chat_model_pill")
                            .clickable(enabled = !busy, onClick = onOpenSwitcher)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (plannerActive) {
                            Icon(Icons.Default.AccountTree, null, Modifier.size(16.dp), tint = colors.accent)
                        } else if (cloudProvider != null) {
                            CloudProviderLogoTile(cloudProvider, size = 16.dp)
                        } else {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                        }
                        Text(
                            text = modelName,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (modelDetail.isNotBlank()) {
                            Text(
                                text = modelDetail,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal),
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (isCloud && cloudSupportsWebSearch && attachment == null) {
                        Surface(
                            shape = CircleShape,
                            color = if (cloudWebSearch) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .testTag("chat_mode_chip")
                                .clickable(enabled = !busy, onClick = onToggleWebSearch),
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

                    Spacer(Modifier.weight(1f))

                    if (!busy && draft.isBlank() && attachment == null && voiceAvailable) {
                        IconButton(onClick = onToggleVoice, modifier = Modifier.size(38.dp)) {
                            Icon(
                                imageVector = if (voiceListening) Icons.Default.Stop else Icons.Default.Mic,
                                contentDescription = if (voiceListening) "Stop listening" else "Dictate on device",
                                modifier = Modifier.size(21.dp),
                                tint = if (voiceListening) colors.accent else colors.text,
                            )
                        }
                    } else {
                        IconButton(
                            onClick = if (busy) onStop else onSend,
                            enabled = enabled,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (enabled) colors.accent else colors.plus)
                                .testTag("chat_send"),
                        ) {
                            Icon(
                                imageVector = if (busy) Icons.Default.Stop else Icons.Default.ArrowUpward,
                                contentDescription = if (busy) "Stop response" else "Send message",
                                modifier = Modifier.size(19.dp),
                                tint = if (enabled) Color.White else colors.secondary.copy(alpha = 0.55f),
                            )
                        }
                    }
                }
            }
        }
    }
}
