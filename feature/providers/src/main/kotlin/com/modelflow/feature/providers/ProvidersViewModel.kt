package com.modelflow.feature.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ApiCredentialMetadataEntity
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ModelHealth
import com.modelflow.core.database.CATALOG_TTL
import com.modelflow.core.database.accountScope
import com.modelflow.core.database.effectiveEndpoint
import com.modelflow.core.database.onlineReady
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.Readiness
import com.modelflow.core.network.ApiHttpException
import com.modelflow.core.network.ImageFailure
import com.modelflow.core.network.ImageProblem
import com.modelflow.core.network.ImageGenerationClient
import com.modelflow.core.database.ModelEntity
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.database.ProviderEntity
import com.modelflow.core.model.ApiKeyMetadata
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.WebSearchClient
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.KeystoreCryptoManager
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import com.modelflow.core.network.OpenAiCompatibleAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

internal fun ModelCapability.label() = when (this) {
    ModelCapability.CHAT -> "Chat"
    ModelCapability.VISION -> "Image input"
    ModelCapability.IMAGE_GENERATION -> "Image output"
    ModelCapability.DECISION -> "Decision"
    else -> name.lowercase()
}

data class ProviderTestReportItem(
    val providerId: String,
    val providerName: String,
    val providerType: ProviderType,
    val isApiKeyProvider: Boolean,
    val isSuccess: Boolean,
    val statusLabel: String,
    val errorDetail: String? = null,
    val workingModels: List<String> = emptyList()
)

data class ProviderTestReport(
    val timestampMs: Long,
    val items: List<ProviderTestReportItem>,
    val searchResults: List<Pair<String, Boolean>> = emptyList()
)

data class PreviewModelFetchState(
    val isFetching: Boolean = false,
    val models: List<ModelInfo> = emptyList(),
    val errorMessage: String? = null,
    val hasFetched: Boolean = false
)

enum class ProviderInitState {
    Idle,
    Ready,
    Error
}

data class ProvidersUiState(
    val providers: List<ProviderInfo> = emptyList(),
    val keylessProviders: List<ProviderInfo> = emptyList(),
    val credentialsByProvider: Map<String, List<ApiKeyMetadata>> = emptyMap(),
    val freeOnly: Boolean = false,
    val modelsByProvider: Map<String, List<ModelInfo>> = emptyMap(),
    val disabledModels: Map<String, List<ModelInfo>> = emptyMap(),
    val testingProviderId: String? = null,
    val testingSearchProvider: SearchProviderType? = null,
    val isTestingAll: Boolean = false,
    val initState: ProviderInitState = ProviderInitState.Idle,
    val initError: String? = null,
    val testReport: ProviderTestReport? = null,
    val previewFetch: PreviewModelFetchState = PreviewModelFetchState(),
    val parallelSearchEnabled: Boolean = true,
    val keenableSearchEnabled: Boolean = true,
    val deletedDefaultProviderIds: Set<String> = emptySet(),
    val statusMessage: String? = null
)

