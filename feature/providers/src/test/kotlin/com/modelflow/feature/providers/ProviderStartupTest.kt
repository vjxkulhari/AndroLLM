package com.modelflow.feature.providers

import androidx.lifecycle.viewModelScope
import com.modelflow.core.database.*
import com.modelflow.core.model.*
import com.modelflow.core.network.*
import com.modelflow.core.security.SettingsDataStore
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderStartupTest {
    @Test fun warmCatalogSkipsNetworkAndManualRefreshHonorsPrivacy() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val type = ProviderType.AI_HORDE
            val now = System.currentTimeMillis()
            val provider = ProviderEntity(type.id, type.id, "Horde", type.defaultBaseUrl, true,
                "CONNECTED", 1, now)
            val sources = mockk<ProviderDao>(relaxed = true)
            every { sources.observeProviders() } returns flowOf(listOf(provider))
            coEvery { sources.getAllProviders() } returns listOf(provider)
            coEvery { sources.getProvider(type.id) } returns provider
            val keys = mockk<ApiCredentialDao>(relaxed = true)
            every { keys.observeAllCredentials() } returns flowOf(emptyList())
            coEvery { keys.getPreferredActiveCredential(any()) } returns null
            val scope = accountScope(type.id, null, type.defaultBaseUrl)
            val health = mockk<ModelHealth>(relaxed = true)
            coEvery { health.cachedRefreshAt(scope, now, any()) } returns now + 600_000
            val model = ModelInfo("worker", type.id, "Worker", readiness = Readiness.READY, scope = scope)
            every { health.catalog } returns flowOf(listOf(model))
            val settings = MutableStateFlow(AppSettings(providersInitialized = true))
            val prefs = mockk<SettingsDataStore>()
            every { prefs.settingsFlow } returns settings
            val registry = mockk<ProviderAdapterRegistry>()
            val adapter = mockk<AiProviderAdapter>()
            every { registry.adapterFor(type) } returns adapter
            coEvery { adapter.discoverModels(type.id, type.defaultBaseUrl, "") } returns Result.success(listOf(model))
            val vm = ProvidersViewModel(sources, keys, mockk(relaxed = true), health, mockk(),
                mockk(), registry, mockk(), prefs)
            try {
                vm.viewModelScope.launch { vm.uiState.collect() }
                assertEquals(model, vm.uiState.value.modelsByProvider[type.id]?.single())
                coVerify { health.cachedRefreshAt(scope, now, any()) }
                settings.value = settings.value.copy(privacyModeEnabled = true)
                vm.testAndDiscoverModels(type.id)
                coVerify(exactly = 0) { adapter.discoverModels(any(), any(), any()) }
                settings.value = settings.value.copy(privacyModeEnabled = false)
                vm.testAndDiscoverModels(type.id)
                coVerify(exactly = 1) { adapter.discoverModels(any(), any(), any()) }
                coVerify { health.rememberSync(scope, any(), any()) }
                assertNull(vm.uiState.value.testingProviderId)
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun slowCatalogCannotBlockFirstLaunchOrRepeatNavigation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val provider = ProviderEntity("ai_horde", "ai_horde", "AI Horde",
                ProviderType.AI_HORDE.defaultBaseUrl, true, "DISCONNECTED", 0, null)
            val sources = mockk<ProviderDao>(relaxed = true)
            every { sources.observeProviders() } returns flowOf(listOf(provider))
            coEvery { sources.getAllProviders() } returns listOf(provider)
            coEvery { sources.getProvider(provider.id) } returns provider
            val keys = mockk<ApiCredentialDao>()
            every { keys.observeAllCredentials() } returns flowOf(emptyList())
            coEvery { keys.getPreferredActiveCredential(any()) } returns null
            val health = mockk<ModelHealth>()
            every { health.catalog } returns flowOf(emptyList())
            val prefs = mockk<SettingsDataStore>(relaxed = true)
            every { prefs.settingsFlow } returns flowOf(AppSettings())
            val registry = mockk<ProviderAdapterRegistry>()
            val adapter = mockk<AiProviderAdapter>()
            every { registry.adapterFor(any()) } returns adapter
            val waiting = CompletableDeferred<Unit>()
            coEvery { adapter.discoverModels(any(), any(), any()) } coAnswers {
                waiting.complete(Unit)
                awaitCancellation()
            }
            val vm = ProvidersViewModel(sources, keys, mockk(), health, mockk(), mockk(),
                registry, mockk(), prefs)
            try {
                vm.viewModelScope.launch { vm.uiState.collect() }
                assertTrue(waiting.isCompleted)
                val loop = vm.viewModelScope.launch { vm.maintainCatalog() }
                advanceTimeBy(125_000)
                coVerify(exactly = 1) { adapter.discoverModels(any(), any(), any()) }
                loop.cancel()
                assertEquals(ProviderInitState.Ready, vm.uiState.value.initState)
                assertTrue(vm.consumeFirstLaunch())
                assertFalse(vm.consumeFirstLaunch())
                assertEquals(ProviderInitState.Idle, vm.uiState.value.initState)
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
