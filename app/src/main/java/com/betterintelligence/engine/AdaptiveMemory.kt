package com.betterintelligence.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Debug
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest

internal enum class MemoryMode(val label: String) {
    AUTO("Automatic"), PERFORMANCE("Performance"), BALANCED("Balanced"), LOW_RAM("Low RAM")
}

internal data class MemoryOptions(
    val boost: Boolean = true,
    val mode: MemoryMode = MemoryMode.AUTO,
    val cacheGb: Int = 0,
    val idleMinutes: Int = 0
)

internal object AdaptiveMemoryPolicy {
    const val MIB = 1048576L
    val cacheChoices = listOf(0, 2, 4, 8, 16)
    val idleChoices = listOf(0, 1, 5, 15, -1)

    fun contextLimit(requested: Int, resources: ResourceState, options: MemoryOptions): Int {
        val ceiling = when {
            resources.lowMemory -> 1024
            !options.boost -> 4096
            options.mode == MemoryMode.LOW_RAM -> 1024
            resources.availableMb < 1024 && options.mode != MemoryMode.PERFORMANCE -> 1024
            options.mode == MemoryMode.BALANCED || options.mode == MemoryMode.AUTO && resources.availableMb < 2048 -> 2048
            else -> 4096
        }
        return requested.coerceIn(512, ceiling)
    }

    fun promptBatch(resources: ResourceState, options: MemoryOptions, powerSave: Boolean): Int = when {
        resources.lowMemory || resources.availableMb < 640 -> 32
        !options.boost -> 128
        options.mode == MemoryMode.LOW_RAM -> 32
        options.mode == MemoryMode.BALANCED || resources.thermal >= 3 || powerSave ||
            options.mode == MemoryMode.AUTO && resources.availableMb < 1536 -> 64
        else -> 128
    }

    fun idleMillis(options: MemoryOptions): Long? = when (options.idleMinutes) {
        -1 -> null
        0 -> if (options.boost && options.mode == MemoryMode.LOW_RAM) 60_000L else 300_000L
        else -> options.idleMinutes * 60_000L
    }

    fun cacheLimit(total: Long, free: Long, cached: Long, cacheGb: Int): Long {
        val reserve = (total / 10).coerceIn(2048 * MIB, 8192 * MIB)
        val allowance = if (cacheGb > 0) cacheGb * 1024 * MIB else (total / 20).coerceIn(256 * MIB, 4096 * MIB)
        return minOf(allowance, (free + cached - reserve).coerceAtLeast(0))
    }
}

internal data class MemoryDiagnostics(val privateNativeMb: Long, val managedHeapMb: Long, val pssMb: Long,
    val freeStorageMb: Long, val cacheUsedMb: Long, val cacheLimitMb: Long)

/** Owns only regenerable runtime artifacts. Downloaded weights and chat data
 * never enter this cache and are never a source of additional physical RAM. */
internal class AdaptiveMemoryManager private constructor(private val context: Context) : ComponentCallbacks2 {
    private val prefs = context.getSharedPreferences("adaptive_memory", Context.MODE_PRIVATE)
    private val cacheDir = context.cacheDir.canonicalFile
    private val root = File(cacheDir, "bi-compiled")
    private val legacyNames = listOf("litert-lm", "litert-lm-f32", "ggml-opencl")
    private val mutex = Any()
    private val _options = MutableStateFlow(MemoryOptions(
        prefs.getBoolean("boost", true),
        MemoryMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: MemoryMode.AUTO,
        prefs.getInt("cache", 0).takeIf { it in AdaptiveMemoryPolicy.cacheChoices } ?: 0,
        prefs.getInt("idle", 0).takeIf { it in AdaptiveMemoryPolicy.idleChoices } ?: 0
    ))
    val options = _options.asStateFlow()
    private val _pressure = MutableStateFlow(0L)
    val pressure = _pressure.asStateFlow()

    init { context.registerComponentCallbacks(this) }

    fun save(value: MemoryOptions) {
        require(value.cacheGb in AdaptiveMemoryPolicy.cacheChoices && value.idleMinutes in AdaptiveMemoryPolicy.idleChoices)
        prefs.edit().putBoolean("boost", value.boost).putString("mode", value.mode.name)
            .putInt("cache", value.cacheGb).putInt("idle", value.idleMinutes).apply()
        _options.value = value
    }

    fun liteRtCache(file: File, float32: Boolean): File = synchronized(mutex) {
        val identity = "${file.absolutePath}:${file.length()}:${file.lastModified()}:${if (float32) "f32" else "default"}"
        val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        File(root, key).apply {
            mkdirs()
            val now = System.currentTimeMillis()
            if (now - lastModified() > 60 * 60_000L) setLastModified(now)
        }
    }

    private fun entries(): List<File> = (root.listFiles().orEmpty().toList() + legacyNames.map { File(cacheDir, it) })
        .filter { it.isDirectory && it.absoluteFile == it.canonicalFile }

    private fun size(directory: File): Long = directory.walkTopDown()
        .onEnter { it.absoluteFile == it.canonicalFile }
        .filter { it.isFile && it.absoluteFile == it.canonicalFile }.sumOf { it.length() }

    /** Call only with the inference lease idle, after affected delegates close. */
    fun trimCompiledCache(clear: Boolean = false) = synchronized(mutex) {
        val entries = entries().associateWith(::size)
        var used = entries.values.sum()
        val limit = if (clear) 0L else limit(used)
        for ((file, bytes) in entries.entries.sortedBy { it.key.lastModified() }) {
            if (!clear && used <= limit) break
            // Do not traverse links, even inside private runtime cache groups.
            file.walkBottomUp().onEnter { it.absoluteFile == it.canonicalFile }
                .filter { it.absoluteFile == it.canonicalFile }.forEach { it.delete() }
            used -= bytes - size(file)
        }
        used <= limit
    }

    private fun limit(used: Long): Long =
        AdaptiveMemoryPolicy.cacheLimit(cacheDir.totalSpace, cacheDir.usableSpace, used, options.value.cacheGb)

    fun diagnostics(): MemoryDiagnostics = synchronized(mutex) {
        val used = entries().sumOf(::size)
        val runtime = Runtime.getRuntime()
        val mb = AdaptiveMemoryPolicy.MIB
        MemoryDiagnostics(Debug.getNativeHeapAllocatedSize() / mb, (runtime.totalMemory() - runtime.freeMemory()) / mb,
            Debug.getPss() / 1024L, cacheDir.usableSpace / mb, used / mb, limit(used) / mb)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            _pressure.value += 1
        }
    }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() { _pressure.value += 1 }
    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    companion object {
        @Volatile private var instance: AdaptiveMemoryManager? = null
        fun get(context: Context): AdaptiveMemoryManager = instance ?: synchronized(this) {
            instance ?: AdaptiveMemoryManager(context.applicationContext).also { instance = it }
        }
    }
}
