package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.AdaptiveMemoryPolicy
import com.example.engine.MemoryDiagnostics
import com.example.engine.MemoryMode
import com.example.ui.AiCoreViewModel
import com.example.ui.components.DetailDisclosure
import com.example.ui.components.ScreenCard
import kotlinx.coroutines.delay

@Composable
internal fun MemoryPerformanceSettings(viewModel: AiCoreViewModel) {
    val options by viewModel.memoryOptions.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val profile by viewModel.hardwareProfile.collectAsState()
    val capabilities by viewModel.accelerationCapabilities.collectAsState()
    var diagnostics by remember { mutableStateOf<MemoryDiagnostics?>(null) }
    var confirmingClear by remember { mutableStateOf(false) }
    LaunchedEffect(options) {
        while (true) {
            diagnostics = viewModel.readMemoryDiagnostics()
            delay(3_000)
        }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("memory_performance_list"),
        contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ScreenCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Memory Boost", style = MaterialTheme.typography.titleMedium)
                        Text("Adjusts context and inference buffers to fit available RAM.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(options.boost, { viewModel.saveMemoryOptions(options.copy(boost = it)) },
                        modifier = Modifier.testTag("memory_boost"))
                }
                MemoryChoice("Optimization mode", options.mode, MemoryMode.entries, { it.label }, enabled = options.boost) {
                    viewModel.saveMemoryOptions(options.copy(mode = it))
                }
                MemoryChoice("Unload idle model", options.idleMinutes, AdaptiveMemoryPolicy.idleChoices,
                    { when (it) { -1 -> "Keep ready until memory is needed"; 0 -> "Automatic"; 1 -> "After 1 minute"; else -> "After $it minutes" } }) {
                    viewModel.saveMemoryOptions(options.copy(idleMinutes = it))
                }
            }
        }
        item {
            ScreenCard {
                Text("Runtime cache", style = MaterialTheme.typography.titleMedium)
                Text("Compiled files speed up model startup. BI keeps free storage for other apps.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MemoryChoice("Cache allowance", options.cacheGb, AdaptiveMemoryPolicy.cacheChoices,
                    { if (it == 0) "Automatic" else "$it GB" }) {
                    viewModel.saveMemoryOptions(options.copy(cacheGb = it))
                }
                diagnostics?.let {
                    Text("${ModelPresentation.size(it.cacheUsedMb)} used · ${ModelPresentation.size(it.cacheLimitMb)} effective limit",
                        style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { confirmingClear = true }, enabled = !telemetry.isRunning) { Text("Clear runtime cache") }
            }
        }
        item {
            ScreenCard {
                Text("Current model", style = MaterialTheme.typography.titleMedium)
                val active = telemetry.isModelLoaded || telemetry.isRunning
                Text(if (active) "${telemetry.modelName} · ${telemetry.activeBackend}" else "No model in memory")
                profile?.let { Text("${ModelPresentation.size(it.availableRamMb)} RAM available",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (active) diagnostics?.let { Text("${ModelPresentation.size(it.pssMb)} shared and private RAM attributed to BI",
                    style = MaterialTheme.typography.bodySmall) }
                Text("Models shows which downloads fit this device.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            DetailDisclosure("Diagnostics", "Memory, storage and backend details") {
                diagnostics?.let {
                    Text("${it.pssMb} MB app PSS · ${it.privateNativeMb} MB native heap · ${it.managedHeapMb} MB managed heap")
                    Text("${ModelPresentation.size(it.freeStorageMb)} internal storage free")
                }
                profile?.let { Text("Physical RAM: ${ModelPresentation.size(it.totalRamMb)} · ${it.cpuAbi}") }
                if (telemetry.promptBatchSize > 0) {
                    Text("GGUF prompt batch: ${telemetry.promptBatchSize} · Key cache: ${if (telemetry.quantizedKeys) "Q8" else "F16"}")
                }
                if (telemetry.activeGpuLayers > 0) Text("${telemetry.activeGpuLayers} GGUF layers on GPU")
                if (capabilities.gpuTotalBytes > 0) {
                    Text("GPU-reported memory: ${capabilities.gpuFreeBytes / AdaptiveMemoryPolicy.MIB} MB free")
                }
                Text("Thermal status: ${telemetry.thermalState}")
                if (telemetry.lastFallback.isNotBlank()) Text(telemetry.lastFallback)
            }
        }
    }
    if (confirmingClear) AlertDialog(onDismissRequest = { confirmingClear = false },
        title = { Text("Clear runtime cache?") },
        text = { Text("The idle model will unload. BI recreates compiled files when they’re needed. Model downloads stay available.") },
        confirmButton = { TextButton(onClick = { confirmingClear = false; viewModel.clearRuntimeCache() }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmingClear = false }) { Text("Cancel") } })
}

@Composable
private fun <T> MemoryChoice(title: String, selected: T, choices: List<T>, label: (T) -> String,
    enabled: Boolean = true, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) { Text("$title · ${label(selected)}") }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(label(choice)) }, onClick = {
                    expanded = false
                    onSelect(choice)
                })
            }
        }
    }
}
