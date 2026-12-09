package com.example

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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.chat.ChatViewModel
import com.example.data.AppearanceMode
import com.example.service.ModelDownloadQueue
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.ui.components.ModelSwitcherSheet
import com.example.ui.screens.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.chatColors
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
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
        drawerState = drawer, gesturesEnabled = drawer.isOpen,
        drawerContent = { ConversationDrawer(chat, destination, ::navigate) }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            containerColor = if (destination == AppTab.CHAT) chatColors().background else MaterialTheme.colorScheme.background,
            topBar = {
                if (destination == AppTab.CHAT) {
                    val colors = chatColors()
                    CenterAlignedTopAppBar(
                        title = {
                            Text(
                                text = "Better Intelligence",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.testTag("nav_open")) {
                                Icon(Icons.Default.Menu, "Open navigation", tint = colors.text)
                            }
                        },
                        actions = {
                            if (hasMessages) {
                                IconButton(onClick = { chat.open() }) {
                                    Icon(Icons.Default.EditNote, "New chat", tint = colors.text)
                                }
                            }
                        },
                        modifier = Modifier.testTag("chat_top_bar"),
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                    )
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
                                if (destination in roots) {
                                    IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.testTag("nav_open")) {
                                        Icon(Icons.Default.Menu, "Open navigation")
                                    }
                                } else {
                                    IconButton(onClick = viewModel::navigateBack, modifier = Modifier.testTag("navigate_back")) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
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
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
            installedModels = allModels.filter { it.isInstalled },
            activeLocalModelId = activeModel?.id,
            onSelectCloud = { provider, model, endpoint -> chat.selectCloudModel(provider, model, endpoint) },
            onSelectLocalModel = { model -> chat.selectLocalModel(model) },
            onOpenCloudSettings = { navigate(AppTab.CLOUD_APIS) },
            onOpenModelLibrary = { navigate(AppTab.MODELS) },
            onDismiss = { showModelSwitcher = false }
        )
    }
}
