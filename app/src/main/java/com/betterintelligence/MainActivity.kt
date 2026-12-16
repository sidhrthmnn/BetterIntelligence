package com.betterintelligence

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.betterintelligence.chat.ChatViewModel
import com.betterintelligence.data.AppearanceMode
import com.betterintelligence.service.ModelDownloadQueue
import com.betterintelligence.ui.AiCoreViewModel
import com.betterintelligence.ui.AppTab
import com.betterintelligence.ui.components.ModelSwitcherSheet
import com.betterintelligence.ui.screens.*
import com.betterintelligence.ui.theme.MyApplicationTheme
import com.betterintelligence.ui.theme.chatColors
import kotlinx.coroutines.launch

open class MainActivity : ComponentActivity() {
    private val viewModel: AiCoreViewModel by viewModels()
    private val chat: ChatViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ModelDownloadQueue.ensureScheduled(applicationContext)
                ModelDownloadQueue.runWhileVisible(applicationContext)
            }
        }
        setContent {
            val appearance by viewModel.appearance.collectAsState()
            LaunchedEffect(appearance) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = appearance == AppearanceMode.LIGHT
                    isAppearanceLightNavigationBars = appearance == AppearanceMode.LIGHT
                }
            }
            MyApplicationTheme(darkTheme = appearance == AppearanceMode.AMOLED) { MainAppContent(viewModel, chat) }
        }
    }
}

