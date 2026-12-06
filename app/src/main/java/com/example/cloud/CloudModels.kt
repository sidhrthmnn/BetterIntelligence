package com.example.cloud

import com.example.engine.ChatTurn
import com.example.grounding.EvidenceSource

enum class CloudProviderId(
    val displayName: String,
    val shortName: String,
    val defaultBaseUrl: String,
    val keyPlaceholder: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val supportsNativeWebSearch: Boolean,
    val supportsVision: Boolean,
    val supportsFetchModels: Boolean,
    val requiresCustomUrl: Boolean = false
) {
    OPENAI(
        displayName = "OpenAI",
        shortName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        keyPlaceholder = "sk-...",
        defaultModel = "gpt-4.1",
        presetModels = listOf("gpt-4.1", "gpt-4.1-mini", "gpt-4o", "o3", "o4-mini"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true
    ),
    ANTHROPIC(
        displayName = "Anthropic (Claude)",
        shortName = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        keyPlaceholder = "sk-ant-...",
        defaultModel = "claude-sonnet-4-20250514",
        presetModels = listOf(
            "claude-sonnet-4-20250514",
            "claude-opus-4-20250514",
            "claude-3-7-sonnet-20250219",
            "claude-3-5-haiku-20241022"
        ),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true
    ),
    GEMINI(
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        keyPlaceholder = "AIza...",
        defaultModel = "gemini-2.5-flash",
        presetModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true
    ),
    XAI(
        displayName = "xAI (Grok)",
        shortName = "Grok",
        defaultBaseUrl = "https://api.x.ai/v1",
        keyPlaceholder = "xai-...",
        defaultModel = "grok-3-mini",
        presetModels = listOf("grok-3", "grok-3-mini", "grok-2-vision-1212"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true
    ),
    PERPLEXITY(
        displayName = "Perplexity",
        shortName = "Perplexity",
        defaultBaseUrl = "https://api.perplexity.ai",
        keyPlaceholder = "pplx-...",
        defaultModel = "sonar",
        presetModels = listOf("sonar", "sonar-pro", "sonar-reasoning-pro", "sonar-deep-research"),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = false
    ),
    MISTRAL(
        displayName = "Mistral AI",
        shortName = "Mistral",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        keyPlaceholder = "API key",
        defaultModel = "mistral-large-latest",
        presetModels = listOf("mistral-large-latest", "mistral-medium-latest", "mistral-small-latest", "codestral-latest"),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        shortName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        keyPlaceholder = "sk-...",
        defaultModel = "deepseek-chat",
        presetModels = listOf("deepseek-chat", "deepseek-reasoner"),
        supportsNativeWebSearch = false,
        supportsVision = false,
        supportsFetchModels = true
    ),
    GROQ(
        displayName = "Groq",
        shortName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        keyPlaceholder = "gsk_...",
        defaultModel = "llama-3.3-70b-versatile",
        presetModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen-qwq-32b"),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        keyPlaceholder = "sk-or-...",
        defaultModel = "openai/gpt-4.1-mini",
        presetModels = listOf(
            "openai/gpt-4.1-mini",
            "anthropic/claude-sonnet-4",
            "google/gemini-2.5-flash",
            "perplexity/sonar-pro",
            "deepseek/deepseek-chat-v3-0324"
        ),
        supportsNativeWebSearch = true,
        supportsVision = true,
        supportsFetchModels = true
    ),
    CUSTOM(
        displayName = "Custom OpenAI endpoint",
        shortName = "Custom",
        defaultBaseUrl = "",
        keyPlaceholder = "API key / Bearer token",
        defaultModel = "",
        presetModels = emptyList(),
        supportsNativeWebSearch = false,
        supportsVision = true,
        supportsFetchModels = true,
        requiresCustomUrl = true
    );

    companion object {
        fun fromName(name: String?): CloudProviderId? =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }
    }
}

sealed interface ActiveModelSelection {
    data object Local : ActiveModelSelection
    data class Cloud(val provider: CloudProviderId, val modelId: String) : ActiveModelSelection
}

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
        get() = (listOf(selectedModel).filter { it.isNotBlank() } + provider.presetModels + fetchedModels).distinct()
}

data class CloudSettingsState(
    val activeSelection: ActiveModelSelection = ActiveModelSelection.Local,
    val providers: Map<CloudProviderId, CloudProviderState> =
        CloudProviderId.entries.associateWith { CloudProviderState(it) },
    val cloudWebSearchDefault: Boolean = false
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
