package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.engine.AdaptiveMemoryPolicy
import com.example.engine.MemoryMode
import com.example.ui.AiCoreViewModel
import com.example.ui.components.ChoicePillGroup
import com.example.ui.components.DetailDisclosure
import com.example.ui.components.ScreenCard
import com.example.ui.components.StatusPill
import com.example.ui.components.StatusTone
import com.example.ui.components.UsageMeter
import kotlinx.coroutines.delay

@Composable
internal fun MemoryPerformanceSettings(viewModel: AiCoreViewModel) {
    val options by viewModel.memoryOptions.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val profile by viewModel.hardwareProfile.collectAsState()
    val capabilities by viewModel.accelerationCapabilities.collectAsState()
    val diagnostics by viewModel.memoryDiagnostics.collectAsState()
    var confirmingClear by remember { mutableStateOf(false) }

    LaunchedEffect(options) {
        while (true) {
            viewModel.readMemoryDiagnostics()
            delay(3_000)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().testTag("memory_performance_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val active = telemetry.isModelLoaded || telemetry.isRunning
            val hw = profile
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Current model", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (active) "${telemetry.modelName} · ${telemetry.activeBackend}" else "No model in memory",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = if (active) "Active" else "Standby",
                        tone = if (active) StatusTone.PRIMARY else StatusTone.NEUTRAL,
                        leadingDot = true
                    )
                }

                if (hw != null) {
                    val totalMb = hw.totalRamMb.coerceAtLeast(1L)
                    val usedMb = (totalMb - hw.availableRamMb).coerceAtLeast(0L)
                    UsageMeter(
                        label = "System RAM",
                        detail = "${ModelPresentation.size(usedMb)} used · ${ModelPresentation.size(hw.availableRamMb)} free",
                        progress = (usedMb.toFloat() / totalMb.toFloat()).coerceIn(0f, 1f),
                        tone = if (hw.isLowMemory) StatusTone.WARNING else StatusTone.PRIMARY
                    )
                } else {
                    Text(
                        "Checking available RAM…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (active) {
                    diagnostics?.let { d ->
                        Text(
                            "${ModelPresentation.size(d.pssMb)} shared and private RAM attributed to BI",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(
                            text = if (hw?.isLowMemory == true) "Low RAM" else "Normal",
                            tone = if (hw?.isLowMemory == true) StatusTone.WARNING else StatusTone.SUCCESS
                        )
                        if (telemetry.quantizedKeys) {
                            StatusPill(text = "Q8 KV", tone = StatusTone.PRIMARY)
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.unloadActiveModel() },
                        enabled = telemetry.isModelLoaded && !telemetry.isRunning,
                        modifier = Modifier.testTag("memory_free_btn"),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("Free memory", style = MaterialTheme.typography.labelLarge)
                    }
                }

                Text(
                    "Models shows which downloads fit this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            ScreenCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Memory Boost", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Adjusts context and inference buffers to fit available RAM.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = options.boost,
                        onCheckedChange = { viewModel.saveMemoryOptions(options.copy(boost = it)) },
                        modifier = Modifier.testTag("memory_boost")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Optimization mode",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (options.boost) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ChoicePillGroup(
                        items = MemoryMode.entries,
                        selected = options.mode,
                        label = { it.label },
                        onSelect = { viewModel.saveMemoryOptions(options.copy(mode = it)) },
                        enabled = options.boost,
                        itemTag = { "memory_mode_${it.name}" }
                    )
                    Text(
                        modeDescription(options.mode, options.boost),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Unload idle model", style = MaterialTheme.typography.labelLarge)
                    ChoicePillGroup(
                        items = AdaptiveMemoryPolicy.idleChoices,
                        selected = options.idleMinutes,
                        label = { idleLabel(it) },
                        onSelect = { viewModel.saveMemoryOptions(options.copy(idleMinutes = it)) },
                        itemTag = { "memory_idle_$it" }
                    )
                }
            }
        }

        item {
            val cacheUsed = diagnostics?.cacheUsedMb ?: 0L
            val cacheLimit = (diagnostics?.cacheLimitMb ?: 1L).coerceAtLeast(1L)
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Runtime cache", style = MaterialTheme.typography.titleMedium)
                    StatusPill(
                        text = ModelPresentation.size(cacheUsed),
                        tone = StatusTone.NEUTRAL
                    )
                }
                Text(
                    "Compiled files speed up model startup. BI keeps free storage for other apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                diagnostics?.let { d ->
                    UsageMeter(
                        label = "Cache usage",
                        detail = "${ModelPresentation.size(d.cacheUsedMb)} used · ${ModelPresentation.size(d.cacheLimitMb)} effective limit",
                        progress = (d.cacheUsedMb.toFloat() / cacheLimit.toFloat()).coerceIn(0f, 1f),
                        tone = StatusTone.PRIMARY
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Cache allowance", style = MaterialTheme.typography.labelLarge)
                    ChoicePillGroup(
                        items = AdaptiveMemoryPolicy.cacheChoices,
                        selected = options.cacheGb,
                        label = { if (it == 0) "Automatic" else "$it GB" },
                        onSelect = { viewModel.saveMemoryOptions(options.copy(cacheGb = it)) },
                        itemTag = { "memory_cache_$it" }
                    )
                }

                OutlinedButton(
                    onClick = { confirmingClear = true },
                    enabled = !telemetry.isRunning,
                    modifier = Modifier.testTag("memory_clear_cache"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                ) {
                    Text("Clear runtime cache")
                }
            }
        }

        item {
            val d = diagnostics
            val hw = profile
            DetailDisclosure("Diagnostics", "Memory, storage and backend details") {
                if (d != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagnosticCell("App PSS", "${d.pssMb} MB", Modifier.weight(1f))
                        DiagnosticCell("Native heap", "${d.privateNativeMb} MB", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DiagnosticCell("Managed heap", "${d.managedHeapMb} MB", Modifier.weight(1f))
                        DiagnosticCell("Free storage", ModelPresentation.size(d.freeStorageMb), Modifier.weight(1f))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DiagnosticCell(
                        "Physical RAM",
                        hw?.let { "${ModelPresentation.size(it.totalRamMb)} · ${it.cpuAbi}" } ?: "-",
                        Modifier.weight(1f)
                    )
                    DiagnosticCell("Thermal", telemetry.thermalState, Modifier.weight(1f))
                }
                if (telemetry.promptBatchSize > 0) {
                    Text(
                        "GGUF prompt batch: ${telemetry.promptBatchSize} · Key cache: ${if (telemetry.quantizedKeys) "Q8" else "F16"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (telemetry.activeGpuLayers > 0) {
                    Text(
                        "${telemetry.activeGpuLayers} GGUF layers on GPU",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (capabilities.gpuTotalBytes > 0) {
                    Text(
                        "GPU-reported memory: ${capabilities.gpuFreeBytes / AdaptiveMemoryPolicy.MIB} MB free",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (telemetry.lastFallback.isNotBlank()) {
                    Text(
                        telemetry.lastFallback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }

    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text("Clear runtime cache?") },
            text = { Text("The idle model will unload. BI recreates compiled files when they’re needed. Model downloads stay available.") },
            confirmButton = {
                TextButton(onClick = { confirmingClear = false; viewModel.clearRuntimeCache() }) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingClear = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DiagnosticCell(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}

private fun idleLabel(minutes: Int): String = when (minutes) {
    -1 -> "Keep ready"
    0 -> "Automatic"
    1 -> "1 min"
    else -> "$minutes min"
}

private fun modeDescription(mode: MemoryMode, enabled: Boolean): String {
    if (!enabled) return "Fixed runtime buffers — Enable Memory Boost for automatic headroom management."
    return when (mode) {
        MemoryMode.AUTO -> "Adapts context length and batching automatically to current free RAM."
        MemoryMode.PERFORMANCE -> "Prioritizes larger context windows and faster throughput when RAM allows."
        MemoryMode.BALANCED -> "Balances smooth responsiveness with steady RAM headroom for other apps."
        MemoryMode.LOW_RAM -> "Constrains KV cache and batch size to keep inference stable on tight memory."
    }
}