@Composable
private fun TwoLineMenuIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val left = size.width * 0.12f
        val topY = size.height * 0.36f
        val bottomY = size.height * 0.66f
        drawLine(
            color = tint,
            start = Offset(left, topY),
            end = Offset(size.width * 0.90f, topY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(left, bottomY),
            end = Offset(size.width * 0.56f, bottomY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun CircularTopBarAction(
    containerColor: Color,
    borderColor: Color,
    description: String,
    modifier: Modifier = Modifier,
    sizeDp: Int = 42,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(0.75.dp, borderColor),
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainAppContent(viewModel: AiCoreViewModel, chat: ChatViewModel) {
    val destination by viewModel.currentTab.collectAsState()
    val navigationDepth by viewModel.navigationDepth.collectAsState()
    val editingCloudProvider by viewModel.editingCloudProvider.collectAsState()
    val busyCloudProvider by viewModel.cloudBusyProvider.collectAsState()
    val message by viewModel.userMessage.collectAsState()
    val activeModel by viewModel.activeModel.collectAsState()
    val allModels by viewModel.allModels.collectAsState()
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val loadingCount by viewModel.modelLoadCount.collectAsState()
    val composer by chat.composer.collectAsState()
    val allMessages by chat.messages.collectAsState()
    val uriHandler = LocalUriHandler.current
    val hasMessages = remember(allMessages, composer.conversationId) {
        allMessages.any { it.conversationId == composer.conversationId }
    }
    var showModelSwitcher by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val roots = setOf(AppTab.CHAT, AppTab.MODELS, AppTab.CONNECT, AppTab.SETTINGS)
    fun navigate(tab: AppTab) {
        scope.launch { drawer.close() }
        viewModel.selectTab(tab)
    }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); viewModel.clearUserMessage() } }
    BackHandler(drawer.isOpen || destination != AppTab.CHAT) {
        if (drawer.isOpen) scope.launch { drawer.close() } else viewModel.navigateBack()
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = destination == AppTab.CHAT || drawer.isOpen,
        drawerContent = { ConversationDrawer(chat, destination, ::navigate) }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            containerColor = if (destination == AppTab.CHAT) chatColors().background else MaterialTheme.colorScheme.background,
            topBar = {
                if (destination == AppTab.CHAT) {
                    val colors = chatColors()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("chat_top_bar"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularTopBarAction(
                            containerColor = colors.control,
                            borderColor = colors.outline,
                            description = "Open navigation",
                            modifier = Modifier.testTag("nav_open"),
                            onClick = { scope.launch { drawer.open() } },
                        ) {
                            TwoLineMenuIcon(tint = colors.text)
                        }
                        Spacer(Modifier.weight(1f))
                        if (hasMessages) {
                            CircularTopBarAction(
                                containerColor = colors.control,
                                borderColor = colors.outline,
                                description = "New chat",
                                modifier = Modifier.testTag("chat_top_new"),
                                onClick = { chat.open() },
                            ) {
                                Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(19.dp), tint = colors.text)
                            }
                        }
                    }
                } else {
                    Column {
                        TopAppBar(
                            title = {
                                val titleText = when (destination) {
                                    AppTab.CLOUD_PROVIDER_SETUP -> editingCloudProvider?.displayName ?: destination.title
                                    AppTab.CLOUD_MODEL_PICKER -> editingCloudProvider?.let { "${it.shortName} models" } ?: destination.title
                                    else -> destination.title
                                }
                                Text(titleText, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            navigationIcon = {
                                Box(Modifier.padding(start = 8.dp)) {
                                    if (destination in roots) {
                                        CircularTopBarAction(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            description = "Open navigation",
                                            sizeDp = 38,
                                            modifier = Modifier.testTag("nav_open"),
                                            onClick = { scope.launch { drawer.open() } },
                                        ) {
                                            TwoLineMenuIcon(tint = MaterialTheme.colorScheme.onSurface)
                                        }
                                    } else {
                                        CircularTopBarAction(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            description = "Back",
                                            sizeDp = 38,
                                            modifier = Modifier.testTag("navigate_back"),
                                            onClick = viewModel::navigateBack,
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(19.dp))
                                        }
                                    }
                                }
                            },
                            actions = {
                                if (destination == AppTab.CONNECT) {
                                    val connectSnapshot by viewModel.connectedAppsSnapshot.collectAsState()
                                    IconButton(
                                        onClick = { viewModel.refreshConnectedApps(userInitiated = true) },
                                        enabled = !connectSnapshot.refreshing,
                                        modifier = Modifier.testTag("connect_refresh_button"),
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Refresh connected apps")
                                    }
                                } else if (destination == AppTab.CLOUD_PROVIDER_SETUP) {
                                    val provider = editingCloudProvider
                                    if (provider != null && provider.apiKeyUrl.isNotBlank()) {
                                        TextButton(
                                            onClick = { runCatching { uriHandler.openUri(provider.apiKeyUrl) } },
                                            modifier = Modifier.testTag("cloud_get_key_${provider.name}"),
                                        ) {
                                            Text("Get key")
                                            Spacer(Modifier.width(4.dp))
                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp))
                                        }
                                    }
                                } else if (destination == AppTab.CLOUD_MODEL_PICKER) {
                                    val provider = editingCloudProvider
                                    if (provider != null && provider.supportsFetchModels && cloudSettings.providerState(provider).hasApiKey) {
                                        IconButton(
                                            onClick = {
                                                viewModel.fetchCloudProviderModels(
                                                    provider,
                                                    null,
                                                    cloudSettings.providerState(provider).customBaseUrl
                                                )
                                            },
                                            enabled = busyCloudProvider != provider,
                                            modifier = Modifier.testTag("cloud_refresh_models_${provider.name}"),
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = "Refresh models")
                                        }
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                    }
                }
            },
            snackbarHost = {
                SnackbarHost(snackbar) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        actionColor = MaterialTheme.colorScheme.primary,
                    )
                }
            },
        ) { insets ->
            AnimatedContent(
                targetState = destination to navigationDepth,
                contentKey = { it.first },
                modifier = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
                transitionSpec = {
                    val forward = targetState.second > initialState.second
                    val backward = targetState.second < initialState.second
                    when {
                        forward -> (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 10 }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { -it / 14 })
                        backward -> (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 10 }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { it / 14 })
                        else -> fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                    }
                },
                label = "app_destination_transition",
            ) { (tab, _) ->
                when (tab) {
                    AppTab.CHAT -> ChatScreen(
                        chat = chat,
                        isModelLoaded = telemetry.isModelLoaded,
                        isModelBusy = loadingCount > 0 || telemetry.isRunning,
                        onOpenModels = { navigate(AppTab.MODELS) },
                        onOpenCloud = { navigate(AppTab.CLOUD_APIS) },
                        onOpenSwitcher = { showModelSwitcher = true }
                    )
                    AppTab.MODELS -> ModelsScreen(viewModel)
                    AppTab.CONNECT -> ConnectScreen(viewModel)
                    AppTab.SETTINGS -> SettingsScreen(viewModel)
                    AppTab.ASSIGNED -> AssignedModelsScreen(viewModel)
                    AppTab.ROLE_PICKER -> RolePickerScreen(viewModel, viewModel.assignmentRole)
                    AppTab.LOCAL_DEFAULTS -> LocalDefaultsScreen(viewModel, allModels)
                    AppTab.OPTIMISE -> AutomaticSetupScreen(viewModel)
                    AppTab.APPEARANCE -> AppearanceScreen(viewModel)
                    AppTab.PRIVACY -> PrivacyScreen()
                    AppTab.ADVANCED -> AdvancedSettingsScreen(viewModel)
                    AppTab.CLOUD_APIS -> CloudModelsScreen(viewModel)
                    AppTab.CLOUD_PROVIDER_SETUP -> CloudProviderSetupScreen(viewModel, editingCloudProvider)
                    AppTab.CLOUD_MODEL_PICKER -> CloudModelPickerScreen(viewModel, editingCloudProvider)
                    AppTab.MEMORY -> MemorySettings(chat)
                    AppTab.MEMORY_PERFORMANCE -> MemoryPerformanceSettings(viewModel)
                    AppTab.TRANSFER -> TransferSettings(chat)
                }
            }
        }
    }

    if (showModelSwitcher) {
        ModelSwitcherSheet(
            cloudSettings = cloudSettings,
            installedModels = allModels.filter { it.isInstalled && com.betterintelligence.tasks.TaskType.TEXT_GENERATION in com.betterintelligence.tasks.TaskModels.capabilities(it) },
            planner = com.betterintelligence.chat.PlannerCatalog.assigned(com.betterintelligence.chat.Role.PLANNER, allModels, cloudSettings),
            onSelectPlanner = chat::selectPlanner,
            onAssignments = { navigate(AppTab.ASSIGNED) },
            activeLocalModelId = activeModel?.id,
            onSelectCloud = { provider, model, endpoint -> chat.selectCloudModel(provider, model, endpoint) },
            onSelectLocalModel = { model -> chat.selectLocalModel(model) },
            onOpenCloudSettings = { navigate(AppTab.CLOUD_APIS) },
            onOpenModelLibrary = { navigate(AppTab.MODELS) },
            onDismiss = { showModelSwitcher = false }
        )
    }
}
