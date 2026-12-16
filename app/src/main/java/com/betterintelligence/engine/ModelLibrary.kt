package com.betterintelligence.engine

import android.content.Context
import com.betterintelligence.data.ModelEntity
import org.json.JSONArray
import org.json.JSONObject

data class BiModelMetadata(
    val developer: String,
    val version: String,
    val releaseStatus: String,
    val supportedEngines: List<String>,
    val benchmarkSummary: String,
    val reasoningProfiles: List<String>,
    val isBiModel: Boolean,
    val isPrimaryModel: Boolean = false
)

object ModelLibrary {
    private val shapes = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()
    private val textWeights = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val identityShapes = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()
    private val identityWeights = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val fixedContexts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val runtimeContexts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val gpuMemoryFloors = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val runtimeMemoryFloors = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val categories = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val manualModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val featuredModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val biMetadata = java.util.concurrent.ConcurrentHashMap<String, BiModelMetadata>()
    private val primaryModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun isBiModel(model: ModelEntity): Boolean =
        model.sha256Checksum?.let { biMetadata[it]?.isBiModel == true } == true ||
            model.filename.startsWith("BI-One-", ignoreCase = true)
    fun isPrimaryModel(model: ModelEntity): Boolean =
        model.sha256Checksum?.let { it in primaryModels || biMetadata[it]?.isPrimaryModel == true } == true
    fun metadata(model: ModelEntity): BiModelMetadata? =
        model.sha256Checksum?.let(biMetadata::get)
    internal fun parseCatalogEntryMetadata(item: JSONObject): BiModelMetadata? {
        val isBi = item.optBoolean("isBiModel", false) ||
            item.optString("developer").equals("Have an Idea", ignoreCase = true)
        if (!isBi) return null
        fun strList(key: String): List<String> {
            val arr = item.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }
        return BiModelMetadata(
            developer = item.optString("developer", "Have an Idea"),
            version = item.optString("version", "1.0"),
            releaseStatus = item.optString("releaseStatus", "EXPERIMENTAL"),
            supportedEngines = strList("supportedEngines").ifEmpty { listOf("llama.cpp (CPU/Vulkan)") },
            benchmarkSummary = item.optString("benchmarkSummary", ""),
            reasoningProfiles = strList("reasoningProfiles").ifEmpty { listOf("FAST", "BALANCED", "DEEP") },
            isBiModel = true,
            isPrimaryModel = item.optBoolean("isPrimaryModel", false)
        )
    }
    fun visibleInLibrary(model: ModelEntity): Boolean = isBiModel(model)
    fun automaticUseAllowed(model: ModelEntity): Boolean = model.sha256Checksum?.let(manualModels::contains) != true &&
        !model.architecture.contains("bert", true) && !model.architecture.contains("embedding", true)
    fun category(model: ModelEntity): String? = model.sha256Checksum?.let(categories::get)
    fun categoryLabel(model: ModelEntity): String? = when (category(model)) {
        "FAST" -> "Fast"
        "BALANCED" -> "Balanced"
        "ADVANCED" -> "Advanced"
        "EXPERIMENTAL" -> "Experimental"
        else -> null
    }
    fun recordMetadata(filename: String, metadata: GgufMetadata) {
        shapes[filename] = ModelMemoryPlanner.kvBytesPerToken(metadata) to metadata.blockCount
    }
    fun read(context: Context): List<ModelEntity> {
        val primary = readAsset(context, "model-library.json", true)
        readAsset(context, "model-research.json", false) // Memory profiles also apply to renamed verified imports.
        return primary
    }
    fun inferenceModel(context: Context, filename: String, sha256: String = ""): ModelEntity? {
        fun matches(model: ModelEntity) = if (sha256.isNotBlank()) model.sha256Checksum == sha256 else model.filename == filename
        return read(context).firstOrNull(::matches) ?: readAsset(context, "model-research.json", false).firstOrNull(::matches)
    }

    fun hasCalibratedGpuMemory(model: ModelEntity): Boolean =
        model.sha256Checksum?.let(gpuMemoryFloors::containsKey) == true

    fun liteRtGpuRestriction(sha256: String): String = when (sha256) {
        com.betterintelligence.tasks.TaskModels.LFM_VISION -> "This LFM vision package has been validated on CPU."
        "25447e2550082aed6145bbc755ec4da5d535f98f6a0c386865fdae2ccb88aed1" ->
            "This Qwen 3.5 0.8B export exceeded the tested device's safe GPU memory. CPU remains available."
        "fa4ac3259404567c7f82533746549eed94e2e1c8222095706c63cce17653c68a" ->
            "Qwen 3.5 2B uses CPU to avoid a long first-time OpenCL initialization."
        // This exact mobile export's publisher reports a Qualcomm GPU hard reboot.
        // Keep its CPU graph usable; lifting this requires a fixed package/runtime
        // and actual Android validation, not a change of filename or device brand.
        // https://huggingface.co/litert-community/Qwen3.5-4B
        "7243c33c9c6192150ab6da7ac13a9efdc24ff1a653eabc93b2757de4b44b012a" ->
            "GPU is disabled for this Qwen 3.5 4B export on the packaged LiteRT-LM 0.18 runtime because its publisher reports a device reboot. CPU inference remains available."
        else -> ""
    }

