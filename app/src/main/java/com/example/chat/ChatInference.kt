package com.example.chat

import com.example.data.AiCoreRepository
import com.example.engine.ChatAnswerPolicy
import com.example.engine.ChatResponseBudget
import com.example.engine.ChatTurn
import com.example.engine.ConversationContext
import com.example.engine.GenerationParams
import com.example.engine.ReasoningProfile
import com.example.grounding.EvidenceSource
import com.example.grounding.GroundingPolicy
import com.example.tasks.TaskFailure
import com.example.tasks.TaskType
import com.example.tasks.TaskRequest
import com.example.tasks.runMediaTask
import kotlinx.coroutines.flow.first

internal data class ChatOutput(val text: String, val model: String = "", val sources: List<EvidenceSource> = emptyList(),
    val status: String = "LOCAL", val limited: Boolean = false,
    val fallbackLink: com.example.grounding.ResearchLink? = null)

/** The application calls the same native engine and scheduler as its clients.
 * No Binder round trip, client policy or shared-app memory enters a private chat. */
internal class ChatInference(private val repository: AiCoreRepository, private val packageName: String) {
    suspend fun image(question: String, attachment: ChatAttachment.Image, phase: (String) -> Unit,
        delta: (String) -> Unit): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val type = TaskType.IMAGE_UNDERSTANDING
            val settings = repository.taskSettings[type]
            if (!settings.enabled) throw TaskFailure("DISABLED", "Enable image analysis in Models and intelligence.")
            val request = TaskRequest(type, question.take(1600), "", emptyList(), null, null, "image/png", null)
            val result = repository.runMediaTask(packageName, request, settings, attachment.bytes, { model ->
                phase("Loading ${model.name.substringBefore(" · ")}…")
            }, { state ->
                repository.clientRequests.phase(state)
                if (state == "PROCESSING") phase("Analysing your image…")
            }, delta)
            ChatOutput(result.text, result.modelName)
        }
    }

    suspend fun generate(question: String, history: List<ChatTurn>, summary: String, evidence: List<EvidenceSource>,
        document: ChatAttachment.Document?, deep: Boolean, phase: (String) -> Unit, delta: (String) -> Unit): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val settings = repository.taskSettings[TaskType.TEXT_GENERATION]
            if (!settings.enabled) throw TaskFailure("DISABLED", "Enable text generation in Models and intelligence.")
            val defaults = repository.preferencesRepository.generationPreferences.first()
            val (model, context) = repository.selectTaskTextModel(packageName, TaskType.TEXT_GENERATION, null, settings,
                defaults.contextSize.coerceIn(512, 4096)) { phase("Loading ${it.name.substringBefore(" · ")}…") }
            val grounded = evidence.isNotEmpty()
            val counter: (String) -> Int = repository.engine::contextTokenCount
            val system = ChatAnswerPolicy.system(question, grounded, context)
            val historySummary = if (grounded || context < 1024) "" else ConversationContext.summaryWithinBudget(summary, context, question)
            val memory = if (grounded || document != null || context < 1024 || !repository.preferencesRepository.memoryEnabled.first()) ""
                else repository.buildMemoryContextPrompt(question, minOf(650, context / 2))
            val extensions = listOf(historySummary, memory).filter(String::isNotBlank).joinToString("\n\n")
            val augmentedSystem = if (counter(system) + counter(extensions) + counter(question) < context / 2 && extensions.isNotBlank())
                "$system\n\n$extensions" else system
            val baseMaxTokens = if (grounded) {
                maxOf(if (deep) 1024 else 512, defaults.maxTokens)
            } else {
                if (deep) 768 else defaults.maxTokens.coerceAtLeast(384)
            }
            val output = ChatResponseBudget.initial(baseMaxTokens, context)
            val rawInputBudget = (context - 112 - output - counter(augmentedSystem)).coerceAtLeast(0)
            val groundedHistory = if (grounded && context >= 1024 && history.isNotEmpty()) {
                val safeTurns = ChatAnswerPolicy.history(history.takeLast(4), grounded = true)
                val evidenceReserve = (context * 45) / 100
                val historyBudget = (rawInputBudget - evidenceReserve).coerceAtLeast(0)
                if (historyBudget >= 96 && (rawInputBudget - evidenceReserve - counter(question)) >= 96) {
                    ConversationContext.history(
                        safeTurns, question, augmentedSystem, context, output + evidenceReserve, counter
                    ).takeIf { chosen ->
                        chosen.sumOf { counter(it.content) + 12 } <= historyBudget
                    }.orEmpty()
                } else emptyList()
            } else emptyList()
            val historyTokens = if (groundedHistory.isEmpty()) 0 else groundedHistory.sumOf { counter(it.content) + 12 }
            val inputBudget = (rawInputBudget - historyTokens).coerceAtLeast(0)
            val prepared = GroundingPolicy.prepareEvidence(question, evidence, minOf(9500, inputBudget * 5), inputBudget, counter)
            if (grounded && prepared.sources.isEmpty()) return@task ChatOutput("", model.name)
            val input = document?.prompt(question, inputBudget, counter) ?: prepared.prompt
            if (counter(input) > inputBudget) throw TaskFailure("CONTEXT", "This message is too long for the model. Shorten it or increase context in Advanced settings.")
            val contextTurns = if (grounded) groundedHistory else ConversationContext.history(history, input, augmentedSystem, context, output, counter)
            repository.clientRequests.phase("PROCESSING")
            phase(if (grounded) "Preparing your answer…" else "Writing your answer…")
            val settingsBackend = settings.backend.takeUnless { it == com.example.engine.ProcessingMode.AUTO }
            val text = repository.engine.generateTaskText(input, defaults.copy(contextSize = context, maxTokens = output,
                systemPrompt = augmentedSystem, history = contextTurns, autoContinue = !grounded,
                temperature = if (grounded) .15f else defaults.temperature, processingOverride = settingsBackend,
                reasoningProfile = if (deep) ReasoningProfile.DEEP else ReasoningProfile.BALANCED), delta)
            ChatOutput(text, model.name, prepared.sources, limited = repository.engine.telemetry.value.outputLimitReached)
        }
    }
}
