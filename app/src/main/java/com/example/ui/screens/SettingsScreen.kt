package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.AppearanceMode
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.ui.components.*
import com.example.ui.theme.AmoledBg
import com.example.ui.theme.AmoledCard
import com.example.ui.theme.BrandIndigo
import com.example.ui.theme.BrandIndigoLight
import com.example.ui.theme.SlateLightBg
import com.example.ui.theme.SlateLightSurface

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
    var downloadsExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().testTag("settings_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionLabel("General") }
        item {
            InsetGroup {
                SettingsNavigationRow(
                    title = "Appearance",
                    subtitle = if (appearance == AppearanceMode.LIGHT) "Light" else "AMOLED",
                    icon = Icons.Default.Palette,
                    modifier = Modifier.testTag("setting_Appearance"),
                    onClick = { viewModel.selectTab(AppTab.APPEARANCE) },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Models & intelligence",
                    subtitle = "Automatic and task-specific model choices",
                    icon = Icons.Default.Memory,
                    modifier = Modifier.testTag("setting_Models and intelligence"),
                    onClick = { assignments = true },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Cloud API keys",
                    subtitle = cloudSubtitle,
                    icon = Icons.Default.Cloud,
                    modifier = Modifier.testTag("setting_Cloud API keys"),
                    onClick = { viewModel.selectTab(AppTab.CLOUD_APIS) },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Personalisation",
                    subtitle = "Saved notes and context preferences",
                    icon = Icons.Default.Bookmark,
                    modifier = Modifier.testTag("setting_Personalisation"),
                    onClick = { viewModel.selectTab(AppTab.MEMORY) },
                )
            }
        }

        item { SectionLabel("Performance & storage") }
        item {
            InsetGroup {
                SettingsNavigationRow(
                    title = "Memory & performance",
                    subtitle = "Memory Boost, retention and runtime cache",
                    icon = Icons.Default.Speed,
                    modifier = Modifier.testTag("setting_Memory & performance"),
                    onClick = { viewModel.selectTab(AppTab.MEMORY_PERFORMANCE) },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Downloads",
                    subtitle = "Wi-Fi, background downloads and notifications",
                    icon = Icons.Default.Download,
                    modifier = Modifier.testTag("setting_Models_Downloads"),
                    trailingIcon = if (downloadsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    onClick = { downloadsExpanded = !downloadsExpanded },
                )
                AnimatedVisibility(visible = downloadsExpanded) {
                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                        SettingsRowDivider(insetIcon = false)
                        Spacer(Modifier.height(10.dp))
                        ModelsDownloadsPreferences(viewModel)
                    }
                }
            }
        }

        item { SectionLabel("Privacy & system") }
        item {
            InsetGroup {
                SettingsNavigationRow(
                    title = "Privacy & data",
                    subtitle = "Your data, storage and permissions",
                    icon = Icons.Default.Lock,
                    modifier = Modifier.testTag("setting_Privacy & data"),
                    onClick = { viewModel.selectTab(AppTab.PRIVACY) },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Import conversations",
                    subtitle = "Bring across a Neuron chat",
                    icon = Icons.Default.FileOpen,
                    modifier = Modifier.testTag("setting_Import conversations"),
                    onClick = { viewModel.selectTab(AppTab.TRANSFER) },
                )
                SettingsRowDivider()
                SettingsNavigationRow(
                    title = "Advanced & about",
                    subtitle = "Processing, benchmarks and app details",
                    icon = Icons.Default.Tune,
                    modifier = Modifier.testTag("setting_Advanced & about"),
                    onClick = { viewModel.selectTab(AppTab.ADVANCED) },
                )
            }
        }

        item {
            Text(
                text = "Better Intelligence ${BuildConfig.VERSION_NAME}",
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
        SettingsSwitchRow(
            title = "Keep downloading in the background",
            subtitle = if (!bgEnabled) "Keep Better Intelligence open to continue downloads."
            else "Continue active model downloads in the background.",
            checked = bgEnabled,
            onCheckedChange = {
                bgEnabled = it
                viewModel.setBackgroundDownloadsEnabled(it)
            },
            switchModifier = Modifier.testTag("pref_background_downloads"),
        )
        SettingsRowDivider(insetIcon = false)
        SettingsSwitchRow(
            title = "Download over Wi-Fi only",
            subtitle = "Turn off to download using mobile data or Wi-Fi.",
            checked = wifiOnly,
            onCheckedChange = {
                wifiOnly = it
                viewModel.setDownloadsWifiOnly(it)
            },
            switchModifier = Modifier.testTag("pref_wifi_only"),
        )
        SettingsRowDivider(insetIcon = false)
        SettingsSwitchRow(
            title = "Automatic download resumption",
            subtitle = "Resume paused downloads when network returns.",
            checked = autoResume,
            onCheckedChange = {
                autoResume = it
                viewModel.setAutoResumeDownloads(it)
            },
            switchModifier = Modifier.testTag("pref_auto_resume"),
        )
        SettingsRowDivider(insetIcon = false)
        SettingsSwitchRow(
            title = "Download notifications",
            subtitle = "Show progress and completion alerts.",
            checked = notifications,
            onCheckedChange = {
                notifications = it
                viewModel.setDownloadNotificationsEnabled(it)
            },
            switchModifier = Modifier.testTag("pref_download_notifications"),
        )
    }
}

private data class ThemePreviewOption(
    val value: AppearanceMode,
    val label: String,
    val detail: String,
    val canvas: Color,
    val card: Color,
    val accent: Color
)

@Composable
fun AppearanceScreen(viewModel: AiCoreViewModel) {
    val appearance by viewModel.appearance.collectAsState()
    AppearanceOptions(appearance, viewModel::setAppearance)
}

@Composable
internal fun AppearanceOptions(appearance: AppearanceMode, onSelect: (AppearanceMode) -> Unit) {
    val options = listOf(
        ThemePreviewOption(AppearanceMode.LIGHT, "Light", "Warm paper canvas with Indigo accents", SlateLightBg, SlateLightSurface, BrandIndigo),
        ThemePreviewOption(AppearanceMode.AMOLED, "AMOLED", "True pitch-black OLED canvas with Violet accents", AmoledBg, AmoledCard, BrandIndigoLight),
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionLabel("Theme")
        InsetGroup(Modifier.selectableGroup()) {
            options.forEachIndexed { index, option ->
                val selected = appearance == option.value
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            else Color.Transparent
                        )
                        .testTag("appearance_" + option.value.name)
                        .selectable(selected = selected, onClick = { onSelect(option.value) }, role = Role.RadioButton)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = null,
                    )
                    Surface(
                        Modifier.size(width = 44.dp, height = 32.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = option.canvas,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        )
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
                if (index < options.lastIndex) {
                    SettingsRowDivider(insetIcon = false)
                }
            }
        }
        Text(
            "Follows your Android font and display size settings.",
            modifier = Modifier.padding(horizontal = 4.dp),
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionLabel("On-device & cloud") }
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
        item { SectionLabel("Network & backups") }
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
        item { SectionLabel("Documentation") }
        item {
            InsetGroup {
                SettingsNavigationRow(
                    title = "Privacy policy",
                    subtitle = "Read how Better Intelligence handles data",
                    icon = Icons.Default.Description,
                    onClick = { runCatching { uri.openUri("https://haveanidea.co/better-intelligence/privacy/") } },
                )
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionLabel("Processing") }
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
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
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
        item { SectionLabel("Hardware & benchmarks") }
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
        item { SectionLabel("About") }
        item {
            ScreenCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("About Better Intelligence", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                SettingsRowDivider(insetIcon = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = viewModel::unloadActiveModel,
                        enabled = !telemetry.isRunning,
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Free model memory") }
                    TextButton(onClick = viewModel::clearIpcLogs) { Text("Clear app access logs") }
                }
            }
        }
        item {
            InsetGroup {
                SettingsNavigationRow(
                    title = "Licences & model terms",
                    subtitle = "Open-source and third-party notices",
                    icon = Icons.Default.Description,
                    onClick = {
                        runCatching { uri.openUri("https://github.com/sidhrthmnn/BetterIntelligence/blob/main/docs/THIRD_PARTY_NOTICES.md") }
                    },
                )
            }
        }
    }
}
