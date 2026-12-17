package com.betterintelligence.chat

import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.cloud.CloudSettingsState
import com.betterintelligence.data.ModelEntity
import com.betterintelligence.tasks.TaskModels
import com.betterintelligence.tasks.TaskType

/** Chat-only roles, independent of permissions and the public task API. */
internal enum class Role(val title: String, val section: String, val task: TaskType = TaskType.TEXT_GENERATION) {
    PLANNER("Planner", "Coordinator"),
    WRITE("Writing", "Text"),
    POLISH("Proofreading", "Text", TaskType.TEXT_POLISH),
    CODE("Coding", "Text"),
    TRANSLATE("Translation", "Text"),
    SUMMARY("Summaries", "Text"),
    DOCUMENT("Document analysis", "Text"),
    IMAGE("Image understanding", "Images", TaskType.IMAGE_UNDERSTANDING),
    DRAW("Image creation", "Images", TaskType.IMAGE_GENERATION),
    VIDEO("Video understanding", "Video", TaskType.VIDEO_UNDERSTANDING),
    FILM("Video creation", "Video", TaskType.VIDEO_GENERATION),
    TRANSCRIBE("Transcription", "Audio", TaskType.AUDIO_TRANSCRIPTION),
    LISTEN("Audio understanding", "Audio", TaskType.AUDIO_UNDERSTANDING);

    val creation get() = this == DRAW || this == FILM
    val cloudPermissionText get() = if (creation) {
        "Allow Planner to send prompts to this model for $title. You’ll still confirm each paid job. " +
        "Remove or change this assignment in Settings → Assigned models to stop access."
    } else
        "When you use Planner, this model can receive your requests, recent chat history, relevant attachments " +
        "and earlier task results for $title without asking again. Provider charges may apply. " +
        "Remove or change this assignment in Settings → Assigned models to stop access."

    val text get() = task in TaskModels.text
    val suggestion get() = when {
        creation -> "Connect Grok and check your account for Grok Imagine ${if (this == DRAW) "Image" else "Video"}."
        this == VIDEO -> "Connect Gemini with a video-capable model such as Gemini 2.5 Flash."
        !text -> "Try BI One 1.1 E2B on this phone or connect Gemini 2.5 Flash."
        else -> "Download BI One or connect a cloud chat model."
    }
}

internal data class PlannerModel(
    val id: String, val name: String, val localId: Long? = null,
    val provider: CloudProviderId? = null, val endpoint: String = ""
) {
    val label get() = provider?.let { "${it.shortName} · $name" } ?: name.substringBefore(" · ")
}

internal object PlannerCatalog {
    // Never infer modality from a provider flag alone. Unknown chat endpoints are text-only.
    fun supports(provider: CloudProviderId, model: String, role: Role): Boolean {
        val id = model.lowercase()
        if (id.isBlank() || id in provider.retiredModels) return false
        if (role.creation) {
            val kind = if (role == Role.DRAW) "image" else "video"
            return provider == CloudProviderId.XAI && Regex("grok-imagine-$kind(-[a-z0-9.]+)*").matches(id)
        }
        if (listOf("embed", "whisper", "tts", "moderation", "rerank", "transcribe", "realtime", "gpt-image",
                "imagine", "image-generation", "dall-e", "veo-", "sora-", "guard", "imagen-", "audio-preview",
                "-image", "ocr-", "robotics").any { it in id }) return false
        if (role.text) return !Regex("(^|[/_-])(audio|video|image|music|voice|speech|asr|stt|flux|moderator|recraft|clip)([/_.-]|$)").containsMatchIn(id)
        val gemini = Regex("gemini-(2[.]5|3|4)([.][0-9]+)?-(flash|pro|neon|carbon|hydrogen|argon)(-.*)?").matches(id)
        if (role != Role.IMAGE) return provider == CloudProviderId.GEMINI && gemini
        if (!provider.supportsVision) return false
        if (provider == CloudProviderId.OPENROUTER) {
            val family = when (id.substringBefore('/')) {
                "openai" -> CloudProviderId.OPENAI
                "anthropic" -> CloudProviderId.ANTHROPIC
                "google" -> CloudProviderId.GEMINI
                "x-ai" -> CloudProviderId.XAI
                else -> return false
            }
            return supports(family, id.substringAfter('/').substringBefore(':'), role)
        }
        return when (provider) {
            CloudProviderId.GEMINI -> gemini
            CloudProviderId.OPENAI -> Regex("gpt-(4o|4[.]1|5|6)([-.].*)?").matches(id)
            CloudProviderId.ANTHROPIC -> id.startsWith("claude-") && listOf("sonnet", "opus", "haiku").any { it in id }
            CloudProviderId.XAI -> id.startsWith("grok-4") || "vision" in id
            CloudProviderId.MISTRAL -> id.startsWith("pixtral") || id.startsWith("mistral-small-3.2")
            CloudProviderId.GROQ -> "llama-4-scout" in id || "llama-4-maverick" in id
            else -> false
        }
    }

    fun choices(role: Role, models: List<ModelEntity>, cloud: CloudSettingsState): List<PlannerModel> = buildList {
        models.filter { it.isInstalled && role.task in TaskModels.capabilities(it) }.forEach {
            add(PlannerModel("local:${it.id}:${it.sha256Checksum}:${it.filename}", it.name, it.id))
        }
        cloud.configuredProviders().forEach { state ->
            val p = state.provider
            // The model picker offers presets, but a preset alone is not an owned model.
            val ids = if (role.creation) cloud.creationModels else listOf(state.selectedModel) + state.fetchedModels
            ids.distinct().filter { supports(p, it, role) }.forEach { model ->
                val endpoint = state.effectiveBaseUrl
                if (role.text || endpoint == p.defaultBaseUrl) {
                    add(PlannerModel("${p.name}:${endpoint.length}:$endpoint:$model", model, provider = p, endpoint = endpoint))
                }
            }
        }
    }

    fun assigned(role: Role, models: List<ModelEntity>, cloud: CloudSettingsState): PlannerModel? {
        val id = cloud.plannerAssignments[role.name] ?: return null
        return choices(role, models, cloud).firstOrNull { it.id == id }
    }
}
