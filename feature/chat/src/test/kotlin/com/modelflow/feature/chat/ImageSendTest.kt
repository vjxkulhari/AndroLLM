package com.modelflow.feature.chat

import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.analytics.CostCalculator
import com.modelflow.core.routing.*
import com.modelflow.core.database.*
import com.modelflow.core.locallm.OfflineModelDownloadManager
import com.modelflow.core.model.*
import com.modelflow.core.network.*
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class ImageSendTest {
    private val provider = ProviderEntity("openai", "openai", "OpenAI", ProviderType.OPENAI.defaultBaseUrl,
        true, "CONNECTED", 1, null)
    private val credential = ApiCredentialMetadataEntity("active", provider.id, "Test", "***", true, true,
        "https://mock.invalid/custom/v1/", 0L, null)
    private val prefs = MutableStateFlow(AppSettings())
    private val budget = MutableStateFlow(BudgetConfig())
    private val chat = mockk<ChatDao>(relaxed = true)
    private val credentialDao = mockk<ApiCredentialDao>(relaxed = true)
    private val providers = mockk<ProviderDao>()
    private val vault = mockk<ApiKeyVault>()
    private val analytics = mockk<AnalyticsRepository>(relaxed = true)
    private val models = mockk<ModelDao>(relaxed = true)
    private val inventory = MutableStateFlow(emptyList<ModelEntity>())
    private val current = MutableStateFlow(listOf(credential))
    private val adapter = mockk<AiProviderAdapter>()
    private val calls = CopyOnWriteArrayList<Request>()
    private lateinit var vm: ChatViewModel
    private var code = 200
    private var catalog = """{"data":[{"id":"gpt-image-1"},{"id":"gpt-4o"}]}"""
    private val several = """{"data":[{"id":"gpt-image-1"},{"id":"gpt-image-1-mini"},{"id":"gpt-image-2"}]}"""
    private val history = MutableStateFlow(emptyList<ModelHealthEntity>())
    private val dao = mockk<AnalyticsDao>()
    private var failOnce: Int? = null
    private var response = """{"data":[{"b64_json":"AQID"}]}"""
    private var block: String? = null
    private val blocked = CompletableDeferred<okhttp3.Call>()
    private fun posts() = calls.filter { it.method == "POST" }
    private fun Request.payload() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            calls += req
            if (req.method == block) {
                blocked.complete(chain.call())
                while (!chain.call().isCanceled()) Thread.sleep(5)
                throw java.io.IOException("cancelled")
            }
            val status = if (req.method == "GET") 200 else failOnce?.also { failOnce = null } ?: code
            val result = if (req.method == "GET") catalog else response
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("stub")
                .code(status).body(result.toResponseBody()).build()
        }.build()
        val settings = mockk<SettingsDataStore>()
        every { settings.settingsFlow } returns prefs
        every { settings.budgetFlow } returns budget
        every { models.observeAllModels() } returns inventory
        every { providers.observeProviders() } returns flowOf(listOf(provider))
        every { credentialDao.observeAllCredentials() } returns current
        every { chat.observeConversations() } returns flowOf(emptyList())
        every { chat.observeMessages(any()) } returns flowOf(emptyList())
        coEvery { providers.getAllProviders() } returns listOf(provider, provider.copy(id = "gemini", type = "gemini", isEnabled = false))
        coEvery { providers.getProvider(provider.id) } returns provider
        coEvery { models.getModelsForProvider(any()) } coAnswers { inventory.value }
        coEvery { credentialDao.getPreferredActiveCredential(provider.id) } returns credential
        coEvery { vault.getKey(credential.id) } returns "fake-value"
        val downloads = mockk<OfflineModelDownloadManager>(relaxed = true)
        every { downloads.downloads } returns MutableStateFlow(emptyMap())
        val media = mockk<ChatImageMedia>()
        coEvery { media.validate(any()) } returns "image/png"
        every { dao.observeHealth() } returns history
        coEvery { dao.scopedHealth(any()) } coAnswers {
            val scope = firstArg<String>()
            history.value.filter { it.scope == scope }
        }
        coEvery { dao.upsertHealth(any()) } coAnswers {
            val records = firstArg<List<ModelHealthEntity>>()
            history.value = (records + history.value).distinctBy { Triple(it.scope, it.modelId, it.operation) }
        }
        every { dao.observeModelPerformance() } returns flowOf(emptyList())
        val registry = mockk<ProviderAdapterRegistry>()
        every { registry.adapterFor(ProviderType.OPENAI) } returns adapter
        val cooldown = ProviderCooldownTracker()
        val health = ModelHealth(dao, models, providers, credentialDao)
        val images = ImageChatService(providers, credentialDao, models, vault, settings,
            ImageGenerationClient(http, Json), chat, media, analytics, health,
            cooldown)
        vm = ChatViewModel(images, media, chat, health, providers, credentialDao, dao, vault,
            settings, registry, ModelRouter(PromptClassifier(), cooldown), AdaptiveTimeoutCalculator(), cooldown,
            analytics, mockk(), mockk(), mockk(), mockk(), CostCalculator(), mockk(), downloads, mockk(relaxed = true), mockk())
        vm.viewModelScope.launch { vm.uiState.collect() }
    }

    @After fun tearDown() {
        if (::vm.isInitialized) vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private suspend fun idle() = withTimeout(5000) { vm.uiState.first { !it.isStreaming } }

    @Test fun sendThroughComposerWithPreferredCredentialAndSaveOnce() = runBlocking {
        vm.sendMessage("एक पोस्टर बनाओ")
        idle()
        assertEquals(listOf("GET","POST"), calls.map { it.method })
        val post = calls.last()
        assertEquals("https://mock.invalid/custom/v1/images/generations", post.url.toString())
        assertEquals("Bearer fake-value", post.header("Authorization"))
        assertEquals("""{"model":"gpt-image-1","prompt":"एक पोस्टर बनाओ"}""",
            Buffer().also { post.body!!.writeTo(it) }.readUtf8())
        coVerify(exactly = 1) {
            chat.storeImageTurn(any(), match { it.content == "एक पोस्टर बनाओ" },
                match { it.imageMimeType == "image/png" }, any())
        }
        coVerify(exactly = 0) { credentialDao.getPreferredActiveCredential("gemini") }
    }

    @Test fun incognitoAndRegenerateStayInMemory() = runBlocking<Unit> {
        prefs.value = AppSettings(privacyModeEnabled = true)
        vm.sendMessage("/image a lake")
        val reply = withTimeout(5000) { vm.uiState.first { !it.isStreaming && it.messages.size == 2 }.messages.last() }
        assertArrayEquals(byteArrayOf(1,2,3), reply.image!!.memory)
        vm.regenerateImage(reply)
        withTimeout(5000) { vm.uiState.first { !it.isStreaming && it.messages.size == 4 } }
        coVerify(exactly = 0) { chat.storeImageTurn(any(), any(), any(), any()) }
        assertEquals(2, posts().size)
        assertTrue(history.value.isEmpty())
        coVerify(exactly = 0) { analytics.recordRequest(any()) }
        coVerify(exactly = 0) { credentialDao.updateLastUsed(any(), any()) }
        prefs.value = AppSettings()
        withTimeout(5000) { vm.uiState.first { it.messages.isEmpty() } }
    }

    @Test fun changedKeyIsNotUsedForPendingGeneration() = runBlocking {
        coEvery { credentialDao.getPreferredActiveCredential(provider.id) } returnsMany
            listOf(credential, credential.copy(id = "different"))
        vm.sendMessage("Ek image bana do")
        assertEquals(ImageProblem.CHANGED.hint, idle().errorBanner)
        assertTrue(calls.none { it.method == "POST" })
    }

    @Test fun noGenerationForTextOrAttachments() {
        listOf("hello", "Describe this image", "write a prompt to create an image",
            "How can I make a poster?", "इस फोटो को समझाओ", "एक पोस्टर बनाने का प्रॉम्प्ट लिखो",
            "image generate karne ka prompt do", "draw a conclusion", "Make a list of image prompts")
            .forEach { vm.sendMessage(it) }
        vm.sendMessage("Create an image", hasAttachment = true)
        assertTrue(calls.isEmpty())
        coVerify(exactly = 0) { vault.getKey(any()) }
    }

    @Test fun freeOnlyHardLimitsAndQuota() = runBlocking {
        vm.setRoutingMode(RoutingMode.FREE_ONLY)
        vm.sendMessage("Make a poster")
        assertTrue(idle().errorBanner.orEmpty().contains("Free Only"))
        vm.setRoutingMode(RoutingMode.SMART)
        budget.value = BudgetConfig(hardLimitEnabled = true, dailyBudgetUsd = 0.5)
        vm.sendMessage("Create an image")
        assertTrue(idle().errorBanner.orEmpty().contains("budget"))
        assertTrue(calls.none { it.method == "POST" })
        budget.value = BudgetConfig()
        code = 429
        vm.sendMessage("Draw a cat")
        assertEquals(ImageProblem.QUOTA.hint, withTimeout(5000) {
            vm.uiState.first { !it.isStreaming && it.errorBanner != null }.errorBanner
        })
        assertEquals(1, calls.count { it.method == "POST" })
    }

    @Test fun offlineNeverDiscoversAndCancelNeverCharges() = runBlocking {
        prefs.value = AppSettings(isOfflineMode = true)
        vm.sendMessage("Create a logo")
        assertTrue(calls.isEmpty())
        prefs.value = AppSettings()
        block = "GET"
        vm.sendMessage("Create a logo")
        withTimeout(5000) { blocked.await() }
        vm.stopGeneration()
        vm.cancelImage()
        assertTrue(calls.none { it.method == "POST" })
    }

    @Test fun noActiveCredentialGivesAnActionableErrorWithoutContactingProviders() = runBlocking {
        coEvery { credentialDao.getPreferredActiveCredential(any()) } returns null
        vm.sendMessage("एक पोस्टर बनाओ")
        assertTrue(idle().errorBanner.orEmpty().contains("Providers"))
        assertTrue(calls.isEmpty())
    }

    @Test fun disabledImageModelIsExcludedAndNoPaidFallbackIsSent() = runBlocking {
        val disabled = mockk<ModelEntity>()
        every { disabled.id } returns "gpt-image-1"
        every { disabled.isEnabled } returns false
        every { disabled.isFavorite } returns false
        every { disabled.isDefault } returns false
        every { disabled.isExcludedFromAuto } returns false
        coEvery { models.getModelsForProvider(provider.id) } returns listOf(disabled)
        vm.sendMessage("Create a poster")
        val state = withTimeout(5000) { vm.uiState.first { it.errorBanner != null } }
        assertTrue(state.errorBanner.orEmpty().contains("No enabled"))
        assertTrue(calls.none { it.method == "POST" })
    }

    @Test fun rejectedModelFallsBackThenNextSendUsesProvenWinner() = runBlocking {
        catalog = several
        failOnce = 404
        vm.sendMessage("Mere liye ek poster banao")
        assertNull(idle().errorBanner)
        assertEquals(2, posts().size)
        assertTrue(posts()[0].payload().contains("\"gpt-image-1\""))
        assertTrue(posts()[1].payload().contains("gpt-image-1-mini"))
        coVerify(exactly = 1) {
            chat.storeImageTurn(any(), any(), match { it.modelId == "gpt-image-1-mini" }, any())
        }
        vm.sendMessage("Draw a fox")
        idle()
        assertEquals(3, posts().size)
        assertTrue(posts().last().payload().contains("gpt-image-1-mini"))
    }

    @Test fun namedChoiceNeverFallsBackOrLeaksErrorBody() = runBlocking {
        catalog = several
        code = 404
        response = """{"error":{"message":"fake-value"}}"""
        vm.sendMessage("/image --model gpt-image-1-mini a sunset")
        val message = idle().errorBanner.orEmpty()
        assertTrue(message.contains("gpt-image-1-mini"))
        assertFalse(message.contains("fake-value"))
        assertEquals(1, posts().size)
        assertTrue(posts().single().payload().contains("\"prompt\":\"a sunset\""))
        vm.sendMessage("Nano Banana se ek sher banao")
        assertTrue(idle().errorBanner.orEmpty().contains("unavailable"))
        assertEquals(1, posts().size)
    }

    @Test fun policyRefusalStopsEvenOnRateOrAccessError() = runBlocking {
        catalog = several
        code = 403
        response = """{"error":{"code":"content_policy_violation","message":"fake-value"}}"""
        vm.sendMessage("Draw a fox")
        assertEquals(ImageProblem.REJECTED.hint, idle().errorBanner)
        assertEquals(1, posts().size)
        assertTrue(history.value.isEmpty())
    }

    @Test fun timeoutAndBadSuccessNeverCauseSecondCharge() = runBlocking {
        catalog = several
        code = 504
        vm.sendMessage("Draw a fox")
        assertEquals(ImageProblem.TIMEOUT.hint, idle().errorBanner)
        assertEquals(1, posts().size)
        code = 200
        response = "{}"
        vm.sendMessage("Draw a fish")
        assertEquals(ImageProblem.INVALID.hint, idle().errorBanner)
        assertEquals(2, posts().size)
    }

    @Test fun failedStorageNeverRepeatsGeneration() = runBlocking {
        catalog = several
        coEvery { chat.storeImageTurn(any(), any(), any(), any()) } throws java.io.IOException()
        vm.sendMessage("Draw a fish")
        assertEquals(ImageProblem.STORAGE.hint, idle().errorBanner)
        assertEquals(1, posts().size)
    }

    @Test fun capAttemptsAndHonorRateCooldown() = runBlocking {
        catalog = several
        prefs.value = AppSettings(maxAutoFallbackAttempts = 1)
        code = 429
        vm.sendMessage("Draw an eagle")
        assertEquals(ImageProblem.QUOTA.hint, idle().errorBanner)
        assertEquals(2, posts().size)
        assertEquals(2, history.value.count { it.state == "RATE_LIMITED" })
        code = 200
        vm.sendMessage("Draw a finch")
        assertNull(idle().errorBanner)
        assertEquals(3, posts().size)
        assertTrue(posts().last().payload().contains("gpt-image-2"))
    }

    @Test fun stopAndDuplicateSendDuringPostDoNotRetry() = runBlocking {
        catalog = several
        block = "POST"
        vm.sendMessage("Draw a planet")
        val call = withTimeout(5000) { blocked.await() }
        vm.sendMessage("Draw a planet")
        vm.stopGeneration()
        idle()
        assertTrue(call.isCanceled())
        assertEquals(1, posts().size)
        coVerify(exactly = 0) { chat.storeImageTurn(any(), any(), any(), any()) }
    }

    private fun textCatalog() {
        prefs.value = AppSettings(tokenMode = "Off")
        inventory.value = listOf(ModelEntity("chat-1", provider.id, "Chat model", "CHAT,VISION",
            8000, 4000, null, null, true, false, false, false, null, 0, true))
        every { adapter.streamChat(any()) } returns flowOf(
            StreamEvent.Delta("Hi!"), StreamEvent.Completed(1, 1, 2))
    }

    @Test fun ordinaryTextBootstrapsReadinessAndHidesItOnKeyOrEndpointChange() = runBlocking {
        textCatalog()
        assertTrue(vm.uiState.value.availableModels.isEmpty())
        vm.sendMessage("Hello")
        val ready = withTimeout(5000) {
            vm.uiState.first { !it.isStreaming && it.availableModels.size == 1 }
        }
        assertEquals("chat-1", ready.availableModels.single().id)
        assertEquals(ModelCapability.CHAT, ready.availableModels.single().operation)
        assertEquals(listOf("CHAT"), history.value.map { it.operation })
        assertTrue(calls.isEmpty())
        current.value = listOf(credential.copy(id = "different"))
        assertTrue(vm.uiState.value.availableModels.isEmpty())
        current.value = listOf(credential.copy(customBaseUrl = "https://other.invalid/path"))
        assertTrue(vm.uiState.value.availableModels.isEmpty())
        current.value = listOf(credential)
        assertEquals(1, vm.uiState.value.availableModels.size)
        prefs.value = prefs.value.copy(freeOnlyEnabled = true)
        assertTrue(vm.uiState.value.availableModels.isEmpty())
        vm.sendMessage("Another question")
        assertTrue(idle().errorBanner.orEmpty().contains("free"))
        verify(exactly = 1) { adapter.streamChat(any()) }
    }

    @Test fun invalidKeyInOrdinaryChatSwitchesOffOnlyTheFailingScope() = runBlocking {
        textCatalog()
        coEvery { providers.switchOffIfCurrent(any(), any()) } returns Unit
        every { adapter.streamChat(any()) } returns flowOf(
            StreamEvent.Error(ErrorCategory.INVALID_API_KEY, "Invalid key"))
        vm.sendMessage("Hello")
        idle()
        val scope = accountScope(provider.id, credential.id, provider.effectiveEndpoint(credential))
        coVerify(exactly = 1) { providers.switchOffIfCurrent(provider.id, scope) }
    }

    @Test fun definitiveTextDenialInvalidatesImmediatelyWithoutChangingUserSettings() = runBlocking {
        textCatalog()
        vm.sendMessage("Hello")
        assertEquals(1, idle().availableModels.size)
        every { adapter.streamChat(any()) } returns flowOf(
            StreamEvent.Error(ErrorCategory.MODEL_UNAVAILABLE, "Model unavailable"))
        vm.sendMessage("Again")
        assertTrue(idle().availableModels.isEmpty())
        assertEquals("DENIED", history.value.single().state)
        vm.sendMessage("One more")
        idle()
        verify(exactly = 2) { adapter.streamChat(any()) }
        coVerify(exactly = 0) { models.autoDisableIfNotLocked(any(), any()) }
        assertTrue(inventory.value.single().isEnabled)
    }

    @Test fun activeFreeSwitchBlocksUnpricedImagesAndText() = runBlocking {
        textCatalog()
        prefs.value = prefs.value.copy(freeOnlyEnabled = true)
        vm.sendMessage("Hello")
        idle()
        vm.sendMessage("/image poster")
        assertTrue(idle().errorBanner.orEmpty().contains("Free Only"))
        verify(exactly = 0) { adapter.streamChat(any()) }
        assertTrue(posts().isEmpty())
    }
}
