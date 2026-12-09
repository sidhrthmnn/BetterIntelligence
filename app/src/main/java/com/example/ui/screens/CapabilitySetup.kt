package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.ModelEntity
import com.example.engine.ModelLibrary
import com.example.engine.ProcessingMode
import com.example.tasks.*
import com.example.ui.AiCoreViewModel
import com.example.ui.components.ChoicePillGroup
import com.example.ui.components.DetailDisclosure
import com.example.ui.components.ScreenCard

@Composable
internal fun CapabilityFilters(selection: String, labels: List<String>, select: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEach { label ->
            FilterChip(
                selected = selection == label,
                onClick = { select(label) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                shape = RoundedCornerShape(999.dp),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selection == label,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                ),
                modifier = Modifier.testTag("capability_filter_$label")
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyAiSetup(viewModel: AiCoreViewModel, models: List<ModelEntity>, focus: ModelEntity?, onClose: () -> Unit) {
    val settings by viewModel.taskSettings.collectAsState()
    val acceleration by viewModel.accelerationCapabilities.collectAsState()
    val autoFallback by viewModel.autoRamFallback.collectAsState()
    val primaryId by viewModel.primaryModelId.collectAsState()
    val fallback by viewModel.secondaryModel.collectAsState()
    var selected by rememberSaveable(focus?.id) { mutableStateOf<TaskType?>(null) }
    val types = TaskType.entries.filter { it in TaskModels.implemented && (focus == null || it in TaskModels.capabilities(focus)) }
    val type = selected?.takeIf { it in types }
    val installed = models.filter { it.isInstalled }
    fun name(id: Long?): String? = installed.find { it.id == id }?.let {
        it.name.substringBefore(" · ") + " · " + if (it.filename.endsWith(".litertlm", true)) "LiteRT" else "GGUF"
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        AnimatedContent(
            targetState = type,
            transitionSpec = {
                if (targetState != null && initialState == null) {
                    (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 10 }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { -it / 14 })
                } else {
                    (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 10 }) togetherWith
                        (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { it / 14 })
                }
            },
            label = "ai_assignments_transition",
        ) { selectedType ->
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedType == null) {
                    Text(focus?.name?.substringBefore(" · ") ?: "AI assignments", style = MaterialTheme.typography.headlineSmall)
                    for (item in types) {
                        val config = settings.getValue(item)
                        val compatible = installed.any { item in TaskModels.capabilities(it) }
                        val summary = when {
                            !config.enabled -> "Off"
                            item == TaskType.SPEECH_GENERATION -> "Android offline voice"
                            config.primaryId != null && name(config.primaryId) == null -> "Primary model missing"
                            name(config.primaryId) != null -> "Primary: ${name(config.primaryId)}"
                            !compatible -> "Install a compatible model"
                            config.auto -> "Automatic"
                            item in TaskModels.text && name(primaryId) != null -> "Text default: ${name(primaryId)}"
                            else -> "Choose a model"
                        }
                        Surface(
                            onClick = { selected = item },
                            modifier = Modifier.fillMaxWidth().testTag("assign_task_${item.name}"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        listOfNotNull(summary, name(config.fallbackId)?.let { "Fallback: $it" }).joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (focus == null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        TaskSwitch("Automatic text fallback", autoFallback) { viewModel.setAutoRamFallback(it) }
                        if (autoFallback) {
                            fallback?.let {
                                Text(it.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    TextButton(
                        onClick = { selected = null },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("All assignments")
                    }
                    Text(selectedType.label, style = MaterialTheme.typography.headlineSmall)
                    val configured = settings.getValue(selectedType)
                    TaskSwitch("Enabled", configured.enabled) { enabled -> viewModel.updateTaskSettings(selectedType) { it.copy(enabled = enabled) } }
                    if (selectedType == TaskType.SPEECH_GENERATION) {
                        Text(
                            "Uses an installed Android voice that works offline.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val ids = installed.filter { selectedType in TaskModels.capabilities(it) }.map { it.id }
                        fun primary(id: Long?) = name(id) ?: if (id != null) "Model missing" else if (selectedType in TaskModels.text) "Text default" else "No preference"
                        fun backup(id: Long?) = name(id) ?: if (id != null) "Model missing" else "None"
                        TaskSwitch("Automatic selection", configured.auto) { auto -> viewModel.updateTaskSettings(selectedType) { it.copy(auto = auto) } }
                        OptionMenu("Primary model", configured.primaryId, listOf<Long?>(null) + ids, ::primary) { id ->
                            viewModel.updateTaskSettings(selectedType) { it.copy(primaryId = id, fallbackId = it.fallbackId.takeUnless { fallbackId -> fallbackId == id }) }
                        }
                        OptionMenu("Fallback model", configured.fallbackId, listOf<Long?>(null) + ids.filter { it != configured.primaryId }, ::backup) { id ->
                            viewModel.updateTaskSettings(selectedType) { it.copy(fallbackId = id.takeUnless { modelId -> modelId == it.primaryId }) }
                        }
                        if (focus?.id in ids) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val id = focus?.id
                                Button(
                                    enabled = id != configured.primaryId,
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = {
                                        viewModel.updateTaskSettings(selectedType) { it.copy(primaryId = id, fallbackId = it.fallbackId.takeUnless { fallbackId -> fallbackId == id }) }
                                    }
                                ) { Text("Set as primary") }
                                OutlinedButton(
                                    enabled = id != configured.primaryId && id != configured.fallbackId,
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = {
                                        viewModel.updateTaskSettings(selectedType) { it.copy(fallbackId = id.takeUnless { modelId -> modelId == it.primaryId }) }
                                    }
                                ) { Text("Set as fallback") }
                            }
                        }
                        val backends = if (selectedType in TaskModels.text) buildList {
                            add(ProcessingMode.AUTO); add(ProcessingMode.CPU)
                            if (acceleration.gpuAvailable) add(ProcessingMode.GPU)
                            if (BuildConfig.QUALCOMM_NPU_ENABLED && acceleration.npuAvailable) add(ProcessingMode.NPU)
                        } else listOf(ProcessingMode.AUTO, ProcessingMode.CPU)
                        OptionMenu("Processor", configured.backend, backends, { it.title }) { backend ->
                            viewModel.updateTaskSettings(selectedType) { it.copy(backend = backend) }
                        }
                        if (selectedType != TaskType.EMBEDDINGS) {
                            OptionMenu("Quality", configured.quality, TaskQuality.entries, { it.label }) { quality ->
                                viewModel.updateTaskSettings(selectedType) { it.copy(quality = quality) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TaskResourceSettings(viewModel: AiCoreViewModel) {
    val policy by viewModel.taskResourcePolicy.collectAsState()
    DetailDisclosure("Task resources", "Memory and battery for connected apps") {
        TaskSwitch("Keep the text model ready", policy.keepModelReady) {
            viewModel.setTaskResourcePolicy(policy.copy(keepModelReady = it))
        }
        TaskSwitch("Pause intensive tasks in Battery Saver", policy.respectBatterySaver) {
            viewModel.setTaskResourcePolicy(policy.copy(respectBatterySaver = it))
        }
        OptionMenu(
            "Model memory limit",
            policy.maxMemoryMb,
            listOf(0, 1024, 2048, 3072, 4096, 6144, 8192),
            { if (it == 0) "Automatic" else ModelPresentation.size(it.toLong()) }
        ) {
            viewModel.setTaskResourcePolicy(policy.copy(maxMemoryMb = it))
        }
        Text(
            "Android’s memory and thermal limits still apply.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun DownloadRequests(viewModel: AiCoreViewModel, models: List<ModelEntity>) {
    val requests by viewModel.modelDownloadApprovals.collectAsState()
    val approvedApps by viewModel.clientPolicies.collectAsState()
    val modelMap = models.associateBy { it.id }
    val fresh = requests.filter {
        approvedApps.any { app -> app.packageName == it.packageName && app.isWhitelisted && !app.isBlocked } &&
            modelMap[it.modelId]?.isInstalled == false
    }
    if (fresh.isEmpty()) return
    DetailDisclosure("Requested downloads", "${fresh.size} awaiting your approval") {
        fresh.forEach { request ->
            val model = modelMap.getValue(request.modelId)
            val caller = approvedApps.first { it.packageName == request.packageName }
            ScreenCard {
                Text("${caller.appName} requested ${model.name}", style = MaterialTheme.typography.bodyMedium)
                Text("${ModelPresentation.size(model.fileSizeMb)} download", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.reviewRequestedDownload(request, true) }, shape = RoundedCornerShape(10.dp)) {
                        Text("Download")
                    }
                    TextButton(onClick = { viewModel.reviewRequestedDownload(request, false) }) { Text("Dismiss") }
                }
            }
        }
    }
}

@Composable
internal fun SmartModelCollection(viewModel: AiCoreViewModel, models: List<ModelEntity>) {
    val hardware by viewModel.hardwareProfile.collectAsState()
    val resources by viewModel.taskResourcePolicy.collectAsState()
    var tier by rememberSaveable { mutableStateOf("Balanced") }
    var confirm by remember { mutableStateOf<Triple<ModelEntity, ModelEntity?, Long>?>(null) }
    DetailDisclosure("Smart Setup", "Review an AI collection for this device") {
        ChoicePillGroup(
            items = listOf("Essential", "Balanced", "Advanced"),
            selected = tier,
            label = { it },
            onSelect = { tier = it }
        )
        val memory = hardware?.takeIf { !it.isLowMemory }?.safeModelRamLimitMb ?: 0
        val cap = resources.maxMemoryMb.toLong().takeIf { it > 0 } ?: Long.MAX_VALUE
        val candidates = models.filter {
            TaskType.TEXT_GENERATION in TaskModels.capabilities(it) && ModelLibrary.automaticUseAllowed(it) &&
                (it.isInstalled || ModelLibrary.visibleInLibrary(it)) &&
                (!it.architecture.startsWith("gemma") || it.architecture.startsWith("gemma4")) &&
                (it.isInstalled || it.downloadUrl != null && !it.sha256Checksum.isNullOrBlank()) &&
                TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) <= minOf(memory, cap)
        }
        val text = when (tier) {
            "Essential" -> candidates.minByOrNull { TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) }
            "Advanced" -> candidates.maxByOrNull { TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) }
            else -> candidates.filter { ModelLibrary.isPrimaryModel(it) }
                .minByOrNull { TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) }
                ?: candidates.filter { ModelLibrary.category(it) == "BALANCED" }
                    .minByOrNull { TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) }
                ?: candidates.minByOrNull { TaskModels.estimateMb(it, TaskType.TEXT_GENERATION) }
        }
        val mediaChoices = candidates.filter {
            val capabilities = TaskModels.capabilities(it).intersect(TaskModels.mediaTypes)
            capabilities.isNotEmpty() && capabilities.all { type -> TaskModels.estimateMb(it, type) <= minOf(memory, cap) }
        }
        val media = when (tier) {
            "Essential" -> mediaChoices.minByOrNull { it.fileSizeMb }
            "Advanced" -> mediaChoices.maxByOrNull { it.fileSizeMb }
            else -> mediaChoices.find { TaskType.AUDIO_UNDERSTANDING in TaskModels.capabilities(it) }
                ?: mediaChoices.minByOrNull { it.fileSizeMb }
        }
        if (text == null) {
            Text("No model fits the available memory.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Text · ${text.name.substringBefore(" · ")}", style = MaterialTheme.typography.bodyMedium)
                    media?.let { Text("Media · ${it.name.substringBefore(" · ")}", style = MaterialTheme.typography.bodyMedium) }
                    val size = listOfNotNull(text, media).distinctBy { it.id }.filterNot { it.isInstalled }.sumOf { it.fileSizeMb }
                    val fits = size == 0L || size + 128 <= (hardware?.internalStorageFreeGb ?: 0f) * 1024
                    Text(
                        if (size == 0L) "Already installed" else "${ModelPresentation.size(size)} total download",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!fits) {
                        Text("Free storage or choose a smaller collection.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        onClick = { confirm = Triple(text, media, size) },
                        enabled = fits,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(top = 4.dp).testTag("smart_setup_review")
                    ) { Text("Review setup") }
                }
            }
        }
    }

    confirm?.let { (text, media, size) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Apply this AI setup?") },
            text = {
                Text(
                    listOfNotNull(text, media).distinctBy { it.id }.joinToString("\n") { it.name } +
                        if (size > 0) "\n\n${ModelPresentation.size(size)} will download using your network settings." else ""
                )
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; viewModel.applyCapabilityCollection(text, media, size) }) {
                    Text(if (size > 0) "Approve downloads" else "Apply")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TaskSwitch(label: String, checked: Boolean, enabled: Boolean = true, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = update, enabled = enabled)
    }
}

@Composable
private fun <T> OptionMenu(label: String, selected: T, values: List<T>, name: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Box {
            TextButton(onClick = { expanded = true }) { Text(name(selected), maxLines = 2) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                values.forEach { value ->
                    DropdownMenuItem(text = { Text(name(value)) }, onClick = { expanded = false; select(value) })
                }
            }
        }
    }
}
