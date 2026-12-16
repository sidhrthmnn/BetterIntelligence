package com.betterintelligence.chat

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.betterintelligence.cloud.ActiveModelSelection
import com.betterintelligence.cloud.CloudApiException
import com.betterintelligence.cloud.CloudChatRequest
import com.betterintelligence.cloud.CloudImageInput
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.data.ConversationEntity
import com.betterintelligence.data.MemorySnippetEntity
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.engine.ChatAnswerPolicy
import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.engine.ConversationContext
import com.betterintelligence.engine.DeviceClock
import com.betterintelligence.engine.LocalCalculation
import com.betterintelligence.grounding.GroundingResult
import com.betterintelligence.tasks.TaskFailure
import com.betterintelligence.tasks.TaskModels
import com.betterintelligence.tasks.TaskType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal enum class ChatMode {
    AUTO, LOCAL, CLOUD, PLANNER;

    companion object {
        fun saved(value: String?): ChatMode = when (value) {
            "PLANNER" -> PLANNER
            "LOCAL" -> LOCAL
            "CLOUD" -> CLOUD
            else -> AUTO
        }
    }
}

internal data class ChatComposerState(
    val draft: String = "",
    val conversationId: Long = 0,
    val editing: ChatMessageEntity? = null,
    val attachment: ChatAttachment? = null,
    val readingAttachment: Boolean = false,
    val webSearchOverride: Boolean? = null,
    val notice: String = ""
)

