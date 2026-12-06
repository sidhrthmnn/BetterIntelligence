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
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Public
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
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val activeCloud = cloudSettings.activeCloudOrNull()
    val context = LocalContext.current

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
        if (newlyRunning && revealFrom == source && source == "hub") {
            showSource("my_models")
        }
        previousRunning = runningIds
    }
    LaunchedEffect(source) {
        listState.scrollToItem(0)
        if (source == "hub") viewModel.loadTrendingHuggingFaceIfNeeded()
    }

    val loadProfile = hardware?.let { profile ->
        val available = (profile.availableRamMb + viewModel.releasableGpuWeightsMb()).coerceAtMost(profile.totalRamMb)
        profile.copy(availableRamMb = available, safeModelRamLimitMb = ModelMemoryPlanner.budget(profile.totalRamMb, available))
    }
    val installed = models.filter { it.isInstalled }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    val biCatalog = models.filter { ModelLibrary.visibleInLibrary(it) && !ModelPresentation.hasTransfer(it) }
        .sortedWith(compareBy<ModelEntity> { !it.isInstalled }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    val recommendations = ModelPresentation.recommendations(
        biCatalog.filter { !it.isInstalled }, loadProfile, generationParams.contextSize, resourcePolicy.maxMemoryMb
    )
    val transfers = ModelPresentation.transfers(models, recentTransfers)
    val visibleModels = when (source) {
        "bi" -> biCatalog
        "my_models" -> installed.filter { it.name.contains(installedQuery.trim(), ignoreCase = true) }
        else -> emptyList()
    }
    val loadedId = if (activeCloud == null && telemetry.isModelLoaded) active?.id else null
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
            SegmentedTabs(
                items = listOf("my_models", "bi", "hub", "cloud"),
                selected = source,
                label = {
                    when (it) {
                        "my_models" -> "Local"
                        "bi" -> "BI"
                        "hub" -> "Hub"
                        else -> "Cloud"
                    }
                },
                onSelect = { showSource(it) },
                badge = { key ->
                    when {
                        key == "my_models" && transferBadge > 0 -> transferBadge.toString()
                        key == "cloud" && activeCloud != null -> "ON"
                        else -> null
                    }
                },
                itemModifier = { key -> Modifier.testTag("model_source_$key") }
            )
        }

        LazyColumn(
            Modifier.weight(1f).testTag("models_list"),
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (source in setOf("my_models", "bi", "hub")) {
                item("summary") {
                    ModelCollectionSummary(
                        title = when (source) {
                            "my_models" -> "On this device"
                            "bi" -> "BI One Library"
                            else -> "Hugging Face Hub"
                        },
                        storage = when (source) {
                            "my_models" -> "${installed.size} installed · ${ModelPresentation.size(installed.sumOf { it.fileSizeMb })} used"
                            else -> hardware?.let { "${ModelPresentation.size((it.internalStorageFreeGb * 1024).toLong())} storage free" }
                        },
                        memory = hardware?.let { "${ModelPresentation.size(it.availableRamMb)} RAM free" },
                        totalRamMb = hardware?.totalRamMb,
                        availableRamMb = hardware?.availableRamMb,
                        onImport = if (source == "my_models") ({ picker.launch(arrayOf("*/*")) }) else null
                    )
                }
            }

            when (source) {
                "my_models" -> {
                    if (activeCloud != null) {
                        item("active_cloud_banner") {
                            ScreenCard {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Cloud, null, tint = MaterialTheme.colorScheme.primary)
                                        Column {
                                            Text(
                                                "Cloud active · ${activeCloud.first.provider.shortName}",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                "${activeCloud.second} is answering Better Intelligence chat only. Connected apps use local models. Tap Use on a local model to switch back.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    TextButton(onClick = { viewModel.selectLocalMode() }) {
                                        Text("Use Local")
                                    }
                                }
                            }
                        }
                    }

                    item("download_approvals_local") { DownloadRequests(viewModel, models) }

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

                    item("installed_controls") {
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
                }

                "bi" -> {
                    item("bi_intro") {
                        SectionLabel("Flagship BI models")
                    }
                    item("download_approvals_bi") { DownloadRequests(viewModel, models) }
                }

                "hub" -> item("hub") {
                    val query by viewModel.hfSearchQuery.collectAsState()
                    val results by viewModel.hfSearchResults.collectAsState()
                    val searching by viewModel.isHfSearching.collectAsState()
                    val repo by viewModel.selectedHfRepo.collectAsState()
                    val files by viewModel.hfRepoGgufFiles.collectAsState()
                    val loadingFiles by viewModel.isLoadingRepoFiles.collectAsState()
                    val formatFilter by viewModel.hfFormatFilter.collectAsState()
                    val sortBy by viewModel.hfSortBy.collectAsState()
                    HuggingFaceDiscoveryCard(
                        searchQuery = query,
                        searchResults = results,
                        isSearching = searching,
                        selectedRepoId = repo,
                        repoGgufFiles = files,
                        isLoadingFiles = loadingFiles,
                        onSearchQueryChange = { viewModel.setHfSearchQuery(it) },
                        onSearch = { viewModel.searchHuggingFace(it) },
                        onSelectRepo = { viewModel.selectHfRepo(it) },
                        onClearRepoSelection = { viewModel.clearHfRepoSelection() },
                        onDownloadGgufFile = { id, file ->
                            revealFrom = source
                            viewModel.addAndDownloadHfModel(id, file)
                        },
                        initiallyExpanded = true,
                        availableRamMb = loadProfile?.safeModelRamLimitMb,
                        formatFilter = formatFilter,
                        sortBy = sortBy,
                        onFormatFilterChange = { viewModel.setHfFormatFilter(it) },
                        onSortByChange = { viewModel.setHfSortBy(it) },
                        installedFilenames = installed.map { it.filename }.toSet()
                    )
                }

                "cloud" -> item("cloud_tab") {
                    CloudModelsScreen(viewModel = viewModel, embedded = true)
                }
            }

            if (visibleModels.isEmpty() && source in setOf("my_models", "bi")) {
                item("empty") {
                    ScreenCard {
                        Icon(Icons.Default.Inventory2, null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            when {
                                source == "bi" -> "BI models unavailable"
                                installedQuery.isNotBlank() -> "No matching installed models"
                                else -> "No local models installed"
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (source == "my_models" && installedQuery.isBlank()) {
                            Text(
                                "Download BI One from the BI tab, browse open models in Hub, or import a GGUF/LiteRT-LM file.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            items(visibleModels, key = { "${source}_${it.id}" }) { model ->
                ModelCollectionCard(
                    model = model,
                    inDownloads = source == "bi",
                    loaded = loadedId == model.id,
                    loading = loading == model.id,
                    busy = modelBusy,
                    profile = loadProfile,
                    contextSize = generationParams.contextSize,
                    filter = ModelPresentation.ALL,
                    canDownload = hardware?.let { ModelLibrary.canDownload(model, it) } ?: true,
                    defaultText = primaryId == model.id,
                    textFallback = fallbackId == model.id,
                    assignments = ModelPresentation.assignments(model, settings),
                    error = downloadErrors[model.id],
                    details = { detailsId = model.id },
                    assign = { openAssignments(model) },
                    use = { viewModel.switchModel(model) },
                    download = {
                        if (ModelPresentation.transferring(model)) showSource("my_models") else download(model)
                    },
                    pause = { viewModel.cancelDownload(model.id) },
                    deletePartial = { partialDelete = model },
                    recommendedFor = recommendations[model.id].orEmpty(),
                    memoryCapMb = resourcePolicy.maxMemoryMb
                )
            }

            if (source == "bi") {
                item("bi_hub_shortcut") {
                    ScreenCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Public, null, tint = MaterialTheme.colorScheme.secondary)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Want Qwen, Llama, Gemma, or DeepSeek?", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Browse and download any GGUF or LiteRT-LM model directly in the Hub tab.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = { showSource("hub") },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("open_hub_from_bi_btn")
                            ) {
                                Text("Open Hub")
                            }
                        }
                    }
                }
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
                        Text("RAM changes with image or voice workloads.", style = MaterialTheme.typography.bodySmall)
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
