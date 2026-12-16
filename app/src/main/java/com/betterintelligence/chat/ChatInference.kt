package com.betterintelligence.chat

import com.betterintelligence.data.AiCoreRepository
import com.betterintelligence.engine.ChatAnswerPolicy
import com.betterintelligence.engine.ChatResponseBudget
import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.engine.ConversationContext
import com.betterintelligence.engine.GenerationParams
import com.betterintelligence.engine.ProcessingMode
import com.betterintelligence.engine.ReasoningProfile
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.tasks.TaskFailure
import com.betterintelligence.tasks.TaskRequest
import com.betterintelligence.tasks.TaskType
import com.betterintelligence.tasks.runMediaTask
import kotlinx.coroutines.flow.first

internal data class ChatOutput(
    val text: String,
    val model: String = "",
    val sources: List<EvidenceSource> = emptyList(),
    val status: String = "LOCAL",
    val limited: Boolean = false
)

/** On-device chat inference helper using the local engine and installed weights. */
internal class ChatInference(
    private val repository: AiCoreRepository,
    private val packageName: String
) {
    suspend fun image(
        question: String,
        attachment: ChatAttachment,
        phase: (String) -> Unit,
        delta: (String) -> Unit,
        exactId: Long? = null,
        type: TaskType = TaskType.IMAGE_UNDERSTANDING
    ): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val settings = repository.taskSettings[type].let {
                if (exactId == null) it else it.copy(primaryId = exactId, auto = false)
            }
            if (!settings.enabled) {
                throw TaskFailure("DISABLED", "Enable ${type.label} in On-device defaults.")
            }
            val audio = attachment is ChatAttachment.Clip && !attachment.video
            val bytes = when {
                audio -> attachment.bytes
                attachment is ChatAttachment.Image -> attachment.bytes
                else -> throw TaskFailure("UNSUPPORTED", "Choose a supported image or WAV clip.")
            }
            val request = TaskRequest(type, question.take(1600), "", emptyList(), exactId, null, if (audio) "audio/wav" else "image/png", null)
            val result = repository.runMediaTask(
                packageName,
                request,
                settings,
                bytes,
                { model -> phase("Loading ${model.name.substringBefore(" · ")}…") },
                { state ->
                    repository.clientRequests.phase(state)
                    if (state == "PROCESSING") phase("${type.label}…")
                },
                delta, exactId
            )
            ChatOutput(result.text, result.modelName, status = "LOCAL")
        }
    }

    suspend fun generate(
        question: String,
        history: List<ChatTurn>,
        summary: String,
        document: ChatAttachment.Document?,
        phase: (String) -> Unit,
        delta: (String) -> Unit,
        exactId: Long? = null,
        type: TaskType = TaskType.TEXT_GENERATION,
        instruction: String? = null,
        planning: Boolean = false,
        includeMemory: Boolean = true
    ): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val settings = repository.taskSettings[type].let {
                if (exactId == null) it else it.copy(primaryId = exactId, auto = false)
            }
            if (!settings.enabled) {
                throw TaskFailure("DISABLED", "Enable ${type.label} in On-device defaults.")
            }
            val defaults = repository.preferencesRepository.generationPreferences.first()
            val (model, context) = repository.selectTaskTextModel(
                packageName,
                type,
                exactId,
                settings,
                defaults.contextSize.coerceIn(512, 4096), exactId
            ) { phase("Loading ${it.name.substringBefore(" · ")}…") }
            val counter: (String) -> Int = repository.engine::contextTokenCount
            val system = instruction ?: ChatAnswerPolicy.system(question, cloud = false, webSearch = false, contextSize = context)
            val historySummary = if (context < 1024) "" else ConversationContext.summaryWithinBudget(summary, context, question)
            val memory = if (!includeMemory || planning || document != null || context < 1024 || !repository.preferencesRepository.memoryEnabled.first()) ""
                else repository.buildMemoryContextPrompt(question, minOf(650, context / 2))
            val extensions = listOf(historySummary, memory).filter(String::isNotBlank).joinToString("\n\n")
            val augmentedSystem = if (counter(system) + counter(extensions) + counter(question) < context / 2 && extensions.isNotBlank()) {
                "$system\n\n$extensions"
            } else {
                system
            }
            val baseMaxTokens = defaults.maxTokens.coerceAtLeast(384)
            val output = if (planning) 32 else ChatResponseBudget.initial(baseMaxTokens, context)
            val inputBudget = (context - 112 - output - counter(augmentedSystem)).coerceAtLeast(0)
            val input = document?.prompt(question, inputBudget, counter) ?: question
            if (counter(input) > inputBudget) {
                throw TaskFailure("CONTEXT", "This message is too long for the model. Shorten it or increase context in Advanced settings.")
            }
            val contextTurns = ConversationContext.history(history, input, augmentedSystem, context, output, counter)
            repository.clientRequests.phase("PROCESSING")
            phase(if (planning) "Planning on-device…" else "Writing on-device…")
            val settingsBackend = settings.backend.takeUnless { it == ProcessingMode.AUTO }
            val text = repository.engine.generateTaskText(
                input,
                defaults.copy(
                    contextSize = context,
                    maxTokens = output,
                    systemPrompt = augmentedSystem,
                    history = contextTurns,
                    autoContinue = !planning,
                    temperature = if (planning) 0f else defaults.temperature,
                    processingOverride = settingsBackend,
                    reasoningProfile = ReasoningProfile.BALANCED
                ),
                delta
            )
            ChatOutput(
                text = text,
                model = model.name,
                status = "LOCAL",
                limited = repository.engine.telemetry.value.outputLimitReached
            )
        }
    }
}
