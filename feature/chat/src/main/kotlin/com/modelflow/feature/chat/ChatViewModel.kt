package com.modelflow.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.analytics.CostCalculator
import com.modelflow.core.database.AnalyticsDao
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ChatDao
import com.modelflow.core.database.ConversationEntity
import com.modelflow.core.database.MessageEntity
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.locallm.CompatibilityStatus
import com.modelflow.core.locallm.DeviceCompatibilityChecker
import com.modelflow.core.locallm.DeviceHardwareSnapshot
import com.modelflow.core.locallm.DownloadStatus
import com.modelflow.core.locallm.GgufMetadataReader
import com.modelflow.core.locallm.LocalGenerationConfig
import com.modelflow.core.locallm.optimization.ContextTurn
import com.modelflow.core.locallm.optimization.OptimizationConfig
import com.modelflow.core.locallm.optimization.OptimizationStats
import com.modelflow.core.locallm.optimization.RollingSummaryManager
import com.modelflow.core.locallm.optimization.SmartContextManager
import com.modelflow.core.locallm.LocalLlmEngine
import com.modelflow.core.locallm.LocalStreamEvent
import com.modelflow.core.locallm.ModelCompatibilityAssessment
import com.modelflow.core.locallm.ModelDownloadProgress
import com.modelflow.core.locallm.OfflineCatalogModel
import com.modelflow.core.locallm.OfflineModelCatalog
import com.modelflow.core.locallm.OfflineModelDownloadManager
import com.modelflow.core.model.ChatConversation
import com.modelflow.core.model.ChatImage
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.GroupedChatModel
import com.modelflow.core.model.MessageMetadata
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelGrouping
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.RequestLog
import com.modelflow.core.model.RequestStatus
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.network.ChatCompletionRequest
import com.modelflow.core.network.ImageFailure
import com.modelflow.core.network.ImageProblem
import com.modelflow.core.network.DecisionProviderAdapter
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.StreamEvent
import com.modelflow.core.routing.AdaptiveTimeoutCalculator
import com.modelflow.core.routing.ModelRouter
import com.modelflow.core.routing.ProviderCooldownTracker
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class OfflineModelUiItem(
    val model: OfflineCatalogModel,
    val assessment: ModelCompatibilityAssessment,
    val isDownloaded: Boolean,
    val downloadProgress: ModelDownloadProgress? = null
)

