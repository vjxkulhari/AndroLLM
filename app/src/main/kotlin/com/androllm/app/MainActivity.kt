package com.androllm.app

import android.os.Bundle
import androidx.lifecycle.repeatOnLifecycle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.modelflow.core.designsystem.theme.ModelFlowTheme
import com.modelflow.core.model.AppSettings
import com.modelflow.core.security.SettingsDataStore
import com.modelflow.core.ui.LiquidGlassBottomNavBar
import com.modelflow.core.designsystem.bottomSafeAreaPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.Delete
import com.modelflow.core.ui.NavDestinationItem
import com.modelflow.feature.analytics.AnalyticsScreen
import com.modelflow.feature.chat.ChatScreen
import com.modelflow.feature.home.HomeScreen
import com.modelflow.feature.models.ModelsScreen
import com.modelflow.feature.onboarding.OnboardingScreen
import com.modelflow.feature.playground.PlaygroundScreen
import com.modelflow.feature.providers.ProvidersScreen
import com.modelflow.feature.settings.SettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val CHAT = "chat"
    const val PROVIDERS = "providers"
    const val ANALYTICS = "analytics"
    const val SETTINGS = "settings"
    const val MODELS = "models"
    const val PLAYGROUND = "playground"
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsDataStore: SettingsDataStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settingsOrNull by settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
            val settings = settingsOrNull ?: return@setContent

            LaunchedEffect(settings.blockScreenshots) {
                if (settings.blockScreenshots) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            val navController = rememberNavController()
            val scope = rememberCoroutineScope()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route

            val navItems = listOf(
                NavDestinationItem(Routes.CHAT, "Chat", Icons.AutoMirrored.Rounded.Chat),
                NavDestinationItem(Routes.HOME, "Playground", Icons.AutoMirrored.Rounded.CompareArrows),
                NavDestinationItem(Routes.PROVIDERS, "Providers", Icons.Rounded.Hub),
                NavDestinationItem(Routes.ANALYTICS, "Analytics", Icons.Rounded.QueryStats),
                NavDestinationItem(Routes.SETTINGS, "Settings", Icons.Rounded.Settings)
            )
            val pagerState = rememberPagerState(
                initialPage = if (settings.onboardingCompleted) 0 else 2,
                pageCount = { navItems.size }
            )
            val currentTabRoute = navItems[pagerState.currentPage].route
            val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val showBottomBar = !isImeVisible

            ModelFlowTheme(
                themeMode = settings.themeMode,
                glassIntensity = settings.glassIntensity,
                animationsEnabled = settings.animationsEnabled
            ) {
                val isDarkTheme = com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette.current.isDark
                androidx.compose.runtime.SideEffect {
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !isDarkTheme
                    controller.isAppearanceLightNavigationBars = !isDarkTheme
                }
                val drawerState = androidx.compose.material3.rememberDrawerState(initialValue = androidx.compose.material3.DrawerValue.Closed)
                val providersVm: com.modelflow.feature.providers.ProvidersViewModel =
                    androidx.hilt.navigation.compose.hiltViewModel()
                LaunchedEffect(providersVm, settings.isOfflineMode, settings.privacyModeEnabled) {
                    if (!settings.isOfflineMode && !settings.privacyModeEnabled) {
                        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                            providersVm.maintainCatalog()
                        }
                    }
                }
                val chatViewModel: com.modelflow.feature.chat.ChatViewModel = androidx.hilt.navigation.compose.hiltViewModel()
                val chatState by chatViewModel.uiState.collectAsStateWithLifecycle()
                val palette = com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette.current
                androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) {
                    scope.launch { drawerState.close() }
                }
                androidx.compose.material3.ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = drawerState.isOpen,
                    drawerContent = {
                        androidx.compose.material3.ModalDrawerSheet(
                            drawerContainerColor = palette.secondaryBackground,
                            modifier = Modifier.fillMaxWidth(0.85f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Chat History",
                                        style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                                        color = palette.primaryText
                                    )
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            chatViewModel.startNewChat()
                                            scope.launch { drawerState.close() }
                                        }
                                    ) {
                                        Text("New Chat", color = palette.secondaryAccent)
                                    }
                                }
                                if (chatState.conversations.isEmpty()) {
                                    Text("No saved conversations yet.", color = palette.secondaryText)
                                } else {
                                    androidx.compose.foundation.lazy.LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        items(chatState.conversations.size, key = { chatState.conversations[it].id }) { idx ->
                                            val conv = chatState.conversations[idx]
                                            com.modelflow.core.designsystem.components.LiquidGlassCard(
                                                onClick = {
                                                    chatViewModel.selectConversation(conv.id)
                                                    scope.launch {
                                                        drawerState.close()
                                                        pagerState.animateScrollToPage(0)
                                                    }
                                                }
                                            ) {
                                                androidx.compose.foundation.layout.Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = conv.title,
                                                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                            color = palette.primaryText
                                                        )
                                                        Text(
                                                            text = conv.lastMessagePreview,
                                                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                                            color = palette.secondaryText,
                                                            maxLines = 1,
                                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    androidx.compose.material3.IconButton(
                                                        onClick = { chatViewModel.deleteConversation(conv.id) }
                                                    ) {
                                                        androidx.compose.material3.Icon(
                                                            imageVector = androidx.compose.material.icons.Icons.Rounded.Delete,
                                                            contentDescription = "Delete conversation",
                                                            tint = com.modelflow.core.designsystem.theme.ModelFlowColors.Error,
                                                            modifier = androidx.compose.ui.Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                ) {
                    val isDrawerOpenOrOpening = drawerState.isOpen || drawerState.targetValue == androidx.compose.material3.DrawerValue.Open
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (isDrawerOpenOrOpening && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                                    Modifier.blur(12.dp)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 0,
                            userScrollEnabled = !drawerState.isOpen && !drawerState.isAnimationRunning,
                            modifier = Modifier.fillMaxSize().clipToBounds()
                        ) { page ->
                            when (page) {
                                0 -> ChatScreen(
                                    onOpenHistory = { scope.launch { drawerState.open() } },
                                    viewModel = chatViewModel
                                )
                            1 -> HomeScreen(
                                onStartChat = { scope.launch { pagerState.animateScrollToPage(0) } },
                                onOpenProviders = { scope.launch { pagerState.animateScrollToPage(2) } },
                                onOpenModels = { scope.launch { pagerState.animateScrollToPage(2) } },
                                onOpenPlayground = { scope.launch { pagerState.animateScrollToPage(1) } },
                                onOpenConversation = { scope.launch { pagerState.animateScrollToPage(0) } }
                            )
                            2 -> ProvidersScreen(
                                viewModel = providersVm,
                                onFirstLaunchReady = {
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                }
                            )
                            3 -> AnalyticsScreen()
                            4 -> SettingsScreen()
                        }
                    }

                    if (showBottomBar) {
                        val navWidthPx = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
                        LiquidGlassBottomNavBar(
                            items = navItems,
                            currentRoute = currentTabRoute,
                            onNavigate = { route ->
                                val idx = navItems.indexOfFirst { it.route == route }
                                if (idx >= 0) {
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                            },
                            hapticsEnabled = settings.hapticFeedbackEnabled,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .bottomSafeAreaPadding()
                                .onSizeChanged { navWidthPx.intValue = it.width.coerceAtLeast(1) }
                                .pointerInput(navItems.size) {
                                    detectHorizontalDragGestures { change, _ ->
                                        change.consume()
                                        val fraction = (change.position.x / navWidthPx.intValue.toFloat()).coerceIn(0f, 0.999f)
                                        val targetPage = (fraction * navItems.size).toInt().coerceIn(0, navItems.lastIndex)
                                        if (targetPage != pagerState.currentPage) {
                                            scope.launch { pagerState.animateScrollToPage(targetPage) }
                                        }
                                    }
                                }
                        )
                    }
                }
                }
            }
        }
    }
}
