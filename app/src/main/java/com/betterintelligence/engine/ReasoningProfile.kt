package com.betterintelligence.engine

/** Single-model reasoning budget and thinking-mode profiles (Section 18). */
enum class ReasoningProfile(val label: String, val summary: String) {
    FAST("Fast", "Low-latency replies for simple tasks, editing, and predictions"),
    BALANCED("Balanced", "General intelligence, summarization, and everyday reasoning"),
    DEEP("Deep", "Step-by-step thinking for coding, math, and evidence analysis");

    fun applyTo(params: GenerationParams): GenerationParams = when (this) {
        FAST -> params.copy(
            reasoningProfile = FAST,
            enableThinking = false,
            maxTokens = minOf(params.maxTokens, 256),
            temperature = 0.3f
        )
        BALANCED -> params.copy(
            reasoningProfile = BALANCED,
            enableThinking = false
        )
        DEEP -> params.copy(
            reasoningProfile = DEEP,
            enableThinking = true,
            maxTokens = maxOf(params.maxTokens, 1024).coerceAtMost(1024),
            temperature = 0.6f
        )
    }
}
