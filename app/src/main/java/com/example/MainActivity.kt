package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.chat.ChatViewModel
import com.example.service.ModelDownloadQueue
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.ui.components.ModelSwitcherSheet
import com.example.ui.screens.*
import com.example.ui.theme.BrandAmber
import com.example.ui.theme.BrandEmerald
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
                    isAppearanceLightStatusBars = appearance == "LIGHT"
                    isAppearanceLightNavigationBars = appearance == "LIGHT"
                }
            }
            MyApplicationTheme(darkTheme = appearance != "LIGHT", amoled = appearance == "AMOLED") { MainAppContent(viewModel, chat) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainAppContent(viewModel: AiCoreViewModel, chat: ChatViewModel) {
    val destination by viewModel.currentTab.collectAsState()
    val message by viewModel.userMessage.collectAsState()
    val activeModel by viewModel.activeModel.collectAsState()
    val allModels by viewModel.allModels.collectAsState()
    val cloudSettings by viewModel.cloudSettings.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val loadingCount by viewModel.modelLoadCount.collectAsState()
    val composer by chat.composer.collectAsState()
    val allMessages by chat.messages.collectAsState()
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
                    val activeCloud = cloudSettings.activeCloudOrNull()
                    val modelLabel = activeCloud?.let { "${it.first.provider.shortName} · ${it.second}" }
                        ?: activeModel?.name?.substringBefore(" · ")?.trim().orEmpty().ifBlank { "Select model" }
                    val dotColor = when {
                        activeCloud != null -> colors.accent
                        loadingCount > 0 || telemetry.isRunning -> colors.accent
                        telemetry.isModelLoaded -> BrandEmerald
                        activeModel == null -> BrandAmber
                        else -> colors.secondary
                    }
                    CenterAlignedTopAppBar(
                        title = {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (activeCloud != null) colors.accent.copy(alpha = 0.45f)
                                    else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .widthIn(max = 240.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .testTag("chat_model_pill")
                                    .clickable { showModelSwitcher = true },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (activeCloud != null) {
                                        Icon(Icons.Default.Cloud, null, Modifier.size(13.dp), tint = colors.accent)
                                    } else {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                                    }
                                    Text(
                                        text = modelLabel,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                        color = colors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Icon(Icons.Default.ExpandMore, null, Modifier.size(15.dp), tint = colors.secondary)
                                }
                            }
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
                            IconButton(onClick = { navigate(AppTab.SETTINGS) }) {
                                Icon(Icons.Default.Settings, "Settings", tint = colors.text)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                    )
                } else {
                    Column {
                        TopAppBar(
                            title = { Text(destination.title, style = MaterialTheme.typography.titleLarge) },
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
            Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
                when (destination) {
                    AppTab.CHAT -> ChatScreen(
                        chat = chat,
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