    fun liteRtFloat32Gpu(sha256: String): Boolean = sha256 in setOf(
        "52b41262af48f7104fcb506e7a0273549b9c716741db737bbcdd511f7beffe6c",
        "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0")

    fun liteRtMinimumContext(sha256: String): Int = when (sha256) {
        // Measured on standard and BI Gemma 4 exports: CPU tensor allocation fails at
        // 512, while 1024 and 2048 decode successfully. Keep CPU fallback valid
        // even when the GPU graph could accept the smaller request.
        "52b41262af48f7104fcb506e7a0273549b9c716741db737bbcdd511f7beffe6c",
        "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0" -> 1024
        else -> 512
    }

    private fun readAsset(context: Context, asset: String, primary: Boolean): List<ModelEntity> {
        val list = JSONArray(context.assets.open(asset).bufferedReader().use { it.readText() })
        val hasExplicitPrimary = primary && (0 until list.length()).any { list.getJSONObject(it).optBoolean("isPrimaryModel", false) }
        return (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            if (item.has("textWeightsBytes")) textWeights[item.getString("filename")] = item.getLong("textWeightsBytes")
            shapes[item.getString("filename")] = item.optLong("kvBytesPerToken", 131072L) to item.optInt("layers", 0)
            identityShapes[item.getString("sha256")] = shapes.getValue(item.getString("filename"))
            if (item.has("textWeightsBytes")) identityWeights[item.getString("sha256")] = item.getLong("textWeightsBytes")
            item.optInt("runtimeMaxContext", 0).takeIf { it > 0 }?.let { runtimeContexts[item.getString("sha256")] = it }
            item.optLong("runtimeMemoryFloorMb", 0).takeIf { it > 0 }?.let { runtimeMemoryFloors[item.getString("sha256")] = it }
            item.optLong("gpuMemoryFloorMb", 0).takeIf { it > 0 }?.let { gpuMemoryFloors[item.getString("sha256")] = it }
            if (primary) item.optString("recommendedMode").takeIf { it in setOf("FAST", "BALANCED", "ADVANCED", "EXPERIMENTAL") }
                ?.let { categories[item.getString("sha256")] = it }
            if (primary) {
                val sha = item.getString("sha256")
                if (item.optBoolean("manualOnly")) manualModels.add(sha) else manualModels.remove(sha)
                if (item.optBoolean("featured")) featuredModels.add(sha) else featuredModels.remove(sha)
                val meta = parseCatalogEntryMetadata(item)
                if (meta != null) biMetadata[sha] = meta else biMetadata.remove(sha)
                if (item.optBoolean("isPrimaryModel", false)) primaryModels.add(sha) else primaryModels.remove(sha)
            }
            if (item.getString("filename").endsWith(".litertlm") && !item.optBoolean("dynamicContext", false))
                fixedContexts[item.getString("sha256")] = item.optInt("runtimeMaxContext", 0).takeIf { it > 0 } ?: 2048
            ModelEntity(name = item.getString("name"), filename = item.getString("filename"),
                architecture = item.getString("architecture"), quantization = item.optString("quantization", "Q4_K_M"),
                parameterCount = item.getString("parameters"), contextLength = item.optInt("context", 2048),
                fileSizeMb = (item.getLong("bytes") + 1048575) / 1048576,
                ramRequiredMb = item.getInt("ramMb"), isInstalled = false, isActive = false, isCustom = false,
                description = item.getString("description") + " License: ${item.getString("license")}. Memory is an estimate.",
                capabilities = item.optString("capabilities").takeIf { it.isNotBlank() }
                    ?: if (item.getString("architecture") == "bert") "Embeddings" else "Chat, Text editing, Summarization",
                downloadUrl = item.getString("url"),
                huggingFaceRepo = item.getString("repo"), sha256Checksum = item.getString("sha256"),
                versionTag = item.getString("revision"), speedScoreTokSec = 0f,
                recommendedTier = item.getString("tier"),
                isBaseModel = primary && if (hasExplicitPrimary) item.optBoolean("isPrimaryModel", false) else index == 0)
        }
    }

    fun canDownload(model: ModelEntity, profile: HardwareProfile): Boolean =
        (model.fileSizeMb * (1f - if (model.downloadState in setOf("PAUSED", "ERROR")) model.downloadProgress.coerceIn(0f, .99f) else 0f)).toLong() + 128 <= profile.internalStorageFreeGb * 1024

