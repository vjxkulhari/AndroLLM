package com.modelflow.feature.playground

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ModelHealth
import com.modelflow.core.database.catalogModels
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.designsystem.components.LiquidGlassBackground
import com.modelflow.core.designsystem.components.LiquidGlassCard
import com.modelflow.core.designsystem.components.LiquidGlassChip
import com.modelflow.core.designsystem.components.LiquidGlassPillButton
import com.modelflow.core.designsystem.theme.LocalLiquidGlassPalette
import com.modelflow.core.designsystem.theme.ModelFlowColors
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.model.WebSearchResponse
import com.modelflow.core.network.ChatCompletionRequest
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.StreamEvent
import com.modelflow.core.network.WebSearchClient
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import com.modelflow.core.ui.MarkdownText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class PlaygroundResult(
    val modelId: String,
    val providerId: String,
    val content: String = "",
    val isRunning: Boolean = true,
    val durationMs: Long? = null,
    val totalTokens: Int? = null
)

data class PlaygroundUiState(
    val models: List<ModelInfo> = emptyList(),
    val selectedKeys: Set<Pair<String, String>> = emptySet(),
    val webSearchEnabled: Boolean = false,
    val selectedSearchEngineId: String = "auto",
    val isSearchingWeb: Boolean = false,
    val webSearchResponse: WebSearchResponse? = null,
    val webSearchError: String? = null,
    val results: Map<Pair<String, String>, PlaygroundResult> = emptyMap()
) {
    val activeSearchProvider: SearchProviderType?
        get() = if (!webSearchEnabled) null else SearchProviderType.fromId(selectedSearchEngineId)

    val enginesSubtitle: String
        get() = when (selectedSearchEngineId) {
            SearchProviderType.PARALLEL.id -> "Engines: Parallel Search"
            SearchProviderType.KEENABLE.id -> "Engines: Keenable Search"
            else -> "Engines: Parallel Search/Keenable Search"
        }
}

