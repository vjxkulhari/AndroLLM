package com.modelflow.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.modelflow.core.analytics.AnalyticsRepository
import com.modelflow.core.analytics.CostCalculator
import com.modelflow.core.database.AnalyticsDao
import com.modelflow.core.database.ApiCredentialDao
import com.modelflow.core.database.ChatDao
import com.modelflow.core.database.ConversationEntity
import com.modelflow.core.database.MessageEntity
import com.modelflow.core.database.ModelHealth
import com.modelflow.core.database.catalogModels
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.model.ChatConversation
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.ConnectionStatus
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
import com.modelflow.core.model.SearchProviderType
import com.modelflow.core.model.WebSearchResponse
import com.modelflow.core.network.ChatCompletionRequest
import com.modelflow.core.network.DecisionProviderAdapter
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.StreamEvent
import com.modelflow.core.network.WebSearchClient
import com.modelflow.core.routing.ModelRouter
import com.modelflow.core.routing.ProviderCooldownTracker
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

data class PlaygroundConfig(
    val selectedModel: ModelInfo? = null, // null = Auto (fallback chain)
    val dictationModel: ModelInfo? = null, // null = Auto (fallback chain)
    val systemPrompt: String = "",
    val useCustomTemperature: Boolean = false,
    val temperature: Float = 0.7f,
    val useCustomTopP: Boolean = false,
    val topP: Float = 1.0f,
    val useCustomMaxTokens: Boolean = false,
    val maxTokens: Int = 1024,
    val webSearchEnabled: Boolean = false,
    val searchEngineId: String = "auto"
)