internal data class ChatActivity(
    val phase: String,
    val text: String = "",
    val messageId: Long = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AiCoreRepository.getInstance(application)
    private val prefs = repository.preferencesRepository
    private val inference = ChatInference(repository, application.packageName)

    private val mutableComposer = MutableStateFlow(ChatComposerState())
    val composer = mutableComposer.asStateFlow()
    private val mutableActivity = MutableStateFlow<ChatActivity?>(null)
    val activity = mutableActivity.asStateFlow()
    private val sharing = SharingStarted.WhileSubscribed(5000)

    val cloudSettings: StateFlow<CloudSettingsState> = repository.cloudStore.state
    private val planner = ChatPlanner(repository, inference)
    private val pendingHandoff = MutableStateFlow<CloudHandoff?>(null)
    val handoff = pendingHandoff.asStateFlow()
    private var approval: CompletableDeferred<Boolean>? = null

    fun confirmHandoff(request: CloudHandoff, accept: Boolean) {
        if (pendingHandoff.value === request) approval?.complete(accept)
    }

    private suspend fun confirm(request: CloudHandoff) {
        val response = CompletableDeferred<Boolean>()
        approval = response
        pendingHandoff.value = request
        try {
            if (!response.await()) throw CancellationException("Cloud handoff declined")
        } finally {
            approval = null
            pendingHandoff.value = null
        }
    }

    fun selectPlanner() {
        repository.cloudStore.selectPlanner()
        notice("")
    }

    val activeModel: StateFlow<ModelEntity?> = repository.activeModel.stateIn(viewModelScope, sharing, null)
    val allModels: StateFlow<List<ModelEntity>> = repository.allModels.stateIn(viewModelScope, sharing, emptyList())

    val messages = composer.map { it.conversationId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == 0L) flowOf(emptyList()) else repository.messages(id)
    }.stateIn(viewModelScope, sharing, emptyList())

    val conversations = repository.conversations.stateIn(viewModelScope, sharing, emptyList())
    private val searchQuery = MutableStateFlow("")
    val conversationMatches = searchQuery.flatMapLatest {
        if (it.isBlank()) repository.conversations else repository.searchConversations(it)
    }.stateIn(viewModelScope, sharing, emptyList())

    val cloudWebSearchEnabled: StateFlow<Boolean> = combine(composer, cloudSettings) { comp, cloud ->
        comp.webSearchOverride ?: cloud.cloudWebSearchDefault
    }.stateIn(viewModelScope, sharing, true)

    val memoryEnabled = prefs.memoryEnabled.stateIn(viewModelScope, sharing, false)
    val memories = repository.allMemories.stateIn(viewModelScope, sharing, emptyList())
    val memoryGrants = repository.memoryGrants.stateIn(viewModelScope, sharing, emptyList())
    val memoryClients = repository.clientPolicies.map { apps -> apps.filter { it.isWhitelisted && !it.isBlocked && it.allowReadMemory } }
        .stateIn(viewModelScope, sharing, emptyList())

    val vision = combine(repository.allModels, repository.taskSettings.values, cloudSettings) { models, configuration, cloud ->
        val activeCloud = cloud.activeCloudOrNull()
        if (cloud.plannerActive) {
            PlannerCatalog.assigned(Role.IMAGE, models, cloud) != null
        } else if (activeCloud != null) {
            activeCloud.first.provider.supportsVision
        } else {
            configuration[TaskType.IMAGE_UNDERSTANDING]?.enabled != false &&
                models.any { it.isInstalled && TaskType.IMAGE_UNDERSTANDING in TaskModels.capabilities(it) }
        }
    }.stateIn(viewModelScope, sharing, false)

    val installedText = combine(repository.allModels, cloudSettings) { models, cloud ->
        cloud.plannerActive || cloud.isCloudActive() || models.any { it.isInstalled && TaskType.TEXT_GENERATION in TaskModels.capabilities(it) }
    }.stateIn(viewModelScope, sharing, true)

    private var generation: Job? = null
    private var fileRead: Job? = null
    private var draftSave: Job? = null
    private var switching = false

    init {
        viewModelScope.launch {
            repository.recoverInterruptedMessages()
            val previous = prefs.activeConversation.first().takeIf { it > 0 }?.let { repository.conversation(it) }
            if (mutableComposer.value == ChatComposerState() && generation == null && !switching) show(previous)
        }
    }

    fun updateDraft(value: String) {
        mutableComposer.update { it.copy(draft = value.take(8192), notice = "") }
        draftSave?.cancel()
        val state = composer.value
        if (state.conversationId > 0 && state.editing == null) draftSave = viewModelScope.launch {
            delay(350)
            repository.saveDraft(state.conversationId, state.draft)
        }
    }

    fun toggleChatWebSearch() {
        val current = composer.value.webSearchOverride ?: cloudSettings.value.cloudWebSearchDefault
        mutableComposer.update { it.copy(webSearchOverride = !current, notice = "") }
    }

    fun setCloudWebSearchEnabled(value: Boolean) {
        repository.cloudStore.setCloudWebSearchDefault(value)
        mutableComposer.update { it.copy(webSearchOverride = value) }
    }

    fun selectLocalModel(model: ModelEntity) {
        viewModelScope.launch {
            runCatching { repository.switchActiveModel(model) }
                .onSuccess { notice("") }
                .onFailure { notice(it.message ?: "Could not load ${model.name}.") }
        }
    }

    fun selectLocalMode() {
        repository.cloudStore.selectLocal()
        notice("")
    }

    fun selectCloudModel(provider: CloudProviderId, modelId: String?, confirmedEndpoint: String) {
        runCatching { repository.cloudStore.selectCloud(provider, modelId, confirmedEndpoint) }
            .onSuccess { notice("") }
            .onFailure { notice(it.message ?: "Configure ${provider.displayName} in Cloud API keys first.") }
    }

    fun setMemoryEnabled(value: Boolean) { viewModelScope.launch { prefs.saveMemoryEnabled(value) } }
    fun search(value: String) { searchQuery.value = value.trim().take(100) }
    fun notice(value: String) { mutableComposer.update { it.copy(notice = value) } }

    fun addMemory(existing: MemorySnippetEntity?, title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        val value = existing?.copy(title = title.take(100), content = content.take(2000)) ?: MemorySnippetEntity(
            title = title.take(100), content = content.take(2000), sourceApp = "Private chat")
        viewModelScope.launch { if (existing == null) repository.insertMemory(value) else repository.updateMemory(value) }
    }
    fun shareMemory(pkg: String, id: Long, allowed: Boolean) { viewModelScope.launch { repository.shareMemory(pkg, id, allowed) } }
    fun toggleMemory(item: MemorySnippetEntity) { viewModelScope.launch { repository.updateMemory(item.copy(isActive = !item.isActive)) } }
    fun deleteMemory(item: MemorySnippetEntity) { viewModelScope.launch { repository.deleteMemory(item.id) } }

    fun attachment(uri: Uri) {
        fileRead?.cancel()
        mutableComposer.update { it.copy(readingAttachment = true, notice = "") }
        fileRead = viewModelScope.launch {
            try {
                val file = ChatAttachment.open(getApplication(), uri)
                if (file is ChatAttachment.Image && !vision.value) {
                    val hint = if (cloudSettings.value.isCloudActive()) {
                        "The active cloud provider does not support images. Switch to OpenAI, Claude, Gemini, or a local vision model."
                    } else {
                        "Download a vision model or select a vision-capable cloud model to analyse images."
                    }
                    notice(hint)
                } else {
                    mutableComposer.update { it.copy(attachment = file) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                notice(e.message ?: "This file could not be read.")
            } catch (recoverable: Exception) {
                com.betterintelligence.reportRecoverable("ChatViewModel", recoverable)
                notice("This file could not be opened.")
            } finally {
                mutableComposer.update { it.copy(readingAttachment = false) }
            }
        }
    }

    fun removeAttachment() { mutableComposer.update { it.copy(attachment = null) } }

    private fun show(item: ConversationEntity?) {
        mutableComposer.value = ChatComposerState(
            conversationId = item?.id ?: 0,
            draft = item?.draft.orEmpty()
        )
    }

    fun open(id: Long = 0) {
        if (switching || id != 0L && id == composer.value.conversationId) return
        switching = true
        viewModelScope.launch {
            try {
                generation?.cancelAndJoin(); fileRead?.cancelAndJoin(); draftSave?.cancelAndJoin()
                val current = composer.value
                if (current.conversationId > 0 && current.editing == null) repository.saveDraft(current.conversationId, current.draft)
                show(repository.conversation(id))
                prefs.saveActiveConversation(id)
            } finally { switching = false }
        }
    }

    fun rename(id: Long, title: String) { if (title.isNotBlank()) viewModelScope.launch { repository.renameConversation(id, title) } }
    fun save(id: Long, saved: Boolean) { viewModelScope.launch { repository.saveConversation(id, saved) } }
    fun delete(id: Long) { viewModelScope.launch {
        if (id == composer.value.conversationId) {
            generation?.cancelAndJoin(); fileRead?.cancelAndJoin(); draftSave?.cancelAndJoin()
            show(null); prefs.saveActiveConversation(0)
        }
        repository.deleteConversation(id)
    } }

    fun edit(message: ChatMessageEntity) {
        if (generation?.isActive == true || message.role != "user" || message.conversationId != composer.value.conversationId) return
        mutableComposer.update { it.copy(draft = message.content, editing = message, notice = "") }
    }

    fun cancelEdit() { mutableComposer.update { it.copy(editing = null, draft = "") } }

    fun regenerate(message: ChatMessageEntity) {
        val current = messages.value
        if (message.id != current.lastOrNull()?.id) return
        val user = current.lastOrNull { it.id < message.id && it.role == "user" } ?: return
        send(user.content, user.id)
    }

    fun continueAnswer() { send("Please finish your previous response from its last sentence. Avoid repeating it.") }
    fun stop() { generation?.cancel() }

    fun send(text: String = composer.value.draft, replaceFrom: Long? = composer.value.editing?.id) {
        val entry = composer.value
        val question = text.trim().ifBlank { when (entry.attachment) {
            is ChatAttachment.Document -> "Summarise this document."
            is ChatAttachment.Image -> "Describe this image."
            is ChatAttachment.Clip -> if (entry.attachment.video) "Describe this video." else "Transcribe this recording."
            null -> return
        } }.take(8192)
        if (generation?.isActive == true || switching || entry.readingAttachment) return
        draftSave?.cancel()
        // Freeze the confirmed identity when Send is tapped, not when the coroutine
        // eventually reaches the network. Never silently route to another provider.
        val snapshot = repository.cloudStore.state.value
        if (!snapshot.plannerActive && entry.attachment is ChatAttachment.Clip) {
            notice("Select Planner to send audio or video.")
            return
        }
        val cloudSelection = snapshot.activeCloudOrNull()
        val webSearch = entry.webSearchOverride ?: repository.cloudStore.state.value.cloudWebSearchDefault
        val activeSelectionMode = if (snapshot.plannerActive) ChatMode.PLANNER.name else if (cloudSelection != null) ChatMode.CLOUD.name else ChatMode.LOCAL.name
        mutableActivity.value = ChatActivity("Preparing your request…")
        generation = viewModelScope.launch {
            var row: ChatMessageEntity? = null
            try {
                val id = entry.conversationId.takeIf { it != 0L } ?: repository.createConversation(activeSelectionMode)
                prefs.saveActiveConversation(id)
                val shownQuestion = if (entry.attachment == null) question else "$question\n\nAttachment • ${entry.attachment.name}"
                val history = repository.beginChatTurn(ChatMessageEntity(role = "user", content = shownQuestion, conversationId = id), replaceFrom)
                mutableComposer.update {
                    it.copy(conversationId = id, draft = "", editing = null, attachment = null, notice = "")
                }
                repository.saveDraft(id, "")
                val assistant = ChatMessageEntity(role = "assistant", content = "", conversationId = id, messageState = "STREAMING")
                row = assistant.copy(id = repository.insertChatMessage(assistant))
                val idOfResponse = row.id
                mutableActivity.update { it?.copy(messageId = idOfResponse) }
                val result = answer(question, history, entry, cloudSelection, webSearch, snapshot)
                val sourceJson = GroundingResult(sources = result.sources).json()
                repository.updateChatMessage(
                    row.copy(
                        content = result.text.ifBlank { "The model returned an empty response. Try again." },
                        modelName = result.model,
                        groundingStatus = result.status,
                        sourcesJson = sourceJson,
                        messageState = if (result.limited) "LENGTH_LIMIT" else "COMPLETE"
                    )
                )
            } catch (e: CancellationException) {
                val partial = mutableActivity.value?.text.orEmpty().trim()
                withContext(NonCancellable) {
                    row?.let {
                        repository.updateChatMessage(
                            it.copy(
                                content = partial.ifBlank { "Response stopped." },
                                messageState = "STOPPED"
                            )
                        )
                    }
                }
                throw e
            } catch (error: Exception) {
                val message = when (error) {
                    is CloudApiException -> error.message
                    is TaskFailure -> error.message ?: "The model could not answer."
                    else -> "The request could not complete. Try again or switch to another model."
                }
                row?.let { repository.updateChatMessage(it.copy(content = message, messageState = "ERROR")) } ?: notice(message)
            } finally {
                mutableActivity.value = null
            }
        }
    }

    private suspend fun answer(
        question: String,
        history: List<ChatMessageEntity>,
        entry: ChatComposerState,
        cloudSelection: Pair<CloudProviderState, String>?,
        webSearch: Boolean,
        snapshot: CloudSettingsState
    ): ChatOutput {
        fun phase(value: String) { mutableActivity.update { it?.copy(phase = value) } }
        val draft = StringBuilder()
        var lastPublish = 0L
        fun delta(text: String) {
            draft.append(text)
            val now = SystemClock.elapsedRealtime()
            if (now - lastPublish >= 45) {
                lastPublish = now
                mutableActivity.update { it?.copy(text = draft.toString()) }
            }
        }

        val attached = entry.attachment
        val turns = history
            .filter { it.role in setOf("user", "assistant") && it.messageState in setOf("COMPLETE", "STOPPED", "LENGTH_LIMIT") }
            .map { ChatTurn(it.role, it.content) }

        if (snapshot.plannerActive) {
            return planner.run(snapshot, question, turns, attached, ::phase, ::delta, ::confirm)
        }
        if (cloudSelection != null) {
            val (providerState, modelId) = cloudSelection
            val webEnabled = providerState.provider.supportsNativeWebSearch && webSearch && attached == null
            val system = ChatAnswerPolicy.system(
                question = question,
                cloud = true,
                webSearch = webEnabled,
                contextSize = 16_384
            )

            val (userPrompt, images) = when (attached) {
                is ChatAttachment.Clip -> throw TaskFailure("UNSUPPORTED", "Select Planner to use this clip.")
                is ChatAttachment.Image -> {
                    if (!providerState.provider.supportsVision) {
                        throw TaskFailure(
                            "UNSUPPORTED",
                            "${providerState.provider.displayName} does not support image attachments."
                        )
                    }
                    phase("Analysing image with ${providerState.provider.shortName}…")
                    val mime = detectImageMime(attached.bytes)
                    question to listOf(CloudImageInput(mime, attached.bytes))
                }
                is ChatAttachment.Document -> {
                    phase("Reading document with ${providerState.provider.shortName}…")
                    val prompt = attached.prompt(question, 12_000) { (it.length / 4).coerceAtLeast(1) }
                    prompt to emptyList()
                }
                null -> {
                    phase(
                        if (webEnabled) "Searching & answering with ${providerState.provider.shortName}…"
                        else "Answering with ${providerState.provider.shortName}…"
                    )
                    question to emptyList()
                }
            }

            val defaults = prefs.generationPreferences.first()
            // Use the approved selection and capture its credential atomically. If
            // it changed since Send, fail closed instead of choosing another endpoint.
            val (current, currentModel, key) = repository.cloudStore.activeCloudConfig()
                ?: throw CloudApiException("Cloud chat was turned off. Send the message again in local chat.")
            if (current.provider != providerState.provider ||
                current.effectiveBaseUrl != providerState.effectiveBaseUrl || currentModel != modelId
            ) {
                throw CloudApiException("Cloud model changed. Review the active model and send your message again.")
            }
            val response = repository.cloudClient.generateStream(
                CloudChatRequest(
                    provider = providerState.provider,
                    modelId = modelId,
                    baseUrl = providerState.effectiveBaseUrl,
                    apiKey = key,
                    systemPrompt = system,
                    history = ChatAnswerPolicy.history(turns),
                    userMessage = userPrompt,
                    images = images,
                    enableWebSearch = webEnabled,
                    temperature = defaults.temperature,
                    maxOutputTokens = defaults.maxTokens.coerceAtLeast(1024)
                ),
                onToken = { token -> delta(token) }
            )
            val cleaned = if (attached == null) ChatAnswerPolicy.finish(question, response.text) else response.text
            return ChatOutput(
                text = cleaned,
                model = "${providerState.provider.shortName} · ${response.modelId}",
                sources = response.sources,
                status = if (response.usedWebSearch || response.sources.isNotEmpty()) "CLOUD_WEB" else "CLOUD"
            )
        }

        // Pure offline on-device path
        if (attached is ChatAttachment.Image) return inference.image(question, attached, ::phase, ::delta)
        if (attached == null) {
            (LocalCalculation.evaluate(question) ?: DeviceClock.answer(question))?.let {
                return ChatOutput(it, status = "LOCAL")
            }
        }
        val local = inference.generate(
            question = question,
            history = turns,
            summary = ConversationContext.summarize(turns),
            document = attached as? ChatAttachment.Document,
            phase = ::phase,
            delta = ::delta
        )
        return local.copy(
            text = if (attached == null) ChatAnswerPolicy.finish(question, local.text) else local.text
        )
    }

    private fun detectImageMime(bytes: ByteArray): String = when {
        bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
        bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[8] == 'W'.code.toByte() -> "image/webp"
        else -> "image/png"
    }

    fun importHistory(uri: Uri) {
        viewModelScope.launch {
            try {
                val items = ConversationTransfer.read(getApplication(), uri)
                val count = repository.importConversations(items)
                notice(if (count == 0) "These conversations were already imported." else "Imported $count conversations.")
            } catch (e: CancellationException) {
                throw e
            } catch (recoverable: Exception) {
                com.betterintelligence.reportRecoverable("ChatViewModel", recoverable)
                notice("This file is not a supported Neuron chat export.")
            }
        }
    }

    fun importHistory(text: String) {
        viewModelScope.launch {
            try {
                val items = withContext(Dispatchers.Default) { ConversationTransfer.parse(text) }
                val count = repository.importConversations(items)
                notice(if (count == 0) "These conversations were already imported." else "Imported $count conversations.")
            } catch (e: CancellationException) {
                throw e
            } catch (recoverable: Exception) {
                com.betterintelligence.reportRecoverable("ChatViewModel", recoverable)
                notice("This text is not a supported Neuron chat export.")
            }
        }
    }
}