@HiltViewModel
class ProvidersViewModel @Inject constructor(
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val modelDao: ModelDao,
    private val health: ModelHealth,
    private val images: ImageGenerationClient,
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val webSearchClient: WebSearchClient,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val testingProviderId = MutableStateFlow<String?>(null)
    private val testingSearchProvider = MutableStateFlow<SearchProviderType?>(null)
    private val isTestingAll = MutableStateFlow(false)
    private val initStateFlow = MutableStateFlow(ProviderInitState.Idle)
    private val initErrorFlow = MutableStateFlow<String?>(null)
    private val testReport = MutableStateFlow<ProviderTestReport?>(null)
    private val previewFetch = MutableStateFlow(PreviewModelFetchState())
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProvidersUiState> = combine(
        providerDao.observeProviders(),
        credentialDao.observeAllCredentials(),
        health.catalog,
        settingsDataStore.settingsFlow,
        testingProviderId,
        testingSearchProvider,
        isTestingAll,
        testReport,
        previewFetch,
        statusMessage,
        initStateFlow,
        initErrorFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val providers = arr[0] as List<ProviderEntity>
        @Suppress("UNCHECKED_CAST")
        val creds = arr[1] as List<ApiCredentialMetadataEntity>
        @Suppress("UNCHECKED_CAST")
        val models = arr[2] as List<ModelInfo>
        val settings = arr[3] as AppSettings
        val testingId = arr[4] as String?
        val testingSearch = arr[5] as SearchProviderType?
        val testingAll = arr[6] as Boolean
        val report = arr[7] as ProviderTestReport?
        val preview = arr[8] as PreviewModelFetchState
        val message = arr[9] as String?
        val credsByProvider = creds.groupBy { it.providerId }
        val connectedKeyedProviders = providers.filter { provider ->
            ProviderType.fromId(provider.type).requiresApiKey && credsByProvider.containsKey(provider.id)
        }
        val builtInKeylessProviders = providers.filter { provider ->
            !ProviderType.fromId(provider.type).requiresApiKey
        }
        fun toProviderInfo(entity: ProviderEntity) = ProviderInfo(
            id = entity.id,
            type = ProviderType.fromId(entity.type),
            displayName = entity.displayName,
            baseUrl = entity.baseUrl,
            isEnabled = entity.isEnabled,
            connectionStatus = runCatching { ConnectionStatus.valueOf(entity.connectionStatus) }
                .getOrDefault(ConnectionStatus.DISCONNECTED),
            availableModelsCount = entity.availableModelsCount,
            lastSuccessfulRequestAt = entity.lastSuccessfulRequestAt
        )
        val freeOnly = settings.freeOnly
        val ready = models.onlineReady(freeOnly)
        ProvidersUiState(
            providers = connectedKeyedProviders.map(::toProviderInfo),
            keylessProviders = builtInKeylessProviders.map(::toProviderInfo),
            credentialsByProvider = credsByProvider.mapValues { (_, list) ->
                list.map {
                    ApiKeyMetadata(
                        id = it.id,
                        providerId = it.providerId,
                        alias = it.alias,
                        maskedKey = it.maskedKey,
                        isPreferred = it.isPreferred,
                        isEnabled = it.isEnabled,
                        customBaseUrl = it.customBaseUrl,
                        createdAt = it.createdAt,
                        lastUsedAt = it.lastUsedAt
                    )
                }
            },
            freeOnly = freeOnly,
            modelsByProvider = ready.groupBy { it.providerId },
            disabledModels = models.filter { it.readiness == Readiness.DISABLED &&
                (!freeOnly || it.isVerifiedFree(ProviderType.fromId(it.providerId))) }
                .distinctBy { it.providerId to it.id }.groupBy { it.providerId },
            testingProviderId = testingId,
            testingSearchProvider = testingSearch,
            isTestingAll = testingAll,
            initState = arr[10] as ProviderInitState,
            initError = arr[11] as String?,
            testReport = report,
            previewFetch = preview,
            parallelSearchEnabled = settings.parallelSearchEnabled,
            keenableSearchEnabled = settings.keenableSearchEnabled,
            deletedDefaultProviderIds = settings.deletedDefaultProviderIds,
            statusMessage = message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ProvidersUiState())

    private val slots = kotlinx.coroutines.sync.Semaphore(3)
    private val locks = ProviderType.entries.associate { it.id to Mutex() }
    private val nextRefresh = mutableMapOf<String, Long>()
    private val activeScopes = mutableMapOf<String, String>()

    init {
        seedDefaultProviders()
    }

    fun retryInitialization() {
        seedDefaultProviders()
    }

    fun consumeFirstLaunch(): Boolean =
        initStateFlow.compareAndSet(ProviderInitState.Ready, ProviderInitState.Idle)

    private fun seedDefaultProviders() {
        viewModelScope.launch {
            initStateFlow.value = ProviderInitState.Idle
            initErrorFlow.value = null
            val settings = try {
                val settings = settingsDataStore.settingsFlow.first()
                val deletedIds = settings.deletedDefaultProviderIds
                val defaults = ProviderType.entries
                    .filter { it.id !in deletedIds }
                    .map { type ->
                        ProviderEntity(
                            id = type.id,
                            type = type.id,
                            displayName = type.displayName,
                            baseUrl = type.defaultBaseUrl,
                            isEnabled = true,
                            connectionStatus = ConnectionStatus.DISCONNECTED.name,
                            availableModelsCount = 0,
                            lastSuccessfulRequestAt = null
                        )
                    }
                providerDao.insertProvidersIfAbsent(defaults)

                // Navigation depends only on local setup. Network discovery continues independently.
                if (!settings.providersInitialized) {
                    settingsDataStore.updateSettings { it.copy(providersInitialized = true, onboardingCompleted = true) }
                    initStateFlow.value = ProviderInitState.Ready
                }
                settings
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                initErrorFlow.value = "Could not initialize local providers. Please retry."
                initStateFlow.value = ProviderInitState.Error
                return@launch
            }
            if (!settings.privacyModeEnabled && !settings.isOfflineMode) refreshStale()
        }
    }

    // Called by the activity only while visible. Never delay navigation for a network request.
    suspend fun maintainCatalog() {
        while (true) {
            refreshStale()
            delay(60_000)
        }
    }

    private suspend fun refreshStale() = coroutineScope {
        val active = credentialDao.observeAllCredentials().first().filter { it.isEnabled }
            .map { it.providerId }.toSet()
        providerDao.getAllProviders().filter {
            it.isEnabled && (!ProviderType.fromId(it.type).requiresApiKey || it.id in active)
        }.forEach { provider ->
            launch { refreshProvider(provider.id, automatic = true) }
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch {
            val creds = credentialDao.observeCredentialsForProvider(providerId).first()
            creds.forEach { keyVault.deleteKey(it.id); credentialDao.deleteCredential(it.id) }
            providerDao.deleteProvider(providerId)
            settingsDataStore.updateSettings {
                it.copy(deletedDefaultProviderIds = it.deletedDefaultProviderIds + providerId)
            }
            statusMessage.value = "Provider deleted."
        }
    }

    fun deleteSearchProvider(searchProvider: SearchProviderType) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                val updatedDeleted = it.deletedDefaultProviderIds + searchProvider.id
                when (searchProvider) {
                    SearchProviderType.PARALLEL ->
                        it.copy(parallelSearchEnabled = false, deletedDefaultProviderIds = updatedDeleted)
                    SearchProviderType.KEENABLE ->
                        it.copy(keenableSearchEnabled = false, deletedDefaultProviderIds = updatedDeleted)
                }
            }
            statusMessage.value = "${searchProvider.displayName} deleted."
        }
    }

    fun setFreeOnly(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                it.copy(freeOnlyEnabled = enabled, defaultRoutingMode =
                    if (!enabled && it.defaultRoutingMode == RoutingMode.FREE_ONLY) RoutingMode.SMART
                    else it.defaultRoutingMode)
            }
            testReport.value = null
        }
    }

    fun toggleProviderEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                providerDao.retryProvider(providerId)
                testAndDiscoverModels(providerId)
            } else providerDao.setProviderEnabled(providerId, false)
        }
    }

    fun toggleModelEnabled(modelId: String, providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            modelDao.setEnabledByUser(modelId, providerId, enabled)
        }
    }

    fun previewModelsForKey(
        providerType: ProviderType,
        rawKey: String,
        customBaseUrl: String?
    ) {
        val trimmedKey = rawKey.trim()
        if (providerType.requiresApiKey && trimmedKey.isEmpty()) {
            previewFetch.value = PreviewModelFetchState(
                isFetching = false,
                errorMessage = "Enter an API key first."
            )
            return
        }
        val cleanBaseUrl = customBaseUrl?.trim()?.takeIf { it.isNotEmpty() } ?: providerType.defaultBaseUrl
        if (!cleanBaseUrl.startsWith("https://", ignoreCase = true)) {
            previewFetch.value = PreviewModelFetchState(
                isFetching = false,
                errorMessage = "Base URL must use HTTPS."
            )
            return
        }
        viewModelScope.launch {
            if (settingsDataStore.settingsFlow.first().isOfflineMode) return@launch
            previewFetch.value = PreviewModelFetchState(isFetching = true)
            val adapter = adapterRegistry.adapterFor(providerType)
            adapter.discoverModels(providerType.id, cleanBaseUrl, trimmedKey)
                .onSuccess { models ->
                    previewFetch.value = PreviewModelFetchState(
                        isFetching = false,
                        models = models,
                        errorMessage = if (models.isEmpty()) "No active models returned for this key." else null,
                        hasFetched = true
                    )
                }
                .onFailure { err ->
                    previewFetch.value = PreviewModelFetchState(
                        isFetching = false,
                        errorMessage = "Could not fetch the catalog. Check the key and HTTPS endpoint.",
                        hasFetched = true
                    )
                }
        }
    }

    fun clearPreviewModels() {
        previewFetch.value = PreviewModelFetchState()
    }

    fun addApiKey(
        providerId: String,
        alias: String,
        rawKey: String,
        customBaseUrl: String?
    ) {
        viewModelScope.launch {
            val providerType = ProviderType.fromId(providerId)
            val trimmedKey = rawKey.trim()
            if (providerType.requiresApiKey && trimmedKey.isEmpty()) {
                statusMessage.value = "API key cannot be empty."
                return@launch
            }
            val cleanBaseUrl = customBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanBaseUrl != null && !cleanBaseUrl.startsWith("https://", ignoreCase = true)) {
                statusMessage.value = "Custom base URL must use HTTPS."
                return@launch
            }

            if (providerDao.getProvider(providerId) == null) {
                providerDao.upsertProvider(
                    ProviderEntity(
                        id = providerType.id,
                        type = providerType.id,
                        displayName = providerType.displayName,
                        baseUrl = cleanBaseUrl ?: providerType.defaultBaseUrl,
                        isEnabled = true,
                        connectionStatus = ConnectionStatus.DISCONNECTED.name,
                        availableModelsCount = 0,
                        lastSuccessfulRequestAt = null
                    )
                )
            } else {
                providerDao.setProviderEnabled(providerId, true)
            }
            settingsDataStore.updateSettings {
                it.copy(deletedDefaultProviderIds = it.deletedDefaultProviderIds - providerId)
            }

            if (!providerType.requiresApiKey && trimmedKey.isEmpty()) {
                testAndDiscoverModels(providerId)
                return@launch
            }

            val keyId = UUID.randomUUID().toString()
            keyVault.storeKey(keyId, trimmedKey)

            credentialDao.upsertCredential(
                ApiCredentialMetadataEntity(
                    id = keyId,
                    providerId = providerId,
                    alias = alias.ifBlank { if (providerType.requiresApiKey) "Default Key" else "Keyless Free" },
                    maskedKey = if (trimmedKey.isEmpty()) "No key needed" else KeystoreCryptoManager.maskApiKey(trimmedKey),
                    isPreferred = true,
                    isEnabled = true,
                    customBaseUrl = cleanBaseUrl,
                    createdAt = System.currentTimeMillis(),
                    lastUsedAt = null
                )
            )
            credentialDao.setPreferredCredential(providerId, keyId)
            // Re-fetch for the actual saved key. Preview data may have been fetched for a different key.
            testAndDiscoverModels(providerId)
        }
    }

    private suspend fun saveCatalog(providerId: String, chosen: List<ModelInfo>) {
        modelDao.replaceModelsForProvider(
            providerId = providerId,
            newModels = chosen.map { m ->
                ModelEntity(
                    id = m.id,
                    providerId = providerId,
                    displayName = m.displayName,
                    capabilitiesCsv = m.capabilities.joinToString(",") { it.name },
                    contextWindow = m.contextWindow,
                    maxOutputTokens = m.maxOutputTokens,
                    inputPricePerMillionUsd = m.inputPricePerMillionUsd,
                    outputPricePerMillionUsd = m.outputPricePerMillionUsd,
                    isEnabled = true,
                    isFavorite = false,
                    isExcludedFromAuto = m.isExcludedFromAuto,
                    isDefault = false,
                    averageLatencyMs = null,
                    usageCount = 0,
                    isAvailable = true
                )
            }
        )
    }

    fun setPreferredKey(providerId: String, keyId: String) {
        viewModelScope.launch {
            credentialDao.setPreferredCredential(providerId, keyId)
            testAndDiscoverModels(providerId)
        }
    }

    fun toggleKeyEnabled(keyId: String, enabled: Boolean) {
        viewModelScope.launch {
            credentialDao.setCredentialEnabled(keyId, enabled)
        }
    }

    fun deleteKey(keyId: String) {
        viewModelScope.launch {
            keyVault.deleteKey(keyId)
            credentialDao.deleteCredential(keyId)
        }
    }

    private suspend fun refreshProvider(providerId: String, automatic: Boolean = false): ProviderTestReportItem? {
        val lock = locks[providerId] ?: return null
        if (automatic && lock.isLocked) return null
        return try {
            lock.withLock { slots.withPermit { refreshCatalog(providerId, automatic) } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            val type = ProviderType.fromId(providerId)
            ProviderTestReportItem(providerId, type.displayName, type, type.requiresApiKey, false,
                "Refresh failed. Retry when connected.")
        }
    }

    private suspend fun refreshCatalog(providerId: String, automatic: Boolean): ProviderTestReportItem? {
        val provider = providerDao.getProvider(providerId)?.takeIf { it.isEnabled } ?: return null
        val type = ProviderType.fromId(provider.type)
        val prefs = settingsDataStore.settingsFlow.first()
        if (prefs.isOfflineMode || prefs.privacyModeEnabled) return null
        val cred = credentialDao.getPreferredActiveCredential(providerId)
        fun report(success: Boolean, status: String, detail: String? = null, ready: List<String> = emptyList()) =
            ProviderTestReportItem(providerId, provider.displayName, type, type.requiresApiKey, success,
                status, detail, ready)
        val base = provider.effectiveEndpoint(cred)
        val scope = runCatching { accountScope(providerId, cred?.id, base) }.getOrNull()
            ?: return report(false, "Check the HTTPS base URL")
        val started = System.currentTimeMillis()
        val previous = activeScopes.put(providerId, scope)
        if (previous != null && previous != scope) nextRefresh.remove(previous)
        if (automatic) {
            if (previous == null && provider.lastSuccessfulRequestAt != null) {
                health.cachedRefreshAt(scope, provider.lastSuccessfulRequestAt ?: 0L, started)?.let {
                    nextRefresh[scope] = it
                }
            }
            if ((nextRefresh[scope] ?: 0) > started) return null
        }
        nextRefresh[scope] = started + 60_000
        val rawKey = cred?.let { keyVault.getKey(it.id) }.orEmpty()
        if ((type.requiresApiKey || cred != null) && rawKey.isBlank())
            return report(false, "No active API key", "Enable a saved key or check the vault.")
        val decisions = type == ProviderType.HAL_X || type == ProviderType.AI_SENSE
        val adapter = adapterRegistry.adapterFor(type)
        val result = adapter.discoverModels(providerId, base, rawKey)
        suspend fun stillCurrent(): Boolean {
            val latest = settingsDataStore.settingsFlow.first()
            if (latest.isOfflineMode || latest.privacyModeEnabled) return false
            val current = providerDao.getProvider(providerId)?.takeIf { it.isEnabled } ?: return false
            val active = credentialDao.getPreferredActiveCredential(providerId)
            return active?.id == cred?.id && current.effectiveEndpoint(active) == base
        }
        if (!stillCurrent()) return null
        val models = result.getOrElse { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            val category = (error as? ApiHttpException)?.category
            if (category in setOf(ErrorCategory.INVALID_API_KEY, ErrorCategory.INSUFFICIENT_CREDITS,
                    ErrorCategory.RATE_LIMIT_EXCEEDED))
                health.record(providerId, scope, "", ModelCapability.CHAT, category, 0, (error as? ApiHttpException)?.retryMs)
            if (category == ErrorCategory.RATE_LIMIT_EXCEEDED) {
                val retry = (error as? ApiHttpException)?.retryMs ?: 60_000L
                nextRefresh[scope] = started + retry.coerceIn(1000L, Long.MAX_VALUE - started)
            } else if (category == ErrorCategory.INVALID_API_KEY || category == ErrorCategory.INSUFFICIENT_CREDITS) {
                nextRefresh[scope] = started + CATALOG_TTL
            }
            providerDao.updateConnectionStatus(providerId, ConnectionStatus.ERROR.name,
                provider.availableModelsCount, provider.lastSuccessfulRequestAt)
            val hint = when (category) {
                ErrorCategory.INVALID_API_KEY -> "Check active key and permissions."
                ErrorCategory.INSUFFICIENT_CREDITS -> "Account quota or credits exhausted."
                ErrorCategory.RATE_LIMIT_EXCEEDED -> "Rate limited. Try later."
                else -> "Catalog refresh failed. Check connection and endpoint."
            }
            return report(false, hint)
        }
        val budget = try {
            (adapter as? OpenAiCompatibleAdapter)?.remainingBudget(type, base, rawKey)
        } catch (_: ApiHttpException) {
            if (!stillCurrent()) return null
            health.record(providerId, scope, "", ModelCapability.CHAT, ErrorCategory.INVALID_API_KEY, 0)
            nextRefresh[scope] = started + CATALOG_TTL
            return report(false, "Check active key and permissions.")
        }
        if (!stillCurrent()) return null
        if (budget != null) health.updateBudget(scope, budget)
        if (budget == false && type == ProviderType.DEEPSEEK) {
            health.record(providerId, scope, "", ModelCapability.CHAT, ErrorCategory.INSUFFICIENT_CREDITS, 0)
            return report(false, "Provider off")
        }
        health.refresh(scope, models)
        saveCatalog(providerId, models)
        if (type in setOf(ProviderType.OPENAI, ProviderType.GEMINI, ProviderType.OPENROUTER)) {
            try {
                val imageBase = images.endpoint(type, provider.baseUrl, cred?.customBaseUrl)
                val outputs = images.discover(type, imageBase, rawKey)
                if (!stillCurrent()) return null
                health.refresh(scope, outputs.map { it.asModelInfo(providerId) }, imageOnly = true)
            } catch (error: ImageFailure) {
                // A missing image catalog must not revoke successful text use.
                if (error.problem == ImageProblem.KEY && stillCurrent()) {
                    health.record(providerId, scope, "", ModelCapability.IMAGE_GENERATION, ErrorCategory.INVALID_API_KEY, 0)
                    return report(false, "Provider off")
                }
            }
        }
        if (!stillCurrent()) return null
        val now = System.currentTimeMillis()
        val refreshAt = started + CATALOG_TTL - 2 * 60_000L
        if (!decisions) {
            health.rememberSync(scope, now, refreshAt)
            providerDao.updateConnectionStatus(providerId, ConnectionStatus.CONNECTED.name, models.size, now)
            cred?.let { credentialDao.updateLastUsed(it.id, now) }
        }
        nextRefresh[scope] = refreshAt
        if (automatic) return null
        val ready = health.catalog.first().onlineReady(prefs.freeOnly)
            .filter { it.scope == scope }.map { it.displayName + " · " + it.operation.label() }
        val status = when {
            budget == false -> "Spending limit reached · Only verified free models eligible"
            decisions -> "Decision service · " + ready.size + " ready"
            ready.isEmpty() -> "Catalog synced"
            else -> "Catalog synced · " + ready.size + " ready"
        }
        return report(true, status, ready = ready)
    }

    fun testAndDiscoverModels(providerId: String) {
        viewModelScope.launch {
            testingProviderId.value = providerId
            try {
                statusMessage.value = refreshProvider(providerId)?.statusLabel
                    ?: "Refresh requires Online Mode, an enabled provider and Incognito off."
            } finally {
                testingProviderId.value = null
            }
        }
    }

    fun toggleSearchProvider(searchProvider: SearchProviderType, enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.updateSettings {
                when (searchProvider) {
                    SearchProviderType.PARALLEL -> it.copy(parallelSearchEnabled = enabled)
                    SearchProviderType.KEENABLE -> it.copy(keenableSearchEnabled = enabled)
                }
            }
        }
    }

    fun testSearchProvider(searchProvider: SearchProviderType) {
        viewModelScope.launch {
            testingSearchProvider.value = searchProvider
            webSearchClient.search(searchProvider, "android", maxResults = 3)
                .onSuccess { resp ->
                    statusMessage.value =
                        "${searchProvider.displayName}: ${resp.results.size} results in ${resp.durationMs} ms."
                }
                .onFailure { err ->
                    statusMessage.value = err.message ?: "Search test failed for ${searchProvider.displayName}."
                }
            testingSearchProvider.value = null
        }
    }

    fun testAllActiveProviders() {
        if (isTestingAll.value) return
        viewModelScope.launch {
            val prefs = settingsDataStore.settingsFlow.first()
            if (prefs.isOfflineMode || prefs.privacyModeEnabled) {
                statusMessage.value = "Refresh requires Online Mode and Incognito off."
                return@launch
            }
            isTestingAll.value = true
            testReport.value = null
            val snapshot = uiState.value
            val activeAiProviders = (snapshot.providers + snapshot.keylessProviders).filter { it.isEnabled }
            val reportItems = mutableListOf<ProviderTestReportItem>()
            val searchReportItems = mutableListOf<Pair<String, Boolean>>()
            var passed = 0
            var failed = 0
            val results = activeAiProviders.map { provider ->
                async { refreshProvider(provider.id) }
            }.awaitAll()
            for (item in results.filterNotNull()) {
                reportItems += item
                if (item.isSuccess) passed++ else failed++
            }
            val enabledSearches = buildList {
                if (snapshot.parallelSearchEnabled) add(SearchProviderType.PARALLEL)
                if (snapshot.keenableSearchEnabled) add(SearchProviderType.KEENABLE)
            }
            for (sp in enabledSearches) {
                webSearchClient.search(sp, "android", maxResults = 1)
                    .onSuccess {
                        passed++
                        searchReportItems += sp.displayName to true
                    }
                    .onFailure {
                        failed++
                        searchReportItems += sp.displayName to false
                    }
            }
            isTestingAll.value = false
            testReport.value = ProviderTestReport(
                timestampMs = System.currentTimeMillis(),
                items = reportItems.sortedWith(
                    compareByDescending<ProviderTestReportItem> { it.isApiKeyProvider }
                        .thenBy { it.isSuccess }
                ),
                searchResults = searchReportItems
            )
            statusMessage.value = if (passed == 0 && failed == 0) {
                "No active providers to test."
            } else {
                "Checked $passed services successfully, $failed failed."
            }
        }
    }

    fun dismissTestReport() {
        testReport.value = null
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }
}
