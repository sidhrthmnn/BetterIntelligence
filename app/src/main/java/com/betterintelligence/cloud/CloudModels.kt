package com.betterintelligence.cloud

import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.grounding.EvidenceSource

enum class CloudProviderId(
    val displayName: String,
    val shortName: String,
    val defaultBaseUrl: String,
    val apiKeyUrl: String,
    val keyPlaceholder: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val supportsNativeWebSearch: Boolean,
    val supportsVision: Boolean,
    val supportsFetchModels: Boolean,
    val requiresCustomUrl: Boolean = false,
    val retiredModels: Set<String> = emptySet()
) {
    OPENAI(
        displayName = "OpenAI",
        shortName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        apiKeyUrl = "https://platform.openai.com/api-keys",
        keyPlaceholder = "sk-...",
        defaultModel = "gpt-6.2-sol",
        presetModels = listOf("gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6-luna", "gpt-5"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("gpt-5-2025-08-07", "gpt-4-0314", "gpt-4-0613", "gpt-3.5-turbo")
    ),
    ANTHROPIC(
        displayName = "Anthropic (Claude)",
        shortName = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        apiKeyUrl = "https://console.anthropic.com/settings/keys",
        keyPlaceholder = "sk-ant-...",
        defaultModel = "claude-sonnet-5-5",
        presetModels = listOf(
            "claude-sonnet-5-5",
            "claude-opus-5-5",
            "claude-sonnet-4-6",
            "claude-opus-4-6",
            "claude-haiku-4-5"
        ),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf(
            "claude-3-5-sonnet-20241022",
            "claude-3-5-haiku-20241022",
            "claude-3-7-sonnet-20250219"
        )
    ),
    GEMINI(
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        apiKeyUrl = "https://aistudio.google.com/apikey",
        keyPlaceholder = "AIza...",
        defaultModel = "gemini-4-neon",
        presetModels = listOf(
            "gemini-4-neon",
            "gemini-4-carbon",
            "gemini-4-hydrogen",
            "gemini-4-argon",
            "gemini-3.8-flash"
        ),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("gemini-2.0-flash", "gemini-1.5-pro", "gemini-1.5-flash", "gemini-1.0-pro")
    ),
    XAI(
        displayName = "xAI (Grok)",
        shortName = "Grok",
        defaultBaseUrl = "https://api.x.ai/v1",
        apiKeyUrl = "https://console.x.ai",
        keyPlaceholder = "xai-...",
        defaultModel = "grok-4.7",
        presetModels = listOf("grok-4.7", "grok-4.6", "grok-4.3", "grok-4.20-0309-reasoning", "grok-build-0.1"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("grok-2-vision-1212", "grok-2-1212", "grok-beta")
    ),
    PERPLEXITY(
        displayName = "Perplexity",
        shortName = "Perplexity",
        defaultBaseUrl = "https://api.perplexity.ai",
        apiKeyUrl = "https://console.perplexity.ai",
        keyPlaceholder = "pplx-...",
        defaultModel = "sonar-pro",
        presetModels = listOf("sonar-pro", "sonar", "sonar-reasoning-pro", "sonar-deep-research"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = false
    ),
    MISTRAL(
        displayName = "Mistral AI",
        shortName = "Mistral",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        apiKeyUrl = "https://console.mistral.ai/api-keys",
        keyPlaceholder = "API key",
        defaultModel = "mistral-large-latest",
        presetModels = listOf("mistral-large-latest", "mistral-small-latest", "mistral-medium-latest", "codestral-latest"),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        shortName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        apiKeyUrl = "https://platform.deepseek.com/api_keys",
        keyPlaceholder = "sk-...",
        defaultModel = "deepseek-flash",
        presetModels = listOf("deepseek-flash", "deepseek-v4-pro"),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("deepseek-chat", "deepseek-reasoner")
    ),
    GROQ(
        displayName = "Groq",
        shortName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        apiKeyUrl = "https://console.groq.com/keys",
        keyPlaceholder = "gsk_...",
        defaultModel = "qwen/qwen3.8-27b",
        presetModels = listOf("qwen/qwen3.8-27b", "openai/gpt-oss-120b", "openai/gpt-oss-20b"),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("qwen-qwq-32b", "llama-3.1-8b-instant", "llama-3.3-70b-versatile")
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        apiKeyUrl = "https://openrouter.ai/keys",
        keyPlaceholder = "sk-or-...",
        defaultModel = "openai/gpt-6.2-sol",
        presetModels = listOf(
            "openai/gpt-6.2-sol",
            "anthropic/claude-sonnet-5-5",
            "google/gemini-4-neon",
            "x-ai/grok-4.7",
            "perplexity/sonar-pro",
            "deepseek/deepseek-flash"
        ),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true,
        retiredModels = setOf("deepseek/deepseek-chat-v3-0324")
    ),
    CUSTOM(
        displayName = "Custom OpenAI endpoint",
        shortName = "Custom",
        defaultBaseUrl = "",
        apiKeyUrl = "",
        keyPlaceholder = "API key / Bearer token",
        defaultModel = "",
        presetModels = emptyList(),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true,
        requiresCustomUrl = true
    );

    fun migrateModelId(modelId: String): String {
        val trimmed = modelId.trim()
        return if (trimmed in retiredModels) defaultModel else trimmed
    }

    companion object {
        fun fromName(name: String?): CloudProviderId? =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }
    }
}

sealed interface ActiveModelSelection {
    data object Local : ActiveModelSelection
    data class Cloud(val provider: CloudProviderId, val modelId: String) : ActiveModelSelection
}

data class ClientCloudAssignment(
    val packageName: String,
    val provider: CloudProviderId,
    val confirmedEndpoint: String
)

data class CloudProviderState(
    val provider: CloudProviderId,
    val hasApiKey: Boolean = false,
    val selectedModel: String = provider.defaultModel,
    val customBaseUrl: String = "",
    val fetchedModels: List<String> = emptyList(),
    val lastStatus: String = ""
) {
    val effectiveBaseUrl: String
        get() = customBaseUrl.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl

    val configured: Boolean
        get() = hasApiKey && selectedModel.isNotBlank() && (!provider.requiresCustomUrl || customBaseUrl.isNotBlank())

    val availableModels: List<String>
        get() = if (fetchedModels.isNotEmpty()) {
            (listOf(selectedModel).filter { it.isNotBlank() } + fetchedModels + provider.presetModels).distinct()
        } else {
            (listOf(selectedModel).filter { it.isNotBlank() } + provider.presetModels).distinct()
        }
}

data class CloudSettingsState(
    val activeSelection: ActiveModelSelection = ActiveModelSelection.Local,
    val providers: Map<CloudProviderId, CloudProviderState> =
        CloudProviderId.entries.associateWith { CloudProviderState(it) },
    val cloudWebSearchDefault: Boolean = false,
    val clientAssignments: Map<String, ClientCloudAssignment> = emptyMap(),
    val clientBackups: Map<String, ActiveModelSelection.Cloud> = emptyMap(),
    val plannerActive: Boolean = false,
    val plannerAssignments: Map<String, String> = emptyMap(),
    val creationModels: Set<String> = emptySet(),
    val plannerApprovals: Map<String, String> = emptyMap()
) {
    fun providerState(provider: CloudProviderId): CloudProviderState =
        providers[provider] ?: CloudProviderState(provider)

    fun activeCloudOrNull(): Pair<CloudProviderState, String>? {
        val cloud = activeSelection as? ActiveModelSelection.Cloud ?: return null
        val state = providerState(cloud.provider)
        val model = cloud.modelId.ifBlank { state.selectedModel }
        return if (state.hasApiKey && model.isNotBlank() && state.effectiveBaseUrl.isNotBlank()) {
            state.copy(selectedModel = model) to model
        } else {
            null
        }
    }

    fun backupCloudFor(packageName: String): Pair<CloudProviderState, String>? {
        val backup = clientBackups[packageName] ?: return null
        val state = providerState(backup.provider)
        if (!state.configured || assignedCloudFor(packageName) == (state to backup.modelId)) return null
        return state to backup.modelId
    }

    fun assignedCloudFor(packageName: String): Pair<CloudProviderState, String>? {
        val assignment = clientAssignments[packageName] ?: return null
        val state = providerState(assignment.provider)
        val model = state.selectedModel.trim()
        return if (state.hasApiKey && model.isNotBlank() &&
            state.effectiveBaseUrl.isNotBlank() &&
            state.effectiveBaseUrl == assignment.confirmedEndpoint
        ) {
            state to model
        } else {
            null
        }
    }

    fun isCloudActive(): Boolean = activeCloudOrNull() != null

    fun configuredProviders(): List<CloudProviderState> =
        CloudProviderId.entries.map { providerState(it) }.filter { it.configured }
}

internal data class CloudImageInput(
    val mimeType: String,
    val bytes: ByteArray
)

internal data class CloudChatRequest(
    val provider: CloudProviderId,
    val modelId: String,
    val baseUrl: String,
    val apiKey: String,
    val systemPrompt: String,
    val history: List<ChatTurn>,
    val userMessage: String,
    val images: List<CloudImageInput> = emptyList(),
    val enableWebSearch: Boolean = true,
    val temperature: Float = 0.6f,
    val maxOutputTokens: Int = 2048
)

internal data class CloudChatResponse(
    val text: String,
    val modelId: String,
    val provider: CloudProviderId,
    val sources: List<EvidenceSource> = emptyList(),
    val usedWebSearch: Boolean = false
)
