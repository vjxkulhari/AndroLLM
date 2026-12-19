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
    @Test fun unusedCatalogModelsAreVisibleAndRefreshHonorsPrivacy() = runTest {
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
            val model = ModelInfo("koboldcpp/L3-8B-Stheno-v3.2", type.id, "Worker", readiness = Readiness.READY, scope = scope)
            val catalog = MutableStateFlow(listOf(model.copy(readiness = Readiness.UNVERIFIED)))
            every { health.catalog } returns catalog
            val settings = MutableStateFlow(AppSettings(providersInitialized = true, freeOnlyEnabled = true))
            val prefs = mockk<SettingsDataStore>()
            every { prefs.settingsFlow } returns settings
            val registry = mockk<ProviderAdapterRegistry>()
            val adapter = mockk<AiProviderAdapter>()
            every { registry.adapterFor(type) } returns adapter
            coEvery { adapter.discoverModels(type.id, type.defaultBaseUrl, "") } returns Result.success(listOf(model))
            fun newViewModel() = ProvidersViewModel(sources, keys, mockk(relaxed = true), health, mockk(),
                mockk(), registry, mockk(), prefs)
            val vm = newViewModel()
            try {
                vm.viewModelScope.launch { vm.uiState.collect() }
                assertEquals(10, vm.uiState.value.modelsByProvider[type.id]?.size)
                catalog.value = listOf(model)
                assertEquals(listOf(model), vm.uiState.value.modelsByProvider[type.id]?.mapNotNull { it.metadata })
                settings.value = settings.value.copy(freeOnlyEnabled = false)
                assertEquals(1, vm.uiState.value.modelsByProvider[type.id]?.size)
                settings.value = settings.value.copy(freeOnlyEnabled = true)
                assertEquals(10, vm.uiState.value.modelsByProvider[type.id]?.size)
                catalog.value = emptyList()
                assertEquals(10, vm.uiState.value.modelsByProvider[type.id]?.size)
                catalog.value = listOf(model.copy(readiness = Readiness.RATE_LIMITED))
                assertEquals(10, vm.uiState.value.modelsByProvider[type.id]?.size)
                catalog.value = listOf(model)
                settings.value = settings.value.copy(privacyModeEnabled = true)
                vm.testAndDiscoverModels(type.id)
                coVerify(exactly = 1) { adapter.discoverModels(any(), any(), any()) }
                settings.value = settings.value.copy(privacyModeEnabled = false)
                vm.testAndDiscoverModels(type.id)
                coVerify(exactly = 2) { adapter.discoverModels(any(), any(), any()) }
                coEvery { adapter.discoverModels(any(), any(), any()) } returns Result.failure(java.io.IOException())
                vm.testAndDiscoverModels(type.id)
                assertEquals(10, vm.uiState.value.modelsByProvider[type.id]?.size)
                assertNull(vm.uiState.value.testingProviderId)
                catalog.value = emptyList()
                coEvery { adapter.discoverModels(any(), any(), any()) } returns Result.success(emptyList())
                vm.testAndDiscoverModels(type.id)
                val restarted = newViewModel()
                try {
                    restarted.viewModelScope.launch { restarted.uiState.collect() }
                    val cards = restarted.uiState.value.modelsByProvider.getValue(type.id)
                    assertEquals(10, cards.size)
                    assertTrue(cards.all { it.metadata == null })
                } finally {
                    restarted.viewModelScope.cancel()
                }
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
                coVerify(exactly = 1) { adapter.discoverModels(any(), any(), any()) }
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
