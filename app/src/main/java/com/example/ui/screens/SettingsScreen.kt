package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.ui.components.*

@Composable
private fun SettingsRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("setting_$title")
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SettingsScreen(viewModel: AiCoreViewModel) {
    val appearance by viewModel.appearance.collectAsState()
    val models by viewModel.allModels.collectAsState()
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val activeCloud = cloudSettings.activeCloudOrNull()
    val configuredCount = cloudSettings.configuredProviders().size
    val cloudSubtitle = when {
        activeCloud != null -> "Active: ${activeCloud.first.provider.shortName} · ${activeCloud.second}"
        configuredCount > 0 -> "$configuredCount ${if (configuredCount == 1) "provider" else "providers"} configured"
        else -> "OpenAI, Claude, Gemini, Grok & more"
    }
    var assignments by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().testTag("settings_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionLabel("Workspace") }
        item {
            InsetGroup {
                SettingsRow(
                    "Appearance",
                    when (appearance) { "LIGHT" -> "Light"; "AMOLED" -> "AMOLED"; else -> "Dark" },
                    Icons.Default.Palette
                ) { viewModel.selectTab(AppTab.APPEARANCE) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 62.dp))
                SettingsRow("Models and intelligence", "Automatic and task-specific model choices", Icons.Default.Memory) {
                    assignments = true
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 62.dp))
                SettingsRow("Cloud API keys", cloudSubtitle, Icons.Default.Cloud) {
                    viewModel.selectTab(AppTab.CLOUD_APIS)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 62.dp))
                SettingsRow("Memory", "Personalisation and saved notes", Icons.Default.Bookmark) {
                    viewModel.selectTab(AppTab.MEMORY)
                }
            }
        }

        item { SectionLabel("Performance & storage") }
        item {
            InsetGroup {
                SettingsRow(
                    "Memory & performance",
                    "Memory Boost, model retention and runtime cache",
                    Icons.Default.Speed
                ) { viewModel.selectTab(AppTab.MEMORY_PERFORMANCE) }
            }
        }
        item {
            DetailDisclosure("Downloads", "Wi-Fi, background downloads and notifications", Modifier.testTag("setting_Models_Downloads")) {
                ModelsDownloadsPreferences(viewModel)
            }
        }

        item { SectionLabel("Privacy & system") }
        item {
            InsetGroup {
                SettingsRow("Privacy & data", "Your data, storage and permissions", Icons.Default.Lock) {
                    viewModel.selectTab(AppTab.PRIVACY)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 62.dp))
                SettingsRow("Import conversations", "Bring across a Neuron chat", Icons.Default.FileOpen) {
                    viewModel.selectTab(AppTab.TRANSFER)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 62.dp))
                SettingsRow("Advanced & about", "Processing, performance and app details", Icons.Default.Tune) {
                    viewModel.selectTab(AppTab.ADVANCED)
                }
            }
        }
    }
    if (assignments) MyAiSetup(viewModel, models, null) { assignments = false }
}

@Composable
fun ModelsDownloadsPreferences(viewModel: AiCoreViewModel) {
    var bgEnabled by remember { mutableStateOf(viewModel.backgroundDownloadsEnabled) }
    var wifiOnly by remember { mutableStateOf(viewModel.downloadsWifiOnly) }
    var autoResume by remember { mutableStateOf(viewModel.autoResumeDownloads) }
    var notifications by remember { mutableStateOf(viewModel.downloadNotificationsEnabled) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Keep downloading in the background", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = bgEnabled,
                onCheckedChange = {
                    bgEnabled = it
                    viewModel.setBackgroundDownloadsEnabled(it)
                },
                modifier = Modifier.testTag("pref_background_downloads")
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Download over Wi-Fi only", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = wifiOnly,
                onCheckedChange = {
                    wifiOnly = it
                    viewModel.setDownloadsWifiOnly(it)
                },
                modifier = Modifier.testTag("pref_wifi_only")
            )
        }
        if (!bgEnabled) {
            Text(
                "Keep Better Intelligence open to continue downloads.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Turn off to download using mobile data or Wi-Fi.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Automatic download resumption", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = autoResume,
                onCheckedChange = {
                    autoResume = it
                    viewModel.setAutoResumeDownloads(it)
                },
                modifier = Modifier.testTag("pref_auto_resume")
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Download notifications", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = notifications,
                onCheckedChange = {
                    notifications = it
                    viewModel.setDownloadNotificationsEnabled(it)
                },
                modifier = Modifier.testTag("pref_download_notifications")
            )
        }
    }
}

