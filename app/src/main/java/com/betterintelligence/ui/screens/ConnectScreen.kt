package com.betterintelligence.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.betterintelligence.cloud.CloudProviderState
import com.betterintelligence.data.ClientAppPolicyEntity
import com.betterintelligence.data.ConnectedAppPermissions
import com.betterintelligence.data.EnrolledAppHealth
import com.betterintelligence.data.InstalledClientInfo
import com.betterintelligence.tasks.TaskModels
import com.betterintelligence.tasks.TaskType
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import com.betterintelligence.ui.components.ClientCloudConsent
import com.betterintelligence.ui.components.ClientCloudConsentDialog
import com.betterintelligence.ui.components.CloudProviderLogoTile
import com.betterintelligence.ui.components.DetailDisclosure
import com.betterintelligence.ui.components.ScreenCard
import com.betterintelligence.ui.components.SectionLabel
import com.betterintelligence.ui.components.StatusPill
import com.betterintelligence.ui.components.StatusTone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(viewModel: AiCoreViewModel) {
    val policies by viewModel.clientPolicies.collectAsState()
    val snapshot by viewModel.connectedAppsSnapshot.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val active by viewModel.activeModel.collectAsState()
    val loading by viewModel.modelLoadCount.collectAsState()
    val preparation by viewModel.preparation.collectAsState()
    val work by viewModel.clientWork.collectAsState()
    val activity by viewModel.taskActivity.collectAsState(initial = emptyList())
    val models by viewModel.allModels.collectAsState()
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val configuredCloud = remember(cloudSettings) { cloudSettings.configuredProviders() }
    val installed = remember(models) { models.filter { it.isInstalled } }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { viewModel.refreshConnectedApps() }
    DisposableEffect(lifecycleOwner) {
        var skipInitialResume = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (skipInitialResume) {
                    skipInitialResume = false
                } else {
                    viewModel.refreshConnectedApps()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pending = policies.filter { !it.isWhitelisted && !it.isBlocked }
    val connected = policies.filter { it.isWhitelisted && !it.isBlocked }
    val blocked = policies.filter { it.isBlocked }
    val connectedCloudCount = remember(connected, cloudSettings) {
        connected.count { cloudSettings.assignedCloudFor(it.packageName) != null }
    }

    val preparing = loading > 0 || preparation.preparing || work?.phase in setOf("LOADING", "LOADING_MODEL")
    val runningCloud = work?.let { cloudSettings.assignedCloudFor(it.packageName) != null } == true
    val status = when {
        runningCloud -> "Working · Cloud"
        preparing -> "Loading local AI"
        work != null || telemetry.isRunning -> "Working on a request"
        telemetry.isModelLoaded -> "Ready"
        preparation.phase == "LOW_MEMORY" -> "More free memory needed"
        active != null -> "Ready to load when needed"
        connectedCloudCount > 0 -> "Cloud assigned"
        else -> "Choose a model"
    }
    val statusTone = when {
        preparing || work != null || telemetry.isRunning -> StatusTone.PRIMARY
        telemetry.isModelLoaded || active != null || connectedCloudCount > 0 -> StatusTone.SUCCESS
        preparation.phase == "LOW_MEMORY" -> StatusTone.WARNING
        else -> StatusTone.NEUTRAL
    }

    PullToRefreshBox(
        isRefreshing = snapshot.refreshing,
        onRefresh = { viewModel.refreshConnectedApps(userInitiated = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("connect_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ScreenCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Connected runtime", style = MaterialTheme.typography.titleMedium)
                            Text(
                                active?.name?.substringBefore(" · ")
                                    ?: if (connectedCloudCount > 0) {
                                        "$connectedCloudCount ${if (connectedCloudCount == 1) "app" else "apps"} using cloud · Local standby"
                                    } else {
                                        "No active model selected"
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(text = status, tone = statusTone, leadingDot = true)
                    }
                    if (snapshot.refreshing) {
                        Text(
                            "Checking installed and system apps…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("connect_summary"),
                        )
                    } else if (snapshot.lastCheckedAt > 0L) {
                        val parts = buildList {
                            add("${connected.size} connected")
                            if (connectedCloudCount > 0) add("$connectedCloudCount cloud")
                            add("${snapshot.connectedSystemCount} system")
                            if (snapshot.detectedApps.isNotEmpty()) add("${snapshot.detectedApps.size} detected")
                        }
                        Text(
                            parts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("connect_summary"),
                        )
                    }
                    if (active == null && !preparing && work == null && !telemetry.isModelLoaded) {
                        FilledTonalButton(
                            onClick = { viewModel.selectTab(AppTab.MODELS) },
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("Open Models") }
                    } else if (active != null && !telemetry.isModelLoaded && !preparing && work == null) {
                        FilledTonalButton(
                            onClick = { viewModel.prepareConnectedRuntime() },
                            modifier = Modifier.testTag("connect_load_model"),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("Load model") }
                    }
                }
            }
            if (pending.isNotEmpty()) item { SectionLabel("Requests") }
            items(pending, key = { it.packageName }) { policy ->
                AppAccessCard(
                    policy = policy,
                    viewModel = viewModel,
                    installedModels = installed,
                    configuredCloud = configuredCloud,
                    assignedCloud = cloudSettings.assignedCloudFor(policy.packageName),
                    backupCloud = cloudSettings.backupCloudFor(policy.packageName),
                    running = false,
                    lastStatus = null,
                    health = snapshot.enrolledHealth[policy.packageName],
                )
            }
            if (connected.isNotEmpty()) item { SectionLabel("Allowed") }
            items(connected, key = { it.packageName }) { policy ->
                val last = activity.firstOrNull { it.callingPackage == policy.packageName }
                AppAccessCard(
                    policy = policy,
                    viewModel = viewModel,
                    installedModels = installed,
                    configuredCloud = configuredCloud,
                    assignedCloud = cloudSettings.assignedCloudFor(policy.packageName),
                    backupCloud = cloudSettings.backupCloudFor(policy.packageName),
                    running = work?.packageName == policy.packageName,
                    lastStatus = last?.status,
                    health = snapshot.enrolledHealth[policy.packageName],
                )
            }
            if (snapshot.detectedApps.isNotEmpty()) item { SectionLabel("Detected on device") }
            items(snapshot.detectedApps, key = { "detected_${it.packageName}" }) { app ->
                DetectedAppCard(app, viewModel)
            }
            if (blocked.isNotEmpty()) item { SectionLabel("Blocked") }
            items(blocked, key = { it.packageName }) { policy ->
                AppAccessCard(
                    policy = policy,
                    viewModel = viewModel,
                    installedModels = installed,
                    configuredCloud = configuredCloud,
                    assignedCloud = cloudSettings.assignedCloudFor(policy.packageName),
                    backupCloud = cloudSettings.backupCloudFor(policy.packageName),
                    running = false,
                    lastStatus = null,
                    health = snapshot.enrolledHealth[policy.packageName],
                )
            }
            if (policies.isEmpty() && snapshot.detectedApps.isEmpty()) item {
                ScreenCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            Modifier.size(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Apps, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("No connection requests", Modifier.testTag("no_connected_apps"), style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Choose Better Intelligence in a compatible app and request an AI action.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                DetailDisclosure("Connection help") {
                    Text(
                        "Allowed apps receive text and media AI, structured results, app context, and eligible shared memories. Model downloads still require approval.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Open the other app, select Better Intelligence, then run an AI action. Review its request here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Pull down or tap Refresh to scan compatible apps, keyboards, and system apps on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "After reinstalling Better Intelligence, repeat these steps to grant access again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppAccessCard(
    policy: ClientAppPolicyEntity,
    viewModel: AiCoreViewModel,
    installedModels: List<com.betterintelligence.data.ModelEntity>,
    configuredCloud: List<CloudProviderState>,
    assignedCloud: Pair<CloudProviderState, String>?,
    backupCloud: Pair<CloudProviderState, String>?,
    running: Boolean,
    lastStatus: String?,
    health: EnrolledAppHealth?,
) {
    var expanded by rememberSaveable(policy.packageName) { mutableStateOf(false) }
    var pendingCloudConsent by remember { mutableStateOf<ClientCloudConsent?>(null) }
    val textModels = installedModels.filter { TaskType.TEXT_GENERATION in TaskModels.capabilities(it) }
    val connected = policy.isWhitelisted && !policy.isBlocked
    val fullAccess = ConnectedAppPermissions.isFull(policy)
    val context = LocalContext.current
    val icon by produceState<android.graphics.Bitmap?>(null, policy.packageName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(policy.packageName).toBitmap(48, 48)
            }.getOrNull()
        }
    }
    ScreenCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon != null) {
                    Image(icon!!.asImageBitmap(), null, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                } else {
                    Surface(
                        Modifier.size(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Apps, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(policy.appName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val (badgeText, badgeTone) = when {
                        policy.isBlocked -> "Blocked" to StatusTone.ERROR
                        running && assignedCloud != null -> "Using cloud AI" to StatusTone.PRIMARY
                        running -> "Using local AI" to StatusTone.PRIMARY
                        fullAccess -> "Connected" to StatusTone.SUCCESS
                        connected -> "Limited access" to StatusTone.WARNING
                        else -> "Awaiting approval" to StatusTone.WARNING
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusPill(text = badgeText, tone = badgeTone, leadingDot = running)
                        if (health?.isSystemApp == true) {
                            StatusPill(
                                text = "System app",
                                tone = StatusTone.NEUTRAL,
                                modifier = Modifier.testTag("system_app_badge_${policy.packageName}"),
                            )
                        }
                        if (health != null && !health.isInstalledOrVisible) {
                            StatusPill(text = "Not detected", tone = StatusTone.WARNING)
                        } else if (health?.signatureChanged == true) {
                            StatusPill(text = "Signature changed", tone = StatusTone.WARNING)
                        } else if (health != null && !health.declaresPermission) {
                            StatusPill(text = "Permission missing", tone = StatusTone.WARNING)
                        }
                    }
                }
                if (connected || policy.isBlocked) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("manage_app_${policy.packageName}"),
                    ) {
                        Text(if (expanded) "Done" else "Manage")
                    }
                }
            }
            if (!policy.isBlocked) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Allow app access", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "AI responses, context & shared memory",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = connected,
                        onCheckedChange = { viewModel.setClientAllAccess(policy, it) },
                        modifier = Modifier.testTag("all_permissions_${policy.packageName}").semantics {
                            contentDescription = "Allow app access for ${policy.appName}"
                        },
                    )
                }
                if (connected && !fullAccess) {
                    Text(
                        "Previous limited access is still on. To grant all permissions, turn access off, then back on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (health != null && !health.isInstalledOrVisible) {
                Text(
                    "Not currently detected on this device. Existing connection settings are preserved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (health?.signatureChanged == true) {
                Text(
                    "This app’s signing certificate changed. Turn access off, then back on to re-approve.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (health != null && !health.declaresPermission) {
                Text(
                    "This app no longer declares Better Intelligence’s connection permission.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (connected) {
                val model = textModels.find { it.id == policy.primaryModelId }?.name?.substringBefore(" · ")
                if (policy.allowInference) {
                    Text(
                        assignedCloud?.let { "${it.first.provider.shortName} · ${it.second} · Cloud" }
                            ?: model
                            ?: "Automatic local model",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (lastStatus != null && expanded) {
                    Text(
                        "Last request · ${lastStatus.lowercase().replace('_', ' ')}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!connected && !policy.isBlocked && health != null && !health.isInstalledOrVisible) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { viewModel.deleteClientPolicy(policy.packageName) },
                        modifier = Modifier.testTag("remove_app_${policy.packageName}"),
                    ) {
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            AnimatedVisibility(
                visible = expanded && (connected || policy.isBlocked),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(policy.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (connected) {
                        PreferredModelSelectionRow(
                            packageName = policy.packageName,
                            selectedId = policy.primaryModelId,
                            assignedCloud = assignedCloud,
                            models = textModels,
                            configuredCloud = configuredCloud,
                            onSelectLocal = { viewModel.updateClientPrimaryModel(policy, it) },
                            onSelectCloud = { pState ->
                                pendingCloudConsent = ClientCloudConsent(
                                    appName = policy.appName,
                                    packageName = policy.packageName,
                                    provider = pState.provider,
                                    model = pState.selectedModel,
                                    endpoint = pState.effectiveBaseUrl,
                                )
                            },
                        )
                        PreferredModelSelectionRow(
                            packageName = policy.packageName,
                            backup = true,
                            selectedId = policy.fallbackModelId,
                            assignedCloud = backupCloud,
                            models = textModels.filterNot { it.id == policy.primaryModelId },
                            configuredCloud = remember(configuredCloud, assignedCloud) {
                                configuredCloud.flatMap { state ->
                                    (listOf(state.selectedModel) + state.fetchedModels).distinct().filter { id ->
                                        (state.provider != assignedCloud?.first?.provider || id != assignedCloud.second) &&
                                            com.betterintelligence.chat.PlannerCatalog.supports(
                                                state.provider, id, com.betterintelligence.chat.Role.WRITE)
                                    }.map { state.copy(selectedModel = it) }
                                }
                            },
                            onSelectLocal = { viewModel.updateClientFallbackModel(policy, it) },
                            onSelectCloud = { state ->
                                pendingCloudConsent = ClientCloudConsent(policy.appName, policy.packageName,
                                    state.provider, state.selectedModel, state.effectiveBaseUrl, backup = true)
                            },
                        )
                        if (backupCloud != null || assignedCloud != null) {
                            Text(
                                if (backupCloud != null) "Cloud backup runs only if the primary model fails before replying."
                                else if (policy.fallbackModelId != null) "Local backup runs if the cloud model is unavailable."
                                else "No backup model selected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("Requests per minute: ${policy.rateLimitPerMin}", style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = policy.rateLimitPerMin.toFloat().coerceIn(1f, 120f),
                            onValueChange = { viewModel.updatePolicyRateLimit(policy, it.toInt()) },
                            valueRange = 1f..120f,
                            steps = 118
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { viewModel.toggleClientBlocked(policy.packageName, !policy.isBlocked) }) {
                            Text(if (policy.isBlocked) "Unblock app" else "Block app")
                        }
                        TextButton(
                            onClick = { viewModel.deleteClientPolicy(policy.packageName) },
                            modifier = Modifier.testTag("remove_app_${policy.packageName}"),
                        ) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    pendingCloudConsent?.let { consent ->
        ClientCloudConsentDialog(
            consent = consent,
            onConfirm = {
                viewModel.assignClientCloudModel(policy, consent.provider, consent.endpoint, consent.model, consent.backup)
                pendingCloudConsent = null
            },
            onDismiss = { pendingCloudConsent = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetectedAppCard(
    app: InstalledClientInfo,
    viewModel: AiCoreViewModel,
) {
    val context = LocalContext.current
    val icon by produceState<android.graphics.Bitmap?>(null, app.packageName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(app.packageName).toBitmap(48, 48)
            }.getOrNull()
        }
    }
    ScreenCard(modifier = Modifier.testTag("detected_app_${app.packageName}")) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (icon != null) {
                    Image(icon!!.asImageBitmap(), null, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                } else {
                    Surface(
                        Modifier.size(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Apps, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(app.appName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusPill(text = "Ready to connect", tone = StatusTone.NEUTRAL)
                        if (app.isSystemApp) {
                            StatusPill(
                                text = "System app",
                                tone = StatusTone.NEUTRAL,
                                modifier = Modifier.testTag("system_app_badge_${app.packageName}"),
                            )
                        }
                    }
                    Text(
                        app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Allow app access", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "AI responses, context & shared memory",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = false,
                    onCheckedChange = { if (it) viewModel.approveDetectedApp(app) },
                    modifier = Modifier.testTag("allow_detected_${app.packageName}").semantics {
                        contentDescription = "Allow app access for ${app.appName}"
                    },
                )
            }
        }
    }
}

@Composable
private fun PreferredModelSelectionRow(
    backup: Boolean = false,
    packageName: String,
    selectedId: Long?,
    assignedCloud: Pair<CloudProviderState, String>?,
    models: List<com.betterintelligence.data.ModelEntity>,
    configuredCloud: List<CloudProviderState>,
    onSelectLocal: (Long?) -> Unit,
    onSelectCloud: (CloudProviderState) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentName = assignedCloud?.let { "${it.first.provider.shortName} · ${it.second}" }
        ?: selectedId?.let { id -> models.find { it.id == id }?.name?.substringBefore(" · ") }
        ?: if (backup) "None" else "Default (Local)"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (backup) "Backup model" else "Primary model", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f, fill = false)) {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.widthIn(max = 200.dp).testTag(if (backup) "backup_model_$packageName" else "preferred_model_$packageName"),
            ) {
                Text(currentName, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(if (backup) "None" else "Default (Local)") },
                    onClick = { onSelectLocal(null); expanded = false }
                )
                models.forEach { model ->
                    DropdownMenuItem(
                        text = { Text(model.name.substringBefore(" · ")) },
                        onClick = { onSelectLocal(model.id); expanded = false }
                    )
                }
                if (configuredCloud.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Cloud models",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        enabled = false,
                        onClick = {},
                    )
                    configuredCloud.forEach { pState ->
                        DropdownMenuItem(
                            text = { Text("${pState.provider.shortName} · ${pState.selectedModel}") },
                            leadingIcon = { CloudProviderLogoTile(pState.provider, size = 22.dp) },
                            modifier = Modifier.testTag(if (backup) "backup_cloud_${packageName}_${pState.provider.name}_${pState.selectedModel}"
                                else "assign_cloud_${packageName}_${pState.provider.name}"),
                            onClick = {
                                expanded = false
                                onSelectCloud(pState)
                            }
                        )
                    }
                }
            }
        }
    }
}
