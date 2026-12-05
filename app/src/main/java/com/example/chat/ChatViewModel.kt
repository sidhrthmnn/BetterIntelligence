package com.example.chat

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiCoreRepository
import com.example.data.ChatMessageEntity
import com.example.data.ConversationEntity
import com.example.data.MemorySnippetEntity
import com.example.engine.ChatAnswerPolicy
import com.example.engine.ChatTurn
import com.example.engine.DeviceClock
import com.example.engine.LocalCalculation
import com.example.grounding.*
import com.example.tasks.TaskFailure
import com.example.tasks.TaskModels
import com.example.tasks.TaskType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class ChatComposerState(val draft: String = "", val conversationId: Long = 0,
    val mode: ChatMode = ChatMode.AUTO, val editing: ChatMessageEntity? = null, val attachment: ChatAttachment? = null,
    val readingAttachment: Boolean = false, val notice: String = "")

internal data class ChatActivity(val phase: String, val text: String = "", val messageId: Long = 0)

@OptIn(ExperimentalCoroutinesApi::class)
internal class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AiCoreRepository.getInstance(application)
    private val prefs = repository.preferencesRepository
    private val inference = ChatInference(repository, application.packageName)
    private val ranker = com.example.engine.LocalEmbeddingRanker(application)
    internal val providers = ProviderSettings(application)
    private fun coordinator(deep: Boolean): GroundingCoordinator {
        val limit = if (deep) 60_000L else 48_000L
        val times = ResearchTimeouts(overallMs = limit)
        return GroundingCoordinator(mapOf(SearchProviderId.WEB to PublicWebResearch(
            discoveryAllowed = { prefs.webAllowed.first() },
            researchBudgetMs = limit,
            timeouts = times,
            localRanking = { q, sources -> ranker.scores(q, sources) },
            maxSearchAttempts = if (deep) 5 else 3,
            configuredProviders = providers::preferred,
            configuredFallback = providers::fallback,
            confirmAcrossProviders = deep,
            allowSnippetFallback = true
        )), times)
    }
    private val research = ChatResearch(coordinator(false), coordinator(true))
    private val mutableComposer = MutableStateFlow(ChatComposerState())
    val composer = mutableComposer.asStateFlow()
    private val mutableActivity = MutableStateFlow<ChatActivity?>(null)
    val activity = mutableActivity.asStateFlow()
    private val sharing = SharingStarted.WhileSubscribed(5000)
    val messages = composer.map { it.conversationId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == 0L) flowOf(emptyList()) else repository.messages(id)
    }.stateIn(viewModelScope, sharing, emptyList())
    val conversations = repository.conversations.stateIn(viewModelScope, sharing, emptyList())
    private val searchQuery = MutableStateFlow("")
    val conversationMatches = searchQuery.flatMapLatest {
        if (it.isBlank()) repository.conversations else repository.searchConversations(it)
    }.stateIn(viewModelScope, sharing, emptyList())
    val webEnabled = prefs.webAllowed.stateIn(viewModelScope, sharing, false)
    val memoryEnabled = prefs.memoryEnabled.stateIn(viewModelScope, sharing, false)
    val memories = repository.allMemories.stateIn(viewModelScope, sharing, emptyList())
    val memoryGrants = repository.memoryGrants.stateIn(viewModelScope, sharing, emptyList())
    val memoryClients = repository.clientPolicies.map { apps -> apps.filter { it.isWhitelisted && !it.isBlocked && it.allowReadMemory } }
        .stateIn(viewModelScope, sharing, emptyList())
    val vision = combine(repository.allModels, repository.taskSettings.values) { models, configuration ->
        configuration[TaskType.IMAGE_UNDERSTANDING]?.enabled != false &&
            models.any { it.isInstalled && TaskType.IMAGE_UNDERSTANDING in TaskModels.capabilities(it) }
    }.stateIn(viewModelScope, sharing, false)
    val installedText = repository.allModels.map { models ->
        models.any { it.isInstalled && TaskType.TEXT_GENERATION in TaskModels.capabilities(it) }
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

    fun mode(value: ChatMode) {
        val id = composer.value.conversationId
        mutableComposer.update { it.copy(mode = value, notice = "") }
        if (id > 0) viewModelScope.launch { repository.saveGroundingMode(id, value.name) }
    }

    fun setWebEnabled(value: Boolean) { viewModelScope.launch { prefs.saveWebAllowed(value); research.clear() } }
    fun clearResearch() { research.clear(); viewModelScope.launch(Dispatchers.IO) { ResearchDiagnostics.clear(getApplication()) } }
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
                if (file is ChatAttachment.Image && !vision.value) notice("Download a vision model first to analyse images.")
                else mutableComposer.update { it.copy(attachment = file) }
            } catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { notice(e.message ?: "This file could not be read.") }
            catch (_: Exception) { notice("This file could not be opened.") }
            finally { mutableComposer.update { it.copy(readingAttachment = false) } }
        }
    }
    fun removeAttachment() { mutableComposer.update { it.copy(attachment = null) } }

    private fun show(item: ConversationEntity?) {
        mutableComposer.value = ChatComposerState(conversationId = item?.id ?: 0, draft = item?.draft.orEmpty(),
            mode = ChatMode.saved(item?.groundingMode))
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
            null -> return
        } }.take(8192)
        if (generation?.isActive == true || switching || entry.readingAttachment) return
        draftSave?.cancel()
        mutableActivity.value = ChatActivity("Preparing your request…")
        generation = viewModelScope.launch {
            var row: ChatMessageEntity? = null
            try {
                val id = entry.conversationId.takeIf { it != 0L } ?: repository.createConversation(entry.mode.name)
                prefs.saveActiveConversation(id)
                val shownQuestion = if (entry.attachment == null) question else "$question\n\nAttachment • ${entry.attachment.name}"
                val history = repository.beginChatTurn(ChatMessageEntity(role = "user", content = shownQuestion, conversationId = id), replaceFrom)
                mutableComposer.update { it.copy(conversationId = id, draft = "", editing = null, attachment = null, notice = "") }
                repository.saveDraft(id, "")
                val assistant = ChatMessageEntity(role = "assistant", content = "", conversationId = id, messageState = "STREAMING")
                row = assistant.copy(id = repository.insertChatMessage(assistant))
                val idOfResponse = row.id
                mutableActivity.update { it?.copy(messageId = idOfResponse) }
                val result = answer(question, history, entry, id, idOfResponse)
                val sourceJson = GroundingResult(sources = result.sources, fallbackLink = result.fallbackLink).json()
                repository.updateChatMessage(row.copy(content = result.text.ifBlank { "The model returned an empty response. Try again." },
                    modelName = result.model, groundingStatus = result.status, sourcesJson = sourceJson,
                    messageState = if (result.limited) "LENGTH_LIMIT" else "COMPLETE"))
            } catch (e: CancellationException) {
                val partial = mutableActivity.value?.text.orEmpty().trim()
                withContext(NonCancellable) { row?.let { repository.updateChatMessage(it.copy(
                    content = partial.ifBlank { "Response stopped." }, messageState = "STOPPED")) } }
                throw e
            } catch (error: Exception) {
                val message = when (error) {
                    is TaskFailure -> error.message ?: "The model could not answer."
                    else -> "The request could not complete. Try again or choose another downloaded model."
                }
                row?.let { repository.updateChatMessage(it.copy(content = message, messageState = "ERROR")) } ?: notice(message)
            } finally { mutableActivity.value = null }
        }
    }

    private suspend fun answer(question: String, history: List<ChatMessageEntity>, entry: ChatComposerState, conversationId: Long,
        responseId: Long): ChatOutput {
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
        if (attached is ChatAttachment.Image) return inference.image(question, attached, ::phase, ::delta)
        if (attached == null) (LocalCalculation.evaluate(question) ?: DeviceClock.answer(question))?.let { return ChatOutput(it) }
        val turns = history.filter { it.role in setOf("user", "assistant") && it.messageState in setOf("COMPLETE", "STOPPED", "LENGTH_LIMIT") }
            .map { ChatTurn(it.role, it.content) }
        val mode = if (attached != null) ChatMode.LOCAL else entry.mode
        val allowed = prefs.webAllowed.first()
        val route = research.route(question, history, mode, allowed)
        val diagnosticsEpoch = ResearchDiagnostics.generation()
        suspend fun web(value: AnswerRoute): ChatOutput = research.answer(value, mode, ::phase, report = { evidence, verdict ->
            withContext(Dispatchers.IO) {
                ResearchDiagnostics.record(getApplication(), conversationId, responseId, "", value, evidence, verdict,
                    failed = false, expectedGeneration = diagnosticsEpoch)
            }
        }) { researchedQuestion, sources ->
            inference.generate(researchedQuestion, turns, "", sources, null, mode == ChatMode.DEEP, ::phase) {}
        }
        if (route.path == AnswerPath.CLARIFICATION) return ChatOutput(route.clarification, status = "NEEDS_SUBJECT")
        if (route.path == AnswerPath.WEB_GROUNDED && route.researchAllowed) return web(route)
        if ((route.requiresLive || route.requiresVerification) && attached == null && !route.privacyBlocked && !route.researchAllowed) {
            return ChatOutput(if (mode == ChatMode.LOCAL) "This question needs current sources. Choose Auto or Web search to check them."
                else "Enable web search in Settings to check current sources.", status = "WEB_DISABLED")
        }
        val requestsFacts = question.trimEnd().endsWith('?') || Regex("(?i)^\\s*(?:who|what|when|where|why|which|how|is|are|does|did|can)\\b").containsMatchIn(question)
        val mayFollowUp = attached == null && route.researchAllowed && requestsFacts &&
            route.category !in setOf(RequestCategory.CREATIVE_WRITING, RequestCategory.CALCULATION)
        val local = inference.generate(question, turns, com.example.engine.ConversationContext.summarize(turns), emptyList(),
            attached as? ChatAttachment.Document, false, ::phase) { if (!mayFollowUp) delta(it) }
        if (mayFollowUp && AnswerRoutingPolicy.shouldResearchAfterLocalAnswer(route, local.text)) {
            val found = web(route.copy(path = AnswerPath.WEB_GROUNDED, reusedSources = emptyList()))
            if (found.status != "WEB_UNAVAILABLE" || local.text.isBlank()) return found
            return local.copy(text = local.text + "\n\nWeb sources did not resolve this question.", status = "LOCAL_UNVERIFIED",
                fallbackLink = found.fallbackLink)
        }
        return local.copy(text = if (attached == null) ChatAnswerPolicy.finishLocal(question, local.text) else local.text)
    }

    fun importHistory(uri: Uri) { viewModelScope.launch {
        try {
            val items = ConversationTransfer.read(getApplication(), uri)
            val count = repository.importConversations(items)
            notice(if (count == 0) "These conversations were already imported." else "Imported $count conversations.")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice("This file is not a supported Neuron chat export.") }
    } }

    fun importHistory(text: String) { viewModelScope.launch {
        try {
            val items = withContext(Dispatchers.Default) { ConversationTransfer.parse(text) }
            val count = repository.importConversations(items)
            notice(if (count == 0) "These conversations were already imported." else "Imported $count conversations.")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice("This text is not a supported Neuron chat export.") }
    } }
}
