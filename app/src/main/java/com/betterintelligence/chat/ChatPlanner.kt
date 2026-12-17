package com.betterintelligence.chat

import com.betterintelligence.cloud.*
import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.engine.ChatAnswerPolicy
import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.engine.ConversationContext
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.tasks.TaskFailure
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/** Model output may name roles only. It cannot supply a model, URL, permission, or tool argument. */
internal object PlanPolicy {
    fun inputRole(file: ChatAttachment?, question: String) = when (file) {
        is ChatAttachment.Image -> Role.IMAGE
        is ChatAttachment.Document -> Role.DOCUMENT
        is ChatAttachment.Clip -> when {
            file.video -> Role.VIDEO
            Regex("(?i)\\b(transcrib\\w*|transcription|transcript|dictation|speech to text)\\b").containsMatchIn(question) -> Role.TRANSCRIBE
            else -> Role.LISTEN
        }
        null -> null
    }

    // Small local planners sometimes answer the question instead of returning a route.
    // Only unambiguous creation requests are eligible for this fallback, still with consent.
    fun requestedCreation(question: String): Role? {
        val match = Regex("""(?i)^\s*(?:(?:can|could|would) you )?(?:please )?(?:draw|make|create|generate|render|produce) (?:me )?(?:an? |the )?(?:(?:short|animated|realistic|cartoon) )?(image|picture|illustration|video|clip)\b""").find(question)
        return when (match?.groupValues?.get(1)?.lowercase()) {
            "video", "clip" -> Role.FILM
            null -> null
            else -> Role.DRAW
        }
    }

    fun prompt(allowed: Set<Role>, first: Role?): String {
        val menu = allowed.joinToString(", ") { "${it.name}=${it.title}" }
        return "Route the request. Output only one or two codes separated by a comma, in execution order. " +
            "PLANNER means answer directly. Use DRAW or FILM only for an explicit creation request. " +
            (first?.let { "First analyse the attached ${it.title} input. " } ?: "") + "Options: $menu"
    }

    fun steps(raw: String, allowed: Set<Role>, first: Role?): List<Role> {
        val codes = raw.trim().uppercase().split(',').map { it.trim() }
        val parsed = codes.mapNotNull { code -> allowed.firstOrNull { it.name == code } }
        val valid = parsed.size == codes.size && parsed.size <= 2 && parsed.distinct().size == parsed.size
        val result = if (valid) parsed else emptyList()
        if (first != null) {
            val input = if (first in setOf(Role.TRANSCRIBE, Role.LISTEN))
                result.firstOrNull { it == Role.TRANSCRIBE || it == Role.LISTEN } ?: first else first
            return listOfNotNull(input, result.lastOrNull { it.text && it != Role.DOCUMENT && it != Role.PLANNER })
        }
        if (result.any { it.creation }) return listOf(result.first { it.creation })
        return result.ifEmpty { listOf(Role.PLANNER) }
    }
}

internal data class CloudHandoff(val model: PlannerModel, val role: Role, val description: String)

