package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.service.ModelDownloadQueue
import kotlinx.coroutines.launch
import com.example.ui.AiCoreViewModel
import com.example.ui.AppTab
import com.example.chat.ChatViewModel
import com.example.ui.screens.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.chatColors
import com.example.ui.components.BiAvatar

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
                    val activity by chat.activity.collectAsState()
                    CenterAlignedTopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                BiAvatar(activity != null, Modifier.size(34.dp))
                                Text(destination.title, style = MaterialTheme.typography.titleMedium, color = colors.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        navigationIcon = { IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.testTag("nav_open")) {
                            Icon(Icons.Default.Menu, "Open navigation", tint = colors.text)
                        } },
                        actions = { IconButton(onClick = { navigate(AppTab.SETTINGS) }) { Icon(Icons.Default.Settings, "Settings", tint = colors.text) } },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background)
                    )
                } else TopAppBar(title = { Text(destination.title, style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = {
                        if (destination in roots) IconButton(onClick = { scope.launch { drawer.open() } },
                            modifier = Modifier.testTag("nav_open")) { Icon(Icons.Default.Menu, "Open navigation") }
                        else IconButton(onClick = viewModel::navigateBack, modifier = Modifier.testTag("navigate_back")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
            }, snackbarHost = { SnackbarHost(snackbar) }
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
                when (destination) {
                    AppTab.CHAT -> ChatScreen(chat, { navigate(AppTab.MODELS) }, { navigate(AppTab.WEB) })
                    AppTab.MODELS -> ModelsScreen(viewModel)
                    AppTab.CONNECT -> ConnectScreen(viewModel)
                    AppTab.SETTINGS -> SettingsScreen(viewModel)
                    AppTab.OPTIMISE -> AutomaticSetupScreen(viewModel)
                    AppTab.APPEARANCE -> AppearanceScreen(viewModel)
                    AppTab.PRIVACY -> PrivacyScreen()
                    AppTab.ADVANCED -> AdvancedSettingsScreen(viewModel)
                    AppTab.WEB -> WebSearchSettings(chat)
                    AppTab.MEMORY -> MemorySettings(chat)
                    AppTab.TRANSFER -> TransferSettings(chat)
                }
            }
        }
    }
}
