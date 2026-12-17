package com.modelflow.feature.settings

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import com.modelflow.core.designsystem.topSafeAreaPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ChatDao
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassChip
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.AutoSwitchTimeoutPreset
import com.modelflow.core.model.ThemeMode
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsDataStore: SettingsDataStore,
    private val chatDao: ChatDao,
    private val analyticsRepository: AnalyticsRepository,
    private val credentialDao: ApiCredentialDao,
    private val keyVault: ApiKeyVault
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsDataStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(themeMode = mode) } }
    }

    fun setAnimationsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(animationsEnabled = enabled) } }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(hapticFeedbackEnabled = enabled) } }
    }

    fun setPrivacyMode(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(privacyModeEnabled = enabled) } }
    }

    fun changeTokens(change: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsDataStore.updateSettings { change(it) } }
    }

    fun setBlockScreenshots(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(blockScreenshots = enabled) } }
    }

    fun setAutoSwitchTimeoutPreset(preset: AutoSwitchTimeoutPreset) {
        viewModelScope.launch { settingsDataStore.updateSettings { it.copy(autoSwitchTimeoutPreset = preset) } }
    }

    fun setCustomAutoSwitchTimeoutMs(timeoutMs: Long) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                it.copy(customAutoSwitchTimeoutMs = timeoutMs.coerceIn(1_000L, 60_000L))
            }
        }
    }

    fun setMaxAutoFallbackAttempts(attempts: Int) {
        viewModelScope.launch {
            settingsDataStore.updateSettings { it.copy(maxAutoFallbackAttempts = attempts.coerceIn(1, 6)) }
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch { chatDao.deleteAllConversations() }
    }

    fun clearAnalytics() {
        viewModelScope.launch { analyticsRepository.clearAll() }
    }

    fun deleteAllLocalData() {
        viewModelScope.launch {
            chatDao.deleteAllConversations()
            analyticsRepository.clearAll()
            credentialDao.deleteAllCredentials()
            keyVault.clearAllKeys()
            settingsDataStore.clearAll()
        }
    }
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVersionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "1.0.4" }
    }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteCountdown by remember { mutableIntStateOf(5) }
    var showDeveloperDialog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf("You're up to date (v$currentVersionName).") }
    var availableUpdateUrl by remember { mutableStateOf<String?>(null) }
    var availableUpdateVersion by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentVersionName) {
        // Silent background check on opening Settings
        runCatching {
            val info = fetchLatestGitHubRelease()
            if (info != null && isNewerVersion(info.first, currentVersionName)) {
                availableUpdateVersion = info.first
                availableUpdateUrl = info.second
                updateStatusText = "New update ${info.first} available! Tap to update."
            } else if (info != null) {
                availableUpdateVersion = null
                availableUpdateUrl = null
                updateStatusText = "You're up to date (v$currentVersionName)."
            }
        }
    }

    LaunchedEffect(showDeleteConfirm) {
        if (showDeleteConfirm) {
            deleteCountdown = 5
            while (deleteCountdown > 0) {
                delay(1000L)
                deleteCountdown--
            }
        }
    }

    LiquidGlassBackground {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .topSafeAreaPadding()
                .then(
                    if (showDeveloperDialog && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        Modifier.blur(12.dp)
                    } else {
                        Modifier
                    }
                ),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Settings", style = MaterialTheme.typography.headlineMedium, color = palette.primaryText)
            }

            item {
                LiquidGlassCard {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            LiquidGlassChip(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setTheme(mode) }
                            ) {
                                Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SettingToggleRow("Fluid Animations", settings.animationsEnabled, viewModel::setAnimationsEnabled)
                    SettingToggleRow("Haptic Feedback", settings.hapticFeedbackEnabled, viewModel::setHapticsEnabled)
                }
            }

            item {
                @OptIn(ExperimentalLayoutApi::class)
                LiquidGlassCard {
                    Text("Smart Auto Mode", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Automatically switches to a faster model in Auto Mode if no response starts within the TTFT timeout.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("TTFT Timeout Preset", style = MaterialTheme.typography.labelLarge, color = palette.primaryText)
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AutoSwitchTimeoutPreset.entries.forEach { preset ->
                            LiquidGlassChip(
                                selected = settings.autoSwitchTimeoutPreset == preset,
                                onClick = { viewModel.setAutoSwitchTimeoutPreset(preset) }
                            ) {
                                Text(
                                    when (preset) {
                                        AutoSwitchTimeoutPreset.ULTRA_FAST -> "Ultra Fast (2s)"
                                        AutoSwitchTimeoutPreset.FAST -> "Fast (3s)"
                                        AutoSwitchTimeoutPreset.BALANCED -> "Balanced (5s)"
                                        AutoSwitchTimeoutPreset.PATIENT -> "Patient (10s)"
                                        AutoSwitchTimeoutPreset.ADAPTIVE -> "Adaptive"
                                        AutoSwitchTimeoutPreset.CUSTOM -> "Custom"
                                    }
                                )
                            }
                        }
                    }
                    if (settings.autoSwitchTimeoutPreset == AutoSwitchTimeoutPreset.CUSTOM) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val sec = (settings.customAutoSwitchTimeoutMs / 1000f).coerceIn(1f, 30f)
                        Text(
                            "Custom TTFT Timeout: ${sec.toInt()}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accent
                        )
                        Slider(
                            value = sec,
                            onValueChange = { viewModel.setCustomAutoSwitchTimeoutMs((it.toInt() * 1000L)) },
                            valueRange = 1f..30f,
                            steps = 28
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        "Max Fallback Attempts: ${settings.maxAutoFallbackAttempts}",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 2, 3, 4, 5).forEach { count ->
                            LiquidGlassChip(
                                selected = settings.maxAutoFallbackAttempts == count,
                                onClick = { viewModel.setMaxAutoFallbackAttempts(count) }
                            ) {
                                Text("$count")
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Token Optimization", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Text("Smart Auto only · Cloud token budgets are estimates.", style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
                    TokenChoices("Mode", listOf("Off","Balanced","Aggressive","Custom"), settings.tokenMode) { value ->
                        viewModel.changeTokens { it.copy(tokenMode = value) }
                    }
                    if (settings.tokenMode != "Off") {
                        if (settings.tokenMode == "Custom") {
                            TokenChoices("Context budget", listOf(2048,4096,8192,16384,32768), settings.tokenBudget) { value ->
                                viewModel.changeTokens { it.copy(tokenBudget = value) }
                            }
                            TokenChoices("Output limit", listOf(256,512,1024,2048,4096), settings.tokenReserve) { value ->
                                viewModel.changeTokens { it.copy(tokenReserve = value) }
                            }
                            TokenChoices("Recent messages", listOf(4,8,12,24,48), settings.tokenRecent) { value ->
                                viewModel.changeTokens { it.copy(tokenRecent = value) }
                            }
                            TokenChoices("Summary threshold (%)", listOf(50,60,75,90), settings.tokenThreshold) { value ->
                                viewModel.changeTokens { it.copy(tokenThreshold = value) }
                            }
                        } else {
                            Text(if (settings.tokenMode == "Aggressive") "4,096 tokens · 6 recent messages · 60% threshold" else "8,192 tokens · 12 recent messages · 75% threshold", color = palette.secondaryText, style = MaterialTheme.typography.bodySmall)
                        }
                        SettingToggleRow("Summarize older messages", settings.tokenSummary) { value -> viewModel.changeTokens { it.copy(tokenSummary = value) } }
                        SettingToggleRow("Adaptive output limit", settings.tokenAdaptive) { value -> viewModel.changeTokens { it.copy(tokenAdaptive = value) } }
                        SettingToggleRow("Show token usage", settings.tokenVisible) { value -> viewModel.changeTokens { it.copy(tokenVisible = value) } }
                    }
                }
            }

            item {
                LiquidGlassCard {
                    Text("AI & Privacy", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingToggleRow("Privacy Mode (Block Screenshots & Screen Share)", settings.blockScreenshots, viewModel::setBlockScreenshots)
                    SettingToggleRow("Incognito Mode (No Local History)", settings.privacyModeEnabled, viewModel::setPrivacyMode)
                    if (settings.privacyModeEnabled) {
                        Text(
                            "Incognito Mode is active: conversations are not saved locally. External AI providers may still process submitted prompts per their policies.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.secondaryText
                        )
                    }
                }
            }

            item {
                LiquidGlassCard {
                    Text("Data Management", style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidGlassPillButton(onClick = viewModel::clearChatHistory, isPrimary = false, modifier = Modifier.fillMaxWidth()) {
                            Text("Clear Chat History")
                        }
                        LiquidGlassPillButton(onClick = viewModel::clearAnalytics, isPrimary = false, modifier = Modifier.fillMaxWidth()) {
                            Text("Clear Analytics & Logs")
                        }
                        Surface(
                            onClick = { showDeleteConfirm = true },
                            shape = CircleShape,
                            color = ModelFlowColors.Error.copy(alpha = 0.16f),
                            contentColor = ModelFlowColors.Error,
                            border = BorderStroke(1.dp, ModelFlowColors.Error.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Delete All Local Data", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            item {
                LiquidGlassCard {
                    Text("About AndroLLM", fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                    Text(
                        "Version $currentVersionName • One Workspace. Every AI Model. Complete Control.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText
                    )
                }
            }

            // Check for App Updates + Developed by VJXKULHARI (matching reference)
            item {
                LiquidGlassCard {
                    val hasUpdate = availableUpdateUrl != null
                    val updateButtonBg = if (hasUpdate) ModelFlowColors.Success else Color.White
                    val updateButtonFg = if (hasUpdate) Color.White else Color(0xFF111827)

                    Surface(
                        onClick = {
                            if (isCheckingUpdate) return@Surface
                            if (availableUpdateUrl != null) {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(availableUpdateUrl)))
                                }
                            } else {
                                isCheckingUpdate = true
                                updateStatusText = "Checking GitHub releases..."
                                scope.launch {
                                    val res = runCatching { fetchLatestGitHubRelease() }.getOrNull()
                                    isCheckingUpdate = false
                                    if (res == null) {
                                        updateStatusText = "Could not check updates. Tap to retry."
                                    } else if (isNewerVersion(res.first, currentVersionName)) {
                                        availableUpdateVersion = res.first
                                        availableUpdateUrl = res.second
                                        updateStatusText = "New update ${res.first} available! Tap to update."
                                    } else {
                                        availableUpdateVersion = null
                                        availableUpdateUrl = null
                                        updateStatusText = "You're up to date (v$currentVersionName)."
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        color = updateButtonBg,
                        contentColor = updateButtonFg,
                        border = BorderStroke(
                            1.dp,
                            if (hasUpdate) ModelFlowColors.Success else palette.glassBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = updateButtonFg
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = "Check for App Updates",
                                    tint = updateButtonFg
                                )
                            }
                            Spacer(modifier = Modifier.size(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (hasUpdate) "Update Available (${availableUpdateVersion ?: ""})" else "Check for App Updates",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = updateButtonFg
                                )
                                Text(
                                    text = updateStatusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = updateButtonFg.copy(alpha = 0.8f)
                                )
                            }
                            if (hasUpdate) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.22f)
                                ) {
                                    Text(
                                        text = "NEW",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        onClick = { showDeveloperDialog = true },
                        shape = CircleShape,
                        color = palette.glassSurfaceElevated.copy(alpha = 0.85f),
                        contentColor = palette.primaryText,
                        border = BorderStroke(1.dp, palette.glassBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Developed by VJXKULHARI", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete All Local Data?") },
            text = {
                Text("This will permanently erase all saved API keys, conversations, analytics, and settings.")
            },
            confirmButton = {
                TextButton(
                    enabled = deleteCountdown == 0,
                    onClick = {
                        viewModel.deleteAllLocalData()
                        showDeleteConfirm = false
                    }
                ) {
                    Text(
                        text = if (deleteCountdown > 0) "Confirm (${deleteCountdown}s)" else "Confirm Delete",
                        color = if (deleteCountdown == 0) ModelFlowColors.Error else palette.secondaryText
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeveloperDialog) {
        DeveloperProfileDialog(
            onDismiss = { showDeveloperDialog = false },
            onOpenUrl = { url ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        )
    }
}

@Composable
private fun DeveloperProfileDialog(
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val themeAccent = palette.accent

    val avatarBitmap by produceState<ImageBitmap?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL("https://github.com/vjxkulhari.png").openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.instanceFollowRedirects = true
                conn.inputStream.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = palette.secondaryBackground.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, palette.glassBorder),
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(themeAccent.copy(alpha = 0.16f))
                        .border(2.5.dp, themeAccent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (avatarBitmap != null) {
                        Image(
                            bitmap = avatarBitmap!!,
                            contentDescription = "VJXKULHARI",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = "VK",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = themeAccent
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "VJXKULHARI",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.primaryText
                )
                Text(
                    text = "Developer • AndroLLM",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText
                )
                Spacer(modifier = Modifier.height(16.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DeveloperLinkRow(Icons.Rounded.Code, "GitHub", "github.com/vjxkulhari", themeAccent) {
                        onOpenUrl("https://github.com/vjxkulhari")
                    }
                    DeveloperLinkRow(Icons.Rounded.PhotoCamera, "Instagram", "instagram.com/vjxkulhari", themeAccent) {
                        onOpenUrl("https://instagram.com/vjxkulhari")
                    }
                    DeveloperLinkRow(Icons.Rounded.Badge, "LinkedIn", "linkedin.com/in/vjxkulhari", themeAccent) {
                        onOpenUrl("https://linkedin.com/in/vjxkulhari")
                    }
                    DeveloperLinkRow(Icons.Rounded.Language, "Portfolio", "vjxkulhari.netlify.app", themeAccent) {
                        onOpenUrl("https://vjxkulhari.netlify.app")
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = themeAccent,
                    contentColor = Color.White,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Close", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private suspend fun fetchLatestGitHubRelease(): Pair<String, String>? = withContext(Dispatchers.IO) {
    val conn = URL("https://api.github.com/repos/vjxkulhari/AndroLLM/releases/latest").openConnection() as HttpURLConnection
    conn.connectTimeout = 6000
    conn.readTimeout = 6000
    conn.setRequestProperty("Accept", "application/vnd.github+json")
    if (conn.responseCode !in 200..299) return@withContext null
    val body = conn.inputStream.bufferedReader().use { it.readText() }
    val json = JSONObject(body)
    val tag = json.optString("tag_name")
    val assets = json.optJSONArray("assets")
    val apkUrl = if (assets != null && assets.length() > 0) {
        assets.getJSONObject(0).optString("browser_download_url")
    } else {
        json.optString("html_url")
    }
    if (tag.isNotBlank() && apkUrl.isNotBlank()) tag to apkUrl else null
}

private fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
    val remoteParts = remoteTag.trim().removePrefix("v").removePrefix("V")
        .split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val currentParts = currentVersion.trim().removePrefix("v").removePrefix("V")
        .split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val maxLen = maxOf(remoteParts.size, currentParts.size)
    for (i in 0 until maxLen) {
        val r = remoteParts.getOrElse(i) { 0 }
        val c = currentParts.getOrElse(i) { 0 }
        if (r != c) return r > c
    }
    return false
}

@Composable
private fun DeveloperLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentColor: Color,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, color = palette.primaryText)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = palette.secondaryText)
        }
        Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = palette.secondaryText, modifier = Modifier.size(18.dp))
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun <T> TokenChoices(label: String, choices: List<T>, selected: T, choose: (T) -> Unit) {
    val palette = LocalLiquidGlassPalette.current
    Text(label, color = palette.primaryText, modifier = Modifier.padding(top = 10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        choices.forEach { value ->
            LiquidGlassChip(selected = value == selected, onClick = { choose(value) }) { Text(value.toString()) }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium, color = palette.primaryText)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