private data class ThemePreviewOption(
    val value: String,
    val label: String,
    val detail: String,
    val canvas: Color,
    val card: Color,
    val accent: Color
)

@Composable
fun AppearanceScreen(viewModel: AiCoreViewModel) {
    val appearance by viewModel.appearance.collectAsState()
    val options = listOf(
        ThemePreviewOption("LIGHT", "Light", "Porcelain canvas with crisp deep teal ink", Color(0xFFF7FAFA), Color(0xFFFFFFFF), Color(0xFF0D9488)),
        ThemePreviewOption("DARK", "Dark", "Deep obsidian surfaces with luminous teal accents", Color(0xFF0B0F14), Color(0xFF141C24), Color(0xFF2DD4BF)),
        ThemePreviewOption("AMOLED", "AMOLED", "True pitch-black OLED canvas with luminous teal", Color(0xFF000000), Color(0xFF0E141B), Color(0xFF2DD4BF)),
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Choose your look", style = MaterialTheme.typography.titleMedium)
        options.forEach { option ->
            val selected = appearance == option.value
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { viewModel.setAppearance(option.value) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { viewModel.setAppearance(option.value) },
                        modifier = Modifier.testTag("appearance_${option.value}")
                    )
                    Surface(
                        Modifier.size(width = 44.dp, height = 32.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = option.canvas,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(Modifier.fillMaxSize().padding(4.dp)) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth(0.7f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(option.card)
                            )
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(option.accent)
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(option.label, style = MaterialTheme.typography.titleSmall)
                        Text(option.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Text(
            "Uses your Android font and display size.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun PrivacyScreen() {
    val uri = LocalUriHandler.current
    LazyColumn(
        Modifier.fillMaxSize().testTag("privacy_list"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            ScreenCard {
                StatusPill("Private by design", StatusTone.SUCCESS, leadingDot = true)
                Text("Local or your own Cloud API", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Local models run 100% offline on this phone. If you configure and select a cloud API key, requests are sent directly to that provider using encrypted on-device credentials.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Connected apps only see the permissions and memory scopes you grant.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            ScreenCard {
                Text("Keys, search & backups", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Frontier API keys are encrypted with Android Keystore hardware-backed keys in noBackupFilesDir. Native web search runs only on cloud models when enabled.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "Downloaded model weights, credentials and device calibration profiles are excluded from Android cloud backups.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            TextButton(onClick = { runCatching { uri.openUri("https://haveanidea.co/better-intelligence/privacy/") } }) {
                Text("Privacy policy")
            }
        }
    }
}

@Composable
fun AdvancedSettingsScreen(viewModel: AiCoreViewModel) {
    val telemetry by viewModel.telemetry.collectAsState()
    val acceleration by viewModel.accelerationCapabilities.collectAsState()
    val hardware by viewModel.hardwareProfile.collectAsState()
    val models by viewModel.allModels.collectAsState()
    val secondary by viewModel.secondaryModel.collectAsState()
    val logs by viewModel.performanceLogs.collectAsState()
    val quantization by viewModel.selectedQuantizationFilter.collectAsState()
    val sort by viewModel.selectedSortMetric.collectAsState()
    val benchmarking by viewModel.isBenchmarking.collectAsState()
    val parameters by viewModel.generationParams.collectAsState()
    val uri = LocalUriHandler.current

    LazyColumn(
        Modifier.fillMaxSize().testTag("advanced_list"),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { TaskResourceSettings(viewModel) }
        item {
            DetailDisclosure("Model context", "Default context for connected apps") {
                Text("${parameters.contextSize} tokens", style = MaterialTheme.typography.titleSmall)
                ChoicePillGroup(
                    items = listOf(512, 1024, 2048, 4096),
                    selected = parameters.contextSize,
                    label = { it.toString() },
                    onSelect = { size -> viewModel.updateGenerationParams(parameters.copy(contextSize = size)) }
                )
                Text(
                    "Larger context uses more RAM. Apps can request their own limits.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            ScreenCard(Modifier.testTag("processing_AUTO")) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        Modifier.size(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.AutoMode, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("AI processing", style = MaterialTheme.typography.titleMedium)
                        Text("Automatic", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusPill("Recommended", StatusTone.PRIMARY)
                }
                Text(
                    "Chooses compatible processors using measured performance and available memory.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            ScreenCard(Modifier.testTag("response_preferences_AUTO")) {
                Text("Longer replies, automatically", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Replies can continue within the model’s context, memory and time limits.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    secondary?.let { "Low-memory fallback: ${it.name.substringBefore(" · ")}" }
                        ?: "Context and response settings adapt to your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            DetailDisclosure(
                "Hardware monitoring",
                if (telemetry.isModelLoaded) "${telemetry.activeBackend} · ${"%.1f".format(telemetry.tokensPerSecond)} tokens/s" else "No model loaded"
            ) {
                Text(telemetry.modelName, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${telemetry.activeBackend} · First token ${telemetry.timeToFirstTokenMs} ms · ${telemetry.memoryUsageMb.toInt()} MB app RAM",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "${telemetry.activeThreads} CPU threads · ${telemetry.activeGpuLayers} GPU layers · Thermal: ${telemetry.thermalState}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(telemetry.backendStatus, style = MaterialTheme.typography.bodySmall)
                if (telemetry.backendDecision.isNotBlank()) {
                    Text(telemetry.backendDecision, style = MaterialTheme.typography.bodySmall)
                }
                if (telemetry.fallbackCount > 0) {
                    Text("Fallbacks: ${telemetry.fallbackCount} · ${telemetry.lastFallback}", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "GPU memory is shared. App RAM measurements exclude some driver allocations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HardwareDiagnosticCard(hardware, { viewModel.refreshHardwareDiagnostics() })
            }
        }
        item {
            DetailDisclosure("Processing details", "Compatibility and saved measurements") {
                Text(
                    "CPU and supported GPU backends are measured for correctness, speed, memory and thermal headroom. GGUF and LiteRT use their compatible runtimes.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (BuildConfig.QUALCOMM_NPU_ENABLED) {
                    Text(
                        if (acceleration.npuAvailable) "Qualcomm NPU validated for this model." else acceleration.npuReason,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("qualcomm_npu_status")
                    )
                } else {
                    Text(
                        "NPU requires a compatible runtime, device and compiled model; it is unavailable in this build.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TextButton(onClick = viewModel::resetBackendDecisions, enabled = !telemetry.isRunning) {
                    Text("Reset backend measurements")
                }
            }
        }
        item {
            DetailDisclosure("Benchmarks", "Compare installed models") {
                HardwarePerformanceComparisonCard(
                    logs, models, hardware, quantization, sort, benchmarking,
                    { viewModel.setQuantizationFilter(it) },
                    { viewModel.setSortMetric(it) },
                    { viewModel.runBenchmarkForModel(it) },
                    { viewModel.deletePerformanceLog(it) },
                    { viewModel.clearAllPerformanceLogs() }
                )
            }
        }
        item {
            ScreenCard {
                Text("About Better Intelligence", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = viewModel::unloadActiveModel,
                        enabled = !telemetry.isRunning,
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Free model memory") }
                    TextButton(onClick = viewModel::clearIpcLogs) { Text("Clear app access logs") }
                }
                TextButton(onClick = {
                    runCatching { uri.openUri("https://github.com/sidhrthmnn/BetterIntelligence/blob/main/docs/THIRD_PARTY_NOTICES.md") }
                }) { Text("Licences and model terms") }
            }
        }
    }
}
