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
import com.modelflow.core.model.MessageMetadata
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.RequestLog
import com.modelflow.core.model.RequestStatus
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.network.ChatCompletionRequest
import com.modelflow.core.network.ProviderAdapterRegistry
import com.modelflow.core.network.StreamEvent
import com.modelflow.core.routing.ModelRouter
import com.modelflow.core.routing.ProviderCooldownTracker
import com.modelflow.core.security.ApiKeyVault
import com.modelflow.core.security.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
    val selectedModel: ModelInfo? = null,
    val routingMode: RoutingMode = RoutingMode.SMART,
    val isStreaming: Boolean = false,
    val streamingContent: String = "",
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
    private val cooldownTracker: ProviderCooldownTracker,
    private val analyticsRepository: AnalyticsRepository,
    private val costCalculator: CostCalculator
) : ViewModel() {

    private val activeConversationId = MutableStateFlow<String?>(null)
    private val sessionMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val selectedModelOverride = MutableStateFlow<Pair<String, String>?>(null)
    private val routingModeState = MutableStateFlow(RoutingMode.SMART)
    private val isStreamingState = MutableStateFlow(false)
    private val streamingContentState = MutableStateFlow("")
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

    val uiState: StateFlow<ChatUiState> = combine(
        activeConversationId,
        chatDao.observeConversations(),
        messagesFlow,
        modelDao.observeAllModels(),
        selectedModelOverride,
        routingModeState,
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
        val msgs = msgPair.first
        val memMsgs = msgPair.second
        @Suppress("UNCHECKED_CAST")
        val modelEntities = values[3] as List<com.modelflow.core.database.ModelEntity>
        @Suppress("UNCHECKED_CAST")
        val overridePair = values[4] as Pair<String, String>?
        val mode = values[5] as RoutingMode
        val streaming = values[6] as Boolean
        val streamText = values[7] as String
        val error = values[8] as String?

        val models = modelEntities.filter { it.isEnabled && it.isAvailable }.map {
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
            selectedModel = selectedModel,
            routingMode = mode,
            isStreaming = streaming,
            streamingContent = streamText,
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
            val decision = modelRouter.selectModel(
                prompt = trimmed,
                mode = routingModeState.value,
                models = models,
                providers = providers,
                performanceMap = perfMap,
                manualModelId = effectiveManual?.first,
                manualProviderId = effectiveManual?.second
            )

            if (decision == null) {
                errorBannerState.value = "No connected & enabled AI model available. Connect a provider first."
                return@launch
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

            val cred = credentialDao.getPreferredActiveCredential(decision.selectedProvider.id)
            val apiKey = cred?.let { keyVault.getKey(it.id) }
            if (cred == null || apiKey == null) {
                errorBannerState.value = "Missing valid API key for ${decision.selectedProvider.displayName}."
                return@launch
            }

            isStreamingState.value = true
            streamingContentState.value = ""
            val requestStart = System.currentTimeMillis()
            var firstTokenTime: Long? = null
            val buffer = StringBuilder()

            val requestId = UUID.randomUUID().toString()
            val assistantMsgId = UUID.randomUUID().toString()
            var messageSaved = false

            try {
                val adapter = adapterRegistry.adapterFor(decision.selectedProvider.type)
                val completionReq = ChatCompletionRequest(
                    providerType = decision.selectedProvider.type,
                    providerId = decision.selectedProvider.id,
                    baseUrl = cred.customBaseUrl ?: decision.selectedProvider.baseUrl,
                    apiKey = apiKey,
                    modelId = decision.selectedModel.id,
                    messages = history,
                    systemPrompt = settings.defaultSystemPrompt.takeIf { it.isNotBlank() },
                    temperature = settings.temperature,
                    topP = settings.topP,
                    maxOutputTokens = settings.maxOutputTokens,
                    stream = settings.streamingEnabled,
                    timeoutSeconds = settings.requestTimeoutSeconds
                )

                adapter.streamChat(completionReq).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            if (firstTokenTime == null) {
                                firstTokenTime = System.currentTimeMillis()
                            }
                            buffer.append(event.text)
                            streamingContentState.value = buffer.toString()
                        }
                        is StreamEvent.Completed -> {
                            val end = System.currentTimeMillis()
                            val duration = end - requestStart
                            val ttft = firstTokenTime?.let { it - requestStart }
                            val tps = if (event.outputTokens != null && duration > 0) {
                                event.outputTokens!! / (duration / 1000.0)
                            } else null
                            val cost = costCalculator.estimateCostUsd(
                                decision.selectedModel,
                                event.inputTokens,
                                event.outputTokens
                            )

                            cooldownTracker.recordSuccess(decision.selectedProvider.id)

                            if (!settings.privacyModeEnabled) {
                                messageSaved = true
                                chatDao.upsertMessage(
                                    MessageEntity(
                                        id = assistantMsgId,
                                        conversationId = convId,
                                        role = MessageRole.ASSISTANT.name,
                                        content = buffer.toString(),
                                        timestamp = end,
                                        modelId = decision.selectedModel.id,
                                        modelName = decision.selectedModel.displayName,
                                        providerId = decision.selectedProvider.id,
                                        providerName = decision.selectedProvider.displayName,
                                        inputTokens = event.inputTokens,
                                        outputTokens = event.outputTokens,
                                        totalTokens = event.totalTokens,
                                        cachedTokens = event.cachedTokens,
                                        reasoningTokens = event.reasoningTokens,
                                        isTokenUsageEstimated = event.isTokenUsageEstimated,
                                        responseTimeMs = duration,
                                        timeToFirstTokenMs = ttft,
                                        tokensPerSecond = tps,
                                        estimatedCostUsd = cost,
                                        routingMode = decision.mode.name,
                                        routingReason = decision.reason,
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
                                        selectedModelId = decision.selectedModel.id,
                                        selectedProviderId = decision.selectedProvider.id,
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
                                    providerId = decision.selectedProvider.id,
                                    modelId = decision.selectedModel.id,
                                    apiKeyAlias = cred.alias,
                                    requestTimestamp = requestStart,
                                    completionTimestamp = end,
                                    inputTokens = event.inputTokens,
                                    outputTokens = event.outputTokens,
                                    totalTokens = event.totalTokens,
                                    cachedTokens = event.cachedTokens,
                                    reasoningTokens = event.reasoningTokens,
                                    isTokenUsageEstimated = event.isTokenUsageEstimated,
                                    timeToFirstTokenMs = ttft,
                                    totalDurationMs = duration,
                                    tokensPerSecond = tps,
                                    estimatedCostUsd = cost,
                                    status = RequestStatus.SUCCESS,
                                    routingMode = decision.mode,
                                    routingReason = decision.reason
                                )
                            )
                        }
                        is StreamEvent.Error -> {
                            cooldownTracker.recordFailure(decision.selectedProvider.id)
                            errorBannerState.value = event.message
                            analyticsRepository.recordRequest(
                                RequestLog(
                                    requestId = requestId,
                                    conversationId = convId,
                                    messageId = null,
                                    providerId = decision.selectedProvider.id,
                                    modelId = decision.selectedModel.id,
                                    apiKeyAlias = cred.alias,
                                    requestTimestamp = requestStart,
                                    completionTimestamp = System.currentTimeMillis(),
                                    inputTokens = null,
                                    outputTokens = null,
                                    totalTokens = null,
                                    status = RequestStatus.FAILED,
                                    errorCategory = event.category,
                                    routingMode = decision.mode,
                                    routingReason = decision.reason
                                )
                            )
                        }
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
                            modelId = decision.selectedModel.id,
                            modelName = decision.selectedModel.displayName,
                            providerId = decision.selectedProvider.id,
                            providerName = decision.selectedProvider.displayName,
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
                analyticsRepository.recordRequest(
                    RequestLog(
                        requestId = requestId,
                        conversationId = convId,
                        messageId = null,
                        providerId = decision.selectedProvider.id,
                        modelId = decision.selectedModel.id,
                        apiKeyAlias = cred.alias,
                        requestTimestamp = requestStart,
                        completionTimestamp = System.currentTimeMillis(),
                        inputTokens = null,
                        outputTokens = null,
                        totalTokens = null,
                        status = RequestStatus.CANCELLED,
                        errorCategory = ErrorCategory.CANCELLED,
                        routingMode = decision.mode,
                        routingReason = decision.reason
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
                            modelId = decision.selectedModel.id,
                            modelName = decision.selectedModel.displayName,
                            providerId = decision.selectedProvider.id,
                            providerName = decision.selectedProvider.displayName,
                            routingMode = decision.mode,
                            routingReason = decision.reason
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
                                modelId = decision.selectedModel.id,
                                modelName = decision.selectedModel.displayName,
                                providerId = decision.selectedProvider.id,
                                providerName = decision.selectedProvider.displayName,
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
            }
        }
    }
}