data class HomePlaygroundUiState(
    val activeConversationId: String? = null,
    val conversations: List<ChatConversation> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val availableModels: List<ModelInfo> = emptyList(),
    val groupedModels: List<GroupedChatModel> = emptyList(),
    val config: PlaygroundConfig = PlaygroundConfig(),
    val isStreaming: Boolean = false,
    val streamingContent: String = "",
    val errorBanner: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val chatDao: ChatDao,
    private val health: ModelHealth,
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val analyticsDao: AnalyticsDao,
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val modelRouter: ModelRouter,
    private val cooldownTracker: ProviderCooldownTracker,
    private val analyticsRepository: AnalyticsRepository,
    private val costCalculator: CostCalculator,
    private val webSearchClient: WebSearchClient,
    private val settingsDataStore: SettingsDataStore,
    private val decisionProviderAdapter: DecisionProviderAdapter
) : ViewModel() {

    private val activeConversationId = MutableStateFlow<String?>(null)
    private val sessionMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val configState = MutableStateFlow(PlaygroundConfig())
    private val isStreamingState = MutableStateFlow(false)
    private val streamingContentState = MutableStateFlow("")
    private val errorBannerState = MutableStateFlow<String?>(null)
    private var activeJob: Job? = null

    private val messagesFlow = combine(
        activeConversationId.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else chatDao.observeMessages(id)
        },
        sessionMessages
    ) { db, mem -> db to mem }

    private val activeCatalogFlow = combine(health.catalog, settingsDataStore.settingsFlow) { models, settings ->
        models.filter { it.operation == ModelCapability.CHAT }
            .catalogModels(settings.freeOnly)
    }

    val uiState: StateFlow<HomePlaygroundUiState> = combine(
        activeConversationId,
        chatDao.observeConversations(),
        messagesFlow,
        activeCatalogFlow,
        configState,
        isStreamingState,
        streamingContentState,
        errorBannerState
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val convId = values[0] as String?
        @Suppress("UNCHECKED_CAST")
        val convs = values[1] as List<ConversationEntity>
        @Suppress("UNCHECKED_CAST")
        val msgPair = values[2] as Pair<List<MessageEntity>, List<ChatMessage>>
        @Suppress("UNCHECKED_CAST")
        val ready = values[3] as List<ModelInfo>
        val cfg = values[4] as PlaygroundConfig
        val streaming = values[5] as Boolean
        val streamText = values[6] as String
        val error = values[7] as String?

        val models = ready

        val dbMapped = msgPair.first.map {
            ChatMessage(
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
                        responseTimeMs = it.responseTimeMs,
                        timeToFirstTokenMs = it.timeToFirstTokenMs,
                        estimatedCostUsd = it.estimatedCostUsd
                    )
                }
            )
        }
        val dbIds = dbMapped.map { it.id }.toSet()
        val merged = (dbMapped + msgPair.second.filter { it.conversationId == convId && it.id !in dbIds })
            .sortedBy { it.timestamp }

        HomePlaygroundUiState(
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
                    routingMode = runCatching { RoutingMode.valueOf(it.routingMode) }.getOrDefault(RoutingMode.BALANCED),
                    messageCount = it.messageCount
                )
            },
            messages = merged,
            availableModels = models,
            groupedModels = ModelGrouping.groupUniqueModels(models),
            config = cfg,
            isStreaming = streaming,
            streamingContent = streamText,
            errorBanner = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomePlaygroundUiState())

    fun updateConfig(transform: (PlaygroundConfig) -> PlaygroundConfig) {
        configState.update(transform)
    }

    fun startNewChat() {
        activeJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        activeConversationId.value = null
    }

    fun selectConversation(id: String) {
        activeJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        activeConversationId.value = id
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            chatDao.deleteConversation(id)
            if (activeConversationId.value == id) {
                sessionMessages.value = emptyList()
                activeConversationId.value = null
            }
        }
    }

    fun stopGeneration() {
        activeJob?.cancel()
        isStreamingState.value = false
    }

    fun sendMessage(promptText: String) {
        val trimmed = promptText.trim()
        if (trimmed.isEmpty() || isStreamingState.value) return

        activeJob = viewModelScope.launch {
            errorBannerState.value = null
            val cfg = configState.value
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
            val settings = settingsDataStore.settingsFlow.first()
            if (settings.isOfflineMode) {
                errorBannerState.value = "Switch to Online Mode to use the Playground."
                return@launch
            }
            val freeOnly = settings.freeOnly
            val catalog = health.catalog.first()
            val budget = settingsDataStore.budgetFlow.first()
            val atLimit = analyticsRepository.reachedHardLimit(budget)
            val models = catalog.filter { model ->
                model.operation == ModelCapability.CHAT &&
                    model.readiness.canTry && (!(freeOnly || atLimit) || model.isVerifiedFree(ProviderType.fromId(model.providerId)))
            }
            val perfMap = analyticsDao.observeModelPerformance().first().associateBy { it.modelId to it.providerId }

            val mode = when {
                cfg.selectedModel != null -> RoutingMode.MANUAL
                freeOnly -> RoutingMode.FREE_ONLY
                else -> RoutingMode.BALANCED
            }
            val advisors = catalog.filter {
                val type = ProviderType.fromId(it.providerId)
                it.operation == ModelCapability.DECISION && it.readiness.canTry &&
                    type in setOf(ProviderType.HAL_X, ProviderType.AI_SENSE) &&
                    it.scope == com.modelflow.core.database.accountScope(it.providerId, null, type.defaultBaseUrl)
            }.associateBy { ProviderType.fromId(it.providerId) }
            val useHalX = ProviderType.HAL_X in advisors
            val useAiSense = ProviderType.AI_SENSE in advisors
            val decisionAdvice = if (!freeOnly && !atLimit && mode != RoutingMode.MANUAL && (useHalX || useAiSense)) {
                decisionProviderAdapter.adviseRouting(
                    prompt = trimmed,
                    hasImageAttachment = false,
                    useHalX = useHalX,
                    useAiSense = useAiSense
                ) { type, failure ->
                    advisors[type]?.let { health.observeResult(it, failure, 0, settings.privacyModeEnabled) }
                }
            } else null

            val decision = modelRouter.selectModel(
                prompt = trimmed,
                mode = mode,
                models = models,
                providers = providers,
                performanceMap = perfMap,
                manualModelId = cfg.selectedModel?.id,
                manualProviderId = cfg.selectedModel?.providerId,
                overrideCategory = decisionAdvice?.category,
                decisionNote = decisionAdvice?.summary
            )

            if (decision == null) {
                errorBannerState.value = if (freeOnly || atLimit) "No verified free model is eligible. Check Providers and your budget."
                    else "No connected & enabled AI model available. Add a provider first."
                return@launch
            }

            val now = System.currentTimeMillis()
            val convId = activeConversationId.value ?: UUID.randomUUID().toString().also {
                activeConversationId.value = it
                if (!settings.privacyModeEnabled) chatDao.upsertConversation(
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

            val userMsgId = UUID.randomUUID().toString()
            val userMsg = ChatMessage(
                id = userMsgId,
                conversationId = convId,
                role = MessageRole.USER,
                content = trimmed,
                timestamp = now
            )
            sessionMessages.value = sessionMessages.value + userMsg
            if (!settings.privacyModeEnabled) chatDao.upsertMessage(
                MessageEntity(
                    id = userMsgId,
                    conversationId = convId,
                    role = MessageRole.USER.name,
                    content = trimmed,
                    timestamp = now,
                    modelId = null, modelName = null, providerId = null, providerName = null,
                    inputTokens = null, outputTokens = null, totalTokens = null,
                    cachedTokens = null, reasoningTokens = null, isTokenUsageEstimated = false,
                    responseTimeMs = null, timeToFirstTokenMs = null, tokensPerSecond = null,
                    estimatedCostUsd = null, routingMode = null, routingReason = null,
                    isError = false, errorMessage = null
                )
            )

            val candidates = if (decision.mode != RoutingMode.MANUAL) {
                listOf(decision.selectedModel to decision.selectedProvider) +
                    decision.fallbackCandidates.take(settings.maxAutoFallbackAttempts.coerceIn(0, 6))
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
            var activeReason = decision.reason

            try {
                val rawHistory = if (settings.privacyModeEnabled) sessionMessages.value.filter { it.conversationId == convId }
                else chatDao.getMessages(convId).map {
                    ChatMessage(
                        id = it.id,
                        conversationId = it.conversationId,
                        role = runCatching { MessageRole.valueOf(it.role) }.getOrDefault(MessageRole.USER),
                        content = it.content,
                        timestamp = it.timestamp
                    )
                }

                val history = if (cfg.webSearchEnabled) {
                    val searchSettings = settingsDataStore.settingsFlow.first()
                    val enabledEngines = buildList {
                        if (searchSettings.parallelSearchEnabled) add(SearchProviderType.PARALLEL)
                        if (searchSettings.keenableSearchEnabled) add(SearchProviderType.KEENABLE)
                    }
                    val enginesToTry = when (cfg.searchEngineId) {
                        SearchProviderType.PARALLEL.id -> enabledEngines.filter { it == SearchProviderType.PARALLEL }
                        SearchProviderType.KEENABLE.id -> enabledEngines.filter { it == SearchProviderType.KEENABLE }
                        else -> enabledEngines
                    }
                    var searchResp: WebSearchResponse? = null
                    for (engine in enginesToTry) {
                        val res = webSearchClient.search(engine, trimmed)
                        val found = res.getOrNull()
                        if (found != null && found.results.isNotEmpty()) {
                            searchResp = found
                            break
                        }
                    }
                    if (searchResp != null) {
                        val grounded = webSearchClient.buildGroundedPrompt(trimmed, searchResp)
                        rawHistory.map { msg ->
                            if (msg.id == userMsgId) msg.copy(content = grounded) else msg
                        }
                    } else {
                        rawHistory
                    }
                } else {
                    rawHistory
                }

                var lastErrorMessage: String? = null
                for ((attemptIdx, candidate) in candidates.withIndex()) {
                    val (candidateModel, candidateProvider) = candidate
                    val cred = credentialDao.getPreferredActiveCredential(candidateProvider.id)
                    val latest = settingsDataStore.settingsFlow.first()
                    if (latest.isOfflineMode || latest.privacyModeEnabled != settings.privacyModeEnabled) break
                    val endpoint = health.currentEndpoint(candidateModel, cred,
                        freeOnly || latest.freeOnly || atLimit ||
                            analyticsRepository.reachedHardLimit(settingsDataStore.budgetFlow.first()),
                        decision.mode != RoutingMode.MANUAL || attemptIdx > 0)
                    if (endpoint == null || cooldownTracker.isInCooldown(candidateModel.scope)) {
                        lastErrorMessage = "Model access changed. Refresh Providers and retry."
                        if (attemptIdx == candidates.lastIndex) errorBannerState.value = lastErrorMessage
                        continue
                    }
                    val apiKey = cred?.let { keyVault.getKey(it.id) }.orEmpty()
                    if (candidateProvider.type.requiresApiKey && (cred == null || apiKey.isBlank())) {
                        lastErrorMessage = "Missing API key for ${candidateProvider.displayName}."
                        continue
                    }

                    activeModel = candidateModel
                    activeProvider = candidateProvider
                    activeReason = when {
                        attemptIdx == 0 -> decision.reason
                        decision.mode == RoutingMode.MANUAL ->
                            "${candidateModel.displayName} shifted to ${candidateProvider.displayName} (provider failover)."
                        else ->
                            "Auto shifted from ${decision.selectedModel.displayName} to ${candidateModel.displayName}."
                    }

                    buffer.clear()
                    streamingContentState.value = ""
                    firstTokenTime = null
                    requestStart = System.currentTimeMillis()
                    requestId = UUID.randomUUID().toString()

                    var failure = ErrorCategory.UNKNOWN
                    var retryMs: Long? = null
                    var attemptSuccess = false
                    var attemptFailed = false
                    var completedEvent: StreamEvent.Completed? = null

                    val adapter = adapterRegistry.adapterFor(candidateProvider.type)
                    adapter.streamChat(
                        ChatCompletionRequest(
                            providerType = candidateProvider.type,
                            providerId = candidateProvider.id,
                            baseUrl = endpoint,
                            apiKey = apiKey,
                            modelId = candidateModel.id,
                            messages = history,
                            systemPrompt = cfg.systemPrompt.takeIf { it.isNotBlank() },
                            temperature = if (cfg.useCustomTemperature) cfg.temperature else null,
                            topP = if (cfg.useCustomTopP) cfg.topP else null,
                            maxOutputTokens = if (cfg.useCustomMaxTokens) cfg.maxTokens else null
                        )
                    ).collect { event ->
                        when (event) {
                            is StreamEvent.Delta -> {
                                if (firstTokenTime == null) firstTokenTime = System.currentTimeMillis()
                                buffer.append(event.text)
                                streamingContentState.value = buffer.toString()
                            }
                            is StreamEvent.Completed -> {
                                if (buffer.toString().isNotBlank()) {
                                    attemptSuccess = true
                                    completedEvent = event
                                } else {
                                    attemptFailed = true
                                    lastErrorMessage = "No reply received from ${candidateModel.displayName}."
                                    cooldownTracker.recordFailure(candidateModel.scope)
                                }
                            }
                            is StreamEvent.Error -> {
                                attemptFailed = true
                                lastErrorMessage = event.message
                                failure = event.category
                                retryMs = event.retryMs
                                if (event.category in listOf(ErrorCategory.SERVER_ERROR, ErrorCategory.NETWORK_UNAVAILABLE))
                                    cooldownTracker.recordFailure(candidateModel.scope)
                            }
                        }
                    }

                    if (!attemptSuccess && !attemptFailed) {
                        if (buffer.toString().isNotBlank()) {
                            attemptSuccess = true
                        } else {
                            lastErrorMessage = "No reply received from ${candidateModel.displayName}."
                            cooldownTracker.recordFailure(candidateModel.scope)
                        }
                    }

                    health.observeResult(candidateModel, if (attemptSuccess) null else failure,
                        System.currentTimeMillis() - requestStart,
                        settings.privacyModeEnabled || settingsDataStore.settingsFlow.first().privacyModeEnabled, retryMs)
                    if (attemptSuccess) {
                        val event = completedEvent
                        val end = System.currentTimeMillis()
                        val duration = end - requestStart
                        val ttft = firstTokenTime?.let { it - requestStart }
                        val cost = costCalculator.estimateCostUsd(candidateModel, event?.inputTokens, event?.outputTokens)
                        cooldownTracker.recordSuccess(candidateModel.scope)
                        errorBannerState.value = null
                        messageSaved = true
                        if (!settings.privacyModeEnabled) chatDao.upsertMessage(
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
                                tokensPerSecond = null,
                                estimatedCostUsd = cost,
                                routingMode = decision.mode.name,
                                routingReason = activeReason,
                                isError = false,
                                errorMessage = null
                            )
                        )
                        val existingConv = chatDao.getConversation(convId)
                        if (!settings.privacyModeEnabled) chatDao.upsertConversation(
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
                        if (!settings.privacyModeEnabled) analyticsRepository.recordRequest(
                            RequestLog(
                                requestId = requestId,
                                conversationId = convId,
                                messageId = assistantMsgId,
                                providerId = candidateProvider.id,
                                modelId = candidateModel.id,
                                apiKeyAlias = cred?.alias ?: "Keyless",
                                requestTimestamp = requestStart,
                                completionTimestamp = end,
                                inputTokens = event?.inputTokens,
                                outputTokens = event?.outputTokens,
                                totalTokens = event?.totalTokens,
                                timeToFirstTokenMs = ttft,
                                totalDurationMs = duration,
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
            } finally {
                if (buffer.isNotEmpty()) {
                    val finalMsg = ChatMessage(
                        id = assistantMsgId,
                        conversationId = convId,
                        role = MessageRole.ASSISTANT,
                        content = buffer.toString(),
                        timestamp = System.currentTimeMillis()
                    )
                    sessionMessages.value = sessionMessages.value + finalMsg
                    if (!messageSaved) {
                        withContext(NonCancellable) {
                            if (!settings.privacyModeEnabled) chatDao.upsertMessage(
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
                                    inputTokens = null, outputTokens = null, totalTokens = null,
                                    cachedTokens = null, reasoningTokens = null, isTokenUsageEstimated = true,
                                    responseTimeMs = System.currentTimeMillis() - requestStart,
                                    timeToFirstTokenMs = firstTokenTime?.let { it - requestStart },
                                    tokensPerSecond = null, estimatedCostUsd = null,
                                    routingMode = decision.mode.name, routingReason = activeReason,
                                    isError = false, errorMessage = null
                                )
                            )
                        }
                    }
                }
                isStreamingState.value = false
                streamingContentState.value = ""
            }
        }
    }
}
