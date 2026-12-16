package com.betterintelligence.engine

import androidx.annotation.Keep
import kotlinx.coroutines.Job

@Keep
class NativeObserver(private val job: Job?, private val resources: () -> Int = { 1 },
    private val performance: (Double, Double, Int, Int) -> Unit = { _, _, _, _ -> },
    private val autoContinue: Boolean = false,
    private val outputLimit: (Boolean, Int) -> Unit = { _, _ -> },
    private val memoryPlan: (Int, Boolean) -> Unit = { _, _ -> },
    private val update: (ByteArray, Int, Int) -> Unit) {
    constructor(job: Job?, resources: () -> Int, performance: (Double, Double, Int, Int) -> Unit,
        update: (ByteArray, Int, Int) -> Unit) : this(job, resources, performance, false, { _, _ -> }, { _, _ -> }, update)
    @Keep fun isCancelled(): Boolean = job?.isActive == false
    @Keep fun onText(text: ByteArray, promptTokens: Int, completionTokens: Int) = update(text, promptTokens, completionTokens)
    @Keep fun resourceThreads(): Int = resources()
    @Keep fun onPerformance(promptMs: Double, decodeMs: Double, promptTokens: Int, decodedTokens: Int) = performance(promptMs, decodeMs, promptTokens, decodedTokens)
    @Keep fun allowResponseExpansion(): Boolean = autoContinue
    @Keep fun onOutputLimit(reached: Boolean, limit: Int) = outputLimit(reached, limit)
    @Keep fun onMemoryPlan(batch: Int, quantizedKeys: Boolean) = memoryPlan(batch, quantizedKeys)
}

@Keep
internal object NativeGguf {
    private val loadError = try { System.loadLibrary("better_gguf"); null } catch (e: LinkageError) { e }
    fun ensureAvailable() { check(loadError == null) { "GGUF runtime requires an arm64-v8a or x86_64 device: $loadError" } }
    external fun runtimeInfo(allowGpuProbe: Boolean): ByteArray
    external fun prepare(path: ByteArray, gpuLayers: Int, threads: Int, contextSize: Int): Int
    external fun rankPassages(file: ByteArray, texts: Array<ByteArray>): FloatArray?
    external fun embedText(file: ByteArray, texts: Array<ByteArray>): FloatArray?
    external fun release()
    external fun countTokens(text: ByteArray): Int
    fun generate(prompt: ByteArray, systemPrompt: ByteArray, observer: NativeObserver, maxTokens: Int, threads: Int,
                 contextSize: Int, temperature: Float, topP: Float, topK: Int, timeoutMs: Int,
                 historyRoles: Array<ByteArray>, historyContents: Array<ByteArray>): ByteArray =
        generateWithThinking(prompt, systemPrompt, observer, maxTokens, threads, contextSize, temperature,
            topP, topK, timeoutMs, historyRoles, historyContents, false, 128, false)
    external fun generateWithThinking(prompt: ByteArray, systemPrompt: ByteArray, observer: NativeObserver, maxTokens: Int, threads: Int,
                                      contextSize: Int, temperature: Float, topP: Float, topK: Int, timeoutMs: Int,
                                      historyRoles: Array<ByteArray>, historyContents: Array<ByteArray>, enableThinking: Boolean,
                                      promptBatch: Int, quantizedKeys: Boolean): ByteArray
}

/** Injectable boundary for testing failure recovery without pretending to execute hardware. */
internal interface GgufRuntime {
    fun countTokens(text: String): Int? = null
    fun info(allowGpuProbe: Boolean): String
    fun prepare(file: java.io.File, layers: Int, threads: Int, context: Int): Int
    fun release()
    fun generate(prompt: String, system: String, observer: NativeObserver, params: GenerationParams, timeoutMs: Int): String
}

internal object JniGgufRuntime : GgufRuntime {
    override fun countTokens(text: String): Int = NativeGguf.countTokens(text.toByteArray(Charsets.UTF_8))
    override fun info(allowGpuProbe: Boolean): String { NativeGguf.ensureAvailable(); return NativeGguf.runtimeInfo(allowGpuProbe).toString(Charsets.UTF_8) }
    override fun prepare(file: java.io.File, layers: Int, threads: Int, context: Int): Int {
        NativeGguf.ensureAvailable()
        return NativeGguf.prepare(file.absolutePath.toByteArray(Charsets.UTF_8), layers, threads, context)
    }
    override fun release() = NativeGguf.release()
    override fun generate(prompt: String, system: String, observer: NativeObserver, params: GenerationParams, timeoutMs: Int): String =
        NativeGguf.generateWithThinking(prompt.toByteArray(Charsets.UTF_8), system.toByteArray(Charsets.UTF_8), observer,
            params.maxTokens.coerceIn(1, 1024), params.threads.coerceIn(1, 8), params.contextSize.coerceIn(512, 4096),
            params.temperature.coerceIn(0f, 2f), params.topP.coerceIn(0.1f, 1f), params.topK.coerceIn(1, 100), timeoutMs,
            params.history.map { it.role.toByteArray(Charsets.UTF_8) }.toTypedArray(),
            params.history.map { it.content.toByteArray(Charsets.UTF_8) }.toTypedArray(),
            params.enableThinking, params.batchSize.coerceIn(16, 128), params.quantizedKeys).toString(Charsets.UTF_8)
}
