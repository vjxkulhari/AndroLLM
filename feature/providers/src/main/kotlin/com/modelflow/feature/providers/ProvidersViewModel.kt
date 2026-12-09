package com.modelflow.feature.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ApiCredentialMetadataEntity
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ModelEntity
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.database.ProviderEntity
import com.modelflow.core.model.ApiKeyMetadata
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.WebSearchClient
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.KeystoreCryptoManager
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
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

data class ProvidersUiState(
    val providers: List<ProviderInfo> = emptyList(),
    val keylessProviders: List<ProviderInfo> = emptyList(),
    val credentialsByProvider: Map<String, List<ApiKeyMetadata>> = emptyMap(),
    val modelsByProvider: Map<String, List<ModelEntity>> = emptyMap(),
    val testingProviderId: String? = null,
    val testingSearchProvider: SearchProviderType? = null,
    val isTestingAll: Boolean = false,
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
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val webSearchClient: WebSearchClient,
    private val settingsDataStore: SettingsDataStore
) : ViewModel() {

    private val testingProviderId = MutableStateFlow<String?>(null)
    private val testingSearchProvider = MutableStateFlow<SearchProviderType?>(null)
    private val isTestingAll = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProvidersUiState> = combine(
        providerDao.observeProviders(),
        credentialDao.observeAllCredentials(),
        modelDao.observeAllModels(),
        settingsDataStore.settingsFlow,
        testingProviderId,
        testingSearchProvider,
        isTestingAll,
        statusMessage
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val providers = arr[0] as List<ProviderEntity>
        @Suppress("UNCHECKED_CAST")
        val creds = arr[1] as List<ApiCredentialMetadataEntity>
        @Suppress("UNCHECKED_CAST")
        val models = arr[2] as List<ModelEntity>
        val settings = arr[3] as AppSettings
        val testingId = arr[4] as String?
        val testingSearch = arr[5] as SearchProviderType?
        val testingAll = arr[6] as Boolean
        val message = arr[7] as String?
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
            modelsByProvider = models.groupBy { it.providerId },
            testingProviderId = testingId,
            testingSearchProvider = testingSearch,
            isTestingAll = testingAll,
            parallelSearchEnabled = settings.parallelSearchEnabled,
            keenableSearchEnabled = settings.keenableSearchEnabled,
            deletedDefaultProviderIds = settings.deletedDefaultProviderIds,
            statusMessage = message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ProvidersUiState())

    init {
        seedDefaultProviders()
    }

    private fun seedDefaultProviders() {
        viewModelScope.launch {
            val deletedIds = settingsDataStore.settingsFlow.first().deletedDefaultProviderIds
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

            ProviderType.entries
                .filter { !it.requiresApiKey && it.id !in deletedIds }
                .forEach { type ->
                    val provider = providerDao.getProvider(type.id)
                    if (provider?.isEnabled == true && modelDao.getModelsForProvider(type.id).isEmpty()) {
                        testAndDiscoverModels(type.id)
                    }
                }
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

    fun toggleProviderEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            providerDao.setProviderEnabled(providerId, enabled)
            if (enabled && !ProviderType.fromId(providerId).requiresApiKey) {
                if (modelDao.getModelsForProvider(providerId).isEmpty()) {
                    testAndDiscoverModels(providerId)
                }
            }
        }
    }

    fun toggleModelEnabled(modelId: String, providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            modelDao.setEnabledByUser(modelId, providerId, enabled)
        }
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
            testAndDiscoverModels(providerId)
        }
    }

    fun setPreferredKey(providerId: String, keyId: String) {
        viewModelScope.launch {
            credentialDao.setPreferredCredential(providerId, keyId)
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

    fun testAndDiscoverModels(providerId: String) {
        viewModelScope.launch {
            val provider = providerDao.getProvider(providerId) ?: return@launch
            val providerType = ProviderType.fromId(provider.type)
            val cred = credentialDao.getPreferredActiveCredential(providerId)
            val rawKey = if (providerType.requiresApiKey) {
                if (cred == null) {
                    statusMessage.value = "Add an active API key for ${provider.displayName} first."
                    return@launch
                }
                keyVault.getKey(cred.id) ?: run {
                    statusMessage.value = "Unable to decrypt API key."
                    return@launch
                }
            } else {
                cred?.let { keyVault.getKey(it.id) }.orEmpty()
            }

            testingProviderId.value = providerId
            val effectiveBaseUrl = cred?.customBaseUrl ?: provider.baseUrl
            val adapter = adapterRegistry.adapterFor(providerType)
            val result = adapter.discoverModels(providerId, effectiveBaseUrl, rawKey)

            result.onSuccess { models ->
                val now = System.currentTimeMillis()
                modelDao.replaceModelsForProvider(
                    providerId = providerId,
                    newModels = models.map { m ->
                        ModelEntity(
                            id = m.id,
                            providerId = m.providerId,
                            displayName = m.displayName,
                            capabilitiesCsv = m.capabilities.joinToString(",") { it.name },
                            contextWindow = m.contextWindow,
                            maxOutputTokens = m.maxOutputTokens,
                            inputPricePerMillionUsd = m.inputPricePerMillionUsd,
                            outputPricePerMillionUsd = m.outputPricePerMillionUsd,
                            isEnabled = true,
                            isFavorite = false,
                            isExcludedFromAuto = false,
                            isDefault = false,
                            averageLatencyMs = null,
                            usageCount = 0,
                            isAvailable = true
                        )
                    }
                )
                providerDao.updateConnectionStatus(
                    id = providerId,
                    status = ConnectionStatus.CONNECTED.name,
                    modelsCount = models.size,
                    lastSuccess = now
                )
                cred?.let { credentialDao.updateLastUsed(it.id, now) }
                statusMessage.value = "${provider.displayName}: ${models.size} models synced."
            }.onFailure { err ->
                providerDao.updateConnectionStatus(
                    id = providerId,
                    status = ConnectionStatus.ERROR.name,
                    modelsCount = provider.availableModelsCount,
                    lastSuccess = provider.lastSuccessfulRequestAt
                )
                statusMessage.value = KeystoreCryptoManager.redactSecrets(
                    err.message ?: "Connection failed for ${provider.displayName}."
                )
            }
            testingProviderId.value = null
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
            isTestingAll.value = true
            val snapshot = uiState.value
            val activeAiProviders = (snapshot.providers + snapshot.keylessProviders).filter { it.isEnabled }
            var passed = 0
            var failed = 0
            for (provider in activeAiProviders) {
                val cred = credentialDao.getPreferredActiveCredential(provider.id)
                val rawKey = if (provider.type.requiresApiKey) {
                    val decrypted = cred?.let { keyVault.getKey(it.id) }
                    if (decrypted == null) {
                        failed++
                        continue
                    }
                    decrypted
                } else {
                    cred?.let { keyVault.getKey(it.id) }.orEmpty()
                }
                val effectiveBaseUrl = cred?.customBaseUrl ?: provider.baseUrl
                val adapter = adapterRegistry.adapterFor(provider.type)
                adapter.discoverModels(provider.id, effectiveBaseUrl, rawKey)
                    .onSuccess { models ->
                        val now = System.currentTimeMillis()
                        modelDao.replaceModelsForProvider(
                            providerId = provider.id,
                            newModels = models.map { m ->
                                ModelEntity(
                                    id = m.id,
                                    providerId = provider.id,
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
                        providerDao.updateConnectionStatus(
                            id = provider.id,
                            status = ConnectionStatus.CONNECTED.name,
                            modelsCount = models.size,
                            lastSuccess = now
                        )
                        cred?.let { credentialDao.updateLastUsed(it.id, now) }
                        passed++
                    }
                    .onFailure {
                        providerDao.updateConnectionStatus(
                            id = provider.id,
                            status = ConnectionStatus.ERROR.name,
                            modelsCount = provider.availableModelsCount,
                            lastSuccess = provider.lastSuccessfulRequestAt
                        )
                        failed++
                    }
            }
            val enabledSearches = buildList {
                if (snapshot.parallelSearchEnabled) add(SearchProviderType.PARALLEL)
                if (snapshot.keenableSearchEnabled) add(SearchProviderType.KEENABLE)
            }
            for (sp in enabledSearches) {
                webSearchClient.search(sp, "android", maxResults = 1)
                    .onSuccess { passed++ }
                    .onFailure { failed++ }
            }
            isTestingAll.value = false
            statusMessage.value = if (passed == 0 && failed == 0) {
                "No active providers to test."
            } else {
                "Test complete: $passed active, $failed failed."
            }
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }
}
