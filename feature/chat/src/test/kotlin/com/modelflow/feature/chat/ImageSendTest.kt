package com.modelflow.feature.chat

import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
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
    private val models = mockk<ModelDao>()
    private val calls = CopyOnWriteArrayList<Request>()
    private lateinit var vm: ChatViewModel
    private var code = 200

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            calls += req
            val result = if (req.method == "GET") """{"data":[{"id":"gpt-image-1"},{"id":"gpt-4o"}]}"""
                else """{"data":[{"b64_json":"AQID"}]}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("stub")
                .code(if (req.method == "POST") code else 200).body(result.toResponseBody()).build()
        }.build()
        val settings = mockk<SettingsDataStore>()
        every { settings.settingsFlow } returns prefs
        every { settings.budgetFlow } returns budget
        every { models.observeAllModels() } returns flowOf(emptyList())
        every { providers.observeProviders() } returns flowOf(listOf(provider))
        every { credentialDao.observeAllCredentials() } returns flowOf(listOf(credential))
        every { chat.observeConversations() } returns flowOf(emptyList())
        every { chat.observeMessages(any()) } returns flowOf(emptyList())
        coEvery { providers.getAllProviders() } returns listOf(provider, provider.copy(id = "gemini", type = "gemini", isEnabled = false))
        coEvery { providers.getProvider(provider.id) } returns provider
        coEvery { models.getModelsForProvider(any()) } returns emptyList()
        coEvery { credentialDao.getPreferredActiveCredential(provider.id) } returns credential
        coEvery { vault.getKey(credential.id) } returns "fake-value"
        val downloads = mockk<OfflineModelDownloadManager>(relaxed = true)
        every { downloads.downloads } returns MutableStateFlow(emptyMap())
        val media = mockk<ChatImageMedia>()
        coEvery { media.validate(any()) } returns "image/png"
        val images = ImageChatService(providers, credentialDao, models, vault, settings,
            ImageGenerationClient(http, Json), chat, media, analytics)
        vm = ChatViewModel(images, media, chat, models, providers, credentialDao, mockk(), vault,
            settings, mockk(), mockk(), mockk(), mockk(), analytics, mockk(), mockk(), mockk(),
            mockk(), mockk(), mockk(), downloads, mockk(relaxed = true), mockk())
        vm.viewModelScope.launch { vm.uiState.collect() }
    }

    @After fun tearDown() {
        if (::vm.isInitialized) vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    private suspend fun choose(): ImagePicker = withTimeout(5000) {
        val picker = vm.imagePicker.filterNotNull().first()
        idle()
        picker
    }
    private suspend fun idle() = withTimeout(5000) { vm.uiState.first { !it.isStreaming } }

    @Test fun sendThroughComposerWithPreferredCredentialAndSaveOnce() = runBlocking {
        vm.sendMessage("एक पोस्टर बनाओ")
        val picker = choose()
        assertEquals(1, calls.size)
        vm.generateImage(picker.choices.single())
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
        vm.generateImage(choose().choices.single())
        val reply = withTimeout(5000) { vm.uiState.first { !it.isStreaming && it.messages.size == 2 }.messages.last() }
        assertArrayEquals(byteArrayOf(1,2,3), reply.image!!.memory)
        vm.regenerateImage(reply)
        assertEquals("a lake", choose().prompt)
        vm.generateImage(choose().choices.single())
        withTimeout(5000) { vm.uiState.first { !it.isStreaming && it.messages.size == 4 } }
        coVerify(exactly = 0) { chat.storeImageTurn(any(), any(), any(), any()) }
        coVerify(exactly = 0) { analytics.recordRequest(any()) }
        coVerify(exactly = 0) { credentialDao.updateLastUsed(any(), any()) }
        prefs.value = AppSettings()
        withTimeout(5000) { vm.uiState.first { it.messages.isEmpty() } }
    }

    @Test fun changedKeyIsNotUsedForPendingGeneration() = runBlocking {
        vm.sendMessage("Ek image bana do")
        val choice = choose().choices.single()
        coEvery { credentialDao.getPreferredActiveCredential(any()) } returns credential.copy(id = "different")
        vm.generateImage(choice)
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
        assertNull(vm.imagePicker.value)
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
        vm.generateImage(choose().choices.single())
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
        vm.sendMessage("Create a logo")
        choose()
        vm.stopGeneration()
        vm.cancelImage()
        assertNull(vm.imagePicker.value)
        assertTrue(calls.none { it.method == "POST" })
    }

    @Test fun noActiveCredentialGivesAnActionableErrorWithoutContactingProviders() = runBlocking {
        coEvery { credentialDao.getPreferredActiveCredential(any()) } returns null
        vm.sendMessage("एक पोस्टर बनाओ")
        assertTrue(idle().errorBanner.orEmpty().contains("Providers"))
        assertTrue(calls.isEmpty())
        assertNull(vm.imagePicker.value)
    }

    @Test fun disabledImageModelIsExcludedAndNoPaidFallbackIsSent() = runBlocking {
        val disabled = mockk<ModelEntity>()
        every { disabled.id } returns "gpt-image-1"
        every { disabled.isEnabled } returns false
        coEvery { models.getModelsForProvider(provider.id) } returns listOf(disabled)
        vm.sendMessage("Create a poster")
        val state = withTimeout(5000) { vm.uiState.first { it.errorBanner != null } }
        assertTrue(state.errorBanner.orEmpty().contains("No enabled"))
        assertNull(vm.imagePicker.value)
        assertTrue(calls.none { it.method == "POST" })
    }
}