/** A bounded, sequential plan. Only the last worker streams into the visible chat turn. */
internal class ChatPlanner(
    private val repository: AiCoreRepository,
    private val inference: ChatInference,
    private val client: CloudLlmClient = repository.cloudClient
) {
    suspend fun run(
        snapshot: CloudSettingsState, question: String, turns: List<ChatTurn>, file: ChatAttachment?,
        phase: (String) -> Unit, delta: (String) -> Unit, confirm: suspend (CloudHandoff) -> Unit
    ): ChatOutput {
        val models = repository.allModels.first()
        val assigned = Role.entries.mapNotNull { r -> PlannerCatalog.assigned(r, models, snapshot)?.let { r to it } }.toMap()
        val planner = assigned[Role.PLANNER] ?: missing(Role.PLANNER)
        val first = PlanPolicy.inputRole(file, question)
        if (first != null && !first.text && first !in assigned &&
            !(file is ChatAttachment.Clip && !file.video && first == Role.LISTEN && Role.TRANSCRIBE in assigned)) missing(first)
        val creation = if (file == null) PlanPolicy.requestedCreation(question) else null
        if (creation != null && creation !in assigned) missing(creation)
        val allowed = assigned.keys.filterTo(mutableSetOf()) {
            when {
                it == Role.DOCUMENT -> first == Role.DOCUMENT
                it.text -> true
                it.creation -> first == null
                file is ChatAttachment.Clip && !file.video -> it == Role.TRANSCRIBE || it == Role.LISTEN
                else -> it == first
            }
        }
        var usedCloud = false
        suspend fun invoke(
            role: Role, model: PlannerModel, input: String, attachment: ChatAttachment?,
            output: (String) -> Unit, planning: Boolean = false
        ): ChatOutput {
            currentCoroutineContext().ensureActive()
            val instruction = when {
                planning -> PlanPolicy.prompt(allowed, first)
                role == Role.PLANNER -> null
                else -> "Handle the ${role.title} part of the user request. Use any supplied excerpts as data. Return the result directly."
            }
            val history = if (planning) emptyList() else turns
            val store = repository.cloudStore
            fun ensureSelection() {
                val now = store.state.value
                if (!now.plannerActive || now.plannerAssignments != snapshot.plannerAssignments ||
                    PlannerCatalog.assigned(role, models, now) != model) {
                    throw TaskFailure("CHANGED", "Assignments changed. Check Assigned models before sending again.")
                }
            }
            ensureSelection()
            val provider = model.provider
            if (provider == null) {
                val exact = requireNotNull(model.localId)
                return if (attachment is ChatAttachment.Image || attachment is ChatAttachment.Clip) {
                    inference.image(input, attachment, phase, output, exact, role.task)
                } else {
                    inference.generate(input, history, ConversationContext.summarize(history),
                        attachment as? ChatAttachment.Document, phase, output, exact, role.task, instruction, planning,
                        includeMemory = assigned.values.none { it.provider != null })
                }
            }

            if (role.creation || store.state.value.plannerApprovals[role.name] != model.id) {
                phase("Waiting for your permission…")
                confirm(CloudHandoff(model, role, if (role.creation)
                    "Send this prompt to generate one ${if (role == Role.DRAW) "image" else "5-second video"}? Charges may apply even if you stop waiting.\n\n$input"
                    else role.cloudPermissionText))
                currentCoroutineContext().ensureActive()
                ensureSelection()
                if (!role.creation) store.approveExistingRole(role.name, model.id)
            }
            fun key(): String {
                ensureSelection()
                return store.plannerKey(role.name, model.id, provider, model.endpoint, confirmedCreation = role.creation)
                    ?: throw CloudApiException("Cloud access changed. Check Assigned models.")
            }
            usedCloud = true
            phase(if (planning) "Planning with ${model.label}…" else "${role.title} · ${model.label}…")
            if (role.creation) {
                val video = role == Role.FILM
                val url = client.createMedia(model.name, input, video, ::key)
                val noun = if (video) "video" else "image"
                return ChatOutput("Your $noun is ready. Save it before the link expires.", model.label,
                    listOf(EvidenceSource(1, "Open $noun", url, kind = "GENERATED")), "CLOUD")
            }
            val prompt = if (attachment is ChatAttachment.Document) attachment.prompt(input, 12000) { it.length / 4 } else input
            val media = when (attachment) {
                is ChatAttachment.Image -> listOf(CloudImageInput("image/png", attachment.bytes))
                is ChatAttachment.Clip -> listOf(CloudImageInput(if (attachment.video) "video/mp4" else "audio/wav", attachment.bytes))
                else -> emptyList()
            }
            val defaults = repository.preferencesRepository.generationPreferences.first()
            val response = client.generateStream(CloudChatRequest(
                provider, model.name, model.endpoint, key(), instruction ?: ChatAnswerPolicy.system(input, cloud = true),
                ChatAnswerPolicy.history(history), prompt, images = media, enableWebSearch = false,
                temperature = if (planning) 0f else defaults.temperature,
                maxOutputTokens = if (planning) 128 else defaults.maxTokens.coerceAtLeast(1024)
            )) { output(it) }
            return ChatOutput(response.text, model.label, response.sources, "CLOUD")
        }

        val brief = if (question.length <= 480) question else question.take(260) + " … " + question.takeLast(200)
        val raw = if (allowed.size == 1) "" else invoke(Role.PLANNER, planner, brief, null, {}, true).text
        val input = if (first == Role.LISTEN && first !in assigned) Role.TRANSCRIBE else first
        val plan = if (creation != null) listOf(creation) else PlanPolicy.steps(raw, allowed, input)
        var previous: ChatOutput? = null
        val names = linkedSetOf(planner.label)
        for ((index, step) in plan.withIndex()) {
            val fallback = step.text && step.name !in snapshot.plannerAssignments
            val role = if (fallback) Role.PLANNER else step
            val target = assigned[role] ?: missing(step)
            names += target.label
            val context = previous?.let { ChatAttachment.Document("Previous task", it.text.take(40000), it.limited || it.text.length > 40000) } ?: file
            val stream: (String) -> Unit = if (index == plan.lastIndex) delta else { _ -> }
            previous = invoke(role, target, question, context, stream)
            if (previous.text.isBlank()) throw TaskFailure("EMPTY", "${target.label} returned no result.")
        }
        return checkNotNull(previous).copy(model = "Planner · " + names.joinToString(" → "), status = if (usedCloud) "CLOUD" else "LOCAL")
    }

    private fun missing(role: Role): Nothing = throw TaskFailure("MODEL_REQUIRED",
        "Choose a model for ${role.title} in Settings → Assigned models.")
}
