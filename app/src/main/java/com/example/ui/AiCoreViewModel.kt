package com.example.ui

import android.app.Application
import com.example.data.AppearanceMode
import com.example.tasks.CapabilitySettings
import com.example.tasks.ModelDownloadApproval
import com.example.tasks.TaskAccess
import com.example.tasks.TaskModels
import com.example.tasks.TaskResourcePolicy
import com.example.tasks.TaskType
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.example.cloud.CloudProviderId
import com.example.cloud.CloudSettingsState
import com.example.data.AiCoreRepository
import com.example.data.ClientAppPolicyEntity
import com.example.data.HardwarePerformanceLogEntity
import com.example.data.IpcLogEntity
import com.example.data.ModelEntity
import com.example.engine.BackendType
import com.example.engine.DeviceTier
import com.example.engine.GenerationParams
import com.example.engine.GgufMetadata
import com.example.engine.GgufParser
import com.example.engine.HardwareAnalyzer
import com.example.engine.HardwareProfile
import com.example.engine.HardwareTelemetry
import com.example.engine.HardwareValidator
import com.example.engine.ChecksumVerificationResult
import com.example.engine.HuggingFaceGgufFile
import com.example.engine.HuggingFaceModelSearchResult
import com.example.engine.ModelMemoryPlanner
import com.example.engine.ModelRecommendation
import com.example.engine.ModelTierDecision
import com.example.engine.ModelTierRole
import com.example.engine.QuantizationType
import com.example.engine.StreamTokenListener
import com.example.engine.SupportedEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileOutputStream

enum class AppTab(val title: String) {
    CHAT("Better Intelligence"),
    OPTIMISE("Optimise your AI"),
    MODELS("Models"),
    CONNECT("Connected apps"),
    SETTINGS("Settings"),
    ASSIGNED("Assigned models"),
    ROLE_PICKER("Choose model"),
    LOCAL_DEFAULTS("On-device defaults"),
    APPEARANCE("Appearance"),
    PRIVACY("Privacy & data"),
    ADVANCED("Advanced & about"),
    CLOUD_APIS("Cloud API keys"),
    CLOUD_PROVIDER_SETUP("Cloud provider"),
    CLOUD_MODEL_PICKER("Select model"),
    MEMORY("Personalisation"),
    MEMORY_PERFORMANCE("Memory & performance"),
    TRANSFER("Import conversations")
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AiCoreViewModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {

    private val repository = AiCoreRepository.getInstance(application)
    private val parser = GgufParser()

    val taskSettings = repository.taskSettings.values
    val taskResourcePolicy = repository.taskSettings.resourcePolicy
    val modelDownloadApprovals = repository.taskSettings.downloadApprovals
    val taskActivity = repository.recentIpcLogs
    internal val clientWork = repository.clientRequests.work
    internal val modelLoadCount = repository.modelLoadingCount
    internal val preparation = repository.clientPreparation.state
    internal val connectedAppsSnapshot = repository.connectedAppsSnapshot

    fun refreshConnectedApps(@Suppress("UNUSED_PARAMETER") userInitiated: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.refreshConnectedApps()
            readMemoryDiagnostics()
        }
    }

