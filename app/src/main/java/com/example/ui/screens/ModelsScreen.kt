package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ModelEntity
import com.example.engine.ModelLibrary
import com.example.engine.ModelMemoryPlanner
import com.example.tasks.TaskModels
import com.example.tasks.TaskType
import com.example.ui.AiCoreViewModel
import com.example.ui.components.HuggingFaceDiscoveryCard
import com.example.ui.components.ScreenCard
import com.example.ui.components.SectionLabel
import com.example.ui.components.SegmentedTabs

@Composable
fun ModelsScreen(viewModel: AiCoreViewModel) {
    val models by viewModel.allModels.collectAsState()
    val downloadErrors by viewModel.modelDownloadErrors.collectAsState()
    val active by viewModel.activeModel.collectAsState()
    val primaryId by viewModel.primaryModelId.collectAsState()
    val fallbackId by viewModel.secondaryModelId.collectAsState()
    val secondary by viewModel.secondaryModel.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val hardware by viewModel.hardwareProfile.collectAsState()
    val generationParams by viewModel.generationParams.collectAsState()
    val settings by viewModel.taskSettings.collectAsState()
    val resourcePolicy by viewModel.taskResourcePolicy.collectAsState()
    val approvals by viewModel.modelDownloadApprovals.collectAsState()
    val loading by viewModel.loadingModelId.collectAsState()
    val terms by viewModel.licenseModel.collectAsState()
    val verifying by viewModel.verifyingModelId.collectAsState()
    val deletingId by viewModel.deletingModelId.collectAsState()
    val context = LocalContext.current
    var capability by rememberSaveable { mutableStateOf(ModelPresentation.ALL) }
    var source by rememberSaveable { mutableStateOf("my_models") }
    var installedQuery by rememberSaveable { mutableStateOf("") }
    var detailsId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAssignments by rememberSaveable { mutableStateOf(false) }
    var assignmentModelId by rememberSaveable { mutableStateOf<Long?>(null) }
    var partialDelete by remember { mutableStateOf<ModelEntity?>(null) }
    var deleting by remember { mutableStateOf<ModelEntity?>(null) }
    var recentTransfers by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var revealFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var previousRunning by remember { mutableStateOf<List<Long>?>(null) }
    val listState = rememberLazyListState()

    fun showSource(next: String) {
        source = next
        revealFrom = null
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) showSource("my_models")
        uris.forEach { viewModel.importGgufFromUri(it, context) }
    }
    val pending = models.filter(ModelPresentation::hasTransfer)
    val runningIds = pending.filter(ModelPresentation::transferring).map { it.id }

    LaunchedEffect(runningIds) {
        val started = runningIds.filterNot { it in recentTransfers }
        recentTransfers = (started + recentTransfers).take(16)
        val newlyRunning = runningIds.any { it !in previousRunning.orEmpty() }
        if (newlyRunning && revealFrom == source) {
            if (source == "downloads") listState.scrollToItem(0)
            showSource("downloads")
        }
        previousRunning = runningIds
    }
    LaunchedEffect(source) { listState.scrollToItem(0) }

    val loadProfile = hardware?.let { profile ->
        val available = (profile.availableRamMb + viewModel.releasableGpuWeightsMb()).coerceAtMost(profile.totalRamMb)
        profile.copy(availableRamMb = available, safeModelRamLimitMb = ModelMemoryPlanner.budget(profile.totalRamMb, available))
    }
    val installed = models.filter { it.isInstalled }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    val library = models.filter { ModelLibrary.visibleInLibrary(it) && !it.isInstalled && !ModelPresentation.hasTransfer(it) }
    val recommendations = ModelPresentation.recommendations(
        library, loadProfile, generationParams.contextSize, resourcePolicy.maxMemoryMb
    )
    val transfers = ModelPresentation.transfers(models, recentTransfers)
    val visibleModels = when (source) {
        "downloads" -> ModelPresentation.byRam(library.filter { ModelPresentation.matches(it, capability) }, generationParams.contextSize, capability)
        "find" -> emptyList()
        else -> installed.filter { it.name.contains(installedQuery.trim(), ignoreCase = true) }
    }
    val loadedId = active?.id.takeIf { telemetry.isModelLoaded }
    val modelBusy = loading != null || deletingId != null || telemetry.isRunning

    fun openAssignments(model: ModelEntity? = null) {
        assignmentModelId = model?.id
        showAssignments = true
    }

    fun download(model: ModelEntity) {
        revealFrom = source
        viewModel.downloadModel(model)
    }

    val transferBadge = pending.size + approvals.count { approval ->
        models.any { it.id == approval.modelId && !it.isInstalled }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            val activeTabKey = if (source == "my_models") "my_models" else "downloads"
            SegmentedTabs(
                items = listOf("my_models", "downloads"),
                selected = activeTabKey,
                label = { if (it == "my_models") "Downloaded" else "Download" },
                onSelect = { showSource(it) },
                badge = { key -> if (key == "downloads" && transferBadge > 0) transferBadge.toString() else null },
                itemModifier = { key -> Modifier.testTag("model_source_$key") }
            )
        }

        LazyColumn(
            Modifier.weight(1f).testTag("models_list"),
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("summary") {
                ModelCollectionSummary(
                    title = when (source) {
                        "my_models" -> "On this device"
                        "downloads" -> "Model catalog"
                        else -> "Search Hugging Face"
                    },
                    storage = when (source) {
                        "my_models" -> "${installed.size} installed · ${ModelPresentation.size(installed.sumOf { it.fileSizeMb })} on device"
                        else -> hardware?.let { "${ModelPresentation.size((it.internalStorageFreeGb * 1024).toLong())} storage free" }
                    },
                    memory = hardware?.let { "${ModelPresentation.size(it.availableRamMb)} RAM free" },
                    totalRamMb = hardware?.totalRamMb,
                    availableRamMb = hardware?.availableRamMb,
                    onImport = if (source == "my_models") ({ picker.launch(arrayOf("*/*")) }) else null
                )
            }

            when (source) {
                "my_models" -> item("installed_controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (installed.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { openAssignments() },
                                modifier = Modifier.fillMaxWidth().testTag("model_assignments"),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Icon(Icons.Default.Tune, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("AI assignments")
                            }
                        }
                        if (installed.size >= 4 || installedQuery.isNotBlank()) {
                            OutlinedTextField(
                                value = installedQuery,
                                onValueChange = { installedQuery = it },
                                placeholder = { Text("Search installed models") },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (installedQuery.isNotBlank()) {
                                        IconButton(onClick = { installedQuery = "" }) {
                                            Icon(Icons.Default.Close, "Clear", Modifier.size(18.dp))
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().testTag("search_installed_models")
                            )
                        }
                    }
                }

                "downloads" -> {
                    item("download_approvals") { DownloadRequests(viewModel, models) }
                    if (transfers.isNotEmpty()) {
                        item("queue") { SectionLabel("Download activity") }
                        items(transfers, key = { "transfer_${it.id}" }) { model ->
                            ModelCollectionCard(
                                model, true, loadedId == model.id, loading == model.id, modelBusy,
                                loadProfile, generationParams.contextSize, ModelPresentation.ALL,
                                hardware?.let { ModelLibrary.canDownload(model, it) } ?: true,
                                primaryId == model.id, fallbackId == model.id, ModelPresentation.assignments(model, settings),
                                downloadErrors[model.id], details = { detailsId = model.id }, assign = { openAssignments(model) },
                                use = { viewModel.switchModel(model) }, download = { download(model) },
                                pause = { viewModel.cancelDownload(model.id) }, deletePartial = { partialDelete = model }
                            )
                        }
                    }
                    item("catalog_controls") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { showSource("find") },
                                modifier = Modifier.fillMaxWidth().testTag("model_source_find"),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Search Hugging Face")
                            }
                            CapabilityFilters(
                                capability,
                                listOf(ModelPresentation.ALL, "Text", "Vision", "Voice", "Audio", "Embeddings")
                                    .filter { filter -> filter == ModelPresentation.ALL || library.any { ModelPresentation.matches(it, filter) } }
                            ) {
                                capability = it
                            }
                        }
                    }
                }

                "find" -> item("hub") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(
                            onClick = { showSource("downloads") },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Back to models")
                        }
                        val query by viewModel.hfSearchQuery.collectAsState()
                        val results by viewModel.hfSearchResults.collectAsState()
                        val searching by viewModel.isHfSearching.collectAsState()
                        val repo by viewModel.selectedHfRepo.collectAsState()
                        val files by viewModel.hfRepoGgufFiles.collectAsState()
                        val loadingFiles by viewModel.isLoadingRepoFiles.collectAsState()
                        HuggingFaceDiscoveryCard(
                            query, results, searching, repo, files, loadingFiles,
                            { viewModel.setHfSearchQuery(it) }, { viewModel.searchHuggingFace(it) },
                            { viewModel.selectHfRepo(it) }, { viewModel.clearHfRepoSelection() },
                            { id, file -> revealFrom = source; viewModel.addAndDownloadHfModel(id, file) },
                            initiallyExpanded = true, availableRamMb = loadProfile?.safeModelRamLimitMb
                        )
                    }
                }
            }

            if (visibleModels.isEmpty() && source != "find") item("empty") {
                ScreenCard {
                    Icon(Icons.Default.Inventory2, null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        when {
                            source == "downloads" -> "No more models for this filter"
                            installedQuery.isNotBlank() -> "No matching installed models"
                            else -> "No models installed"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (source == "my_models" && installedQuery.isBlank()) {
                        Text(
                            "Use Download to find a model, or import a file.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            items(visibleModels, key = { it.id }) { model ->
                val filter = capability.takeIf { source == "downloads" } ?: ModelPresentation.ALL
                ModelCollectionCard(
                    model, false, loadedId == model.id, loading == model.id, modelBusy,
                    loadProfile, generationParams.contextSize, filter, hardware?.let { ModelLibrary.canDownload(model, it) } ?: true,
                    primaryId == model.id, fallbackId == model.id, ModelPresentation.assignments(model, settings),
                    downloadErrors[model.id], details = { detailsId = model.id }, assign = { openAssignments(model) },
                    use = { viewModel.switchModel(model) },
                    download = {
                        if (ModelPresentation.transferring(model)) showSource("downloads") else download(model)
                    },
                    pause = { viewModel.cancelDownload(model.id) }, deletePartial = { partialDelete = model },
                    recommendedFor = recommendations[model.id].orEmpty(), memoryCapMb = resourcePolicy.maxMemoryMb
                )
            }
        }
    }

    if (showAssignments) {
        MyAiSetup(viewModel, models, installed.firstOrNull { it.id == assignmentModelId }) {
            showAssignments = false
        }
    }

    detailsId?.let { id -> models.firstOrNull { it.id == id } }?.let { model ->
        AlertDialog(
            onDismissRequest = { detailsId = null },
            title = { Text(model.name) },
            text = {
                Column(
                    Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(model.description, style = MaterialTheme.typography.bodyMedium)
                    ModelLibrary.metadata(model)?.let { meta ->
                        Text(
                            "${meta.developer} · v${meta.version} · ${meta.releaseStatus}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Capabilities: ${model.capabilities}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Engines: ${meta.supportedEngines.joinToString(", ")} · Profiles: ${meta.reasoningProfiles.joinToString("/")}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (meta.benchmarkSummary.isNotBlank()) {
                            Text("Benchmarks: ${meta.benchmarkSummary}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val memoryContext = ModelPresentation.loadContext(model, generationParams.contextSize)
                    Text(
                        "${ModelPresentation.size(model.fileSizeMb)} download · ~${ModelPresentation.size(ModelPresentation.estimatedRam(model, generationParams.contextSize))} RAM",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val mediaLabels = TaskModels.capabilities(model).intersect(TaskModels.mediaTypes)
                    if (mediaLabels.isNotEmpty()) {
                        Text("Choose Vision, Voice or Audio in Download to see RAM for that task.", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "RAM changes with context size and processor. GPU shares system memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    loadProfile?.let { profile ->
                        ModelLibrary.incompatibilityReason(model, profile, memoryContext)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Text("${model.quantization} · ${model.contextLength} token model context", style = MaterialTheme.typography.bodySmall)
                    Text("Integrity: ${model.checksumVerificationStatus}", style = MaterialTheme.typography.bodySmall)
                    downloadErrors[model.id]?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    model.huggingFaceRepo?.let { repo ->
                        TextButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/$repo")))
                        }) { Text("Model source and license") }
                    }
                    if (model.isInstalled && TaskType.TEXT_GENERATION in TaskModels.capabilities(model) && active?.id != model.id && secondary?.id != model.id && (ModelLibrary.isBiModel(model) || ModelLibrary.category(model) != "EXPERIMENTAL")) {
                        TextButton(onClick = { viewModel.setSecondaryModel(model); detailsId = null }) {
                            Text("Use as low-memory fallback")
                        }
                    }
                    if (model.isInstalled) {
                        TextButton(
                            onClick = { viewModel.verifyModelChecksum(model) },
                            enabled = verifying == null && deletingId == null
                        ) { Text(if (verifying == model.id) "Verifying…" else "Verify file") }
                    }
                    if (model.isInstalled || model.isCustom) {
                        TextButton(
                            onClick = { detailsId = null; deleting = model },
                            modifier = Modifier.testTag("delete_model_${model.id}"),
                            enabled = deletingId == null && loading == null && verifying == null && !(active?.id == model.id && telemetry.isRunning),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("Delete from device") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { detailsId = null }) { Text("Done") } }
        )
    }

    partialDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { partialDelete = null },
            title = { Text("Delete partial download?") },
            text = { Text("Remove the unfinished download for ${model.name}. Any complete installed model is kept.") },
            confirmButton = {
                TextButton(
                    onClick = { partialDelete = null; viewModel.deletePartialDownload(model) },
                    modifier = Modifier.testTag("confirm_delete_partial")
                ) { Text("Delete partial") }
            },
            dismissButton = { TextButton(onClick = { partialDelete = null }) { Text("Cancel") } }
        )
    }

    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${model.name}?") },
            text = {
                Text(buildString {
                    append("This removes the model from this device and frees its storage. ")
                    if (active?.id == model.id) append("The model will be unloaded. ")
                    append(
                        if (model.isCustom && model.downloadUrl.isNullOrBlank())
                            "You can import the original file again. Your original file stays where you imported it from."
                        else "You can download it again later."
                    )
                })
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.uninstallModel(model); deleting = null },
                    modifier = Modifier.testTag("confirm_delete_model")
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }

    if (terms != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissModelTerms() },
            title = { Text("Gemma model terms") },
            text = {
                Column {
                    Text("Review Google’s Gemma terms and use policy before downloading or using this model.")
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ai.google.dev/gemma/terms")))
                    }) { Text("Read terms") }
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ai.google.dev/gemma/prohibited_use_policy")))
                    }) { Text("Read use policy") }
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.acceptModelTerms() }) { Text("Accept and continue") } },
            dismissButton = { TextButton(onClick = { viewModel.dismissModelTerms() }) { Text("Cancel") } }
        )
    }
}