data class ChatUiState(
    val activeConversationId: String? = null,
    val conversations: List<ChatConversation> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val availableModels: List<ModelInfo> = emptyList(),
    val groupedModels: List<GroupedChatModel> = emptyList(),
    val selectedModel: ModelInfo? = null,
    val routingMode: RoutingMode = RoutingMode.SMART,
    val isStreaming: Boolean = false,
    val streamingContent: String = "",
    val autoSwitchStatus: String? = null,
    val errorBanner: String? = null,
    val isOfflineMode: Boolean = false,
    val optimizationStats: OptimizationStats? = null,
    val offlineModels: List<OfflineModelUiItem> = emptyList(),
    val selectedOfflineModel: OfflineCatalogModel? = null,
    val deviceHardware: DeviceHardwareSnapshot? = null,
    val offlineStorageUsedBytes: Long = 0L,
    val isLoadingOfflineModel: Boolean = false
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val images: ImageChatService,
    internal val imageMedia: ChatImageMedia,
    private val chatDao: ChatDao,
    private val modelDao: ModelDao,
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val analyticsDao: AnalyticsDao,
    private val keyVault: ApiKeyVault,
    private val settingsDataStore: SettingsDataStore,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val modelRouter: ModelRouter,
    private val adaptiveTimeoutCalculator: AdaptiveTimeoutCalculator,
    private val cooldownTracker: ProviderCooldownTracker,
    private val analyticsRepository: AnalyticsRepository,
    private val counter: com.modelflow.core.locallm.optimization.TokenCounter,
    private val outputBudget: com.modelflow.core.locallm.optimization.TokenBudgetManager,
    private val smartContextManager: SmartContextManager,
    private val rollingSummaryManager: RollingSummaryManager,
    private val costCalculator: CostCalculator,
    private val decisionProviderAdapter: DecisionProviderAdapter,
    private val offlineDownloadManager: OfflineModelDownloadManager,
    private val compatibilityChecker: DeviceCompatibilityChecker,
    private val localLlmEngine: LocalLlmEngine
) : ViewModel() {

    private val activeConversationId = MutableStateFlow<String?>(null)
    private val sessionMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val selectedModelOverride = MutableStateFlow<Pair<String, String>?>(null)
    private val routingModeState = MutableStateFlow(RoutingMode.SMART)
    private val isStreamingState = MutableStateFlow(false)
    private val streamingContentState = MutableStateFlow("")
    private val autoSwitchStatusState = MutableStateFlow<String?>(null)
    private val optimizationStatsState = MutableStateFlow<OptimizationStats?>(null)
    private val errorBannerState = MutableStateFlow<String?>(null)
    private val offlineRefreshTick = MutableStateFlow(0)
    private val isLoadingOfflineModelState = MutableStateFlow(false)
    private val customOfflineModels = MutableStateFlow<List<OfflineCatalogModel>>(emptyList())

    private val offlineStateFlow = combine(
        settingsDataStore.settingsFlow,
        offlineDownloadManager.downloads,
        offlineRefreshTick,
        isLoadingOfflineModelState,
        customOfflineModels
    ) { settings, downloads, _, isLoadingModel, customModels ->
        val snapshot = compatibilityChecker.captureSnapshot()
        val allModels = OfflineModelCatalog.builtInModels + customModels
        val items = allModels.map { model ->
            val downloaded = offlineDownloadManager.isDownloaded(model)
            OfflineModelUiItem(
                model = model,
                assessment = compatibilityChecker.assess(model, snapshot, downloaded),
                isDownloaded = downloaded,
                downloadProgress = downloads[model.id]
            )
        }
        val selectedOffline = allModels.find { it.id == settings.selectedOfflineModelId }
            ?.takeIf { offlineDownloadManager.isDownloaded(it) }
        OfflineUiSnapshot(
            isOfflineMode = settings.isOfflineMode,
            items = items,
            selectedModel = selectedOffline,
            hardware = snapshot,
            storageUsedBytes = offlineDownloadManager.totalStorageUsedBytes(),
            isLoadingModel = isLoadingModel
        )
    }

    private var activeStreamJob: Job? = null
    private val picker = MutableStateFlow<ImagePicker?>(null)
    internal val imagePicker: StateFlow<ImagePicker?> = picker
    internal val imageCompleted = MutableSharedFlow<String>(extraBufferCapacity = 1)
    private var previousImage: Pair<String, String>? = null
    private var imageTask: Job? = null
    private var transientChatId: String? = null
    private var imagePrivacy: Boolean? = null
    private val privateTurns = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            settingsDataStore.settingsFlow.map { it.privacyModeEnabled to it.isOfflineMode }
                .distinctUntilChanged().collect { (privateMode, offline) ->
                    if (offline || imagePrivacy?.let { it != privateMode } == true) cancelImage()
                    if (!privateMode && transientChatId != null) {
                        if (activeConversationId.value == transientChatId) activeConversationId.value = null
                        transientChatId = null
                    }
                    if (!privateMode && privateTurns.isNotEmpty()) {
                        sessionMessages.value = sessionMessages.value.filterNot { it.id in privateTurns }
                        privateTurns.clear()
                        previousImage = null
                    }
                }
        }
    }

    private val messagesFlow = combine(
        activeConversationId.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else chatDao.observeMessages(id)
        },
        sessionMessages
    ) { dbMessages, memMessages ->
        dbMessages to memMessages
    }

    private val activeCatalogFlow = combine(
        modelDao.observeAllModels(),
        providerDao.observeProviders(),
        credentialDao.observeAllCredentials()
    ) { modelEntities, providers, creds ->
        val activeCredProviderIds = creds.filter { it.isEnabled }.map { it.providerId }.toSet()
        val activeProviderIds = providers.filter { provider ->
            val pType = ProviderType.fromId(provider.type)
            provider.isEnabled &&
                pType != ProviderType.HAL_X &&
                pType != ProviderType.AI_SENSE &&
                (!pType.requiresApiKey || provider.id in activeCredProviderIds)
        }.map { it.id }.toSet()
        modelEntities.filter { it.isEnabled && it.isAvailable && it.providerId in activeProviderIds }
    }

    val uiState: StateFlow<ChatUiState> = combine(
        activeConversationId,
        chatDao.observeConversations(),
        messagesFlow,
        activeCatalogFlow,
        selectedModelOverride,
        routingModeState,
        isStreamingState,
        streamingContentState,
        autoSwitchStatusState,
        errorBannerState,
        offlineStateFlow,
        combine(optimizationStatsState, settingsDataStore.settingsFlow) { stats, prefs ->
            stats?.takeIf { prefs.tokenVisible && prefs.tokenMode != "Off" && !prefs.isOfflineMode && it.contextSize > 0 }
        },
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val convId = values[0] as String?
        @Suppress("UNCHECKED_CAST")
        val convs = values[1] as List<ConversationEntity>
        @Suppress("UNCHECKED_CAST")
        val msgPair = values[2] as Pair<List<MessageEntity>, List<ChatMessage>>
        val msgs = msgPair.first
        val memMsgs = msgPair.second
        @Suppress("UNCHECKED_CAST")
        val modelEntities = values[3] as List<com.modelflow.core.database.ModelEntity>
        @Suppress("UNCHECKED_CAST")
        val overridePair = values[4] as Pair<String, String>?
        val mode = values[5] as RoutingMode
        val streaming = values[6] as Boolean
        val streamText = values[7] as String
        val switchStatus = values[8] as String?
        val error = values[9] as String?
        val offline = values[10] as OfflineUiSnapshot

        val models = modelEntities.map {
            ModelInfo(
                id = it.id,
                providerId = it.providerId,
                displayName = it.displayName,
                capabilities = it.capabilitiesCsv.split(",")
                    .mapNotNull { cap -> runCatching { ModelCapability.valueOf(cap) }.getOrNull() }
                    .toSet(),
                contextWindow = it.contextWindow,
                maxOutputTokens = it.maxOutputTokens,
                inputPricePerMillionUsd = it.inputPricePerMillionUsd,
                outputPricePerMillionUsd = it.outputPricePerMillionUsd,
                isEnabled = it.isEnabled,
                isFavorite = it.isFavorite,
                isExcludedFromAuto = it.isExcludedFromAuto,
                isDefault = it.isDefault,
                averageLatencyMs = it.averageLatencyMs,
                usageCount = it.usageCount,
                isAvailable = it.isAvailable
            )
        }

        val selectedModel = overridePair?.let { (mId, pId) ->
            models.find { it.id == mId && it.providerId == pId }
        } ?: models.find { it.isDefault } ?: models.firstOrNull()

        val dbMapped = msgs.map {
                ChatMessage(
                    image = it.imagePrompt?.let { prompt -> ChatImage(prompt, it.imageMimeType.orEmpty()) },
                    id = it.id,
                    conversationId = it.conversationId,
                    role = runCatching { MessageRole.valueOf(it.role) }.getOrDefault(MessageRole.USER),
                    content = it.content,
                    timestamp = it.timestamp,
                    metadata = it.modelId?.let { mId ->
                        MessageMetadata(
                            modelId = mId,
                            modelName = it.modelName ?: mId,
                            providerId = it.providerId.orEmpty(),
                            providerName = it.providerName.orEmpty(),
                            inputTokens = it.inputTokens,
                            outputTokens = it.outputTokens,
                            totalTokens = it.totalTokens,
                            cachedTokens = it.cachedTokens,
                            reasoningTokens = it.reasoningTokens,
                            isTokenUsageEstimated = it.isTokenUsageEstimated,
                            responseTimeMs = it.responseTimeMs,
                            timeToFirstTokenMs = it.timeToFirstTokenMs,
                            tokensPerSecond = it.tokensPerSecond,
                            estimatedCostUsd = it.estimatedCostUsd,
                            routingMode = it.routingMode?.let { r -> runCatching { RoutingMode.valueOf(r) }.getOrNull() },
                            routingReason = it.routingReason
                        )
                    },
                    isError = it.isError,
                    errorMessage = it.errorMessage
                )
            }
        val dbIds = dbMapped.map { it.id }.toSet()
        val mergedMessages = (dbMapped + memMsgs.filter { it.conversationId == convId && it.id !in dbIds })
            .sortedBy { it.timestamp }

        ChatUiState(
            activeConversationId = convId,
            conversations = convs.map {
                ChatConversation(
                    id = it.id,
                    title = it.title,
                    createdAt = it.createdAt,
                    updatedAt = it.updatedAt,
                    lastMessagePreview = it.lastMessagePreview,
                    selectedModelId = it.selectedModelId,
                    selectedProviderId = it.selectedProviderId,
                    routingMode = runCatching { RoutingMode.valueOf(it.routingMode) }.getOrDefault(RoutingMode.SMART),
                    messageCount = it.messageCount
                )
            },
            messages = mergedMessages,
            availableModels = models,
            groupedModels = ModelGrouping.groupUniqueModels(models),
            selectedModel = selectedModel,
            routingMode = mode,
            isStreaming = streaming,
            streamingContent = streamText,
            autoSwitchStatus = switchStatus,
            errorBanner = error,
            isOfflineMode = offline.isOfflineMode,
            optimizationStats = if (mode == RoutingMode.SMART && !offline.isOfflineMode) values[11] as OptimizationStats? else null,
            offlineModels = offline.items,
            selectedOfflineModel = offline.selectedModel,
            deviceHardware = offline.hardware,
            offlineStorageUsedBytes = offline.storageUsedBytes,
            isLoadingOfflineModel = offline.isLoadingModel
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatUiState())

    fun setOfflineMode(offline: Boolean) {
        viewModelScope.launch {
            settingsDataStore.updateSettings { it.copy(isOfflineMode = offline) }
        }
    }

    fun downloadOfflineModel(model: OfflineCatalogModel) {
        viewModelScope.launch {
            offlineDownloadManager.downloadModel(model)
            offlineRefreshTick.value++
        }
    }

    fun deleteOfflineModel(model: OfflineCatalogModel) {
        viewModelScope.launch {
            if (uiState.value.selectedOfflineModel?.id == model.id) {
                localLlmEngine.unloadModel()
                settingsDataStore.updateSettings { it.copy(selectedOfflineModelId = null) }
            }
            offlineDownloadManager.deleteModel(model)
            offlineRefreshTick.value++
        }
    }

    fun selectOfflineModel(model: OfflineCatalogModel) {
        viewModelScope.launch {
            val file = offlineDownloadManager.getModelFile(model)
            if (!file.exists()) {
                errorBannerState.value = "Model file not downloaded yet."
                return@launch
            }
            settingsDataStore.updateSettings { it.copy(selectedOfflineModelId = model.id) }
            isLoadingOfflineModelState.value = true
            val loadRes = localLlmEngine.loadModel(file, LocalGenerationConfig(contextLength = model.contextLength))
            isLoadingOfflineModelState.value = false
            loadRes.onFailure { err ->
                errorBannerState.value = err.message ?: "Unable to load local model."
            }
        }
    }

    fun startNewChat() {
        cancelImage()
        privateTurns.clear()
        transientChatId = null
        errorBannerState.value = null
        activeStreamJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        optimizationStatsState.value = null
        activeConversationId.value = null
    }

    fun selectConversation(conversationId: String) {
        cancelImage()
        privateTurns.clear()
        transientChatId = null
        errorBannerState.value = null
        activeStreamJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        optimizationStatsState.value = null
        activeConversationId.value = conversationId
        viewModelScope.launch {
            val conv = chatDao.getConversation(conversationId) ?: return@launch
            val mode = runCatching { RoutingMode.valueOf(conv.routingMode) }.getOrDefault(RoutingMode.SMART)
            optimizationStatsState.value = null
            routingModeState.value = mode
            val mId = conv.selectedModelId
            val pId = conv.selectedProviderId
            if (mode == RoutingMode.MANUAL && mId != null && pId != null) {
                selectedModelOverride.value = mId to pId
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        if (activeConversationId.value == conversationId) cancelImage()
        viewModelScope.launch {
            chatDao.deleteConversation(conversationId)
            if (activeConversationId.value == conversationId) {
                optimizationStatsState.value = null
                activeConversationId.value = null
            }
        }
    }

    fun setRoutingMode(mode: RoutingMode) {
        cancelImage()
        optimizationStatsState.value = null
        routingModeState.value = mode
    }

    fun selectManualModel(model: ModelInfo) {
        cancelImage()
        selectedModelOverride.value = model.id to model.providerId
        optimizationStatsState.value = null
        routingModeState.value = RoutingMode.MANUAL
    }

    fun stopGeneration() {
        if (imageTask != null) {
            cancelImage()
            return
        }
        activeStreamJob?.cancel()
        isStreamingState.value = false
    }

    fun dismissError() {
        errorBannerState.value = null
    }

    internal fun cancelImage() {
        picker.value = null
        imagePrivacy = null
        val task = imageTask ?: return
        imageTask = null
        task.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        autoSwitchStatusState.value = null
    }

    private fun runImageTask(status: String, block: suspend () -> Unit) {
        if (isStreamingState.value || activeStreamJob?.isActive == true) return
        isStreamingState.value = true
        errorBannerState.value = null
        optimizationStatsState.value = null
        streamingContentState.value = status
        autoSwitchStatusState.value = null
        imageTask = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (imageTask == coroutineContext[Job]) {
                    errorBannerState.value = ((e as? ImageFailure)?.problem ?: ImageProblem.NETWORK).hint
                }
            } finally {
                if (imageTask == coroutineContext[Job]) {
                    imageTask = null
                    isStreamingState.value = false
                    streamingContentState.value = ""
                }
            }
        }
        imageTask?.start()
    }

    private fun chooseImage(prompt: String, regenerate: Pair<String, String>? = null) {
        if (prompt.isBlank()) {
            errorBannerState.value = "Add a description after /image, for example /image a lake at sunrise."
            return
        }
        val selected = regenerate ?: selectedModelOverride.value
            ?: uiState.value.selectedModel?.takeIf { it.isDefault }?.let { it.id to it.providerId }
        runImageTask("Finding image models…") {
            val options = images.prepare(prompt, activeConversationId.value, routingModeState.value, selected, previousImage)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (options.choices.isEmpty()) errorBannerState.value = options.note
            else {
                imagePrivacy = options.privateMode
                picker.value = options
            }
        }
    }

    internal fun regenerateImage(message: ChatMessage) {
        val image = message.image ?: return
        if (message.conversationId != activeConversationId.value) return
        chooseImage(image.prompt, message.metadata?.let { it.modelId to it.providerId })
    }

    internal fun generateImage(choice: ImageChoice) {
        val request = picker.value ?: return
        if (choice !in request.choices || request.routing != routingModeState.value ||
            request.conversationId != activeConversationId.value) return
        picker.value = null
        runImageTask("Generating image with " + choice.type.displayName + "…") {
            val turn = images.generate(request, choice)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (request.conversationId != activeConversationId.value) return@runImageTask
            if (request.privateMode && request.conversationId == null) transientChatId = turn.conversationId
            privateTurns.addAll(turn.transientMessages.map { it.id })
            activeConversationId.value = turn.conversationId
            sessionMessages.value = sessionMessages.value + turn.transientMessages
            previousImage = choice.identity
            imageCompleted.tryEmit(request.prompt)
        }
    }

    fun sendMessage(promptText: String, hasAttachment: Boolean = false) {
        val trimmed = promptText.trim()
        if (trimmed.isEmpty() || isStreamingState.value || picker.value != null || activeStreamJob?.isActive == true) return
        ImageIntent.prompt(trimmed, hasAttachment)?.let {
            chooseImage(it)
            return
        }

        optimizationStatsState.value = null
        activeStreamJob = viewModelScope.launch {
            errorBannerState.value = null
            if (uiState.value.isOfflineMode) {
                val offlineModel = uiState.value.selectedOfflineModel
                if (offlineModel == null) {
                    errorBannerState.value = "Select or download an offline model first."
                    return@launch
                }
                val file = offlineDownloadManager.getModelFile(offlineModel)
                val convId = activeConversationId.value ?: java.util.UUID.randomUUID().toString().also { newId ->
                    activeConversationId.value = newId
                    chatDao.upsertConversation(
                        ConversationEntity(
                            id = newId,
                            title = trimmed.take(48),
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis(),
                            lastMessagePreview = trimmed.take(120),
                            selectedModelId = offlineModel.id,
                            selectedProviderId = "local",
                            routingMode = "OFFLINE",
                            messageCount = 1
                        )
                    )
                }
                chatDao.upsertMessage(
                    MessageEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        conversationId = convId,
                        role = MessageRole.USER.name,
                        content = trimmed,
                        timestamp = System.currentTimeMillis(),
                        modelId = null,
                        modelName = null,
                        providerId = null,
                        providerName = null,
                        inputTokens = null,
                        outputTokens = null,
                        totalTokens = null,
                        cachedTokens = null,
                        reasoningTokens = null,
                        isTokenUsageEstimated = false,
                        responseTimeMs = null,
                        timeToFirstTokenMs = null,
                        tokensPerSecond = null,
                        estimatedCostUsd = null,
                        routingMode = null,
                        routingReason = null,
                        isError = false,
                        errorMessage = null
                    )
                )
                isStreamingState.value = true
                autoSwitchStatusState.value = "Loading ${offlineModel.name}..."
                val loadRes = if (localLlmEngine.loadedModel() != file.absolutePath) {
                    localLlmEngine.loadModel(file, LocalGenerationConfig(contextLength = offlineModel.contextLength))
                } else Result.success(0L)
                if (loadRes.isFailure) {
                    isStreamingState.value = false
                    autoSwitchStatusState.value = null
                    errorBannerState.value = loadRes.exceptionOrNull()?.message ?: "Failed to load local model."
                    return@launch
                }
                autoSwitchStatusState.value = "Generating on-device..."
                val historyTurns = uiState.value.messages.map {
                    ContextTurn(
                        id = it.id,
                        role = if (it.role == MessageRole.ASSISTANT) "assistant" else "user",
                        content = it.content,
                    )
                }
                val optConfig = OptimizationConfig()
                val builtContext = smartContextManager.buildOfflinePrompt(
                    systemPrompt = null,
                    longTermMemory = null,
                    conversationSummary = rollingSummaryManager.getSummary(convId)?.summaryText,
                    historyTurns = historyTurns,
                    currentUserMessage = trimmed,
                    actualContextSize = offlineModel.contextLength,
                    config = optConfig,
                    privacyMode = false,
                )
                if (builtContext.droppedTurns.isNotEmpty() && rollingSummaryManager.shouldSummarize(
                        currentTokens = builtContext.originalCandidateTokens,
                        availableInputTokens = offlineModel.contextLength,
                        config = optConfig,
                    )
                ) {
                    rollingSummaryManager.updateIncrementalSummary(convId, builtContext.droppedTurns)
                }
                val genStartMs = System.currentTimeMillis()
                var firstTokenMs = 0L
                val buf = StringBuilder()
                localLlmEngine.streamGenerate(
                    builtContext.formattedPrompt,
                    LocalGenerationConfig(
                        contextLength = offlineModel.contextLength,
                        maxOutputTokens = builtContext.recommendedOutputTokens,
                    ),
                ).collect { ev ->
                    when (ev) {
                        is LocalStreamEvent.Token -> {
                            if (firstTokenMs == 0L) firstTokenMs = System.currentTimeMillis()
                            buf.append(ev.text)
                            streamingContentState.value = buf.toString()
                        }
                        is LocalStreamEvent.Completed -> {
                            val totalMs = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
                            val nativeStats = localLlmEngine.getLastNativeEvalStats()
                            val cachedPrefix = nativeStats?.getOrNull(1) ?: 0
                            val evaluated = nativeStats?.getOrNull(2) ?: ev.inputTokens
                            val tps = if (ev.outputTokens > 0) (ev.outputTokens * 1000f) / totalMs else 0f
                            val offlineStats = OptimizationStats(
                                contextSize = offlineModel.contextLength,
                                inputTokens = ev.inputTokens,
                                outputTokens = ev.outputTokens,
                                originalCandidateTokens = builtContext.originalCandidateTokens,
                                optimizedPromptTokens = builtContext.optimizedPromptTokens,
                                cachedPrefixTokens = cachedPrefix,
                                newlyEvaluatedTokens = evaluated,
                                tokensPerSecond = tps,
                                ttftMs = if (firstTokenMs > 0L) firstTokenMs - genStartMs else 0L,
                                summarizationOverheadTokens = rollingSummaryManager.getSummary(convId)?.overheadTokens ?: 0,
                                isEstimated = builtContext.isEstimated,
                            )
                        }
                        is LocalStreamEvent.Error -> errorBannerState.value = ev.message
                    }
                }
                if (buf.isNotEmpty()) {
                    chatDao.upsertMessage(
                        MessageEntity(
                            id = java.util.UUID.randomUUID().toString(),
                            conversationId = convId,
                            role = MessageRole.ASSISTANT.name,
                            content = buf.toString(),
                            timestamp = System.currentTimeMillis(),
                            modelId = offlineModel.id,
                            modelName = offlineModel.name,
                            providerId = "local",
                            providerName = "On-Device",
                            inputTokens = null,
                            outputTokens = null,
                            totalTokens = null,
                            cachedTokens = null,
                            reasoningTokens = null,
                            isTokenUsageEstimated = false,
                            responseTimeMs = null,
                            timeToFirstTokenMs = null,
                            tokensPerSecond = null,
                            estimatedCostUsd = 0.0,
                            routingMode = "OFFLINE",
                            routingReason = "Local GGUF inference",
                            isError = false,
                            errorMessage = null
                        )
                    )
                }
                isStreamingState.value = false
                streamingContentState.value = ""
                autoSwitchStatusState.value = null
                return@launch
            }
            val settings = settingsDataStore.settingsFlow.first()
            val providers = providerDao.getAllProviders().map {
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
            }
            val models = uiState.value.availableModels
            if (providers.none { it.isEnabled } || models.isEmpty()) {
                errorBannerState.value = "No usable provider or model is ready yet. Please open the Providers page to configure or enable a provider."
                return@launch
            }
            val perfMap = analyticsDao.observeModelPerformance().first()
                .associateBy { it.modelId to it.providerId }

            val manualPair = selectedModelOverride.value
            val effectiveManual = manualPair ?: uiState.value.selectedModel?.let { it.id to it.providerId }
            val mode = routingModeState.value
            val routingStartMs = System.currentTimeMillis()
            if (mode != RoutingMode.MANUAL) {
                autoSwitchStatusState.value = "Analyzing prompt..."
            }
            val useHalX = providers.any { it.type == ProviderType.HAL_X && it.isEnabled }
            val useAiSense = providers.any { it.type == ProviderType.AI_SENSE && it.isEnabled }
            val decisionAdvice = if (mode != RoutingMode.MANUAL && (useHalX || useAiSense)) {
                decisionProviderAdapter.adviseRouting(
                    prompt = trimmed,
                    hasImageAttachment = hasAttachment,
                    useHalX = useHalX,
                    useAiSense = useAiSense
                )
            } else null

            val decision = modelRouter.selectModel(
                prompt = trimmed,
                mode = mode,
                models = models,
                providers = providers,
                performanceMap = perfMap,
                manualModelId = effectiveManual?.first,
                manualProviderId = effectiveManual?.second,
                hasImageAttachment = hasAttachment,
                overrideCategory = decisionAdvice?.category,
                decisionNote = decisionAdvice?.summary
            )

            if (decision == null) {
                errorBannerState.value = if (mode == RoutingMode.FREE_ONLY) {
                    "No verified free model available. Enable a free provider or switch routing mode."
                } else {
                    "No connected & enabled AI model available. Connect a provider first."
                }
                return@launch
            }

            val budget = settingsDataStore.budgetFlow.first()
            if (budget.hardLimitEnabled && !decision.selectedModel.isVerifiedFree(decision.selectedProvider.type)) {
                val nowMs = System.currentTimeMillis()
                val dayStart = nowMs - 24L * 60L * 60L * 1000L
                val monthStart = nowMs - 30L * 24L * 60L * 60L * 1000L
                val dailyLimit = budget.dailyBudgetUsd
                val monthlyLimit = budget.monthlyBudgetUsd
                if (dailyLimit != null) {
                    val dailySpent = analyticsDao.observeLogsSince(dayStart).first().sumOf { it.estimatedCostUsd ?: 0.0 }
                    if (dailySpent >= dailyLimit) {
                        errorBannerState.value = "Daily spending limit (\$$dailyLimit) reached. Switch to Free Only mode or update your budget."
                        return@launch
                    }
                }
                if (monthlyLimit != null) {
                    val monthlySpent = analyticsDao.observeLogsSince(monthStart).first().sumOf { it.estimatedCostUsd ?: 0.0 }
                    if (monthlySpent >= monthlyLimit) {
                        errorBannerState.value = "Monthly spending limit (\$$monthlyLimit) reached. Switch to Free Only mode or update your budget."
                        return@launch
                    }
                }
            }

            val now = System.currentTimeMillis()
            val convId = activeConversationId.value ?: UUID.randomUUID().toString().also {
                activeConversationId.value = it
                if (!settings.privacyModeEnabled) {
                    chatDao.upsertConversation(
                        ConversationEntity(
                            id = it,
                            title = trimmed.take(48),
                            createdAt = now,
                            updatedAt = now,
                            lastMessagePreview = trimmed.take(80),
                            selectedModelId = decision.selectedModel.id,
                            selectedProviderId = decision.selectedProvider.id,
                            routingMode = decision.mode.name,
                            messageCount = 1
                        )
                    )
                }
            }

            val userMsgId = UUID.randomUUID().toString()
            sessionMessages.value = sessionMessages.value + ChatMessage(
                id = userMsgId,
                conversationId = convId,
                role = MessageRole.USER,
                content = trimmed,
                timestamp = now
            )
            if (!settings.privacyModeEnabled) {
                chatDao.upsertMessage(
                    MessageEntity(
                        id = userMsgId,
                        conversationId = convId,
                        role = MessageRole.USER.name,
                        content = trimmed,
                        timestamp = now,
                        modelId = null,
                        modelName = null,
                        providerId = null,
                        providerName = null,
                        inputTokens = null,
                        outputTokens = null,
                        totalTokens = null,
                        cachedTokens = null,
                        reasoningTokens = null,
                        isTokenUsageEstimated = false,
                        responseTimeMs = null,
                        timeToFirstTokenMs = null,
                        tokensPerSecond = null,
                        estimatedCostUsd = null,
                        routingMode = null,
                        routingReason = null,
                        isError = false,
                        errorMessage = null
                    )
                )
            }

            val history = if (!settings.privacyModeEnabled) {
                chatDao.getMessages(convId).map {
                    ChatMessage(
                        id = it.id,
                        conversationId = it.conversationId,
                        role = runCatching { MessageRole.valueOf(it.role) }.getOrDefault(MessageRole.USER),
                        content = it.content,
                        timestamp = it.timestamp
                    )
                }
            } else {
                listOf(
                    ChatMessage(
                        id = userMsgId,
                        conversationId = convId,
                        role = MessageRole.USER,
                        content = trimmed,
                        timestamp = now
                    )
                )
            }

            val candidates = if (decision.mode != RoutingMode.MANUAL) {
                val maxAttempts = 1 + settings.maxAutoFallbackAttempts.coerceIn(1, 6)
                (listOf(decision.selectedModel to decision.selectedProvider) + decision.fallbackCandidates)
                    .take(maxAttempts)
            } else {
                ModelGrouping.sameModelCandidates(
                    selected = decision.selectedModel,
                    allModels = models,
                    providersById = providers.associateBy { it.id },
                    isInCooldown = { cooldownTracker.isInCooldown(it) }
                ).ifEmpty { listOf(decision.selectedModel to decision.selectedProvider) }
            }

            isStreamingState.value = true
            streamingContentState.value = ""
            var requestStart = System.currentTimeMillis()
            var firstTokenTime: Long? = null
            val buffer = StringBuilder()

            var requestId = UUID.randomUUID().toString()
            val assistantMsgId = UUID.randomUUID().toString()
            var messageSaved = false
            var activeModel = decision.selectedModel
            var activeProvider = decision.selectedProvider
            var activeAlias = "Keyless"
            var activeReason = decision.reason
            val overallDeadlineMs = System.currentTimeMillis() + (settings.requestTimeoutSeconds.coerceAtLeast(15) * 2000L)

            try {
                var lastErrorMessage: String? = null
                for ((attemptIdx, candidate) in candidates.withIndex()) {
                    if (System.currentTimeMillis() > overallDeadlineMs) {
                        lastErrorMessage = lastErrorMessage ?: "Overall request deadline reached."
                        break
                    }
                    val (candidateModel, candidateProvider) = candidate
                    val cred = credentialDao.getPreferredActiveCredential(candidateProvider.id)
                    val apiKey = cred?.let { keyVault.getKey(it.id) }.orEmpty()
                    if (candidateProvider.type.requiresApiKey && (cred == null || apiKey.isBlank())) {
                        lastErrorMessage = "Missing valid API key for ${candidateProvider.displayName}."
                        continue
                    }

                    activeModel = candidateModel
                    activeProvider = candidateProvider
                    activeAlias = cred?.alias ?: "Keyless"
                    activeReason = when {
                        attemptIdx == 0 -> decision.reason
                        decision.mode == RoutingMode.MANUAL ->
                            "${candidateModel.displayName} shifted to ${candidateProvider.displayName} (provider failover)."
                        else ->
                            "Auto shifted from ${decision.selectedModel.displayName} to ${candidateModel.displayName} (${candidateProvider.displayName})."
                    }
                    if (decision.mode != RoutingMode.MANUAL) {
                        autoSwitchStatusState.value = if (attemptIdx == 0) {
                            "Connecting to model..."
                        } else {
                            "Switching to faster model..."
                        }
                    }

                    buffer.clear()
                    streamingContentState.value = ""
                    firstTokenTime = null
                    requestStart = System.currentTimeMillis()
                    requestId = UUID.randomUUID().toString()

                    var attemptSuccess = false
                    var attemptFailed = false
                    var timedOut = false
                    var completedEvent: StreamEvent.Completed? = null

                    val ttftTimeoutMs = if (decision.mode != RoutingMode.MANUAL) {
                        adaptiveTimeoutCalculator.calculateTtftTimeoutMs(
                            settings = settings,
                            model = candidateModel,
                            taskCategory = decision.taskCategory,
                            performance = perfMap[candidateModel.id to candidateProvider.id]
                        )
                    } else null

                    val adapter = adapterRegistry.adapterFor(candidateProvider.type)
                    val smart = mode == RoutingMode.SMART && settings.tokenMode != "Off"
                    val plan = if (smart) withContext(kotlinx.coroutines.Dispatchers.Default) {
                        smartPlan(history, settings, candidateModel.contextWindow, candidateModel.maxOutputTokens,
                            counter::estimateTokens, outputBudget)
                    } else null
                    if (smart && plan == null) {
                        lastErrorMessage = "Message exceeds the Smart Auto budget. Increase the context budget or shorten the message."
                        continue
                    }
                    val completionReq = ChatCompletionRequest(
                        providerType = candidateProvider.type,
                        providerId = candidateProvider.id,
                        baseUrl = cred?.customBaseUrl ?: candidateProvider.baseUrl,
                        apiKey = apiKey,
                        modelId = candidateModel.id,
                        messages = plan?.messages ?: history,
                        systemPrompt = settings.defaultSystemPrompt.takeIf { it.isNotBlank() },
                        temperature = settings.temperature,
                        topP = settings.topP,
                        maxOutputTokens = plan?.output ?: settings.maxOutputTokens,
                        stream = settings.streamingEnabled,
                        timeoutSeconds = settings.requestTimeoutSeconds
                    )

                    coroutineScope {
                        var watchdogJob: Job? = null
                        var inactivityJob: Job? = null
                        var collectJob: Job? = null
                        collectJob = launch {
                            adapter.streamChat(completionReq).collect { event ->
                                when (event) {
                                    is StreamEvent.Delta -> {
                                        buffer.append(event.text)
                                        if (firstTokenTime == null && buffer.toString().isNotBlank()) {
                                            firstTokenTime = System.currentTimeMillis()
                                            watchdogJob?.cancel()
                                            if (decision.mode != RoutingMode.MANUAL) {
                                                autoSwitchStatusState.value = "Generating response..."
                                            }
                                        }
                                        if (firstTokenTime != null && event.text.isNotEmpty()) {
                                            inactivityJob?.cancel()
                                            inactivityJob = launch {
                                                delay(15_000L)
                                                if (!attemptSuccess && !attemptFailed) {
                                                    attemptFailed = true
                                                    lastErrorMessage = "${candidateModel.displayName} stream stalled (inactivity timeout)."
                                                    collectJob?.cancel()
                                                }
                                            }
                                        }
                                        streamingContentState.value = buffer.toString()
                                    }
                                    is StreamEvent.Completed -> {
                                        watchdogJob?.cancel()
                                        inactivityJob?.cancel()
                                        if (buffer.toString().isNotBlank()) {
                                            attemptSuccess = true
                                            completedEvent = event
                                        } else {
                                            attemptFailed = true
                                            lastErrorMessage = "No reply received from ${candidateModel.displayName}."
                                            cooldownTracker.recordFailure(candidateProvider.id)
                                            modelDao.autoDisableIfNotLocked(candidateModel.id, candidateProvider.id)
                                            analyticsRepository.recordRequest(
                                                RequestLog(
                                                    requestId = requestId,
                                                    conversationId = convId,
                                                    messageId = null,
                                                    providerId = candidateProvider.id,
                                                    modelId = candidateModel.id,
                                                    apiKeyAlias = activeAlias,
                                                    requestTimestamp = requestStart,
                                                    completionTimestamp = System.currentTimeMillis(),
                                                    inputTokens = null,
                                                    outputTokens = null,
                                                    totalTokens = null,
                                                    status = RequestStatus.FAILED,
                                                    errorCategory = ErrorCategory.MODEL_UNAVAILABLE,
                                                    routingMode = decision.mode,
                                                    routingReason = activeReason,
                                                    retryCount = attemptIdx,
                                                    fallbackFromModelId = if (attemptIdx > 0) decision.selectedModel.id else null
                                                )
                                            )
                                        }
                                    }
                                    is StreamEvent.Error -> {
                                        watchdogJob?.cancel()
                                        inactivityJob?.cancel()
                                        attemptFailed = true
                                        lastErrorMessage = event.message
                                        cooldownTracker.recordFailure(candidateProvider.id)
                                        if (event.category != ErrorCategory.NETWORK_UNAVAILABLE && event.category != ErrorCategory.TIMEOUT) {
                                            modelDao.autoDisableIfNotLocked(candidateModel.id, candidateProvider.id)
                                        }
                                        analyticsRepository.recordRequest(
                                            RequestLog(
                                                requestId = requestId,
                                                conversationId = convId,
                                                messageId = null,
                                                providerId = candidateProvider.id,
                                                modelId = candidateModel.id,
                                                apiKeyAlias = activeAlias,
                                                requestTimestamp = requestStart,
                                                completionTimestamp = System.currentTimeMillis(),
                                                inputTokens = null,
                                                outputTokens = null,
                                                totalTokens = null,
                                                status = RequestStatus.FAILED,
                                                errorCategory = event.category,
                                                routingMode = decision.mode,
                                                routingReason = activeReason,
                                                retryCount = attemptIdx,
                                                fallbackFromModelId = if (attemptIdx > 0) decision.selectedModel.id else null
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        if (ttftTimeoutMs != null) {
                            watchdogJob = launch {
                                delay(ttftTimeoutMs)
                                if (firstTokenTime == null && !attemptSuccess && !attemptFailed) {
                                    timedOut = true
                                    autoSwitchStatusState.value = "Waiting for response..."
                                    collectJob?.cancel()
                                }
                            }
                        }

                        collectJob?.join()
                        watchdogJob?.cancel()
                        inactivityJob?.cancel()
                    }

                    if (timedOut && !attemptSuccess) {
                        attemptFailed = true
                        val secLabel = String.format("%.1fs", (ttftTimeoutMs ?: 3000L) / 1000.0)
                        lastErrorMessage = "${candidateModel.displayName} exceeded $secLabel TTFT timeout."
                        cooldownTracker.recordModelTimeout(candidateModel.id, candidateProvider.id)
                        analyticsRepository.recordRequest(
                            RequestLog(
                                requestId = requestId,
                                conversationId = convId,
                                messageId = null,
                                providerId = candidateProvider.id,
                                modelId = candidateModel.id,
                                apiKeyAlias = activeAlias,
                                requestTimestamp = requestStart,
                                completionTimestamp = System.currentTimeMillis(),
                                inputTokens = null,
                                outputTokens = null,
                                totalTokens = null,
                                status = RequestStatus.TIMEOUT,
                                errorCategory = ErrorCategory.TIMEOUT,
                                routingMode = decision.mode,
                                routingReason = activeReason,
                                retryCount = attemptIdx,
                                fallbackFromModelId = if (attemptIdx > 0) decision.selectedModel.id else null
                            )
                        )
                    }

                    if (!attemptSuccess && !attemptFailed) {
                        if (buffer.toString().isNotBlank()) {
                            attemptSuccess = true
                        } else {
                            lastErrorMessage = "No reply received from ${candidateModel.displayName}."
                            cooldownTracker.recordFailure(candidateProvider.id)
                            modelDao.autoDisableIfNotLocked(candidateModel.id, candidateProvider.id)
                        }
                    }

                    if (attemptSuccess) {
                        val event = completedEvent
                        val end = System.currentTimeMillis()
                        val duration = end - requestStart
                        val ttft = firstTokenTime?.let { it - requestStart }
                        val tps = if (event?.outputTokens != null && duration > 0) {
                            event.outputTokens!! / (duration / 1000.0)
                        } else null
                        val cost = costCalculator.estimateCostUsd(
                            candidateModel,
                            event?.inputTokens,
                            event?.outputTokens
                        )

                        if (plan != null && settings.tokenVisible && activeConversationId.value == convId) {
                            optimizationStatsState.value = OptimizationStats(
                                contextSize = plan.context,
                                inputTokens = event?.inputTokens ?: plan.used,
                                outputTokens = event?.outputTokens ?: counter.estimateTokens(buffer.toString()),
                                originalCandidateTokens = plan.original,
                                optimizedPromptTokens = plan.used - plan.summary,
                                summarizationOverheadTokens = plan.summary,
                                tokensPerSecond = tps?.toFloat() ?: 0f,
                                ttftMs = ttft ?: 0L,
                                isEstimated = event?.inputTokens == null || event.outputTokens == null || event.isTokenUsageEstimated
                            )
                        }
                        cooldownTracker.recordSuccess(candidateProvider.id)
                        cooldownTracker.recordModelSuccess(candidateModel.id, candidateProvider.id)
                        errorBannerState.value = null

                        if (!settings.privacyModeEnabled) {
                            messageSaved = true
                            chatDao.upsertMessage(
                                MessageEntity(
                                    id = assistantMsgId,
                                    conversationId = convId,
                                    role = MessageRole.ASSISTANT.name,
                                    content = buffer.toString(),
                                    timestamp = end,
                                    modelId = candidateModel.id,
                                    modelName = candidateModel.displayName,
                                    providerId = candidateProvider.id,
                                    providerName = candidateProvider.displayName,
                                    inputTokens = event?.inputTokens,
                                    outputTokens = event?.outputTokens,
                                    totalTokens = event?.totalTokens,
                                    cachedTokens = event?.cachedTokens,
                                    reasoningTokens = event?.reasoningTokens,
                                    isTokenUsageEstimated = event?.isTokenUsageEstimated ?: true,
                                    responseTimeMs = duration,
                                    timeToFirstTokenMs = ttft,
                                    tokensPerSecond = tps,
                                    estimatedCostUsd = cost,
                                    routingMode = decision.mode.name,
                                    routingReason = activeReason,
                                    isError = false,
                                    errorMessage = null
                                )
                            )
                            val existingConv = chatDao.getConversation(convId)
                            chatDao.upsertConversation(
                                ConversationEntity(
                                    id = convId,
                                    title = existingConv?.title ?: trimmed.take(48),
                                    createdAt = existingConv?.createdAt ?: now,
                                    updatedAt = end,
                                    lastMessagePreview = buffer.toString().take(80),
                                    selectedModelId = candidateModel.id,
                                    selectedProviderId = candidateProvider.id,
                                    routingMode = decision.mode.name,
                                    messageCount = history.size + 1
                                )
                            )
                        }

                        analyticsRepository.recordRequest(
                            RequestLog(
                                requestId = requestId,
                                conversationId = convId,
                                messageId = assistantMsgId,
                                providerId = candidateProvider.id,
                                modelId = candidateModel.id,
                                apiKeyAlias = activeAlias,
                                requestTimestamp = requestStart,
                                completionTimestamp = end,
                                inputTokens = event?.inputTokens,
                                outputTokens = event?.outputTokens,
                                totalTokens = event?.totalTokens,
                                cachedTokens = event?.cachedTokens,
                                reasoningTokens = event?.reasoningTokens,
                                isTokenUsageEstimated = event?.isTokenUsageEstimated ?: true,
                                timeToFirstTokenMs = ttft,
                                totalDurationMs = duration,
                                tokensPerSecond = tps,
                                estimatedCostUsd = cost,
                                status = RequestStatus.SUCCESS,
                                routingMode = decision.mode,
                                routingReason = activeReason,
                                retryCount = attemptIdx,
                                fallbackFromModelId = if (attemptIdx > 0) decision.selectedModel.id else null
                            )
                        )
                        break
                    } else if (attemptIdx == candidates.lastIndex) {
                        errorBannerState.value = lastErrorMessage ?: "All Auto models failed to respond."
                    }
                }
            } catch (_: CancellationException) {
                if (buffer.isNotEmpty() && !settings.privacyModeEnabled) {
                    chatDao.upsertMessage(
                        MessageEntity(
                            id = assistantMsgId,
                            conversationId = convId,
                            role = MessageRole.ASSISTANT.name,
                            content = buffer.toString(),
                            timestamp = System.currentTimeMillis(),
                            modelId = activeModel.id,
                            modelName = activeModel.displayName,
                            providerId = activeProvider.id,
                            providerName = activeProvider.displayName,
                            inputTokens = null,
                            outputTokens = null,
                            totalTokens = null,
                            cachedTokens = null,
                            reasoningTokens = null,
                            isTokenUsageEstimated = true,
                            responseTimeMs = System.currentTimeMillis() - requestStart,
                            timeToFirstTokenMs = firstTokenTime?.let { it - requestStart },
                            tokensPerSecond = null,
                            estimatedCostUsd = null,
                            routingMode = decision.mode.name,
                            routingReason = activeReason,
                            isError = false,
                            errorMessage = null
                        )
                    )
                }
                analyticsRepository.recordRequest(
                    RequestLog(
                        requestId = requestId,
                        conversationId = convId,
                        messageId = null,
                        providerId = activeProvider.id,
                        modelId = activeModel.id,
                        apiKeyAlias = activeAlias,
                        requestTimestamp = requestStart,
                        completionTimestamp = System.currentTimeMillis(),
                        inputTokens = null,
                        outputTokens = null,
                        totalTokens = null,
                        status = RequestStatus.CANCELLED,
                        errorCategory = ErrorCategory.CANCELLED,
                        routingMode = decision.mode,
                        routingReason = activeReason
                    )
                )
            } finally {
                if (buffer.isNotEmpty()) {
                    val finalMsg = ChatMessage(
                        id = assistantMsgId,
                        conversationId = convId,
                        role = MessageRole.ASSISTANT,
                        content = buffer.toString(),
                        timestamp = System.currentTimeMillis(),
                        metadata = MessageMetadata(
                            modelId = activeModel.id,
                            modelName = activeModel.displayName,
                            providerId = activeProvider.id,
                            providerName = activeProvider.displayName,
                            routingMode = decision.mode,
                            routingReason = activeReason
                        )
                    )
                    sessionMessages.value = sessionMessages.value + finalMsg
                }
                if (!messageSaved && buffer.isNotEmpty() && !settings.privacyModeEnabled) {
                    withContext(NonCancellable) {
                        chatDao.upsertMessage(
                            MessageEntity(
                                id = assistantMsgId,
                                conversationId = convId,
                                role = MessageRole.ASSISTANT.name,
                                content = buffer.toString(),
                                timestamp = System.currentTimeMillis(),
                                modelId = activeModel.id,
                                modelName = activeModel.displayName,
                                providerId = activeProvider.id,
                                providerName = activeProvider.displayName,
                                inputTokens = null,
                                outputTokens = null,
                                totalTokens = null,
                                cachedTokens = null,
                                reasoningTokens = null,
                                isTokenUsageEstimated = true,
                                responseTimeMs = System.currentTimeMillis() - requestStart,
                                timeToFirstTokenMs = firstTokenTime?.let { it - requestStart },
                                tokensPerSecond = null,
                                estimatedCostUsd = null,
                                routingMode = decision.mode.name,
                                routingReason = decision.reason,
                                isError = false,
                                errorMessage = null
                            )
                        )
                    }
                }
                isStreamingState.value = false
                streamingContentState.value = ""
                autoSwitchStatusState.value = null
            }
        }
    }
}

internal data class SmartPlan(val messages: List<ChatMessage>, val output: Int, val context: Int,
    val original: Int, val used: Int, val summary: Int)

internal fun smartPlan(history: List<ChatMessage>, s: com.modelflow.core.model.AppSettings,
    window: Int?, maxOut: Int?, count: (String) -> Int,
    limiter: com.modelflow.core.locallm.optimization.TokenBudgetManager): SmartPlan? {
    val current = history.lastOrNull() ?: return null
    val custom = s.tokenMode == "Custom"
    val aggressive = s.tokenMode == "Aggressive"
    val cap = minOf(window?.takeIf { it > 0 } ?: 8192,
        if (custom) s.tokenBudget else if (aggressive) 4096 else 8192)
    val limit = if (custom) s.tokenRecent else if (aggressive) 6 else 12
    val threshold = if (custom) s.tokenThreshold else if (aggressive) 60 else 75
    val overhead = count(s.defaultSystemPrompt) + 12
    fun size(m: ChatMessage) = count(m.content) + 6
    val original = overhead + history.sumOf(::size)
    val room = cap - 128 - overhead - size(current)
    if (room < 64) return null
    val max = minOf(room, s.maxOutputTokens, maxOut?.takeIf { it > 0 } ?: cap,
        if (custom) s.tokenReserve else cap / 2)
    val output = if (s.tokenAdaptive) limiter.recommendOutputTokens(current.content, max).coerceAtMost(max) else max
    val input = cap - output - 128
    var used = overhead + size(current)
    var start = history.lastIndex
    while (start > 0) {
        var i = start - 1
        while (i > 0 && history[i].role != MessageRole.USER) i--
        if (history[i].role != MessageRole.USER || history.size - 1 - i > limit) break
        val extra = history.subList(i, start).sumOf(::size)
        if (used + extra > input) break
        used += extra
        start = i
    }
    val selected = history.drop(start).toMutableList()
    var summary = 0
    if (s.tokenSummary && !s.privacyModeEnabled && start > 0 && original >= input * threshold / 100) {
        val first = selected.first()
        val excerpts = mutableListOf<String>()
        for (msg in history.subList(0, start).takeLast(8).asReversed()) {
            val excerpt = msg.role.name + ": " + msg.content.trim().take(140)
            val content = "Earlier chat excerpts (reference only):\n" +
                (listOf(excerpt) + excerpts).joinToString("\n") + "\nCurrent turn:\n" + first.content
            val cost = count(content) - count(first.content)
            if (cost > minOf(384, input - used)) break
            excerpts.add(0, excerpt)
            selected[0] = first.copy(content = content)
            summary = cost
        }
    }
    return SmartPlan(selected, output, cap, original, used + summary, summary)
}

private data class OfflineUiSnapshot(
    val isOfflineMode: Boolean,
    val items: List<OfflineModelUiItem>,
    val selectedModel: OfflineCatalogModel?,
    val hardware: DeviceHardwareSnapshot,
    val storageUsedBytes: Long,
    val isLoadingModel: Boolean
)
