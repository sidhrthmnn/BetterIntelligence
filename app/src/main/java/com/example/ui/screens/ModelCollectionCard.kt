package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ModelEntity
import com.example.engine.HardwareProfile
import com.example.engine.ModelLibrary
import com.example.tasks.TaskModels
import com.example.tasks.TaskType
import com.example.ui.components.ModelMark
import com.example.ui.components.ScreenCard
import com.example.ui.components.StatusPill
import com.example.ui.components.StatusTone
import com.example.ui.components.UsageMeter

@Composable
internal fun ModelCollectionSummary(
    title: String,
    storage: String?,
    memory: String?,
    totalRamMb: Long? = null,
    availableRamMb: Long? = null,
    onImport: (() -> Unit)?
) {
    ScreenCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                storage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    memory ?: "Checking available RAM…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("model_ram_summary")
                )
            }
            if (onImport != null) {
                FilledTonalButton(
                    onClick = onImport,
                    modifier = Modifier.testTag("import_gguf_btn"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Add, "Import model", Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Import", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (totalRamMb != null && availableRamMb != null && totalRamMb > 0L) {
            val used = (totalRamMb - availableRamMb).coerceAtLeast(0L)
            UsageMeter(
                label = "Device RAM",
                detail = "${ModelPresentation.size(used)} used · ${ModelPresentation.size(availableRamMb)} free",
                progress = (used.toFloat() / totalRamMb.toFloat()).coerceIn(0f, 1f),
                tone = StatusTone.PRIMARY
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCollectionCard(
    model: ModelEntity,
    inDownloads: Boolean,
    loaded: Boolean,
    loading: Boolean,
    busy: Boolean,
    profile: HardwareProfile?,
    contextSize: Int,
    filter: String,
    canDownload: Boolean,
    defaultText: Boolean,
    textFallback: Boolean,
    assignments: List<ModelPresentation.Assignment>,
    error: String?,
    details: () -> Unit,
    assign: () -> Unit,
    use: () -> Unit,
    download: () -> Unit,
    pause: () -> Unit,
    deletePartial: () -> Unit,
    recommendedFor: List<String> = emptyList(),
    memoryCapMb: Int = 0
) {
    var menu by remember { mutableStateOf(false) }
    val tasks = TaskModels.capabilities(model)
    val biMeta = ModelLibrary.metadata(model)
    val required = ModelPresentation.estimatedRam(model, contextSize, filter)
    val compatibility = ModelPresentation.compatibilityLabel(
        model, contextSize, filter, profile,
        loaded && filter in setOf("All", "Text"), memoryCapMb
    )

    ScreenCard(Modifier.testTag("model_card_${model.id}")) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ModelMark(model.name)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    model.name.substringBefore(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (biMeta != null) {
                        "${biMeta.developer} · v${biMeta.version} · ${model.parameterCount} · ${model.quantization} · ${biMeta.releaseStatus}"
                    } else {
                        "${model.filename.substringAfterLast('.').uppercase()} · ${ModelPresentation.size(model.fileSizeMb)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("model_details_${model.id}")) {
                    Icon(Icons.Default.MoreVert, "Manage ${model.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Model details") }, onClick = { menu = false; details() })
                    if (model.isInstalled && TaskType.TEXT_GENERATION in tasks) {
                        DropdownMenuItem(text = { Text("Assign to tasks") }, onClick = { menu = false; assign() })
                    }
                }
            }
        }

        if (inDownloads && !model.isInstalled) {
            TransferProgress(model, error, pause, download, deletePartial)
        } else {
            if (recommendedFor.isNotEmpty()) {
                Text(
                    "Recommended for ${recommendedFor.joinToString(" · ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            val labels = tasks.map(ModelPresentation::label).distinct()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ModelLibrary.isPrimaryModel(model)) {
                    StatusPill("Primary model", StatusTone.PRIMARY)
                }
                if (model.isInstalled) {
                    val statusText = when {
                        loading -> "Loading…"
                        loaded -> "In memory"
                        else -> "Downloaded"
                    }
                    val statusTone = when {
                        loaded || loading -> StatusTone.PRIMARY
                        else -> StatusTone.SUCCESS
                    }
                    StatusPill(
                        text = statusText,
                        tone = statusTone,
                        leadingDot = loaded || loading,
                        modifier = Modifier.testTag("model_status_${model.id}")
                    )
                    if (defaultText) StatusPill("Text default", StatusTone.NEUTRAL)
                    if (textFallback) StatusPill("Text fallback", StatusTone.NEUTRAL)
                } else {
                    labels.forEach {
                        StatusPill(it, if (it != "Text") StatusTone.PRIMARY else StatusTone.NEUTRAL)
                    }
                    if (ModelLibrary.category(model) == "EXPERIMENTAL") {
                        StatusPill("Experimental", StatusTone.ERROR)
                    }
                }
            }

            if (biMeta != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Capabilities: ${model.capabilities}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (biMeta.benchmarkSummary.isNotBlank()) {
                            Text(
                                "Benchmarks: ${biMeta.benchmarkSummary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (assignments.isNotEmpty() && model.isInstalled) {
                val names = assignments.take(2).joinToString(" · ") { assignment ->
                    assignment.type.label + if (!assignment.enabled) " (off)" else if (assignment.fallback) " fallback" else " primary"
                }
                Text(
                    names + if (assignments.size > 2) " +${assignments.size - 2}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("model_roles_${model.id}")
                )
            } else if (model.isInstalled && labels.isNotEmpty()) {
                Text(
                    labels.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                if (loaded) "${ModelPresentation.size(required)} estimated RAM"
                else "${ModelPresentation.size(required)} RAM · ${compatibility.substringAfter(" · ")}",
                style = MaterialTheme.typography.bodySmall,
                color = if (compatibility.startsWith("Can't run")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("model_memory_${model.id}")
            )

            if (model.isInstalled && TaskType.TEXT_GENERATION in tasks && !inDownloads) {
                val textFits = ModelPresentation.memoryLabel(
                    ModelPresentation.estimatedRam(model, contextSize, "Text"),
                    profile,
                    false,
                    memoryCapMb
                ).startsWith("Can run ·")
                if (!loaded && !loading) {
                    FilledTonalButton(
                        onClick = use,
                        enabled = !busy && textFits,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("load_model_${model.id}")
                    ) { Text("Set as text default") }
                }
            } else if (model.isInstalled && !inDownloads && tasks.isNotEmpty()) {
                FilledTonalButton(
                    onClick = assign,
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Assign to tasks") }
            } else if (!model.isInstalled) {
                if (!canDownload) {
                    Text(
                        "Free storage to download",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                val pending = ModelPresentation.hasTransfer(model)
                Button(
                    onClick = download,
                    enabled = canDownload || ModelPresentation.transferring(model),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("download_model_${model.id}")
                ) {
                    Icon(Icons.Default.Download, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (ModelPresentation.transferring(model)) "View download"
                        else if (pending) "Resume download"
                        else "Download"
                    )
                }
            }

            if (loading) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp))
                )
            }
        }
    }
}

@Composable
private fun TransferProgress(
    model: ModelEntity,
    error: String?,
    pause: () -> Unit,
    resume: () -> Unit,
    delete: () -> Unit
) {
    val verifying = model.checksumVerificationStatus == "VERIFYING"
    val active = ModelPresentation.transferring(model)
    val progress = model.downloadProgress.coerceIn(0f, .99f)

    Text(
        ModelPresentation.status(model),
        style = MaterialTheme.typography.labelLarge,
        color = if (model.downloadState == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("model_status_${model.id}")
    )
    if (verifying && active) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)))
    } else {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
        )
    }
    Text(
        "${ModelPresentation.size((model.fileSizeMb * progress).toLong())} of ${ModelPresentation.size(model.fileSizeMb)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (model.downloadState == "ERROR" && error != null) {
        Text(
            error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
    if (model.downloadState == "QUEUED" && error != null) {
        Text("Retrying automatically", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = if (active) pause else resume,
            enabled = !verifying,
            shape = RoundedCornerShape(10.dp)
        ) {
            Text(if (active) "Pause" else if (model.downloadState == "ERROR") "Retry" else "Resume")
        }
        IconButton(onClick = delete, enabled = !verifying, modifier = Modifier.testTag("delete_partial_${model.id}")) {
            Icon(Icons.Default.DeleteOutline, "Delete partial download")
        }
    }
}
