package com.betterintelligence.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class BackendMeasurement(
    val backend: ProcessingMode, val layers: Int, val threads: Int,
    val tokensPerSecond: Float, val firstTokenMs: Long, val memoryMb: Float,
    val initializationMs: Long, val thermalBefore: Int, val thermalAfter: Int,
    val batteryDeltaC: Float, val stable: Boolean = true
) {
    // Short interactive requests, capping amortized init cost so one-time GPU shader compile does not lock out faster GPU decode.
    // Energy is deliberately absent: Android has no portable GPU/NPU energy meter.
    fun score(): Double = firstTokenMs + 16_000.0 / tokensPerSecond.coerceAtLeast(0.01f) + initializationMs.coerceAtMost(10_000L) / 20.0 +
        memoryMb * 0.05 + (thermalAfter - thermalBefore).coerceAtLeast(0) * 1000 + batteryDeltaC.coerceAtLeast(0f) * 100
}

/** Bounded persistent cache. Keys include firmware, model identity/quantisation,
 * pinned runtime, context, threads and GPU layers. No manufacturer preference.
 */
class SmartBackendSelector(context: Context? = null, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        // Several facades may be constructed in one process. A live attempt is
        // not a crashed previous launch simply because another facade is created.
        private val processToken = java.util.UUID.randomUUID().toString()
        const val RUNTIME = "llama-0.8.0-opencl-vulkan-policy-6"
        const val LITERT_RUNTIME = "litertlm-0.20.0-policy-8-f32-sd-off-numeric-probes"
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
        const val FAILURE_COOLDOWN_MS = 24L * 60 * 60 * 1000
        fun key(vararg parts: Any): String = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("|").toByteArray())
            .joinToString("") { "%02x".format(it) }
        fun choose(measurements: List<BackendMeasurement>): BackendMeasurement? {
            val stable = measurements.filter { it.stable && it.tokensPerSecond > 0 && it.thermalAfter < 3 }
            val cpu = stable.firstOrNull { it.backend == ProcessingMode.CPU }
            val best = stable.minByOrNull { it.score() } ?: return null
            return if (cpu != null && best.backend != ProcessingMode.CPU && best.score() > cpu.score() * 0.9) cpu else best
        }
    }
    private val prefs = context?.getSharedPreferences("backend_decisions", Context.MODE_PRIVATE)
    private val crashSignature = key(android.os.Build.FINGERPRINT.orEmpty(), RUNTIME, LITERT_RUNTIME, QualcommNpuSupport.RUNTIME)
    private val cache = runCatching { JSONObject(prefs?.getString("cache", "{}") ?: "{}") }.getOrDefault(JSONObject())
    private val failures = runCatching { JSONObject(prefs?.getString("failures", "{}") ?: "{}") }.getOrDefault(JSONObject())
    init {
        // A process dying in GPU load/decode leaves this marker. Avoid a crash loop.
        if (prefs?.getString("pending_process", null) != processToken)
            prefs?.getString("pending", null)?.let {
                failed(it, "Previous ${prefs.getString("pending_backend", "GPU")} attempt did not finish")
                // A native crash can recur with a different layer/context key.
                // Quarantine automatic accelerators across configurations, while
                // retaining CPU. Firmware/runtime changes or explicit reset clear it.
                prefs.edit().putLong("crash_time", now()).putString("crash_signature", crashSignature).commit()
            }
    }
    fun cached(key: String, gpuAvailable: Boolean, availableMb: Long? = null, npuAvailable: Boolean = false): BackendMeasurement? = runCatching {
        val j = cache.optJSONObject(key) ?: return null
        if (now() - j.getLong("saved") !in 0..MAX_AGE_MS) return null
        val mode = ProcessingMode.valueOf(j.getString("backend"))
        if (mode == ProcessingMode.CPU && minimumAvailableMb(key) > 0 && availableMb != null &&
            availableMb >= minimumAvailableMb(key) && !blocked(key, availableMb)) return null
        if (mode == ProcessingMode.GPU && (!gpuAvailable || blocked(key))) return null
        if (mode == ProcessingMode.NPU && (!npuAvailable || blocked(key) || !hasValidatedNpu(key))) return null
        BackendMeasurement(mode, j.getInt("layers"), j.getInt("threads"), j.getDouble("tps").toFloat(), j.getLong("ttft"),
            j.getDouble("memory").toFloat(), j.getLong("init"), 0, 0, 0f)
    }.getOrNull()
    fun save(key: String, result: BackendMeasurement, samples: List<BackendMeasurement>) {
        if (samples.any { it.backend in setOf(ProcessingMode.GPU, ProcessingMode.NPU) && it.stable }) failures.remove(key)
        if (cache.length() >= 32 && !cache.has(key)) cache.remove(cache.keys().asSequence().minByOrNull { cache.optJSONObject(it)?.optLong("saved") ?: 0 } ?: "")
        cache.put(key, encode(result).put("saved", now()).put("measurements", JSONArray(samples.map { encode(it) })))
        prefs?.edit()?.putString("cache", cache.toString())?.putString("failures", failures.toString())?.apply()
    }
    fun hasValidatedGpu(key: String): Boolean {
        return hasValidated(key, ProcessingMode.GPU)
    }
    fun hasValidatedNpu(key: String): Boolean = hasValidated(key, ProcessingMode.NPU)
    private fun hasValidated(key: String, backend: ProcessingMode): Boolean {
        val saved = cache.optJSONObject(key) ?: return false
        if (blocked(key) || now() - saved.optLong("saved") !in 0..MAX_AGE_MS) return false
        val samples = saved.optJSONArray("measurements") ?: return false
        return (0 until samples.length()).any { index -> samples.optJSONObject(index)?.let {
            it.optString("backend") == backend.name && it.optBoolean("stable") && it.optDouble("tps") > 0 && it.optInt("thermalAfter") < 3
        } == true }
    }
    private fun encode(m: BackendMeasurement) = JSONObject().put("backend", m.backend.name).put("layers", m.layers).put("threads", m.threads)
        .put("tps", m.tokensPerSecond.toDouble()).put("ttft", m.firstTokenMs).put("memory", m.memoryMb.toDouble())
        .put("init", m.initializationMs).put("thermalBefore", m.thermalBefore).put("thermalAfter", m.thermalAfter)
        .put("batteryDeltaC", m.batteryDeltaC.toDouble()).put("stable", m.stable)
    fun minimumAvailableMb(key: String): Long = failures.optJSONObject(key)?.takeIf { now() - it.optLong("time") in 0..MAX_AGE_MS }?.optLong("minimumAvailableMb") ?: 0
    private fun crashQuarantined() = prefs?.getString("crash_signature", null) == crashSignature &&
        now() - (prefs?.getLong("crash_time", 0) ?: 0) in 0..FAILURE_COOLDOWN_MS
    fun blocked(key: String, availableMb: Long? = null): Boolean = crashQuarantined() || (failures.optJSONObject(key)?.let {
        val minimum = minimumAvailableMb(key)
        (minimum > 0 && (availableMb == null || availableMb < minimum)) || now() - it.optLong("time") in 0..it.optLong("cooldown", FAILURE_COOLDOWN_MS)
    } ?: false)
    fun failureReason(key: String): String = failures.optJSONObject(key)?.optString("reason") ?: if (crashQuarantined())
        "A previous native accelerator attempt did not finish; automatic retries are paused" else ""
    fun beginGpuAttempt(key: String) { prefs?.edit()?.putString("pending", key)?.putString("pending_backend", "GPU")?.putString("pending_process", processToken)?.commit() }
    fun endGpuAttempt() { prefs?.edit()?.remove("pending")?.remove("pending_backend")?.remove("pending_process")?.commit() }
    fun beginNpuAttempt(key: String) { prefs?.edit()?.putString("pending", key)?.putString("pending_backend", "NPU")?.putString("pending_process", processToken)?.commit() }
    fun failed(key: String, reason: String, minimumAvailableMb: Long = 0) {
        if (failures.length() >= 32 && !failures.has(key)) failures.remove(failures.keys().next())
        // Resource pressure is transient; don't blacklist a healthy driver for a full day.
        val resourceFailure = minimumAvailableMb > 0 || listOf("memory", "thermal", "out of resources", "oom").any { it in reason.lowercase() }
        failures.put(key, JSONObject().put("time", now()).put("reason", reason)
            .put("minimumAvailableMb", minimumAvailableMb)
            .put("resource", resourceFailure)
            .put("cooldown", if (resourceFailure) 5L * 60 * 1000 else FAILURE_COOLDOWN_MS))
        // Pressure does not invalidate a previously correct GPU measurement.
        // Driver/correctness failures do; they must pass validation again.
        if (!resourceFailure) cache.remove(key)
        prefs?.edit()?.putString("cache", cache.toString())?.putString("failures", failures.toString())?.remove("pending")?.remove("pending_backend")?.remove("pending_process")?.commit()
    }
    fun reconsiderResources(key: String, availableMb: Long, thermal: Int, lowMemory: Boolean): Boolean {
        val failure = failures.optJSONObject(key) ?: return false
        if (!failure.optBoolean("resource") || lowMemory || thermal >= 2 ||
            now() - failure.optLong("time") < 30_000 || availableMb < maxOf(768, failure.optLong("minimumAvailableMb"))) return false
        failures.remove(key)
        prefs?.edit()?.putString("failures", failures.toString())?.apply()
        return true
    }
    fun reset() {
        cache.keys().asSequence().toList().forEach { cache.remove(it) }
        failures.keys().asSequence().toList().forEach { failures.remove(it) }
        prefs?.edit()?.clear()?.commit()
    }
}
