package com.modelflow.feature.providers

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import com.modelflow.core.designsystem.topSafeAreaPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType

@Composable
fun ProvidersScreen(
    onFirstLaunchReady: (() -> Unit)? = null,
    viewModel: ProvidersViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.initState) {
        if (state.initState == ProviderInitState.Ready) {
            onFirstLaunchReady?.invoke()
        }
    }
    val palette = LocalLiquidGlassPalette.current
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedProviderForKey by remember { mutableStateOf<ProviderInfo?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
    var showGetApiKeyDialog by remember { mutableStateOf(false) }
    var savedProviderSearchQuery by remember { mutableStateOf("") }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearStatusMessage()
        }
    }

    LiquidGlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if ((showAddProviderDialog || showGetApiKeyDialog) && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            Modifier.blur(12.dp)
                        } else {
                            Modifier
                        }
                    )
                    .topSafeAreaPadding()
                    .padding(innerPadding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    val hasActiveKey = state.providers.any { provider ->
                        provider.isEnabled &&
                            (state.credentialsByProvider[provider.id]?.any { it.isEnabled } == true) &&
                            provider.connectionStatus == ConnectionStatus.CONNECTED
                    } || state.keylessProviders.any { it.isEnabled && it.connectionStatus == ConnectionStatus.CONNECTED }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.Surface(
                                onClick = { showGetApiKeyDialog = true },
                                shape = CircleShape,
                                color = palette.secondaryAccent,
                                border = androidx.compose.foundation.BorderStroke(1.dp, palette.glassBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Rounded.Key, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text("Get API Key", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            LiquidGlassPillButton(
                                onClick = { viewModel.testAllActiveProviders() },
                                isPrimary = false,
                                enabled = !state.isTestingAll
                            ) {
                                if (state.isTestingAll) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (hasActiveKey) ModelFlowColors.Success
                                                else palette.secondaryText.copy(alpha = 0.45f)
                                            )
                                    )
                                }
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(if (state.isTestingAll) "Testing" else "Test")
                            }
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "AI Providers",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryText
                            )
                        }
                    }
                }

                item(key = "saved_providers_search") {
                    OutlinedTextField(
                        value = savedProviderSearchQuery,
                        onValueChange = { savedProviderSearchQuery = it },
                        label = { Text("Search saved providers") },
                        placeholder = { Text("OpenAI, Kilo, Parallel...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (state.providers.isNotEmpty()) {
                    item(key = "add_provider_row") {
                        LiquidGlassPillButton(
                            onClick = { showAddProviderDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Spacer(modifier = Modifier.weight(1f))
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Add Provider", fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }

                if (state.providers.isEmpty()) {
                    item {
                        LiquidGlassCard(elevated = true) {
                            Text(
                                text = "No Providers Connected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primaryText
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Add your first AI provider and API key to start chatting.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondaryText
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            LiquidGlassPillButton(
                                onClick = { showAddProviderDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Spacer(modifier = Modifier.weight(1f))
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Add Provider", fontWeight = FontWeight.SemiBold)
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                val providerFilter = savedProviderSearchQuery.trim().lowercase()
                val filteredProviders = state.providers.filter {
                    providerFilter.isEmpty() ||
                        it.displayName.lowercase().contains(providerFilter) ||
                        it.id.lowercase().contains(providerFilter)
                }.sortedByDescending { it.type.name.contains("CUSTOM", ignoreCase = true) }
                val filteredAllKeyless = state.keylessProviders.filter {
                    providerFilter.isEmpty() ||
                        it.displayName.lowercase().contains(providerFilter) ||
                        it.id.lowercase().contains(providerFilter)
                }
                val decisionTypes = setOf(ProviderType.HAL_X, ProviderType.AI_SENSE)
                val filteredKeylessProviders = filteredAllKeyless.filter { it.type !in decisionTypes }
                val filteredDecisionProviders = filteredAllKeyless.filter { it.type in decisionTypes }
                val filteredSearchProviders = SearchProviderType.entries.filter {
                    it.id !in state.deletedDefaultProviderIds &&
                        (providerFilter.isEmpty() ||
                            it.displayName.lowercase().contains(providerFilter) ||
                            it.id.lowercase().contains(providerFilter))
                }

                items(filteredProviders, key = { it.id }) { provider ->
                    val keys = state.credentialsByProvider[provider.id].orEmpty()
                    val providerModels = state.modelsByProvider[provider.id].orEmpty()
                    val isTesting = state.testingProviderId == provider.id
                    var showModels by remember { mutableStateOf(false) }

                    LiquidGlassCard(elevated = provider.connectionStatus == ConnectionStatus.CONNECTED) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ProviderIconBadge(providerType = provider.type, size = 32.dp)
                                Spacer(modifier = Modifier.size(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.primaryText
                                    )
                                    val statusColor = when (provider.connectionStatus) {
                                        ConnectionStatus.CONNECTED -> ModelFlowColors.Success
                                        ConnectionStatus.ERROR -> ModelFlowColors.Error
                                        ConnectionStatus.TESTING -> palette.accent
                                        ConnectionStatus.DISCONNECTED -> palette.secondaryText
                                    }
                                    val enabledModelsCount = providerModels.count { it.isEnabled }
                                    val totalModelsCount = providerModels.size
                                    val modelsSummary = if (totalModelsCount > 0) {
                                        "$enabledModelsCount/$totalModelsCount models on"
                                    } else {
                                        "${provider.availableModelsCount} models"
                                    }
                                    Text(
                                        text = "${provider.connectionStatus.name.lowercase().replaceFirstChar { it.uppercase() }} • $modelsSummary",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusColor
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { selectedProviderForKey = provider },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Add,
                                        contentDescription = "Add Key",
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.deleteProvider(provider.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Delete provider",
                                            tint = ModelFlowColors.Error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Switch(
                                        checked = provider.isEnabled,
                                        onCheckedChange = { viewModel.toggleProviderEnabled(provider.id, it) }
                                    )
                                }
                            }
                        }

                        if (keys.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            keys.forEach { key ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Key,
                                            contentDescription = null,
                                            tint = if (key.isPreferred) palette.accent else palette.secondaryText,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(
                                            text = "${key.alias} (${key.maskedKey})",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.secondaryText,
                                            maxLines = 1
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { viewModel.setPreferredKey(provider.id, key.id) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Star,
                                                contentDescription = "Set preferred",
                                                tint = if (key.isPreferred) palette.accent else palette.secondaryText,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.deleteKey(key.id) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete key",
                                                tint = ModelFlowColors.Error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (providerModels.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            val enabledCount = providerModels.count { it.isEnabled }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showModels = !showModels }
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Models ($enabledCount/${providerModels.size} on)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Icon(
                                    imageVector = if (showModels) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Toggle models",
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            AnimatedVisibility(visible = showModels) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    providerModels.forEach { model ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = model.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (model.isEnabled) palette.primaryText else palette.secondaryText,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Switch(
                                                checked = model.isEnabled,
                                                onCheckedChange = { enabled ->
                                                    viewModel.toggleModelEnabled(model.id, model.providerId, enabled)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredKeylessProviders.isNotEmpty()) {
                    item(key = "keyless_header") {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "No Key Needed (Free)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText
                        )
                        Text(
                            text = "Pre-added keyless AI providers. Toggle ON or OFF anytime.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText
                        )
                    }

                    items(filteredKeylessProviders, key = { "keyless_${it.id}" }) { provider ->
                        val providerModels = state.modelsByProvider[provider.id].orEmpty()
                        val isTesting = state.testingProviderId == provider.id
                        var showModels by remember { mutableStateOf(false) }

                        LiquidGlassCard(elevated = provider.isEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ProviderIconBadge(providerType = provider.type, size = 32.dp)
                                    Spacer(modifier = Modifier.size(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = provider.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.primaryText
                                        )
                                        val enabledModelsCount = providerModels.count { it.isEnabled }
                                        val totalModelsCount = providerModels.size
                                        val modelsSummary = if (totalModelsCount > 0) {
                                            "$enabledModelsCount/$totalModelsCount models on"
                                        } else {
                                            "${provider.availableModelsCount} models"
                                        }
                                        val statusText = when {
                                            isTesting -> "Syncing..."
                                            !provider.isEnabled -> "Off"
                                            provider.connectionStatus == ConnectionStatus.ERROR ->
                                                "Error • $modelsSummary"
                                            else -> "On • $modelsSummary"
                                        }
                                        val statusColor = when {
                                            !provider.isEnabled -> palette.secondaryText
                                            provider.connectionStatus == ConnectionStatus.ERROR -> ModelFlowColors.Error
                                            else -> ModelFlowColors.Success
                                        }
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = statusColor
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { viewModel.deleteProvider(provider.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Delete provider",
                                            tint = ModelFlowColors.Error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Switch(
                                        checked = provider.isEnabled,
                                        onCheckedChange = { viewModel.toggleProviderEnabled(provider.id, it) }
                                    )
                                }
                            }

                            if (providerModels.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                val enabledModelsCount = providerModels.count { it.isEnabled }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showModels = !showModels }
                                        .padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (showModels) {
                                            "Hide models ($enabledModelsCount/${providerModels.size} on)"
                                        } else {
                                            "Show models ($enabledModelsCount/${providerModels.size} on)"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.accent,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Icon(
                                        imageVector = if (showModels) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                AnimatedVisibility(visible = showModels) {
                                    Column(
                                        modifier = Modifier.padding(top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        providerModels.forEach { model ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = model.displayName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.primaryText,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Switch(
                                                    checked = model.isEnabled,
                                                    onCheckedChange = { enabled ->
                                                        viewModel.toggleModelEnabled(model.id, model.providerId, enabled)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredDecisionProviders.isNotEmpty()) {
                    item(key = "decisions_header") {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Smart Routing & Decisions (Keyless)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText
                        )
                        Text(
                            text = "Classifies prompts for Auto mode using HAL-X & AI SENSE.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText
                        )
                    }

                    item(key = "decisions_combined_box") {
                        LiquidGlassCard(elevated = filteredDecisionProviders.any { it.isEnabled }) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                filteredDecisionProviders.forEachIndexed { idx, provider ->
                                    if (idx > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(0.5.dp)
                                                .background(palette.glassBorder)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            ProviderIconBadge(providerType = provider.type, size = 32.dp)
                                            Spacer(modifier = Modifier.size(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = provider.displayName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.primaryText
                                                )
                                                Text(
                                                    text = if (provider.isEnabled) "On • Active in Auto routing" else "Off",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (provider.isEnabled) ModelFlowColors.Success else palette.secondaryText
                                                )
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { viewModel.deleteProvider(provider.id) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Delete,
                                                    contentDescription = "Delete provider",
                                                    tint = ModelFlowColors.Error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Switch(
                                                checked = provider.isEnabled,
                                                onCheckedChange = { viewModel.toggleProviderEnabled(provider.id, it) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredSearchProviders.isNotEmpty()) {
                    item(key = "web_search_header") {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Web Search Providers (Keyless)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText
                        )
                        Text(
                            text = "Used by Playground Web Search. No API key required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText
                        )
                    }

                    item(key = "web_search_combined_box") {
                        val anySearchEnabled = filteredSearchProviders.any { sp ->
                            when (sp) {
                                SearchProviderType.PARALLEL -> state.parallelSearchEnabled
                                SearchProviderType.KEENABLE -> state.keenableSearchEnabled
                            }
                        }
                        LiquidGlassCard(elevated = anySearchEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                filteredSearchProviders.forEachIndexed { idx, searchProvider ->
                                    if (idx > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(0.5.dp)
                                                .background(palette.glassBorder)
                                        )
                                    }
                                    val isSearchEnabled = when (searchProvider) {
                                        SearchProviderType.PARALLEL -> state.parallelSearchEnabled
                                        SearchProviderType.KEENABLE -> state.keenableSearchEnabled
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.accent.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Language,
                                                    contentDescription = null,
                                                    tint = palette.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.size(10.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = searchProvider.displayName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.primaryText
                                                )
                                                Text(
                                                    text = if (isSearchEnabled) "On • Keyless search" else "Off",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (isSearchEnabled) ModelFlowColors.Success else palette.secondaryText
                                                )
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { viewModel.deleteSearchProvider(searchProvider) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Delete,
                                                    contentDescription = "Delete search provider",
                                                    tint = ModelFlowColors.Error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Switch(
                                                checked = isSearchEnabled,
                                                onCheckedChange = { viewModel.toggleSearchProvider(searchProvider, it) }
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
    }

    selectedProviderForKey?.let { provider ->
        AddApiKeyDialog(
            provider = provider,
            previewFetch = state.previewFetch,
            onFetchModels = { key, url ->
                viewModel.previewModelsForKey(provider.type, key, url)
            },
            onClearPreview = { viewModel.clearPreviewModels() },
            onDismiss = {
                viewModel.clearPreviewModels()
                selectedProviderForKey = null
            },
            onSave = { alias, rawKey, customUrl, selectedModelIds, prefetchedModels ->
                viewModel.addApiKey(
                    providerId = provider.id,
                    alias = alias,
                    rawKey = rawKey,
                    customBaseUrl = customUrl,
                    selectedModelIds = selectedModelIds,
                    prefetchedModels = prefetchedModels
                )
                viewModel.clearPreviewModels()
                selectedProviderForKey = null
            }
        )
    }

    if (state.isInitializingProviders || state.isAddingProviderModels) {
        val title = if (state.isAddingProviderModels) "Loading provider models..." else "Loading providers..."
        val subtitle = if (state.isAddingProviderModels) {
            "Validating your API key and syncing available models."
        } else {
            "Setting up your default providers. Please wait."
        }
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(24.dp),
                color = palette.glassSurface.copy(alpha = 0.94f),
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.glassBorder)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 3.dp,
                        color = palette.accent
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }

    if (state.initState == ProviderInitState.Error) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Provider Initialization Failed") },
            text = { Text(state.initError ?: "Could not fetch default provider models. Please check your connection and retry.") },
            confirmButton = {
                TextButton(onClick = { viewModel.retryInitialization() }) {
                    Text("Retry")
                }
            }
        )
    }

    if (showAddProviderDialog) {
        AddProviderDialog(
            previewFetch = state.previewFetch,
            onFetchModels = { providerType, key, url ->
                viewModel.previewModelsForKey(providerType, key, url)
            },
            onClearPreview = { viewModel.clearPreviewModels() },
            onDismiss = {
                viewModel.clearPreviewModels()
                showAddProviderDialog = false
            },
            onSave = { providerType, alias, rawKey, customUrl, selectedModelIds, prefetchedModels ->
                viewModel.addApiKey(
                    providerId = providerType.id,
                    alias = alias,
                    rawKey = rawKey,
                    customBaseUrl = customUrl,
                    selectedModelIds = selectedModelIds,
                    prefetchedModels = prefetchedModels
                )
                viewModel.clearPreviewModels()
                showAddProviderDialog = false
            }
        )
    }

    if (showGetApiKeyDialog) {
        GetApiKeyDialog(
            onDismiss = { showGetApiKeyDialog = false }
        )
    }

    state.testReport?.let { report ->
        TestReportDialog(
            report = report,
            onDismiss = { viewModel.dismissTestReport() }
        )
    }
}

private data class FreeApiKeySite(
    val name: String,
    val url: String,
    val note: String
)

private val FREE_API_KEY_SITES = listOf(
    FreeApiKeySite(
        name = "Free Model",
        url = "https://freemodel.in/register?ref=FM-FAF687",
        note = "Free API keys for multiple AI models"
    ),
    FreeApiKeySite(
        name = "Google Gemini (AI Studio)",
        url = "https://aistudio.google.com/apikey",
        note = "Free Gemini API key via Google AI Studio"
    ),
    FreeApiKeySite(
        name = "Groq",
        url = "https://console.groq.com/keys",
        note = "Ultra-fast free tier inference"
    ),
    FreeApiKeySite(
        name = "OpenRouter",
        url = "https://openrouter.ai/keys",
        note = "Free & unified multi-model routing"
    ),
    FreeApiKeySite(
        name = "Cerebras",
        url = "https://cloud.cerebras.ai/",
        note = "High-speed free tier API"
    ),
    FreeApiKeySite(
        name = "NVIDIA NIM",
        url = "https://build.nvidia.com/",
        note = "Free developer API credits"
    ),
    FreeApiKeySite(
        name = "Hugging Face",
        url = "https://huggingface.co/settings/tokens",
        note = "Free inference router tokens"
    ),
    FreeApiKeySite(
        name = "Mistral AI",
        url = "https://console.mistral.ai/api-keys",
        note = "Free tier API keys"
    ),
    FreeApiKeySite(
        name = "Cohere",
        url = "https://dashboard.cohere.com/api-keys",
        note = "Free trial API key"
    ),
    FreeApiKeySite(
        name = "Together AI",
        url = "https://api.together.xyz/settings/api-keys",
        note = "Free starter credits for open models"
    ),
    FreeApiKeySite(
        name = "Z.ai",
        url = "https://z.ai/manage-apikey/apikey-list",
        note = "Free & GLM model API keys"
    )
)

@Composable
private fun GetApiKeyDialog(
    onDismiss: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Get Free API Key",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Tap any website below to create and fetch a free API key:",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText
                )
                FREE_API_KEY_SITES.forEach { site ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(site.url)))
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(palette.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = "Website",
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = site.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = site.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open website",
                            tint = palette.secondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFEF4444).copy(alpha = 0.14f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = Color(0xFFFCA5A5).copy(alpha = 0.45f)
                )
            ) {
                Text(
                    text = "Close",
                    color = Color(0xFFFCA5A5),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                )
            }
        }
    )
}

@Composable
private fun AddProviderDialog(
    previewFetch: PreviewModelFetchState,
    onFetchModels: (ProviderType, rawKey: String, customBaseUrl: String?) -> Unit,
    onClearPreview: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        ProviderType,
        alias: String,
        rawKey: String,
        customBaseUrl: String?,
        selectedModelIds: Set<String>?,
        prefetchedModels: List<ModelInfo>?
    ) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    var selectedType by remember { mutableStateOf<ProviderType?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var showProviderList by remember { mutableStateOf(false) }
    var isPickingProvider by remember { mutableStateOf(true) }
    var alias by remember { mutableStateOf("") }
    var rawKey by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    var selectedModelIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(previewFetch.models) {
        if (previewFetch.models.isNotEmpty()) {
            selectedModelIds = previewFetch.models.map { it.id }.toSet()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Provider") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isPickingProvider || selectedType == null) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            showProviderList = true
                        },
                        label = { Text("Search a provider") },
                        placeholder = { Text("Tap to search (OpenAI, Gemini, Kilo...)") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { if (it.isFocused) showProviderList = true }
                    )

                    if (showProviderList || searchQuery.isNotBlank()) {
                        val q = searchQuery.trim().lowercase()
                        val filtered = ProviderType.entries
                            .filter { type ->
                                q.isEmpty() ||
                                    type.displayName.lowercase().contains(q) ||
                                    type.id.lowercase().contains(q)
                            }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filtered.forEach { type ->
                                ProviderPickerRow(
                                    type = type,
                                    selected = selectedType == type,
                                    badgeText = if (type.requiresApiKey) "API key" else "No key needed (Default)",
                                    onClick = {
                                        selectedType = type
                                        alias = if (type.requiresApiKey) "${type.displayName} Key" else "${type.displayName} (Keyless)"
                                        customUrl = type.defaultBaseUrl
                                        isPickingProvider = false
                                        showProviderList = false
                                        onClearPreview()
                                    }
                                )
                            }
                            if (filtered.isEmpty()) {
                                Text(
                                    text = "No providers match \"$searchQuery\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        }
                    }
                } else {
                    val chosen = selectedType!!
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isPickingProvider = true }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            ProviderIconBadge(providerType = chosen, size = 32.dp)
                            Column {
                                Text(
                                    text = chosen.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText
                                )
                                Text(
                                    text = if (chosen.requiresApiKey) "API Key Required" else "No Key Needed (Free)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (chosen.requiresApiKey) palette.secondaryText else ModelFlowColors.Success
                                )
                            }
                        }
                        TextButton(onClick = { isPickingProvider = true }) {
                            Text("Change")
                        }
                    }
                }
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Key Alias") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val clipboard = LocalClipboardManager.current
                val context = LocalContext.current
                val filePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { rawKey = it }
                    }
                }
                val isKeyless = selectedType?.requiresApiKey == false
                OutlinedTextField(
                    value = rawKey,
                    onValueChange = { rawKey = it },
                    label = { Text(if (isKeyless) "API Key (Optional — Keyless)" else "API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    trailingIcon = {
                        Row {
                            IconButton(onClick = {
                                clipboard.getText()?.text?.trim()?.let { rawKey = it }
                            }) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste API Key")
                            }
                            IconButton(onClick = { filePicker.launch(arrayOf("text/plain", "*/*")) }) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = "Import Key from File")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("HTTPS Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                selectedType?.let { chosen ->
                    FetchModelsPreviewSection(
                        canFetch = chosen.requiresApiKey.not() || rawKey.isNotBlank(),
                        previewFetch = previewFetch,
                        selectedModelIds = selectedModelIds,
                        onToggleModel = { id ->
                            selectedModelIds = if (id in selectedModelIds) selectedModelIds - id else selectedModelIds + id
                        },
                        onSelectAll = { selectedModelIds = previewFetch.models.map { it.id }.toSet() },
                        onSelectNone = { selectedModelIds = emptySet() },
                        onFetchClick = { onFetchModels(chosen, rawKey, customUrl) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedType != null &&
                    (selectedType?.requiresApiKey == false || rawKey.isNotBlank()) &&
                    (!previewFetch.hasFetched || previewFetch.models.isEmpty() || selectedModelIds.isNotEmpty()),
                onClick = {
                    selectedType?.let { type ->
                        val usePrefetched = previewFetch.hasFetched && previewFetch.models.isNotEmpty()
                        onSave(
                            type,
                            alias,
                            rawKey,
                            customUrl,
                            if (usePrefetched) selectedModelIds else null,
                            if (usePrefetched) previewFetch.models else null
                        )
                    }
                }
            ) {
                Text(
                    if (previewFetch.hasFetched && previewFetch.models.isNotEmpty()) {
                        "Save (${selectedModelIds.size})"
                    } else {
                        "Save & Test"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ProviderPickerRow(
    type: ProviderType,
    selected: Boolean,
    badgeText: String,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.accent.copy(alpha = 0.14f) else palette.glassSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            ProviderIconBadge(providerType = type, size = 28.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = type.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = palette.primaryText
                )
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (type.requiresApiKey) palette.secondaryText else ModelFlowColors.Success
                )
            }
        }
    }
}

@Composable
private fun AddApiKeyDialog(
    provider: ProviderInfo,
    previewFetch: PreviewModelFetchState,
    onFetchModels: (rawKey: String, customBaseUrl: String?) -> Unit,
    onClearPreview: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        alias: String,
        rawKey: String,
        customBaseUrl: String?,
        selectedModelIds: Set<String>?,
        prefetchedModels: List<ModelInfo>?
    ) -> Unit
) {
    var alias by remember { mutableStateOf("${provider.displayName} Key") }
    var rawKey by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf(provider.baseUrl) }
    var selectedModelIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(previewFetch.models) {
        if (previewFetch.models.isNotEmpty()) {
            selectedModelIds = previewFetch.models.map { it.id }.toSet()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect ${provider.displayName}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Key Alias") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val clipboard = LocalClipboardManager.current
                val context = LocalContext.current
                val filePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            rawKey = it
                            onClearPreview()
                        }
                    }
                }
                OutlinedTextField(
                    value = rawKey,
                    onValueChange = {
                        rawKey = it
                        onClearPreview()
                    },
                    label = { Text("API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    trailingIcon = {
                        Row {
                            IconButton(onClick = {
                                clipboard.getText()?.text?.trim()?.let {
                                    rawKey = it
                                    onClearPreview()
                                }
                            }) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste API Key")
                            }
                            IconButton(onClick = { filePicker.launch(arrayOf("text/plain", "*/*")) }) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = "Import Key from File")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("HTTPS Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FetchModelsPreviewSection(
                    canFetch = !provider.type.requiresApiKey || rawKey.isNotBlank(),
                    previewFetch = previewFetch,
                    selectedModelIds = selectedModelIds,
                    onToggleModel = { id ->
                        selectedModelIds = if (id in selectedModelIds) selectedModelIds - id else selectedModelIds + id
                    },
                    onSelectAll = { selectedModelIds = previewFetch.models.map { it.id }.toSet() },
                    onSelectNone = { selectedModelIds = emptySet() },
                    onFetchClick = { onFetchModels(rawKey, customUrl) }
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = (!provider.type.requiresApiKey || rawKey.isNotBlank()) &&
                    (!previewFetch.hasFetched || previewFetch.models.isEmpty() || selectedModelIds.isNotEmpty()),
                onClick = {
                    val usePrefetched = previewFetch.hasFetched && previewFetch.models.isNotEmpty()
                    onSave(
                        alias,
                        rawKey,
                        customUrl,
                        if (usePrefetched) selectedModelIds else null,
                        if (usePrefetched) previewFetch.models else null
                    )
                }
            ) {
                Text(
                    if (previewFetch.hasFetched && previewFetch.models.isNotEmpty()) {
                        "Save (${selectedModelIds.size})"
                    } else {
                        "Save & Test"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun FetchModelsPreviewSection(
    canFetch: Boolean,
    previewFetch: PreviewModelFetchState,
    selectedModelIds: Set<String>,
    onToggleModel: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    onFetchClick: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    var modelSearch by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LiquidGlassPillButton(
            onClick = onFetchClick,
            isPrimary = false,
            enabled = canFetch && !previewFetch.isFetching,
            modifier = Modifier.fillMaxWidth()
        ) {
            Spacer(modifier = Modifier.weight(1f))
            if (previewFetch.isFetching) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.size(8.dp))
                Text("Fetching available models...")
            } else {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.size(6.dp))
                Text("Fetch Models", fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.weight(1f))
        }

        previewFetch.errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFCA5A5)
            )
        }

        if (previewFetch.models.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Available (${selectedModelIds.size}/${previewFetch.models.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ModelFlowColors.Success
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "All",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent,
                        modifier = Modifier.clickable(onClick = onSelectAll)
                    )
                    Text(
                        text = "None",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.secondaryText,
                        modifier = Modifier.clickable(onClick = onSelectNone)
                    )
                }
            }

            if (previewFetch.models.size > 6) {
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = { Text("Filter fetched models...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            val q = modelSearch.trim().lowercase()
            val visibleModels = previewFetch.models.filter {
                q.isEmpty() || it.displayName.lowercase().contains(q) || it.id.lowercase().contains(q)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                visibleModels.forEach { model ->
                    val checked = model.id in selectedModelIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleModel(model.id) }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleModel(model.id) }
                        )
                        Text(
                            text = model.displayName.ifBlank { model.id },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TestReportDialog(
    report: ProviderTestReport,
    onDismiss: () -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    val workingCount = report.items.count { it.isSuccess } + report.searchResults.count { it.second }
    val failedCount = report.items.count { !it.isSuccess } + report.searchResults.count { !it.second }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Provider Test Report",
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ModelFlowColors.Success.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "$workingCount Working",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = ModelFlowColors.Success,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (failedCount > 0) {
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = ModelFlowColors.Error.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "$failedCount Invalid / Failed",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFFCA5A5),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (report.items.isEmpty() && report.searchResults.isEmpty()) {
                    Text(
                        text = "No active providers were enabled to test.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.secondaryText
                    )
                }

                report.items.forEach { item ->
                    var expandAllModels by remember(item.providerId) { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ProviderIconBadge(providerType = item.providerType, size = 28.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.providerName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isApiKeyProvider) "API Key Provider" else "Keyless Provider",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.secondaryText
                                    )
                                }
                            }
                            androidx.compose.material3.Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (item.isSuccess) ModelFlowColors.Success.copy(alpha = 0.18f)
                                else ModelFlowColors.Error.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = item.statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (item.isSuccess) ModelFlowColors.Success else Color(0xFFFCA5A5),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        item.errorDetail?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFCA5A5)
                            )
                        }

                        if (item.workingModels.isNotEmpty()) {
                            Text(
                                text = "Working models (${item.workingModels.size}):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = ModelFlowColors.Success
                            )
                            val limit = if (expandAllModels) item.workingModels.size else 10
                            val shown = item.workingModels.take(limit)
                            shown.forEach { modelName ->
                                Text(
                                    text = "✓ $modelName",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.workingModels.size > 10) {
                                Text(
                                    text = if (expandAllModels) "Show less" else "+${item.workingModels.size - 10} more models",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accent,
                                    modifier = Modifier.clickable { expandAllModels = !expandAllModels }
                                )
                            }
                        }

                        if (item.notWorkingModels.isNotEmpty()) {
                            Text(
                                text = "Not working (${item.notWorkingModels.size}):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFFCA5A5)
                            )
                            item.notWorkingModels.take(8).forEach { modelName ->
                                Text(
                                    text = "✕ $modelName",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.notWorkingModels.size > 8) {
                                Text(
                                    text = "+${item.notWorkingModels.size - 8} more unavailable",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.secondaryText
                                )
                            }
                        }
                    }
                }

                if (report.searchResults.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Web Search Engines",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primaryText
                        )
                        report.searchResults.forEach { (name, ok) ->
                            Text(
                                text = if (ok) "✓ $name — Working" else "✕ $name — Failed",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ok) ModelFlowColors.Success else Color(0xFFFCA5A5)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFFEF4444).copy(alpha = 0.14f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = Color(0xFFFCA5A5).copy(alpha = 0.45f)
                )
            ) {
                Text(
                    text = "Close",
                    color = Color(0xFFFCA5A5),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                )
            }
        }
    )
}

@Composable
private fun ProviderIconBadge(
    providerType: ProviderType,
    size: androidx.compose.ui.unit.Dp = 38.dp
) {
    val palette = LocalLiquidGlassPalette.current
    val brandColor = when (providerType) {
        ProviderType.OPENAI -> Color(0xFF10A37F)
        ProviderType.GEMINI -> Color(0xFF4285F4)
        ProviderType.ANTHROPIC -> Color(0xFFD97757)
        ProviderType.GROQ -> Color(0xFFF55036)
        ProviderType.DEEPSEEK -> Color(0xFF4D6BFE)
        ProviderType.OPENROUTER -> Color(0xFF6366F1)
        ProviderType.MISTRAL -> Color(0xFFFF7000)
        ProviderType.XAI -> if (palette.isDark) Color(0xFFF8FAFC) else Color(0xFF111827)
        ProviderType.TOGETHER -> Color(0xFF0EA5E9)
        ProviderType.AMD_TOKEN_LAB -> Color(0xFFED1C24)
        ProviderType.NVIDIA_NIM -> Color(0xFF76B900)
        ProviderType.CEREBRAS -> Color(0xFFF97316)
        ProviderType.XKIRO -> Color(0xFF8B5CF6)
        ProviderType.APINEX -> Color(0xFF0284C7)
        ProviderType.COHERE -> Color(0xFF10B981)
        ProviderType.HUGGINGFACE -> Color(0xFFFFD21E)
        ProviderType.REQUESTY -> Color(0xFF6366F1)
        ProviderType.Z_AI -> Color(0xFF2563EB)
        ProviderType.FREEMODEL -> Color(0xFF10B981)
        ProviderType.KILO_GATEWAY -> Color(0xFF22C55E)
        ProviderType.OVH_AI -> Color(0xFF0050D7)
        ProviderType.AI_HORDE -> Color(0xFFA855F7)
        ProviderType.HAL_X -> Color(0xFFEF4444)
        ProviderType.AI_SENSE -> Color(0xFFF59E0B)
        ProviderType.CUSTOM -> Color(0xFF64748B)
    }

    val badgeShape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(badgeShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        brandColor.copy(alpha = 0.28f),
                        brandColor.copy(alpha = 0.10f)
                    )
                )
            )
            .then(
                Modifier.background(Color.Transparent)
            ),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            shape = badgeShape,
            color = Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = brandColor.copy(alpha = 0.42f)
            )
        ) {}
        Canvas(modifier = Modifier.size(size * 0.58f)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = Stroke(width = w * 0.13f, cap = StrokeCap.Round)

            when (providerType) {
                ProviderType.GEMINI -> {
                    val star = Path().apply {
                        moveTo(w * 0.5f, 0f)
                        quadraticTo(w * 0.52f, h * 0.48f, w, h * 0.5f)
                        quadraticTo(w * 0.52f, h * 0.52f, w * 0.5f, h)
                        quadraticTo(w * 0.48f, h * 0.52f, 0f, h * 0.5f)
                        quadraticTo(w * 0.48f, h * 0.48f, w * 0.5f, 0f)
                        close()
                    }
                    drawPath(
                        path = star,
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF4285F4), Color(0xFF9B72CB), Color(0xFFD96570))
                        )
                    )
                }
                ProviderType.GROQ -> {
                    drawArc(
                        color = brandColor,
                        startAngle = 35f,
                        sweepAngle = 290f,
                        useCenter = false,
                        style = stroke
                    )
                    drawLine(
                        color = brandColor,
                        start = Offset(w * 0.52f, h * 0.5f),
                        end = Offset(w * 0.92f, h * 0.5f),
                        strokeWidth = w * 0.14f,
                        cap = StrokeCap.Round
                    )
                }
                ProviderType.OPENAI -> {
                    val cx = w / 2f
                    val cy = h / 2f
                    val r = w * 0.28f
                    for (i in 0 until 6) {
                        val angle = Math.toRadians(i * 60.0)
                        val px = cx + (r * 0.55f * kotlin.math.cos(angle)).toFloat()
                        val py = cy + (r * 0.55f * kotlin.math.sin(angle)).toFloat()
                        drawCircle(
                            color = brandColor,
                            radius = r,
                            center = Offset(px, py),
                            style = Stroke(width = w * 0.085f)
                        )
                    }
                }
                ProviderType.ANTHROPIC -> {
                    val p = Path().apply {
                        moveTo(w * 0.15f, h * 0.85f)
                        lineTo(w * 0.45f, h * 0.15f)
                        lineTo(w * 0.65f, h * 0.85f)
                    }
                    drawPath(p, color = brandColor, style = stroke)
                    drawLine(
                        color = brandColor,
                        start = Offset(w * 0.62f, h * 0.15f),
                        end = Offset(w * 0.88f, h * 0.85f),
                        strokeWidth = w * 0.14f,
                        cap = StrokeCap.Round
                    )
                }
                ProviderType.MISTRAL -> {
                    val barH = h * 0.2f
                    drawRect(Color(0xFFFFD800), topLeft = Offset(0f, h * 0.1f), size = Size(w * 0.45f, barH))
                    drawRect(Color(0xFFFF7000), topLeft = Offset(w * 0.55f, h * 0.1f), size = Size(w * 0.45f, barH))
                    drawRect(Color(0xFFFA500F), topLeft = Offset(0f, h * 0.4f), size = Size(w, barH))
                    drawRect(Color(0xFFE10500), topLeft = Offset(0f, h * 0.7f), size = Size(w * 0.35f, barH))
                    drawRect(Color(0xFFE10500), topLeft = Offset(w * 0.65f, h * 0.7f), size = Size(w * 0.35f, barH))
                }
                ProviderType.XAI -> {
                    drawLine(brandColor, Offset(w * 0.15f, h * 0.15f), Offset(w * 0.85f, h * 0.85f), strokeWidth = w * 0.16f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.85f, h * 0.15f), Offset(w * 0.15f, h * 0.85f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                }
                ProviderType.DEEPSEEK -> {
                    val wave = Path().apply {
                        moveTo(w * 0.08f, h * 0.68f)
                        quadraticTo(w * 0.45f, h * 0.05f, w * 0.92f, h * 0.50f)
                        quadraticTo(w * 0.55f, h * 0.88f, w * 0.08f, h * 0.68f)
                        close()
                    }
                    drawPath(wave, color = brandColor)
                    drawCircle(Color.White, radius = w * 0.07f, center = Offset(w * 0.68f, h * 0.45f))
                }
                ProviderType.OPENROUTER -> {
                    drawLine(brandColor, Offset(w * 0.18f, h * 0.5f), Offset(w * 0.82f, h * 0.2f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.18f, h * 0.5f), Offset(w * 0.82f, h * 0.8f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                    drawCircle(brandColor, radius = w * 0.14f, center = Offset(w * 0.18f, h * 0.5f))
                    drawCircle(brandColor, radius = w * 0.12f, center = Offset(w * 0.82f, h * 0.2f))
                    drawCircle(brandColor, radius = w * 0.12f, center = Offset(w * 0.82f, h * 0.8f))
                }
                ProviderType.TOGETHER -> {
                    drawCircle(brandColor, radius = w * 0.26f, center = Offset(w * 0.36f, h * 0.5f), style = stroke)
                    drawCircle(brandColor, radius = w * 0.26f, center = Offset(w * 0.64f, h * 0.5f), style = stroke)
                }
                ProviderType.AMD_TOKEN_LAB -> {
                    // AMD corner arrow mark
                    val outer = Path().apply {
                        moveTo(w * 0.12f, h * 0.12f)
                        lineTo(w * 0.88f, h * 0.12f)
                        lineTo(w * 0.88f, h * 0.88f)
                        lineTo(w * 0.66f, h * 0.66f)
                        lineTo(w * 0.66f, h * 0.34f)
                        lineTo(w * 0.34f, h * 0.34f)
                        close()
                    }
                    drawPath(outer, color = brandColor)
                    val inner = Path().apply {
                        moveTo(w * 0.12f, h * 0.45f)
                        lineTo(w * 0.48f, h * 0.45f)
                        lineTo(w * 0.48f, h * 0.88f)
                        lineTo(w * 0.12f, h * 0.88f)
                        close()
                    }
                    drawPath(inner, color = brandColor.copy(alpha = 0.75f))
                }
                ProviderType.NVIDIA_NIM -> {
                    // NVIDIA-style spiral eye
                    drawArc(brandColor, startAngle = 150f, sweepAngle = 250f, useCenter = false, style = stroke)
                    drawArc(
                        brandColor,
                        startAngle = -20f,
                        sweepAngle = 220f,
                        useCenter = false,
                        topLeft = Offset(w * 0.22f, h * 0.22f),
                        size = Size(w * 0.56f, h * 0.56f),
                        style = Stroke(width = w * 0.10f, cap = StrokeCap.Round)
                    )
                    drawCircle(brandColor, radius = w * 0.10f, center = Offset(w * 0.5f, h * 0.5f))
                }
                ProviderType.CEREBRAS -> {
                    // 3x3 wafer die grid
                    val cell = w * 0.22f
                    val gap = w * 0.11f
                    for (r in 0..2) {
                        for (c in 0..2) {
                            drawRect(
                                color = if ((r + c) % 2 == 0) brandColor else brandColor.copy(alpha = 0.6f),
                                topLeft = Offset(c * (cell + gap) + w * 0.05f, r * (cell + gap) + h * 0.05f),
                                size = Size(cell, cell)
                            )
                        }
                    }
                }
                ProviderType.HUGGINGFACE -> {
                    // Smiling face badge
                    drawCircle(brandColor, radius = w * 0.44f, style = Stroke(width = w * 0.10f))
                    drawCircle(brandColor, radius = w * 0.07f, center = Offset(w * 0.35f, h * 0.38f))
                    drawCircle(brandColor, radius = w * 0.07f, center = Offset(w * 0.65f, h * 0.38f))
                    drawArc(
                        color = brandColor,
                        startAngle = 20f,
                        sweepAngle = 140f,
                        useCenter = false,
                        topLeft = Offset(w * 0.24f, h * 0.34f),
                        size = Size(w * 0.52f, h * 0.40f),
                        style = Stroke(width = w * 0.10f, cap = StrokeCap.Round)
                    )
                }
                ProviderType.FREEMODEL -> {
                    // Gem / diamond mark
                    val gem = Path().apply {
                        moveTo(w * 0.5f, h * 0.06f)
                        lineTo(w * 0.92f, h * 0.42f)
                        lineTo(w * 0.5f, h * 0.94f)
                        lineTo(w * 0.08f, h * 0.42f)
                        close()
                    }
                    drawPath(gem, color = brandColor, style = Stroke(width = w * 0.11f))
                    drawLine(brandColor, Offset(w * 0.12f, h * 0.42f), Offset(w * 0.88f, h * 0.42f), strokeWidth = w * 0.09f)
                }
                ProviderType.HAL_X -> {
                    // Iconic HAL-9000 red optical lens
                    drawCircle(Color(0xFF991B1B), radius = w * 0.44f)
                    drawCircle(brandColor, radius = w * 0.34f, style = Stroke(width = w * 0.09f))
                    drawCircle(Color(0xFFFCA5A5), radius = w * 0.14f)
                }
                ProviderType.AI_SENSE -> {
                    // Pulse / waveform
                    val pulse = Path().apply {
                        moveTo(w * 0.05f, h * 0.55f)
                        lineTo(w * 0.28f, h * 0.55f)
                        lineTo(w * 0.40f, h * 0.18f)
                        lineTo(w * 0.58f, h * 0.82f)
                        lineTo(w * 0.72f, h * 0.42f)
                        lineTo(w * 0.95f, h * 0.42f)
                    }
                    drawPath(pulse, color = brandColor, style = stroke)
                }
                ProviderType.Z_AI -> {
                    val z = Path().apply {
                        moveTo(w * 0.18f, h * 0.2f)
                        lineTo(w * 0.82f, h * 0.2f)
                        lineTo(w * 0.18f, h * 0.8f)
                        lineTo(w * 0.82f, h * 0.8f)
                    }
                    drawPath(z, color = brandColor, style = stroke)
                }
                ProviderType.XKIRO -> {
                    // Lightning bolt prism
                    val bolt = Path().apply {
                        moveTo(w * 0.58f, h * 0.08f)
                        lineTo(w * 0.22f, h * 0.54f)
                        lineTo(w * 0.50f, h * 0.54f)
                        lineTo(w * 0.42f, h * 0.92f)
                        lineTo(w * 0.78f, h * 0.44f)
                        lineTo(w * 0.50f, h * 0.44f)
                        close()
                    }
                    drawPath(bolt, color = brandColor)
                }
                ProviderType.APINEX -> {
                    // Hexagon node
                    val hex = Path().apply {
                        moveTo(w * 0.5f, h * 0.08f)
                        lineTo(w * 0.88f, h * 0.3f)
                        lineTo(w * 0.88f, h * 0.7f)
                        lineTo(w * 0.5f, h * 0.92f)
                        lineTo(w * 0.12f, h * 0.7f)
                        lineTo(w * 0.12f, h * 0.3f)
                        close()
                    }
                    drawPath(hex, color = brandColor, style = stroke)
                    drawCircle(brandColor, radius = w * 0.13f)
                }
                ProviderType.COHERE -> {
                    drawCircle(brandColor, radius = w * 0.20f, center = Offset(w * 0.34f, h * 0.36f))
                    drawCircle(brandColor.copy(alpha = 0.75f), radius = w * 0.18f, center = Offset(w * 0.68f, h * 0.42f))
                    drawCircle(brandColor.copy(alpha = 0.85f), radius = w * 0.17f, center = Offset(w * 0.48f, h * 0.70f))
                }
                ProviderType.REQUESTY -> {
                    // Double chevron fast-forward
                    val c1 = Path().apply {
                        moveTo(w * 0.15f, h * 0.22f)
                        lineTo(w * 0.45f, h * 0.5f)
                        lineTo(w * 0.15f, h * 0.78f)
                    }
                    val c2 = Path().apply {
                        moveTo(w * 0.52f, h * 0.22f)
                        lineTo(w * 0.82f, h * 0.5f)
                        lineTo(w * 0.52f, h * 0.78f)
                    }
                    drawPath(c1, color = brandColor, style = stroke)
                    drawPath(c2, color = brandColor, style = stroke)
                }
                ProviderType.KILO_GATEWAY -> {
                    // Gateway arch
                    drawArc(
                        color = brandColor,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(w * 0.15f, h * 0.18f),
                        size = Size(w * 0.70f, h * 0.70f),
                        style = stroke
                    )
                    drawLine(brandColor, Offset(w * 0.15f, h * 0.53f), Offset(w * 0.15f, h * 0.85f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.85f, h * 0.53f), Offset(w * 0.85f, h * 0.85f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
                    drawCircle(brandColor, radius = w * 0.12f, center = Offset(w * 0.5f, h * 0.65f))
                }
                ProviderType.OVH_AI -> {
                    // OVH cloud wing chevron
                    val wing = Path().apply {
                        moveTo(w * 0.10f, h * 0.72f)
                        lineTo(w * 0.36f, h * 0.22f)
                        lineTo(w * 0.52f, h * 0.52f)
                        lineTo(w * 0.74f, h * 0.22f)
                        lineTo(w * 0.90f, h * 0.72f)
                    }
                    drawPath(wing, color = brandColor, style = stroke)
                }
                ProviderType.AI_HORDE -> {
                    // Distributed triangle cluster
                    drawLine(brandColor, Offset(w * 0.5f, h * 0.18f), Offset(w * 0.2f, h * 0.78f), strokeWidth = w * 0.09f)
                    drawLine(brandColor, Offset(w * 0.5f, h * 0.18f), Offset(w * 0.8f, h * 0.78f), strokeWidth = w * 0.09f)
                    drawLine(brandColor, Offset(w * 0.2f, h * 0.78f), Offset(w * 0.8f, h * 0.78f), strokeWidth = w * 0.09f)
                    drawCircle(brandColor, radius = w * 0.13f, center = Offset(w * 0.5f, h * 0.18f))
                    drawCircle(brandColor, radius = w * 0.13f, center = Offset(w * 0.2f, h * 0.78f))
                    drawCircle(brandColor, radius = w * 0.13f, center = Offset(w * 0.8f, h * 0.78f))
                }
                ProviderType.CUSTOM -> {
                    drawCircle(brandColor, radius = w * 0.35f, style = stroke)
                    drawCircle(brandColor, radius = w * 0.13f)
                }
            }
        }
    }
}