@HiltViewModel
class PlaygroundViewModel @Inject constructor(
    private val health: ModelHealth,
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val webSearchClient: WebSearchClient,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val selectedKeys = MutableStateFlow<Set<Pair<String, String>>>(emptySet())
    private val isSearchingWeb = MutableStateFlow(false)
    private val webSearchResponse = MutableStateFlow<WebSearchResponse?>(null)
    private val webSearchError = MutableStateFlow<String?>(null)
    private val results = MutableStateFlow<Map<Pair<String, String>, PlaygroundResult>>(emptyMap())

    private val activeModelsFlow = combine(health.catalog, settingsDataStore.settingsFlow) { models, prefs ->
        models.filter { it.operation == ModelCapability.CHAT }
            .catalogModels(prefs.freeOnly)
    }

    val uiState: StateFlow<PlaygroundUiState> = combine(
        activeModelsFlow,
        selectedKeys,
        settingsDataStore.settingsFlow,
        combine(isSearchingWeb, webSearchResponse, webSearchError, results) { searching, searchResp, searchErr, res ->
            Quad(searching, searchResp, searchErr, res)
        }
    ) { models, selected, settings, quad ->
        PlaygroundUiState(
            models = models,
            selectedKeys = selected,
            webSearchEnabled = settings.playgroundWebSearchEnabled,
            selectedSearchEngineId = settings.playgroundSearchProviderId,
            isSearchingWeb = quad.first,
            webSearchResponse = quad.second,
            webSearchError = quad.third,
            results = quad.fourth
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlaygroundUiState())

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun toggleModel(model: ModelInfo) {
        val key = model.id to model.providerId
        selectedKeys.update { current ->
            if (key in current) current - key else current + key
        }
    }

    fun toggleWebSearch(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                it.copy(playgroundWebSearchEnabled = enabled)
            }
        }
    }

    fun selectSearchEngine(engineId: String) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                it.copy(playgroundSearchProviderId = engineId)
            }
        }
    }

    fun runComparison(prompt: String) {
        val trimmed = prompt.trim()
        val currentState = uiState.value
        val useWebSearch = currentState.webSearchEnabled
        val engineId = currentState.selectedSearchEngineId
        if (trimmed.isEmpty() || (selectedKeys.value.isEmpty() && !useWebSearch)) return

        viewModelScope.launch {
            results.value = emptyMap()
            webSearchResponse.value = null
            webSearchError.value = null

            val searchSettings = settingsDataStore.settingsFlow.first()
            if (searchSettings.isOfflineMode) return@launch
            val effectivePrompt = if (useWebSearch) {
                isSearchingWeb.value = true
                val enabledEngines = buildList {
                    if (searchSettings.parallelSearchEnabled) add(SearchProviderType.PARALLEL)
                    if (searchSettings.keenableSearchEnabled) add(SearchProviderType.KEENABLE)
                }
                val enginesToTry = when (engineId) {
                    SearchProviderType.PARALLEL.id -> enabledEngines.filter { it == SearchProviderType.PARALLEL }
                    SearchProviderType.KEENABLE.id -> enabledEngines.filter { it == SearchProviderType.KEENABLE }
                    else -> enabledEngines
                }
                var finalResp: WebSearchResponse? = null
                var lastErr: Throwable? = if (enginesToTry.isEmpty()) {
                    IllegalStateException("Enable Parallel or Keenable in Providers first.")
                } else null
                for (engine in enginesToTry) {
                    val res = webSearchClient.search(engine, trimmed)
                    val resp = res.getOrNull()
                    if (resp != null && resp.results.isNotEmpty()) {
                        finalResp = resp
                        break
                    }
                    lastErr = res.exceptionOrNull()
                        ?: IllegalStateException("No web results returned by ${engine.shortName}.")
                }
                isSearchingWeb.value = false
                if (finalResp != null) {
                    webSearchResponse.value = finalResp
                    webSearchClient.buildGroundedPrompt(trimmed, finalResp)
                } else {
                    webSearchError.value = lastErr?.message ?: "Web search failed"
                    trimmed
                }
            } else {
                trimmed
            }

            selectedKeys.value.forEach { (modelId, providerId) ->
                launch {
                    val key = modelId to providerId
                    results.update { it + (key to PlaygroundResult(modelId, providerId)) }
                    val provider = providerDao.getProvider(providerId) ?: return@launch
                    val providerType = ProviderType.fromId(provider.type)
                    val cred = credentialDao.getPreferredActiveCredential(providerId)
                    val model = uiState.value.models.find { it.id == modelId && it.providerId == providerId }
                    val endpoint = model?.let { health.currentEndpoint(it, cred,
                        searchSettings.freeOnly, false) }
                    if (model == null || endpoint == null) {
                        results.update { it + (key to PlaygroundResult(modelId, providerId, "Model no longer available.", false)) }
                        return@launch
                    }
                    val apiKey = cred?.let { keyVault.getKey(it.id) }.orEmpty()
                    if (providerType.requiresApiKey && apiKey.isBlank()) {
                        results.update { map ->
                            map + (key to PlaygroundResult(modelId, providerId, "Missing API key for ${provider.displayName}", false))
                        }
                        return@launch
                    }

                    val start = System.currentTimeMillis()
                    val buf = StringBuilder()
                    val adapter = adapterRegistry.adapterFor(providerType)
                    adapter.streamChat(
                        ChatCompletionRequest(
                            providerType = providerType,
                            providerId = providerId,
                            baseUrl = endpoint,
                            apiKey = apiKey,
                            modelId = modelId,
                            messages = listOf(
                                ChatMessage(
                                    id = UUID.randomUUID().toString(),
                                    conversationId = "playground",
                                    role = MessageRole.USER,
                                    content = effectivePrompt,
                                    timestamp = start
                                )
                            )
                        )
                    ).collect { event ->
                        when (event) {
                            is StreamEvent.Delta -> {
                                buf.append(event.text)
                                results.update { map ->
                                    map + (key to PlaygroundResult(modelId, providerId, buf.toString(), true))
                                }
                            }
                            is StreamEvent.Completed -> {
                                health.observeResult(model, if (buf.isBlank()) ErrorCategory.UNKNOWN else null,
                                    System.currentTimeMillis() - start, searchSettings.privacyModeEnabled)
                                results.update { map ->
                                    map + (key to PlaygroundResult(
                                        modelId = modelId,
                                        providerId = providerId,
                                        content = buf.toString(),
                                        isRunning = false,
                                        durationMs = System.currentTimeMillis() - start,
                                        totalTokens = event.totalTokens
                                    ))
                                }
                            }
                            is StreamEvent.Error -> {
                                health.observeResult(model, event.category, System.currentTimeMillis() - start,
                                    searchSettings.privacyModeEnabled, event.retryMs)
                                results.update { map ->
                                    map + (key to PlaygroundResult(modelId, providerId, event.message, false))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaygroundScreen(
    viewModel: PlaygroundViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val palette = LocalLiquidGlassPalette.current
    var prompt by remember { mutableStateOf("") }

    LiquidGlassBackground {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Model Playground", style = MaterialTheme.typography.headlineMedium, color = palette.primaryText)
                Text(
                    "Compare multiple models side-by-side. Each selected model incurs its own API request.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.models.isEmpty()) item { Text("Refresh Providers to load models.") }
            items(state.models, key = { "${it.providerId}_${it.id}" }) { model ->
                        val selected = (model.id to model.providerId) in state.selectedKeys
                        LiquidGlassChip(
                            selected = selected,
                            onClick = { viewModel.toggleModel(model) }
                        ) {
                            Text(model.displayName)
                        }
                    }
                }
            }

            item(key = "web_search_settings") {
                LiquidGlassCard {
                    Text(
                        text = "Web search",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Looks things up with your search keys before answering, and lists sources.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.secondaryText
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Search the web",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primaryText
                            )
                            Text(
                                text = state.enginesSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText
                            )
                        }
                        Switch(
                            checked = state.webSearchEnabled,
                            onCheckedChange = { viewModel.toggleWebSearch(it) }
                        )
                    }
                    AnimatedVisibility(visible = state.webSearchEnabled) {
                        LazyRow(
                            modifier = Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "engine_auto") {
                                LiquidGlassChip(
                                    selected = state.selectedSearchEngineId == "auto",
                                    onClick = { viewModel.selectSearchEngine("auto") }
                                ) {
                                    Text("Parallel \u2192 Keenable")
                                }
                            }
                            items(SearchProviderType.entries, key = { it.id }) { sp ->
                                LiquidGlassChip(
                                    selected = state.selectedSearchEngineId == sp.id,
                                    onClick = { viewModel.selectSearchEngine(sp.id) }
                                ) {
                                    Text("${sp.shortName} Search")
                                }
                            }
                        }
                    }
                }
            }

            item {
                LiquidGlassCard {
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("Comparison Prompt") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    val canRun = prompt.isNotBlank() &&
                        !state.isSearchingWeb &&
                        (state.selectedKeys.isNotEmpty() || state.webSearchEnabled)
                    val buttonLabel = when {
                        state.isSearchingWeb -> "Searching the web..."
                        state.selectedKeys.isEmpty() && state.webSearchEnabled ->
                            "Search the Web"
                        state.webSearchEnabled ->
                            "Search & Run on ${state.selectedKeys.size} Model(s)"
                        else -> "Run on ${state.selectedKeys.size} Model(s)"
                    }
                    LiquidGlassPillButton(
                        onClick = { viewModel.runComparison(prompt) },
                        enabled = canRun,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        Text(buttonLabel, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            if (state.isSearchingWeb || state.webSearchResponse != null || state.webSearchError != null) {
                item(key = "web_search_card") {
                    var expandedSources by remember(state.webSearchResponse) { mutableStateOf(true) }
                    LiquidGlassCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = state.webSearchResponse != null) {
                                    expandedSources = !expandedSources
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Web Search • ${state.webSearchResponse?.provider?.shortName ?: "Searching"}",
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.primaryText
                                )
                            }
                            if (state.isSearchingWeb) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else if (state.webSearchResponse != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${state.webSearchResponse!!.results.size} sources • ${state.webSearchResponse!!.durationMs} ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.accent
                                    )
                                    Icon(
                                        imageVector = if (expandedSources) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = palette.secondaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        state.webSearchError?.let { err ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = ModelFlowColors.Error
                            )
                        }

                        AnimatedVisibility(visible = expandedSources && state.webSearchResponse != null) {
                            Column(
                                modifier = Modifier.padding(top = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.webSearchResponse?.results?.forEachIndexed { idx, res ->
                                    Column {
                                        Text(
                                            text = "[${idx + 1}] ${res.title}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = res.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.accent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (res.snippet.isNotBlank()) {
                                            Text(
                                                text = res.snippet.replace(Regex("\\s+"), " ").trim(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.secondaryText,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            items(state.results.values.toList(), key = { "${it.providerId}_${it.modelId}" }) { res ->
                LiquidGlassCard(elevated = true) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(res.modelId, fontWeight = FontWeight.SemiBold, color = palette.primaryText)
                        Text(
                            if (res.isRunning) "Streaming..." else "${res.durationMs ?: 0} ms • ${res.totalTokens ?: "?"} tok",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    MarkdownText(markdown = res.content.ifEmpty { "..." })
                }
            }
        }
    }
}