    internal fun approveDetectedApp(app: com.example.data.InstalledClientInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!repository.approveDetectedClient(app)) {
                _userMessage.value = "This app changed or is no longer available. Refresh and try again."
            }
            repository.refreshConnectedApps()
        }
    }

    fun prepareConnectedRuntime() {
        if (repository.engine.telemetry.value.isRunning) {
            _userMessage.value = "AI is currently busy with a request."
            return
        }
        repository.clientPreparation.request()
    }

    fun updateTaskSettings(type: TaskType, transform: (CapabilitySettings) -> CapabilitySettings) {
        viewModelScope.launch(Dispatchers.IO) { repository.taskSettings.update(type, transform) }
    }

    fun setTaskResourcePolicy(settings: TaskResourcePolicy) {
        viewModelScope.launch(Dispatchers.IO) { repository.taskSettings.setResources(settings) }
    }

    fun reviewRequestedDownload(request: ModelDownloadApproval, approve: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (request !in repository.taskSettings.downloadApprovals.value) return@launch
            val model = repository.modelForDownload(request.modelId)
            val allowed = repository.taskAccessStatus(request.packageName, TaskAccess.DOWNLOAD) == "READY"
            repository.taskSettings.clearDownload(request)
            if (approve && allowed && model != null && !model.isInstalled) {
                withContext(Dispatchers.Main) { downloadModel(model) }
            }
        }
    }

    fun applyCapabilityCollection(text: ModelEntity, media: ModelEntity?, downloadMb: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val selected = listOfNotNull(text, media).distinctBy { it.id }.map { reviewed ->
                    val current = repository.modelForDownload(reviewed.id)
                    check(current != null && current.sha256Checksum == reviewed.sha256Checksum) { "Review the models again" }
                    current
                }
                val hardware = HardwareAnalyzer.analyze(getApplication())
                val pending = selected.filterNot { it.isInstalled }
                val actualDownloadMb = pending.sumOf { it.fileSizeMb }
                check(actualDownloadMb <= downloadMb && (pending.isEmpty() ||
                    actualDownloadMb + 128 <= hardware.internalStorageFreeGb * 1024)) { "Free storage or review a smaller collection" }
                val memoryCap = taskResourcePolicy.value.maxMemoryMb
                fun fits(estimate: Long) = estimate <= hardware.safeModelRamLimitMb && (memoryCap == 0 || estimate <= memoryCap)
                check(!hardware.isLowMemory && fits(TaskModels.estimateMb(text, TaskType.TEXT_GENERATION)) &&
                    (media == null || fits(TaskModels.estimateMb(media, TaskType.IMAGE_UNDERSTANDING)))) {
                    "Available memory changed. Check your device again before downloading."
                }
                check(selected.none(::needsTerms)) { "Accept the model terms in Models before adding it to your setup." }
                TaskModels.text.forEach { type -> repository.taskSettings.set(type, taskSettings.value.getValue(type).copy(primaryId = text.id)) }
                media?.let { model -> TaskModels.capabilities(model).intersect(TaskModels.mediaTypes).forEach { type ->
                    repository.taskSettings.set(type, taskSettings.value.getValue(type).copy(primaryId = model.id))
                } }
                pending.forEach { repository.startModelDownload(it) }
                _userMessage.value = if (pending.isEmpty()) "AI setup saved." else "AI setup saved. Downloads are queued."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _userMessage.value = e.message ?: "Could not save the AI setup." }
        }
    }

    val automaticSetup = repository.automaticSetup.state
    fun setDownloadsWifiOnly(value: Boolean) {
        com.example.service.DownloadQueueStore(getApplication()).setWifiOnly(value)
        com.example.service.ModelDownloadQueue.schedule(getApplication(), userInitiated = true, policyChanged = true)
    }
    val downloadsWifiOnly get() = com.example.service.DownloadQueueStore(getApplication()).wifiOnly()
    val backgroundDownloadsEnabled get() = com.example.service.DownloadQueueStore(getApplication()).backgroundDownloadsEnabled()
    fun setBackgroundDownloadsEnabled(value: Boolean) {
        com.example.service.DownloadQueueStore(getApplication()).setBackgroundDownloadsEnabled(value)
        com.example.service.ModelDownloadQueue.schedule(getApplication(), userInitiated = true, policyChanged = true)
    }
    val autoResumeDownloads get() = com.example.service.DownloadQueueStore(getApplication()).autoResumeEnabled()
    fun setAutoResumeDownloads(value: Boolean) {
        com.example.service.DownloadQueueStore(getApplication()).setAutoResumeEnabled(value)
    }
    val downloadNotificationsEnabled get() = com.example.service.DownloadQueueStore(getApplication()).notificationsEnabled()
    fun setDownloadNotificationsEnabled(value: Boolean) {
        com.example.service.DownloadQueueStore(getApplication()).setNotificationsEnabled(value)
    }
    fun updateClientPrimaryModel(policy: ClientAppPolicyEntity, modelId: Long?) {
        viewModelScope.launch {
            repository.clearClientCloud(policy.packageName)
            repository.updateConnectedPolicy(policy.packageName) { it.copy(primaryModelId = modelId) }
        }
    }
    fun assignClientCloudModel(policy: ClientAppPolicyEntity, provider: CloudProviderId, confirmedEndpoint: String) {
        viewModelScope.launch {
            runCatching {
                repository.assignClientCloud(policy.packageName, provider, confirmedEndpoint)
                repository.updateConnectedPolicy(policy.packageName) { it.copy(primaryModelId = null) }
                val model = repository.assignedClientCloud(policy.packageName)?.second ?: provider.defaultModel
                _userMessage.value = "${policy.appName} will use ${provider.shortName} · $model"
            }.onFailure { err ->
                _userMessage.value = err.message ?: "Configure ${provider.displayName} first."
            }
        }
    }
    fun updateClientFallbackModel(policy: ClientAppPolicyEntity, modelId: Long?) {
        viewModelScope.launch { repository.updateConnectedPolicy(policy.packageName) { it.copy(fallbackModelId = modelId) } }
    }
    fun recheckDevice() { viewModelScope.launch(Dispatchers.IO) { repository.automaticSetup.checkDevice() } }
    fun setUpAutomatically(wifiOnly: Boolean, reviewed: com.example.engine.AutomaticModelPair?) {
        val token = repository.automaticSetup.approvalToken()
        viewModelScope.launch(Dispatchers.IO) {
        runCatching { repository.automaticSetup.approve(wifiOnly, reviewed, token) }.onFailure { _userMessage.value = it.message }
    } }
    fun chooseModelsManually() { repository.automaticSetup.cancelPending(); repository.automaticSetup.dismiss(); selectTab(AppTab.MODELS) }
    fun rerunModelBenchmarks() { val token = repository.automaticSetup.approvalToken(); viewModelScope.launch(Dispatchers.IO) { repository.automaticSetup.rerun(token) } }
    fun deletePartialDownload(model: ModelEntity) {
        if (_deletingModelId.value != null) return
        _deletingModelId.value = model.id
        viewModelScope.launch(Dispatchers.IO) { try {
        runCatching { repository.deletePartialDownload(model.id) }.onSuccess { _userMessage.value = "Partial download deleted. Installed models were kept." }.onFailure { _userMessage.value = it.message }
        } finally { _deletingModelId.value = null } }
    }
    val allModels: StateFlow<List<ModelEntity>> = repository.allModels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val modelDownloadErrors = repository.downloadErrors

    val activeModel: StateFlow<ModelEntity?> = repository.activeModel
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val primaryModelId: StateFlow<Long?> = repository.preferencesRepository.primaryModelId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val secondaryModelId: StateFlow<Long?> = repository.preferencesRepository.secondaryModelId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val autoRamFallback: StateFlow<Boolean> = repository.preferencesRepository.autoRamFallback
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val secondaryModel: StateFlow<ModelEntity?> = combine(allModels, activeModel, primaryModelId, secondaryModelId) { models, active, primId, secId ->
        val primary = models.find { it.id == primId && it.isInstalled } ?: active
        models.find { it.id == secId && it.isInstalled && it.id != primary?.id }
            ?: ModelMemoryPlanner.pickDefaultSecondary(models, primary)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _activeTierDecision = MutableStateFlow<ModelTierDecision?>(null)
    val activeTierDecision: StateFlow<ModelTierDecision?> = _activeTierDecision.asStateFlow()

    val telemetry: StateFlow<HardwareTelemetry> = repository.engine.telemetry
    private val adaptiveMemory = checkNotNull(repository.engine.adaptiveMemory)
    internal val memoryOptions = adaptiveMemory.options
    private val _memoryDiagnostics = MutableStateFlow<com.example.engine.MemoryDiagnostics?>(null)
    internal val memoryDiagnostics: StateFlow<com.example.engine.MemoryDiagnostics?> = _memoryDiagnostics.asStateFlow()

    internal fun saveMemoryOptions(options: com.example.engine.MemoryOptions) {
        adaptiveMemory.save(options)
        refreshMemoryDiagnostics()
    }
    internal suspend fun readMemoryDiagnostics() = kotlinx.coroutines.withContext(Dispatchers.IO) {
        adaptiveMemory.diagnostics().also { _memoryDiagnostics.value = it }
    }
    internal fun refreshMemoryDiagnostics() {
        viewModelScope.launch { readMemoryDiagnostics() }
    }
    internal fun clearRuntimeCache() = viewModelScope.launch {
        _userMessage.value = try {
            if (repository.clearAdaptiveCache()) "Runtime cache cleared. Your downloads are still available."
            else "AI is in use. Wait for the current request to finish."
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { "Could not clear the runtime cache." }
        readMemoryDiagnostics()
    }

    val recentIpcLogs: StateFlow<List<IpcLogEntity>> = repository.recentIpcLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalIpcCalls: StateFlow<Int> = repository.totalIpcCalls
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val clientPolicies: StateFlow<List<ClientAppPolicyEntity>> = repository.clientPolicies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val appearance = repository.preferencesRepository.appearance.stateIn(viewModelScope, SharingStarted.Eagerly, AppearanceMode.AMOLED)
    val performanceLogs: StateFlow<List<HardwarePerformanceLogEntity>> = repository.allPerformanceLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val hardwareProfile: StateFlow<HardwareProfile?> = repository.hardwareProfile
    val modelRecommendation: StateFlow<ModelRecommendation?> = repository.modelRecommendation

    // Quantization & Performance Comparison filter/sort state
    private val _selectedQuantizationFilter = MutableStateFlow("ALL")
    val selectedQuantizationFilter: StateFlow<String> = _selectedQuantizationFilter.asStateFlow()

    private val _selectedSortMetric = MutableStateFlow("SPEED") // "SPEED", "RAM", "EFFICIENCY", "DATE"
    val selectedSortMetric: StateFlow<String> = _selectedSortMetric.asStateFlow()

    // Theme Mode: Dark (Pure OLED Black) vs Light (Pure Crisp White)

    // Active Navigation Tab
    private val navigation = (savedState.get<ArrayList<String>>("navigation")?.mapNotNull { runCatching { AppTab.valueOf(it) }.getOrNull() }
        ?.takeIf { it.firstOrNull() == AppTab.CHAT } ?: listOf(AppTab.CHAT)).toMutableList()
    private val _currentTab = MutableStateFlow(navigation.last())
    val currentTab: StateFlow<AppTab> = _currentTab.asStateFlow()
    private val _navigationDepth = MutableStateFlow(navigation.size)
    val navigationDepth: StateFlow<Int> = _navigationDepth.asStateFlow()

    // Model Filter state
    private val _modelSearchQuery = MutableStateFlow("")
    val modelSearchQuery: StateFlow<String> = _modelSearchQuery.asStateFlow()

    private val _modelCategoryFilter = MutableStateFlow("ALL")
    val modelCategoryFilter: StateFlow<String> = _modelCategoryFilter.asStateFlow()

    // Default inference settings shared with connected apps.
    private val _generationParams = MutableStateFlow(GenerationParams(contextSize = 2048, maxTokens = 256))
    val generationParams: StateFlow<GenerationParams> = _generationParams.asStateFlow()

    private val _reasoningProfile = MutableStateFlow(com.example.engine.ReasoningProfile.BALANCED)
    val reasoningProfile: StateFlow<com.example.engine.ReasoningProfile> = _reasoningProfile.asStateFlow()

    fun setReasoningProfile(profile: com.example.engine.ReasoningProfile) {
        _reasoningProfile.value = profile
        viewModelScope.launch { repository.preferencesRepository.saveReasoningProfile(profile) }
    }

    // Engine Manager state: llama.cpp (GGUF) vs LiteRT (TFLite)
    val selectedEngine: StateFlow<SupportedEngine> = repository.engineManager.selectedEngineType
    val processingMode = repository.engine.hardware.mode
    val accelerationCapabilities = repository.engine.hardware.capabilities
    val gpuLayerLimit = repository.engine.hardware.layerLimit

    fun setProcessingMode(mode: com.example.engine.ProcessingMode, layers: Int = gpuLayerLimit.value) {
        viewModelScope.launch(Dispatchers.IO) {
        runCatching { repository.engine.setProcessingMode(mode, layers) }
            .onSuccess { _userMessage.value = "Processing setting saved. Applies to the next request." }
            .onFailure { _userMessage.value = it.message }
        }
    }
    
    // Hardware Pre-flight Validation
    val hardwareValidation = HardwareValidator.validateEnvironment(application)

    // Benchmark state
    private val _benchmarkResult = MutableStateFlow<com.example.engine.BenchmarkResult?>(null)
    val benchmarkResult: StateFlow<com.example.engine.BenchmarkResult?> = _benchmarkResult.asStateFlow()

    private val _isBenchmarking = MutableStateFlow(false)
    val isBenchmarking: StateFlow<Boolean> = _isBenchmarking.asStateFlow()

    // Quality Preset: "FAST" (Q4_K_M), "BALANCED" (Q5_K_M), "QUALITY" (Q6_K / Q8_0)
    // Foreground Service & WakeLock for persistent background reasoning
    private val _isForegroundServiceEnabled = MutableStateFlow(true)
    val isForegroundServiceEnabled: StateFlow<Boolean> = _isForegroundServiceEnabled.asStateFlow()

    // Hugging Face Model Discovery & Verification State
    private val _hfSearchQuery = MutableStateFlow("")
    val hfSearchQuery: StateFlow<String> = _hfSearchQuery.asStateFlow()

    private val _hfSearchResults = MutableStateFlow<List<HuggingFaceModelSearchResult>>(emptyList())
    val hfSearchResults: StateFlow<List<HuggingFaceModelSearchResult>> = _hfSearchResults.asStateFlow()

    private val _isHfSearching = MutableStateFlow(false)
    val isHfSearching: StateFlow<Boolean> = _isHfSearching.asStateFlow()

    private val _selectedHfRepo = MutableStateFlow<String?>(null)
    val selectedHfRepo: StateFlow<String?> = _selectedHfRepo.asStateFlow()

    private val _hfRepoGgufFiles = MutableStateFlow<List<HuggingFaceGgufFile>>(emptyList())
    val hfRepoGgufFiles: StateFlow<List<HuggingFaceGgufFile>> = _hfRepoGgufFiles.asStateFlow()

    private val _isLoadingRepoFiles = MutableStateFlow(false)
    val isLoadingRepoFiles: StateFlow<Boolean> = _isLoadingRepoFiles.asStateFlow()

    private val _hfFormatFilter = MutableStateFlow("ALL")
    val hfFormatFilter: StateFlow<String> = _hfFormatFilter.asStateFlow()

    private val _hfSortBy = MutableStateFlow("downloads")
    val hfSortBy: StateFlow<String> = _hfSortBy.asStateFlow()

    val cloudSettings: StateFlow<CloudSettingsState> = repository.cloudStore.state

    private val _cloudBusyProvider = MutableStateFlow<CloudProviderId?>(null)
    val cloudBusyProvider: StateFlow<CloudProviderId?> = _cloudBusyProvider.asStateFlow()

    private val _verifyingModelId = MutableStateFlow<Long?>(null)
    val verifyingModelId: StateFlow<Long?> = _verifyingModelId.asStateFlow()

    private val _deletingModelId = MutableStateFlow<Long?>(null)
    val deletingModelId: StateFlow<Long?> = _deletingModelId.asStateFlow()

    // Developer Panel Visibility
    private val _isDeveloperPanelExpanded = MutableStateFlow(false)
    val isDeveloperPanelExpanded: StateFlow<Boolean> = _isDeveloperPanelExpanded.asStateFlow()

    // GGUF Inspector state
    private val _inspectingGguf = MutableStateFlow<GgufMetadata?>(null)
    val inspectingGguf: StateFlow<GgufMetadata?> = _inspectingGguf.asStateFlow()

    // IPC Simulator state
    // Toast / Action notification
    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()
    private val _loadingModelId = MutableStateFlow<Long?>(null)
    val loadingModelId: StateFlow<Long?> = _loadingModelId.asStateFlow()

    init {
        viewModelScope.launch { repository.preferencesRepository.foregroundEnabled.collect { _isForegroundServiceEnabled.value = it } }
        viewModelScope.launch { repository.preferencesRepository.generationPreferences.collect { _generationParams.value = it } }
        viewModelScope.launch {
            repository.preferencesRepository.reasoningProfile.collect { _reasoningProfile.value = it }
        }
        viewModelScope.launch {
            repository.awaitModelInitialization()
            withContext(Dispatchers.IO) {
                repository.automaticSetup.checkDevice()
            }
            if (!repository.automaticSetup.seen()) {
                repository.automaticSetup.dismiss()
            }
        }
        // Initial hardware analysis
        repository.analyzeHardware(application)

        // Observe and apply saved engine preference from DataStore
        viewModelScope.launch {
            repository.savedEnginePreference.collect { savedEngine ->
                if (!repository.engine.isReady()) repository.engineManager.selectEngine(savedEngine)
            }
        }
    }

    fun selectEngine(engine: SupportedEngine) {
        viewModelScope.launch {
            if (repository.engine.isReady() && (engine == SupportedEngine.LITERT) != repository.engine.isLiteRtLoaded()) {
                _userMessage.value = "Select a ${engine.formatBadge} model in Models to change inference engine."
                return@launch
            }
            repository.preferencesRepository.saveEnginePreference(engine)
            repository.engineManager.selectEngine(engine)
            _userMessage.value = "Active engine switched to ${engine.displayName} and saved to DataStore."
        }
    }

    fun setAppearance(value: AppearanceMode) { viewModelScope.launch { repository.preferencesRepository.saveAppearance(value) } }
    fun refreshHardwareDiagnostics() {
        repository.analyzeHardware(getApplication())
        refreshMemoryDiagnostics()
        val profile = repository.hardwareProfile.value
        val ram = profile?.availableRamMb ?: 0L
        val thermal = profile?.thermalStatus ?: "Nominal"
        _userMessage.value = "Hardware diagnostics updated: ${ram}MB RAM free • $thermal"
    }

    internal val assignmentRole get() = com.example.chat.Role.valueOf(savedState["assignmentRole"] ?: "PLANNER")
    internal fun editAssignment(role: com.example.chat.Role) {
        savedState["assignmentRole"] = role.name
        selectTab(AppTab.ROLE_PICKER)
    }

    internal fun assign(role: com.example.chat.Role, id: String?) {
        repository.cloudStore.assignRole(role.name, id)
        navigateBack()
    }

    internal suspend fun refreshCreationModels(): String {
        val provider = com.example.cloud.CloudProviderId.XAI
        val store = repository.cloudStore
        val key = store.getApiKey(provider) ?: return "Connect Grok first."
        return try {
            val ids = repository.cloudClient.creationModels(key)
            store.saveCreationModels(ids, key)
            if (ids.isEmpty()) "No Imagine models found for this account." else "Model list updated."
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) { "Couldn’t check Grok models. Check your key and connection." }
    }

    fun selectTab(tab: AppTab) {
        if (tab == _currentTab.value) return
        if (tab in setOf(AppTab.CHAT, AppTab.MODELS, AppTab.CONNECT, AppTab.SETTINGS)) {
            navigation.clear()
            navigation += AppTab.CHAT
        }
        if (tab != AppTab.CHAT) navigation += tab
        _currentTab.value = tab
        _navigationDepth.value = navigation.size
        savedState["navigation"] = ArrayList(navigation.map { it.name })
    }
    fun navigateBack() {
        if (navigation.size > 1) navigation.removeAt(navigation.lastIndex)
        _currentTab.value = navigation.last()
        _navigationDepth.value = navigation.size
        savedState["navigation"] = ArrayList(navigation.map { it.name })
    }

    fun runHardwareAnalysis() {
        repository.analyzeHardware(getApplication())
        _userMessage.value = "Hardware analysis completed successfully."
    }

    fun clearUserMessage() {
        _userMessage.value = null
    }

    fun setModelSearchQuery(query: String) {
        _modelSearchQuery.value = query
    }

    fun setModelCategoryFilter(filter: String) {
        _modelCategoryFilter.value = filter
    }

    fun updateGenerationParams(params: GenerationParams) {
        _generationParams.value = params
        viewModelScope.launch { repository.preferencesRepository.saveGenerationPreferences(params) }
    }

    fun toggleDeveloperPanel() {
        _isDeveloperPanelExpanded.value = !_isDeveloperPanelExpanded.value
    }

    fun unloadActiveModel() {
        if (repository.engine.telemetry.value.isRunning) { _userMessage.value = "Wait for the connected app to finish before unloading its model."; return }
        viewModelScope.launch {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { repository.unloadModel() }
                _activeTierDecision.value = null
                readMemoryDiagnostics()
                _userMessage.value = "Unloaded model from RAM. Memory reclaimed."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _userMessage.value = e.message
            }
        }
    }

    fun setQuantizationFilter(filter: String) {
        _selectedQuantizationFilter.value = filter
    }

    fun setSortMetric(metric: String) {
        _selectedSortMetric.value = metric
    }

    fun deletePerformanceLog(id: Long) {
        viewModelScope.launch {
            repository.deletePerformanceLog(id)
            _userMessage.value = "Performance metric log deleted."
        }
    }

    fun clearAllPerformanceLogs() {
        viewModelScope.launch {
            repository.clearPerformanceLogs()
            _userMessage.value = "Cleared all hardware performance metric logs."
        }
    }

    fun releasableGpuWeightsMb(): Long = repository.engine.releasableGpuWeightsMb()
    fun resetBackendDecisions() {
        viewModelScope.launch(Dispatchers.IO) {
        runCatching { repository.engine.resetBackendDecisions() }
            .onSuccess { _userMessage.value = "Backend measurements reset. Automatic will retest when resources allow." }
            .onFailure { _userMessage.value = it.message }
        }
    }

    fun runBenchmark() {
        if (_isBenchmarking.value || repository.engine.telemetry.value.isRunning) return
        _isBenchmarking.value = true
        _userMessage.value = "Running automated device benchmark..."
        
        viewModelScope.launch {
            try {
                val result = repository.engine.runBenchmark(
                    contextLength = _generationParams.value.contextSize
                )
                _benchmarkResult.value = result
                
                // Automatically tune runtime parameters to identified sweet spot
                _generationParams.value = _generationParams.value.copy(
                    threads = result.recommendedThreads,
                    contextSize = result.recommendedContext
                )

                // Persist benchmark metric log to Room database
                val active = activeModel.value
                val profile = com.example.engine.HardwareAnalyzer.analyze(getApplication())
                val log = HardwarePerformanceLogEntity(
                    modelName = active?.name ?: result.modelName,
                    filename = active?.filename ?: "${result.modelName.lowercase().replace(' ', '-')}.gguf",
                    architecture = active?.architecture ?: "gguf",
                    quantization = active?.quantization ?: "Q4_K_M",
                    parameterCount = active?.parameterCount ?: "1.0B",
                    tokensPerSecond = result.generationTokSec,
                    promptProcessingTokSec = result.promptProcessingTokSec,
                    timeToFirstTokenMs = result.promptLatencyMs,
                    peakRamMb = result.ramUsageMb.toLong(),
                    ramAvailableAtTestMb = profile.availableRamMb,
                    batteryTemperatureC = profile.batteryTemperatureC,
                    thermalState = profile.thermalStatus,
                    threadCount = result.recommendedThreads,
                    gpuLayers = result.recommendedGpuLayers,
                    deviceModel = profile.deviceModel,
                    chipsetAbi = profile.cpuAbi,
                    testType = "BENCHMARK_RUN",
                    efficiencyScore = if (result.ramUsageMb > 0) result.generationTokSec / (result.ramUsageMb / 1024f) else result.generationTokSec,
                    timestamp = System.currentTimeMillis()
                )
                repository.logPerformance(log)

                _userMessage.value = "Benchmark saved: ${String.format("%.1f", result.generationTokSec)} tok/s logged to device history."
            } catch (e: Exception) {
                _userMessage.value = "Benchmark failed: ${e.message}"
            } finally {
                _isBenchmarking.value = false
            }
        }
    }

    fun runBenchmarkForModel(model: ModelEntity) {
        if (_isBenchmarking.value || repository.engine.telemetry.value.isRunning) return
        _isBenchmarking.value = true
        _userMessage.value = "Benchmarking ${model.name} (${model.quantization}) on hardware..."

        viewModelScope.launch {
            try {
                val log = repository.runAndSaveBenchmarkForModel(
                    model = model,
                    contextSize = _generationParams.value.contextSize
                )
                _userMessage.value = "Saved log for ${model.name}: ${String.format("%.1f", log.tokensPerSecond)} tok/s (${log.quantization})."
            } catch (e: Exception) {
                _userMessage.value = "Failed to benchmark ${model.name}: ${e.message}"
            } finally {
                _isBenchmarking.value = false
            }
        }
    }

    fun applyBenchmarkSettings() {
        val bench = _benchmarkResult.value ?: return
        _generationParams.value = _generationParams.value.copy(
            threads = bench.recommendedThreads,
            contextSize = bench.recommendedContext
        )
        _userMessage.value = "Saved ${bench.recommendedThreads} CPU threads and ${bench.recommendedContext} context. AI Processing Mode manages GPU offloading."
    }

    fun switchModel(model: ModelEntity) {
        if (repository.engine.telemetry.value.isRunning) { _userMessage.value = "Wait for the connected app to finish before switching models."; return }
        if (_loadingModelId.value != null || _deletingModelId.value != null) return
        if (needsTerms(model)) { _licenseModel.value = model; return }
        _loadingModelId.value = model.id
        viewModelScope.launch {
            try {
                repository.switchActiveModel(model)
                _activeTierDecision.value = null
                _userMessage.value = "Loaded ${model.name} as Primary model. On-device inference is ready."
            } catch (e: Exception) { _userMessage.value = e.message ?: "Unable to load model" }
            finally { _loadingModelId.value = null }
        }
    }

    fun setSecondaryModel(model: ModelEntity?) {
        viewModelScope.launch {
            repository.setSecondaryModel(model)
            _userMessage.value = if (model != null) "Set ${model.name.substringBefore(" · ")} as Secondary fallback model."
                else "Secondary model reset to automatic selection."
        }
    }

    fun setAutoRamFallback(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesRepository.saveAutoRamFallback(enabled)
            _userMessage.value = if (enabled) "Automatic Secondary model fallback enabled for low RAM."
                else "Automatic Secondary model fallback disabled."
        }
    }

    fun restoreBaseModel() {
        viewModelScope.launch {
            val base = repository.allModels.first().firstOrNull { it.isBaseModel } ?: return@launch
            if (base.isInstalled) switchModel(base) else downloadModel(base)
        }
    }

    private val _licenseModel = MutableStateFlow<ModelEntity?>(null)
    val licenseModel: StateFlow<ModelEntity?> = _licenseModel.asStateFlow()
    private fun needsTerms(model: ModelEntity): Boolean = model.architecture.startsWith("gemma") && !model.architecture.startsWith("gemma4") &&
        !getApplication<Application>().getSharedPreferences("model_terms", Context.MODE_PRIVATE).getBoolean("gemma", false)
    fun dismissModelTerms() { _licenseModel.value = null }
    fun acceptModelTerms() {
        val model = _licenseModel.value ?: return
        getApplication<Application>().getSharedPreferences("model_terms", Context.MODE_PRIVATE).edit().putBoolean("gemma", true).apply()
        _licenseModel.value = null
        if (model.isInstalled) switchModel(model) else downloadModel(model)
    }

    fun downloadModel(model: ModelEntity) {
        if (needsTerms(model)) { _licenseModel.value = model; return }
        viewModelScope.launch {
            try {
                repository.startModelDownload(model)
                _userMessage.value = "Queued ${model.name} for download."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _userMessage.value = e.message ?: "Could not queue this download." }
        }
    }

    fun cancelDownload(modelId: Long) {
        viewModelScope.launch {
            try {
                repository.cancelModelDownload(modelId)
                _userMessage.value = "Download paused."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _userMessage.value = e.message ?: "Could not pause this download." }
        }
    }

    private var hfSearchJob: Job? = null
    private var hfRepoJob: Job? = null

    fun setHfSearchQuery(query: String) {
        if (_hfSearchQuery.value == query) return
        _hfSearchQuery.value = query
        if (query.isBlank()) {
            searchHuggingFace("")
        }
    }

    fun setHfFormatFilter(filter: String) {
        if (_hfFormatFilter.value == filter) return
        _hfFormatFilter.value = filter
        searchHuggingFace(_hfSearchQuery.value)
    }

    fun setHfSortBy(sort: String) {
        if (_hfSortBy.value == sort) return
        _hfSortBy.value = sort
        searchHuggingFace(_hfSearchQuery.value)
    }

    fun loadTrendingHuggingFaceIfNeeded() {
        if (_hfSearchResults.value.isEmpty() && !_isHfSearching.value) {
            searchHuggingFace(_hfSearchQuery.value)
        }
    }

    fun searchHuggingFace(query: String = _hfSearchQuery.value) {
        hfSearchJob?.cancel()
        val q = query.trim()
        val directRepo = if (q.isNotBlank()) runCatching { com.example.engine.HuggingFaceCatalog.normalizeRepo(q) }.getOrNull() else null
        if (directRepo != null) {
            _isHfSearching.value = false
            selectHfRepo(directRepo)
            return
        }
        val formatFilter = _hfFormatFilter.value
        val sortBy = _hfSortBy.value
        hfSearchJob = viewModelScope.launch {
            _isHfSearching.value = true
            try {
                val results = repository.searchHuggingFaceHub(q, formatFilter, sortBy)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                _hfSearchResults.value = results
                if (results.isEmpty() && q.isNotBlank()) {
                    _userMessage.value = "No compatible model packages found for '$q'."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _userMessage.value = "Hugging Face search failed: ${e.message}"
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext().isActive) _isHfSearching.value = false
            }
        }
    }

    private val _editingCloudProvider = MutableStateFlow(
        savedState.get<String>("editing_cloud_provider")?.let(CloudProviderId::fromName)
    )
    val editingCloudProvider: StateFlow<CloudProviderId?> = _editingCloudProvider.asStateFlow()

    private val _modelsTabSource = MutableStateFlow(
        savedState.get<String>("models_tab_source") ?: "my_models"
    )
    val modelsTabSource: StateFlow<String> = _modelsTabSource.asStateFlow()

    fun setModelsTabSource(source: String) {
        _modelsTabSource.value = source
        savedState["models_tab_source"] = source
    }

    fun openCloudProvider(provider: CloudProviderId) {
        _editingCloudProvider.value = provider
        savedState["editing_cloud_provider"] = provider.name
        selectTab(AppTab.CLOUD_PROVIDER_SETUP)
    }

    fun openCloudModelPicker(provider: CloudProviderId) {
        _editingCloudProvider.value = provider
        savedState["editing_cloud_provider"] = provider.name
        selectTab(AppTab.CLOUD_MODEL_PICKER)
    }

    fun selectProviderModel(provider: CloudProviderId, modelId: String): Boolean =
        runCatching {
            repository.cloudStore.setSelectedModel(provider, modelId)
            val clean = modelId.trim()
            val msg = "Model set to $clean."
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
            true
        }.getOrElse { err ->
            val msg = err.message ?: "Enter a valid model ID."
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
            false
        }

    fun saveCloudConfig(
        provider: CloudProviderId,
        apiKey: String?,
        modelId: String,
        customBaseUrl: String
    ) {
        runCatching {
            repository.cloudStore.saveProviderConfig(provider, apiKey, modelId, customBaseUrl)
            val msg = "Saved ${provider.shortName} configuration."
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
        }.onFailure { err ->
            val msg = err.message ?: "Failed to save ${provider.shortName} settings."
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
        }
    }

    fun deleteCloudApiKey(provider: CloudProviderId) {
        repository.cloudStore.deleteApiKey(provider)
        _userMessage.value = "${provider.shortName} API key removed."
    }

    fun selectLocalMode() {
        repository.cloudStore.selectLocal()
        _userMessage.value = "Switched to on-device local models."
    }

    fun selectCloudModel(provider: CloudProviderId, modelId: String?, confirmedEndpoint: String) {
        runCatching {
            repository.cloudStore.selectCloud(provider, modelId, confirmedEndpoint)
            val chosen = modelId?.takeIf { it.isNotBlank() } ?: provider.defaultModel
            val msg = "Active model: ${provider.shortName} · $chosen"
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
        }.onFailure { err ->
            val msg = err.message ?: "Configure ${provider.displayName} first."
            repository.cloudStore.setProviderStatus(provider, msg)
            _userMessage.value = msg
        }
    }

    fun setCloudWebSearchDefault(enabled: Boolean) {
        repository.cloudStore.setCloudWebSearchDefault(enabled)
    }

    fun connectCloudProvider(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        modelId: String,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, modelId, customBaseUrl)
                val state = repository.cloudStore.state.value.providerState(provider)
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter an API key first.")
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                if (!provider.supportsFetchModels) {
                    val msg = "Saved ${provider.shortName} key · Ready to use."
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                    return@launch
                }
                val fetchedResult = runCatching { repository.cloudClient.fetchModels(provider, base, key) }
                fetchedResult.onSuccess { fetched ->
                    repository.cloudStore.updateFetchedModels(provider, fetched)
                    val chosen = modelId.trim().takeIf { it.isNotBlank() }
                        ?: fetched.firstOrNull()
                        ?: state.selectedModel
                    if (chosen != state.selectedModel && chosen.isNotBlank()) {
                        repository.cloudStore.saveProviderConfig(provider, null, chosen, customBaseUrl)
                    }
                    val msg = "Connected · Loaded ${fetched.size} models"
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    val msg = "Saved, but couldn't load models: ${err.message ?: "Request failed."}"
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Failed to save ${provider.shortName} settings."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }

    fun testCloudProvider(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        modelId: String,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                if (!apiKeyOverride.isNullOrBlank() || customBaseUrl.isNotBlank() || modelId.isNotBlank()) {
                    repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, modelId, customBaseUrl)
                }
                val state = repository.cloudStore.state.value.providerState(provider)
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter and save an API key first.")
                val chosenModel = modelId.trim().ifBlank { state.selectedModel }
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                val result = repository.cloudClient.testConnection(provider, base, key, chosenModel)
                result.onSuccess { msg ->
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }.onFailure { err ->
                    val msg = err.message ?: "Connection test failed."
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Connection test failed."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }

    fun fetchCloudProviderModels(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                val state = repository.cloudStore.state.value.providerState(provider)
                if (!apiKeyOverride.isNullOrBlank() || customBaseUrl.isNotBlank()) {
                    repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, state.selectedModel, customBaseUrl)
                }
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter an API key first.")
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                val fetched = repository.cloudClient.fetchModels(provider, base, key)
                repository.cloudStore.updateFetchedModels(provider, fetched)
                val msg = "Loaded ${fetched.size} models from ${provider.shortName}."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Failed to fetch models."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }

    fun selectHfRepo(repoId: String) {
        hfRepoJob?.cancel()
        _selectedHfRepo.value = repoId
        _hfRepoGgufFiles.value = emptyList()
        hfRepoJob = viewModelScope.launch {
            _isLoadingRepoFiles.value = true
            try {
                val files = repository.fetchRepoGgufFiles(repoId)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                _hfRepoGgufFiles.value = files
                if (files.isEmpty()) _userMessage.value = "No supported model files found in $repoId."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _userMessage.value = "Failed to load repo files: ${e.message}" }
            finally { if (kotlinx.coroutines.currentCoroutineContext().isActive) _isLoadingRepoFiles.value = false }
        }
    }

    fun clearHfRepoSelection() {
        hfRepoJob?.cancel()
        _selectedHfRepo.value = null
        _hfRepoGgufFiles.value = emptyList()
        _isLoadingRepoFiles.value = false
    }

    fun addAndDownloadHfModel(repoId: String, file: HuggingFaceGgufFile) {
        viewModelScope.launch {
            try {
                val addedModel = repository.addHuggingFaceModel(repoId, file)
                if (addedModel.isInstalled) _userMessage.value = "Already downloaded. Select it in My models."
                else if (addedModel.downloadState != "DOWNLOADING") downloadModel(addedModel)
                clearHfRepoSelection()
            } catch (e: Exception) {
                _userMessage.value = "Failed to add model: ${e.message}"
            }
        }
    }

    fun verifyModelChecksum(model: ModelEntity) {
        if (_deletingModelId.value != null || _verifyingModelId.value != null) return
        viewModelScope.launch {
            _verifyingModelId.value = model.id
            try {
                val result = repository.verifyModelChecksum(model)
                if (result.isMatch) {
                    _userMessage.value = "SHA-256 Verified: ${result.computedSha256.take(12)}... (Match)"
                } else if (!result.expectedSha256.isNullOrBlank()) {
                    _userMessage.value = "SHA-256 Checksum Mismatch! File may be corrupt."
                } else {
                    _userMessage.value = "Computed SHA-256: ${result.computedSha256.take(12)}..."
                }
            } catch (e: Exception) {
                _userMessage.value = "Verification error: ${e.message}"
            } finally {
                _verifyingModelId.value = null
            }
        }
    }

    fun uninstallModel(model: ModelEntity) {
        if (repository.engine.telemetry.value.isRunning) { _userMessage.value = "Wait for the connected app to finish before deleting models."; return }
        if (_deletingModelId.value != null || _loadingModelId.value != null || _verifyingModelId.value != null) return
        _deletingModelId.value = model.id
        viewModelScope.launch {
            try {
                repository.uninstallModel(model)
                _userMessage.value = "Deleted ${model.name} from this device."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _userMessage.value = "Could not delete model: ${e.message}"
            } finally {
                _deletingModelId.value = null
            }
        }
    }

    fun updateModel(model: ModelEntity) {
        viewModelScope.launch {
            repository.updateModel(model)
            _userMessage.value = "Checking and downloading updates for ${model.name}..."
        }
    }

    fun applyRecommendation(recommendation: ModelRecommendation) {
        viewModelScope.launch {
            val match = repository.allModels.first().find { it.filename == recommendation.recommendedFilename } ?: return@launch
            if (match.isInstalled) switchModel(match) else downloadModel(match)
            selectTab(AppTab.MODELS)
        }
    }

    fun addConnectedApp(appName: String, packageName: String, rateLimit: Int = 60) {
        viewModelScope.launch {
            val policy = ClientAppPolicyEntity(
                packageName = packageName.trim(),
                appName = appName.trim().ifBlank { "Connected App" },
                isWhitelisted = true,
                autoApprove = true,
                totalRequests = 0,
                lastAccessTimestamp = System.currentTimeMillis(),
                rateLimitPerMin = rateLimit
            )
            repository.updatePolicy(policy)
            _userMessage.value = "Connected ${policy.appName} ($packageName) to Better Intelligence."
        }
    }

    fun inspectCurrentModel() {
        _inspectingGguf.value = repository.engine.activeMetadata.value
    }

    fun inspectModel(metadata: GgufMetadata) {
        _inspectingGguf.value = metadata
    }

    fun closeGgufInspector() {
        _inspectingGguf.value = null
    }

    fun importGgufFromUri(uri: Uri, context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            val directory = repository.downloadManager.modelsDirectory
            val tempFile = File(directory, "import-${java.util.UUID.randomUUID()}.part")
            var installedFile: File? = null
            try {
                val displayName = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } }.getOrNull().orEmpty()
                var liteRt = displayName.endsWith(".litertlm", true)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(65536)
                        var count: Int
                        while (input.read(buffer).also { count = it } != -1) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            check(directory.usableSpace > count + 128L * 1024 * 1024) { "Insufficient storage" }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: error("Cannot open file")
                liteRt = liteRt || tempFile.inputStream().use { input ->
                    val header = ByteArray(8); input.read(header) == 8 && String(header, Charsets.US_ASCII) == "LITERTLM"
                }
                val metadata = if (!liteRt) parser.parseFromFile(tempFile).getOrThrow() else null
                if (liteRt) com.google.ai.edge.litertlm.ModelInfo.from(tempFile.absolutePath).use {
                    require(it is com.google.ai.edge.litertlm.ModelInfo.Llm) { "Import a compatible .litertlm text-generation model" }
                }
                val installed = File(directory, tempFile.name.removeSuffix(".part") + if (liteRt) ".litertlm" else ".gguf")
                check(tempFile.renameTo(installed)) { "Could not install the model" }
                installedFile = installed
                if (liteRt) repository.registerImportedLiteRt(installed, displayName.replace(Regex("(?i)\\.litertlm$"), "").ifBlank { "Imported LiteRT-LM model" })
                else repository.registerImportedGguf(installed, checkNotNull(metadata))
                _inspectingGguf.value = metadata
                _userMessage.value = "Model imported. Select it in Settings > Models to use it."
            } catch (e: Exception) {
                tempFile.delete()
                installedFile?.delete()
                if (e is kotlinx.coroutines.CancellationException) throw e
                _userMessage.value = "Could not import this model: ${e.message}. Use GGUF or LiteRT-LM, rather than raw TFLite, task or safetensors files."
            }
        }
    }

    fun setClientAllAccess(policy: ClientAppPolicyEntity, allowed: Boolean) {
        viewModelScope.launch {
            if (!repository.setClientAllAccess(policy, allowed)) {
                _userMessage.value = "This connection changed. Review the app and try again."
            }
            repository.refreshConnectedApps()
        }
    }

    fun updatePolicyRateLimit(policy: ClientAppPolicyEntity, rateLimit: Int) {
        viewModelScope.launch {
            repository.updateConnectedPolicy(policy.packageName) { it.copy(rateLimitPerMin = rateLimit) }
        }
    }

    fun updatePolicyCustomSystemPrompt(policy: ClientAppPolicyEntity, prompt: String) {
        viewModelScope.launch {
            repository.updatePolicy(policy.copy(customSystemPrompt = prompt))
        }
    }

    fun updatePolicyAllowedCategories(policy: ClientAppPolicyEntity, categories: String) {
        viewModelScope.launch {
            repository.updatePolicy(policy.copy(allowedMemoryCategories = categories))
        }
    }

    fun toggleClientWhitelist(packageName: String, isWhitelisted: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setClientWhitelisted(packageName, isWhitelisted)
            repository.refreshConnectedApps()
        }
    }

    fun updateClientRateLimit(packageName: String, rateLimit: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setClientRateLimit(packageName, rateLimit)
        }
    }

    fun toggleClientBlocked(packageName: String, isBlocked: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.setClientBlocked(packageName, isBlocked)
            repository.refreshConnectedApps()
        }
    }

    fun deleteClientPolicy(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deletePolicy(packageName)
            repository.refreshConnectedApps()
        }
    }

    fun clearIpcLogs() {
        viewModelScope.launch {
            repository.clearIpcLogs()
        }
    }

    private val _ipcLogFilterStatus = MutableStateFlow("ALL")
    val ipcLogFilterStatus: StateFlow<String> = _ipcLogFilterStatus.asStateFlow()

    fun setIpcLogFilterStatus(status: String) {
        _ipcLogFilterStatus.value = status
    }

}
