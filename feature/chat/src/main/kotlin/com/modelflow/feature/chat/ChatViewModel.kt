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
import com.modelflow.core.model.ChatConversation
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
    val errorBanner: String? = null
)

@HiltViewModel
class ChatViewModel @Inject constructor(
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
    private val costCalculator: CostCalculator,
    private val decisionProviderAdapter: DecisionProviderAdapter
) : ViewModel() {

    private val activeConversationId = MutableStateFlow<String?>(null)
    private val sessionMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val selectedModelOverride = MutableStateFlow<Pair<String, String>?>(null)
    private val routingModeState = MutableStateFlow(RoutingMode.SMART)
    private val isStreamingState = MutableStateFlow(false)
    private val streamingContentState = MutableStateFlow("")
    private val autoSwitchStatusState = MutableStateFlow<String?>(null)
    private val errorBannerState = MutableStateFlow<String?>(null)

    private var activeStreamJob: Job? = null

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
        errorBannerState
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
            errorBanner = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatUiState())

    fun startNewChat() {
        activeStreamJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        activeConversationId.value = null
    }

    fun selectConversation(conversationId: String) {
        activeStreamJob?.cancel()
        isStreamingState.value = false
        streamingContentState.value = ""
        sessionMessages.value = emptyList()
        activeConversationId.value = conversationId
        viewModelScope.launch {
            val conv = chatDao.getConversation(conversationId) ?: return@launch
            val mode = runCatching { RoutingMode.valueOf(conv.routingMode) }.getOrDefault(RoutingMode.SMART)
            routingModeState.value = mode
            val mId = conv.selectedModelId
            val pId = conv.selectedProviderId
            if (mode == RoutingMode.MANUAL && mId != null && pId != null) {
                selectedModelOverride.value = mId to pId
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            chatDao.deleteConversation(conversationId)
            if (activeConversationId.value == conversationId) {
                activeConversationId.value = null
            }
        }
    }

    fun setRoutingMode(mode: RoutingMode) {
        routingModeState.value = mode
    }

    fun selectManualModel(model: ModelInfo) {
        selectedModelOverride.value = model.id to model.providerId
        routingModeState.value = RoutingMode.MANUAL
    }

    fun stopGeneration() {
        activeStreamJob?.cancel()
        isStreamingState.value = false
    }

    fun dismissError() {
        errorBannerState.value = null
    }

    fun sendMessage(promptText: String) {
        val trimmed = promptText.trim()
        if (trimmed.isEmpty() || isStreamingState.value) return

        activeStreamJob = viewModelScope.launch {
            errorBannerState.value = null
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
            val perfMap = analyticsDao.observeModelPerformance().first()
                .associateBy { it.modelId to it.providerId }

            val manualPair = selectedModelOverride.value
            val effectiveManual = manualPair ?: uiState.value.selectedModel?.let { it.id to it.providerId }
            val mode = routingModeState.value
            if (mode != RoutingMode.MANUAL && settings.smartAutoSwitchEnabled) {
                autoSwitchStatusState.value = "Finding fastest model..."
            }
            val useHalX = providers.any { it.type == ProviderType.HAL_X && it.isEnabled }
            val useAiSense = providers.any { it.type == ProviderType.AI_SENSE && it.isEnabled }
            val decisionAdvice = if (mode != RoutingMode.MANUAL && (useHalX || useAiSense)) {
                decisionProviderAdapter.adviseRouting(
                    prompt = trimmed,
                    hasImageAttachment = false,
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
                    if (decision.mode != RoutingMode.MANUAL && settings.smartAutoSwitchEnabled) {
                        autoSwitchStatusState.value = if (attemptIdx == 0) {
                            "Connecting to ${candidateProvider.displayName}..."
                        } else {
                            "Switching to ${candidateModel.displayName}..."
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

                    val ttftTimeoutMs = if (decision.mode != RoutingMode.MANUAL && settings.smartAutoSwitchEnabled) {
                        adaptiveTimeoutCalculator.calculateTtftTimeoutMs(
                            settings = settings,
                            model = candidateModel,
                            taskCategory = decision.taskCategory,
                            performance = perfMap[candidateModel.id to candidateProvider.id]
                        )
                    } else null

                    val adapter = adapterRegistry.adapterFor(candidateProvider.type)
                    val completionReq = ChatCompletionRequest(
                        providerType = candidateProvider.type,
                        providerId = candidateProvider.id,
                        baseUrl = cred?.customBaseUrl ?: candidateProvider.baseUrl,
                        apiKey = apiKey,
                        modelId = candidateModel.id,
                        messages = history,
                        systemPrompt = settings.defaultSystemPrompt.takeIf { it.isNotBlank() },
                        temperature = settings.temperature,
                        topP = settings.topP,
                        maxOutputTokens = settings.maxOutputTokens,
                        stream = settings.streamingEnabled,
                        timeoutSeconds = settings.requestTimeoutSeconds
                    )

                    coroutineScope {
                        var watchdogJob: Job? = null
                        val collectJob = launch {
                            adapter.streamChat(completionReq).collect { event ->
                                when (event) {
                                    is StreamEvent.Delta -> {
                                        buffer.append(event.text)
                                        if (firstTokenTime == null && buffer.toString().isNotBlank()) {
                                            firstTokenTime = System.currentTimeMillis()
                                            watchdogJob?.cancel()
                                            if (decision.mode != RoutingMode.MANUAL && settings.smartAutoSwitchEnabled) {
                                                autoSwitchStatusState.value = "Generating response..."
                                            }
                                        }
                                        streamingContentState.value = buffer.toString()
                                    }
                                    is StreamEvent.Completed -> {
                                        watchdogJob?.cancel()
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
                                        attemptFailed = true
                                        lastErrorMessage = event.message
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
                                    autoSwitchStatusState.value = "Slow response detected..."
                                    collectJob.cancel()
                                }
                            }
                        }

                        collectJob.join()
                        watchdogJob?.cancel()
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
