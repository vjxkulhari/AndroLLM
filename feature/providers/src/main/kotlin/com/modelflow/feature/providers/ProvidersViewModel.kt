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
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.WebSearchClient
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.KeystoreCryptoManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class ProvidersUiState(
    val providers: List<ProviderInfo> = emptyList(),
    val credentialsByProvider: Map<String, List<ApiKeyMetadata>> = emptyMap(),
    val modelsByProvider: Map<String, List<ModelEntity>> = emptyMap(),
    val testingProviderId: String? = null,
    val testingSearchProvider: SearchProviderType? = null,
    val statusMessage: String? = null
)

@HiltViewModel
class ProvidersViewModel @Inject constructor(
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val modelDao: ModelDao,
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val webSearchClient: WebSearchClient
) : ViewModel() {

    private val testingProviderId = MutableStateFlow<String?>(null)
    private val testingSearchProvider = MutableStateFlow<SearchProviderType?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProvidersUiState> = combine(
        providerDao.observeProviders(),
        credentialDao.observeAllCredentials(),
        modelDao.observeAllModels(),
        testingProviderId,
        testingSearchProvider,
        statusMessage
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val providers = arr[0] as List<ProviderEntity>
        @Suppress("UNCHECKED_CAST")
        val creds = arr[1] as List<ApiCredentialMetadataEntity>
        @Suppress("UNCHECKED_CAST")
        val models = arr[2] as List<ModelEntity>
        val testingId = arr[3] as String?
        val testingSearch = arr[4] as SearchProviderType?
        val message = arr[5] as String?
        val credsByProvider = creds.groupBy { it.providerId }
        val connectedOrConfiguredProviders = providers.filter { provider ->
            credsByProvider.containsKey(provider.id)
        }
        ProvidersUiState(
            providers = connectedOrConfiguredProviders.map {
                ProviderInfo(
                    id = it.id,
                    type = ProviderType.fromId(it.type),
                    displayName = it.displayName,
                    baseUrl = it.baseUrl,
                    isEnabled = it.isEnabled,
                    connectionStatus = runCatching { ConnectionStatus.valueOf(it.connectionStatus) }
                        .getOrDefault(ConnectionStatus.DISCONNECTED),
                    availableModelsCount = it.availableModelsCount,
                    lastSuccessfulRequestAt = it.lastSuccessfulRequestAt
                )
            },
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
            statusMessage = message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ProvidersUiState())

    init {
        seedDefaultProviders()
    }

    private fun seedDefaultProviders() {
        viewModelScope.launch {
            val defaults = ProviderType.entries.map { type ->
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
        }
    }

    fun toggleProviderEnabled(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            providerDao.setProviderEnabled(providerId, enabled)
        }
    }

    fun toggleModelEnabled(modelId: String, providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            modelDao.setEnabled(modelId, providerId, enabled)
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
            val cred = credentialDao.getPreferredActiveCredential(providerId)
            if (cred == null) {
                statusMessage.value = "Add an active API key for ${provider.displayName} first."
                return@launch
            }
            val rawKey = keyVault.getKey(cred.id)
            if (rawKey == null) {
                statusMessage.value = "Unable to decrypt API key."
                return@launch
            }

            testingProviderId.value = providerId
            val effectiveBaseUrl = cred.customBaseUrl ?: provider.baseUrl
            val adapter = adapterRegistry.adapterFor(ProviderType.fromId(provider.type))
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
                credentialDao.updateLastUsed(cred.id, now)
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

    fun clearStatusMessage() {
        statusMessage.value = null
    }
}
