package com.modelflow.feature.providers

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType

@Composable
fun ProvidersScreen(
    viewModel: ProvidersViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedProviderForKey by remember { mutableStateOf<ProviderInfo?>(null) }
    var showAddProviderDialog by remember { mutableStateOf(false) }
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
                    .statusBarsPadding()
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "AI Providers",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.primaryText
                            )
                            Text(
                                text = "AES-256-GCM encrypted keys",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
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
                            if (state.providers.isNotEmpty()) {
                                LiquidGlassPillButton(onClick = { showAddProviderDialog = true }) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.size(3.dp))
                                    Text("Add")
                                }
                            }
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

                if (state.providers.isEmpty()) {
                    item {
                        LiquidGlassCard(elevated = true) {
                            Text(
                                text = "No Providers Connected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primaryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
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
                }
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
            onDismiss = { selectedProviderForKey = null },
            onSave = { alias, rawKey, customUrl ->
                viewModel.addApiKey(provider.id, alias, rawKey, customUrl)
                selectedProviderForKey = null
            }
        )
    }

    if (showAddProviderDialog) {
        AddProviderDialog(
            onDismiss = { showAddProviderDialog = false },
            onSave = { providerType, alias, rawKey, customUrl ->
                viewModel.addApiKey(providerType.id, alias, rawKey, customUrl)
                showAddProviderDialog = false
            }
        )
    }
}

@Composable
private fun AddProviderDialog(
    onDismiss: () -> Unit,
    onSave: (ProviderType, alias: String, rawKey: String, customBaseUrl: String?) -> Unit
) {
    val palette = LocalLiquidGlassPalette.current
    var selectedType by remember { mutableStateOf<ProviderType?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var showProviderList by remember { mutableStateOf(false) }
    var isPickingProvider by remember { mutableStateOf(true) }
    var alias by remember { mutableStateOf("") }
    var rawKey by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }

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
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedType != null && (selectedType?.requiresApiKey == false || rawKey.isNotBlank()),
                onClick = {
                    selectedType?.let { type ->
                        onSave(type, alias, rawKey, customUrl)
                    }
                }
            ) {
                Text("Save & Test")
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
    onDismiss: () -> Unit,
    onSave: (alias: String, rawKey: String, customBaseUrl: String?) -> Unit
) {
    var alias by remember { mutableStateOf("${provider.displayName} Key") }
    var rawKey by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf(provider.baseUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect ${provider.displayName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                OutlinedTextField(
                    value = rawKey,
                    onValueChange = { rawKey = it },
                    label = { Text("API Key") },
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
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(alias, rawKey, customUrl) }) {
                Text("Save & Test")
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
        ProviderType.COHERE -> Color(0xFF39594D)
        ProviderType.HUGGINGFACE -> Color(0xFFFFD21E)
        ProviderType.REQUESTY -> Color(0xFF6366F1)
        ProviderType.Z_AI -> Color(0xFF2563EB)
        ProviderType.KILO_GATEWAY -> Color(0xFF22C55E)
        ProviderType.OVH_AI -> Color(0xFF0050D7)
        ProviderType.AI_HORDE -> Color(0xFFA855F7)
        ProviderType.HAL_X -> Color(0xFF14B8A6)
        ProviderType.AI_SENSE -> Color(0xFFF59E0B)
        ProviderType.CUSTOM -> Color(0xFF64748B)
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(brandColor.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.56f)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = Stroke(width = w * 0.14f, cap = StrokeCap.Round)

            when (providerType) {
                ProviderType.GEMINI -> {
                    // 4-point Gemini sparkle star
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
                    // Groq stylized speed ring + bar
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
                    // OpenAI interlocking 6-petal ring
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
                            style = Stroke(width = w * 0.08f)
                        )
                    }
                }
                ProviderType.ANTHROPIC -> {
                    // Anthropic A\ geometric mark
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
                    // Mistral 3-color stepped bars
                    val barH = h * 0.2f
                    drawRect(Color(0xFFFFD800), topLeft = Offset(0f, h * 0.1f), size = Size(w * 0.45f, barH))
                    drawRect(Color(0xFFFF7000), topLeft = Offset(w * 0.55f, h * 0.1f), size = Size(w * 0.45f, barH))
                    drawRect(Color(0xFFFA500F), topLeft = Offset(0f, h * 0.4f), size = Size(w, barH))
                    drawRect(Color(0xFFE10500), topLeft = Offset(0f, h * 0.7f), size = Size(w * 0.35f, barH))
                    drawRect(Color(0xFFE10500), topLeft = Offset(w * 0.65f, h * 0.7f), size = Size(w * 0.35f, barH))
                }
                ProviderType.XAI -> {
                    // xAI diagonal X slash
                    drawLine(brandColor, Offset(w * 0.15f, h * 0.15f), Offset(w * 0.85f, h * 0.85f), strokeWidth = w * 0.16f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.85f, h * 0.15f), Offset(w * 0.15f, h * 0.85f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                }
                ProviderType.DEEPSEEK -> {
                    // DeepSeek wave/fin
                    val wave = Path().apply {
                        moveTo(w * 0.1f, h * 0.65f)
                        quadraticTo(w * 0.45f, h * 0.05f, w * 0.9f, h * 0.55f)
                        quadraticTo(w * 0.55f, h * 0.85f, w * 0.1f, h * 0.65f)
                        close()
                    }
                    drawPath(wave, color = brandColor)
                }
                ProviderType.OPENROUTER -> {
                    // OpenRouter routing nodes
                    drawLine(brandColor, Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.2f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.8f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                    drawCircle(brandColor, radius = w * 0.14f, center = Offset(w * 0.18f, h * 0.5f))
                    drawCircle(brandColor, radius = w * 0.12f, center = Offset(w * 0.82f, h * 0.2f))
                    drawCircle(brandColor, radius = w * 0.12f, center = Offset(w * 0.82f, h * 0.8f))
                }
                ProviderType.TOGETHER -> {
                    drawCircle(brandColor, radius = w * 0.26f, center = Offset(w * 0.36f, h * 0.5f), style = stroke)
                    drawCircle(brandColor, radius = w * 0.26f, center = Offset(w * 0.64f, h * 0.5f), style = stroke)
                }
                ProviderType.KILO_GATEWAY, ProviderType.OVH_AI, ProviderType.AI_HORDE, ProviderType.HAL_X, ProviderType.AI_SENSE,
                ProviderType.AMD_TOKEN_LAB, ProviderType.NVIDIA_NIM, ProviderType.CEREBRAS, ProviderType.XKIRO,
                ProviderType.APINEX, ProviderType.COHERE, ProviderType.HUGGINGFACE, ProviderType.REQUESTY, ProviderType.Z_AI -> {
                    drawCircle(brandColor, radius = w * 0.36f, style = stroke)
                    drawLine(brandColor, Offset(w * 0.32f, h * 0.5f), Offset(w * 0.68f, h * 0.5f), strokeWidth = w * 0.14f, cap = StrokeCap.Round)
                    drawLine(brandColor, Offset(w * 0.5f, h * 0.32f), Offset(w * 0.5f, h * 0.68f), strokeWidth = w * 0.14f, cap = StrokeCap.Round)
                }
                ProviderType.CUSTOM -> {
                    drawCircle(brandColor, radius = w * 0.35f, style = stroke)
                    drawCircle(brandColor, radius = w * 0.12f)
                }
            }
        }
    }
}