    fun configuredContext(model: ModelEntity, requested: Int): Int {
        val minimum = model.sha256Checksum?.let(::liteRtMinimumContext) ?: 512
        val maximum = model.sha256Checksum?.let(runtimeContexts::get)
        return if (maximum != null) requested.coerceIn(minimum, maxOf(minimum, maximum)) else maxOf(requested, minimum)
    }
    fun memoryEstimate(model: ModelEntity, context: Int = 2048, gpuLayers: Int = 0): ModelMemoryEstimate {
        val liteRt = model.filename.endsWith(".litertlm", true)
        val identity = model.sha256Checksum?.takeIf { it.isNotBlank() }
        val shape = if (liteRt && identity != null) identityShapes[identity]
            else identity?.let(identityShapes::get) ?: shapes[model.filename]
        val weights = if (liteRt && identity != null) identityWeights[identity]
            else identity?.let(identityWeights::get) ?: textWeights[model.filename]
        val requested = configuredContext(model, context)
        val allocation = maxOf(requested, identity?.let(fixedContexts::get) ?: if (liteRt && shape == null) 2048 else 0)
        // Unknown imports get a conservative KV estimate until their header is parsed on load.
        val estimate = ModelMemoryPlanner.estimate(weights ?: (model.fileSizeMb * 1048576), allocation,
            shape?.first ?: 524288L, gpuLayers, shape?.second ?: 0)
        // Some LiteRT CPU exports expand compressed tensors. Keep this explicit
        // runtime allowance separate from actual download/weight bytes and KV.
        // An explicitly calibrated GPU floor includes shared driver allocations.
        // Otherwise retain the CPU floor and the normal additional offload allowance.
        val gpuFloor = identity?.let(gpuMemoryFloors::get)?.takeIf { liteRt && gpuLayers > 0 }
        val minimum = gpuFloor ?: ((identity?.let(runtimeMemoryFloors::get) ?: 0L) + estimate.gpuOverheadMb)
        val precisionHeadroom = if (liteRt && gpuLayers > 0 && identity?.let(::liteRtFloat32Gpu) == true) estimate.kvMb + 128 else 0
        return estimate.copy(gpuOverheadMb = estimate.gpuOverheadMb + precisionHeadroom, overheadMb = estimate.overheadMb +
            (minimum - estimate.totalMb).coerceAtLeast(0))
    }

    fun incompatibilityReason(model: ModelEntity, profile: HardwareProfile, context: Int = 2048): String? = when {
        !model.filename.endsWith(".gguf", true) && !model.filename.endsWith(".litertlm", true) -> "Select a GGUF or compatible LiteRT-LM instruction model. Raw TFLite and vendor NPU files are not supported."
        profile.cpuAbi !in listOf("arm64-v8a", "x86_64") -> "The packaged runtime requires arm64-v8a or x86_64; this device reports ${profile.cpuAbi}."
        profile.isLowMemory -> "Android reports low memory (${profile.availableRamMb} MB available). Close other apps and retry."
        memoryEstimate(model, context).totalMb > profile.safeModelRamLimitMb ->
            "Estimated ${memoryEstimate(model, context).totalMb} MB for ${model.quantization} at $context context; ${profile.safeModelRamLimitMb} MB safely available. Free memory or use a smaller context/model."
        !model.isInstalled && !canDownload(model, profile) -> "Not enough free storage for this download."
        else -> null
    }
    fun fits(model: ModelEntity, profile: HardwareProfile, context: Int = 2048): Boolean = incompatibilityReason(model, profile, context) == null

    fun recommend(models: List<ModelEntity>, profile: HardwareProfile): ModelRecommendation? {
        val selected = models.filter { (it.isInstalled || visibleInLibrary(it)) && !it.isCustom &&
            automaticUseAllowed(it) && category(it) != "EXPERIMENTAL" && fits(it, profile) }
            .minWithOrNull(
                compareBy<ModelEntity> { if (isPrimaryModel(it)) 0 else 1 }
                    .thenBy { when (category(it)) { "BALANCED" -> 0; "FAST" -> 1; "ADVANCED" -> 2; else -> 3 } }
                    .thenBy { it.fileSizeMb }
            ) ?: return null
        return ModelRecommendation(selected.name, selected.filename, selected.quantization, 0f,
            profile.safeModelRamLimitMb - memoryEstimate(selected).totalMb,
            (memoryEstimate(selected).totalMb * 100L / profile.availableRamMb.coerceAtLeast(1)).toInt(),
            listOf("Available RAM: ${profile.availableRamMb} MB; model budget: ${profile.safeModelRamLimitMb} MB",
                "Suggested from measured package quality and resource needs; a larger download is not automatically better",
                "Estimated model memory at 2048 context: ${memoryEstimate(selected).totalMb} MB",
                "${profile.cpuAbi}; ${profile.cpuCores} CPU cores; acceleration is selected at runtime",
                "Free storage: ${profile.internalStorageFreeGb} GB. Speed must be measured on this phone."),
            profile.tier, true)
    }
}
