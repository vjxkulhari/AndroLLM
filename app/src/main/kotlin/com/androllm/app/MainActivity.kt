package com.androllm.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.modelflow.core.designsystem.theme.ModelFlowTheme
import com.modelflow.core.model.AppSettings
import com.modelflow.core.security.SettingsDataStore
import com.modelflow.core.ui.LiquidGlassBottomNavBar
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

            val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val showBottomBar = currentRoute in navItems.map { it.route } && !isImeVisible

            ModelFlowTheme(
                themeMode = settings.themeMode,
                glassIntensity = settings.glassIntensity,
                animationsEnabled = settings.animationsEnabled
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = if (settings.onboardingCompleted) Routes.CHAT else Routes.PROVIDERS
                    ) {
                        composable(Routes.ONBOARDING) {
                            OnboardingScreen(
                                onComplete = {
                                    scope.launch {
                                        settingsDataStore.updateSettings { it.copy(onboardingCompleted = true) }
                                    }
                                    navController.navigate(Routes.CHAT) {
                                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                                    }
                                },
                                onConnectProvider = {
                                    scope.launch {
                                        settingsDataStore.updateSettings { it.copy(onboardingCompleted = true) }
                                    }
                                    navController.navigate(Routes.PROVIDERS) {
                                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                                    }
                                }
                            )
                        }
                        composable(Routes.HOME) {
                            HomeScreen(
                                onStartChat = { navController.navigate(Routes.CHAT) },
                                onOpenProviders = { navController.navigate(Routes.PROVIDERS) },
                                onOpenModels = { navController.navigate(Routes.MODELS) },
                                onOpenPlayground = { navController.navigate(Routes.PLAYGROUND) },
                                onOpenConversation = { navController.navigate(Routes.CHAT) }
                            )
                        }
                        composable(Routes.CHAT) { ChatScreen() }
                        composable(Routes.PROVIDERS) {
                            ProvidersScreen(
                                onFirstLaunchReady = {
                                    navController.navigate(Routes.CHAT) {
                                        popUpTo(Routes.PROVIDERS) { inclusive = true }
                                    }
                                }
                            )
                        }
                        composable(Routes.ANALYTICS) { AnalyticsScreen() }
                        composable(Routes.SETTINGS) { SettingsScreen() }
                        composable(Routes.MODELS) { ModelsScreen() }
                        composable(Routes.PLAYGROUND) { PlaygroundScreen() }
                    }

                    if (showBottomBar) {
                        LiquidGlassBottomNavBar(
                            items = navItems,
                            currentRoute = currentRoute,
                            onNavigate = { route ->
                                if (route == Routes.CHAT) {
                                    navController.popBackStack(Routes.CHAT, inclusive = false)
                                    if (navController.currentDestination?.route != Routes.CHAT) {
                                        navController.navigate(Routes.CHAT) {
                                            launchSingleTop = true
                                        }
                                    }
                                } else {
                                    navController.navigate(route) {
                                        popUpTo(Routes.CHAT) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            hapticsEnabled = settings.hapticFeedbackEnabled,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }
    }
}
