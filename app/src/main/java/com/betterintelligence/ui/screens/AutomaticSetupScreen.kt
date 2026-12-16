package com.betterintelligence.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import com.betterintelligence.ui.components.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomaticSetupScreen(viewModel: AiCoreViewModel) {
    val state by viewModel.automaticSetup.collectAsState()
    val models by viewModel.allModels.collectAsState()
    val downloading = models.filter { it.downloadState in setOf("DOWNLOADING", "QUEUED") }
    var approval by remember { mutableStateOf(false) }
    var reviewed by remember { mutableStateOf<com.betterintelligence.engine.AutomaticModelPair?>(null) }
    LaunchedEffect(Unit) { viewModel.recheckDevice() }

    LazyColumn(
        Modifier.fillMaxSize().testTag("automatic_setup_list"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ScreenCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Your device", style = MaterialTheme.typography.titleLarge)
                    StatusPill(
                        text = state.status,
                        tone = if (state.error.isNotBlank()) StatusTone.WARNING else StatusTone.PRIMARY,
                        leadingDot = true,
                        modifier = Modifier.testTag("automatic_setup_status")
                    )
                }
                if (state.error.isNotBlank()) {
                    Text(state.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                state.device?.let { d ->
                    Text(
                        "${ModelPresentation.size(d.profile.availableRamMb)} RAM free · ${"%.1f".format(d.profile.internalStorageFreeGb)} GB storage free",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill("CPU ready", StatusTone.SUCCESS)
                        StatusPill(
                            if (d.capabilities.gpuAvailable) "GPU available" else "GPU unavailable",
                            if (d.capabilities.gpuAvailable) StatusTone.SUCCESS else StatusTone.NEUTRAL
                        )
                        StatusPill(
                            if (d.capabilities.npuAvailable) "NPU validated" else "NPU unvalidated",
                            if (d.capabilities.npuAvailable) StatusTone.SUCCESS else StatusTone.NEUTRAL
                        )
                    }
                    DetailDisclosure("Device details", "Processors and compatibility") {
                        Text("${d.profile.cpuAbi} · ${d.profile.cpuCores} CPU cores", style = MaterialTheme.typography.bodySmall)
                        Text(d.capabilities.gpuReason, style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (d.capabilities.npuAvailable) "NPU validated for a compatible model" else "NPU not validated for this setup",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = viewModel::recheckDevice,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("recheck_device")
                ) { Text("Recheck my device") }
            }
        }
        item { SmartModelCollection(viewModel, models) }
        state.pair?.let { pair ->
            items(listOfNotNull(pair.primary?.let { "Primary" to it }, pair.secondary?.let { "Low-memory backup" to it })) { (role, model) ->
                ScreenCard {
                    StatusPill(role, if (role == "Primary") StatusTone.PRIMARY else StatusTone.NEUTRAL)
                    Text(model.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${if (model.isInstalled) "Installed · " else ""}${ModelPresentation.size(model.fileSizeMb)} ${if (model.isInstalled) "storage" else "download"} · ~${ModelPresentation.size(com.betterintelligence.engine.ModelLibrary.memoryEstimate(model, 1024).totalMb)} RAM",
                        style = MaterialTheme.typography.bodySmall
                    )
                    val report = state.reports.lastOrNull {
                        it.modelId == model.id && it.key.startsWith(
                            com.betterintelligence.engine.ModelQualityBenchmark.key(
                                model,
                                com.betterintelligence.engine.ModelLibrary.configuredContext(model, 1024)
                            ) + ":"
                        )
                    }
                    Text(
                        report?.let {
                            "${if (it.passed) "Checked on this phone" else "Needs manual review"}: ${it.quality}/100 checks · ${"%.1f".format(it.tokensPerSecond)} tokens/s · ${it.backend}"
                        } ?: "Preliminary estimate · Not benchmarked on this device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (role == "Primary") "For connected apps that use text AI" else "For lower memory use",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item {
                Text(pair.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!state.pending && pair.primary != null) {
                item {
                    Button(
                        onClick = { reviewed = pair; approval = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("automatic_setup_approve")
                    ) { Text("Set up automatically") }
                }
            }
        }
        items(downloading, key = { it.id }) { model ->
            ScreenCard {
                Text(model.name, style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(
                    progress = { model.downloadProgress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                )
                Text(
                    "${(model.downloadProgress * 100).toInt()}% · ${if (model.downloadState == "QUEUED") "Queued / waiting for network" else "Downloading"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            OutlinedButton(
                onClick = viewModel::chooseModelsManually,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Choose models manually") }
        }
        item {
            DetailDisclosure("Setup tools", "Benchmarks, model choices and downloads") {
                TextButton(onClick = viewModel::rerunModelBenchmarks, enabled = !state.pending) { Text("Re-run benchmarks") }
                TextButton(onClick = { viewModel.selectTab(AppTab.MODELS) }) { Text("Change primary or backup model") }
                state.reports.filter { report ->
                    models.any { model ->
                        model.id == report.modelId && report.key.startsWith(
                            com.betterintelligence.engine.ModelQualityBenchmark.key(
                                model,
                                com.betterintelligence.engine.ModelLibrary.configuredContext(model, 1024)
                            ) + ":"
                        )
                    }
                }.forEach { report ->
                    Text(
                        "Model ${report.modelId}: ${report.quality}/100 · ${if (report.passed) "Passed" else "Core checks not passed"} · ${report.backend} · load ${report.loadMs} ms · first token ${report.firstTokenMs} ms · peak ${report.peakMb} MB",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (approval) {
        AlertDialog(
            onDismissRequest = { approval = false },
            title = { Text("Download selected models?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${ModelPresentation.size(reviewed?.downloadMb ?: 0)} total download. Only the selected models are downloaded, one at a time. Local checks run when battery, temperature and RAM permit.")
                    Text(
                        "Inference and quality checks stay on this device. Model publishers receive download requests.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { approval = false; viewModel.setUpAutomatically(viewModel.downloadsWifiOnly, reviewed) }) {
                    Text("Approve setup")
                }
            },
            dismissButton = { TextButton(onClick = { approval = false }) { Text("Cancel") } }
        )
    }
}
