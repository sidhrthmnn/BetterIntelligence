package com.example.chat

import com.example.data.AiCoreRepository
import com.example.engine.ChatAnswerPolicy
import com.example.engine.ChatResponseBudget
import com.example.engine.ChatTurn
import com.example.engine.ConversationContext
import com.example.engine.GenerationParams
import com.example.engine.ProcessingMode
import com.example.engine.ReasoningProfile
import com.example.grounding.EvidenceSource
import com.example.tasks.TaskFailure
import com.example.tasks.TaskRequest
import com.example.tasks.TaskType
import com.example.tasks.runMediaTask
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
        attachment: ChatAttachment.Image,
        phase: (String) -> Unit,
        delta: (String) -> Unit
    ): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val type = TaskType.IMAGE_UNDERSTANDING
            val settings = repository.taskSettings[type]
            if (!settings.enabled) {
                throw TaskFailure("DISABLED", "Enable image analysis in Models and intelligence.")
            }
            val request = TaskRequest(type, question.take(1600), "", emptyList(), null, null, "image/png", null)
            val result = repository.runMediaTask(
                packageName,
                request,
                settings,
                attachment.bytes,
                { model -> phase("Loading ${model.name.substringBefore(" · ")}…") },
                { state ->
                    repository.clientRequests.phase(state)
                    if (state == "PROCESSING") phase("Analysing your image…")
                },
                delta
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
        delta: (String) -> Unit
    ): ChatOutput {
        phase("Waiting for the model…")
        return repository.clientRequests.task(packageName) {
            val settings = repository.taskSettings[TaskType.TEXT_GENERATION]
            if (!settings.enabled) {
                throw TaskFailure("DISABLED", "Enable text generation in Models and intelligence.")
            }
            val defaults = repository.preferencesRepository.generationPreferences.first()
            val (model, context) = repository.selectTaskTextModel(
                packageName,
                TaskType.TEXT_GENERATION,
                null,
                settings,
                defaults.contextSize.coerceIn(512, 4096)
            ) { phase("Loading ${it.name.substringBefore(" · ")}…") }
            val counter: (String) -> Int = repository.engine::contextTokenCount
            val system = ChatAnswerPolicy.system(question, cloud = false, webSearch = false, contextSize = context)
            val historySummary = if (context < 1024) "" else ConversationContext.summaryWithinBudget(summary, context, question)
            val memory = if (document != null || context < 1024 || !repository.preferencesRepository.memoryEnabled.first()) ""
                else repository.buildMemoryContextPrompt(question, minOf(650, context / 2))
            val extensions = listOf(historySummary, memory).filter(String::isNotBlank).joinToString("\n\n")
            val augmentedSystem = if (counter(system) + counter(extensions) + counter(question) < context / 2 && extensions.isNotBlank()) {
                "$system\n\n$extensions"
            } else {
                system
            }
            val baseMaxTokens = defaults.maxTokens.coerceAtLeast(384)
            val output = ChatResponseBudget.initial(baseMaxTokens, context)
            val inputBudget = (context - 112 - output - counter(augmentedSystem)).coerceAtLeast(0)
            val input = document?.prompt(question, inputBudget, counter) ?: question
            if (counter(input) > inputBudget) {
                throw TaskFailure("CONTEXT", "This message is too long for the model. Shorten it or increase context in Advanced settings.")
            }
            val contextTurns = ConversationContext.history(history, input, augmentedSystem, context, output, counter)
            repository.clientRequests.phase("PROCESSING")
            phase("Writing on-device…")
            val settingsBackend = settings.backend.takeUnless { it == ProcessingMode.AUTO }
            val text = repository.engine.generateTaskText(
                input,
                defaults.copy(
                    contextSize = context,
                    maxTokens = output,
                    systemPrompt = augmentedSystem,
                    history = contextTurns,
                    autoContinue = true,
                    temperature = defaults.temperature,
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
