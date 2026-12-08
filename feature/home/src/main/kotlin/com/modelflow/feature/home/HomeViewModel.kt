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
import com.modelflow.core.database.ModelDao
import com.modelflow.core.database.ProviderDao
import com.modelflow.core.model.ChatConversation
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.ConnectionStatus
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
    val webSearchEnabled: Boolean = false
)

data class HomePlaygroundUiState(
    val activeConversationId: String? = null,
    val conversations: List<ChatConversation> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val availableModels: List<ModelInfo> = emptyList(),
    val config: PlaygroundConfig = PlaygroundConfig(),
    val isStreaming: Boolean = false,
    val streamingContent: String = "",
    val errorBanner: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val chatDao: ChatDao,
    private val modelDao: ModelDao,
    private val providerDao: ProviderDao,
    private val credentialDao: ApiCredentialDao,
    private val analyticsDao: AnalyticsDao,
    private val keyVault: ApiKeyVault,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val modelRouter: ModelRouter,
    private val cooldownTracker: ProviderCooldownTracker,
    private val analyticsRepository: AnalyticsRepository,
    private val costCalculator: CostCalculator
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

    val uiState: StateFlow<HomePlaygroundUiState> = combine(
        activeConversationId,
        chatDao.observeConversations(),
        messagesFlow,
        modelDao.observeAllModels(),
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
        val modelEntities = values[3] as List<com.modelflow.core.database.ModelEntity>
        val cfg = values[4] as PlaygroundConfig
        val streaming = values[5] as Boolean
        val streamText = values[6] as String
        val error = values[7] as String?

        val models = modelEntities.filter { it.isEnabled && it.isAvailable }.map {
            ModelInfo(
                id = it.id,
                providerId = it.providerId,
                displayName = it.displayName,
                capabilities = it.capabilitiesCsv.split(",")
                    .mapNotNull { c -> runCatching { ModelCapability.valueOf(c) }.getOrNull() }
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
            val models = uiState.value.availableModels
            val perfMap = analyticsDao.observeModelPerformance().first().associateBy { it.modelId to it.providerId }

            val mode = if (cfg.selectedModel == null) RoutingMode.BALANCED else RoutingMode.MANUAL
            val decision = modelRouter.selectModel(
                prompt = trimmed,
                mode = mode,
                models = models,
                providers = providers,
                performanceMap = perfMap,
                manualModelId = cfg.selectedModel?.id,
                manualProviderId = cfg.selectedModel?.providerId
            )

            if (decision == null) {
                errorBannerState.value = "No connected & enabled AI model available. Add a provider first."
                return@launch
            }

            val now = System.currentTimeMillis()
            val convId = activeConversationId.value ?: UUID.randomUUID().toString().also {
                activeConversationId.value = it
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

            val userMsgId = UUID.randomUUID().toString()
            val userMsg = ChatMessage(
                id = userMsgId,
                conversationId = convId,
                role = MessageRole.USER,
                content = trimmed,
                timestamp = now
            )
            sessionMessages.value = sessionMessages.value + userMsg
            chatDao.upsertMessage(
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

            val cred = credentialDao.getPreferredActiveCredential(decision.selectedProvider.id)
            val apiKey = cred?.let { keyVault.getKey(it.id) }
            if (cred == null || apiKey == null) {
                errorBannerState.value = "Missing API key for ${decision.selectedProvider.displayName}."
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
                val history = chatDao.getMessages(convId).map {
                    ChatMessage(
                        id = it.id,
                        conversationId = it.conversationId,
                        role = runCatching { MessageRole.valueOf(it.role) }.getOrDefault(MessageRole.USER),
                        content = it.content,
                        timestamp = it.timestamp
                    )
                }
                val adapter = adapterRegistry.adapterFor(decision.selectedProvider.type)
                adapter.streamChat(
                    ChatCompletionRequest(
                        providerType = decision.selectedProvider.type,
                        providerId = decision.selectedProvider.id,
                        baseUrl = cred.customBaseUrl ?: decision.selectedProvider.baseUrl,
                        apiKey = apiKey,
                        modelId = decision.selectedModel.id,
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
                            val end = System.currentTimeMillis()
                            val duration = end - requestStart
                            val ttft = firstTokenTime?.let { it - requestStart }
                            val cost = costCalculator.estimateCostUsd(decision.selectedModel, event.inputTokens, event.outputTokens)
                            cooldownTracker.recordSuccess(decision.selectedProvider.id)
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
                                    tokensPerSecond = null,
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
                                    timeToFirstTokenMs = ttft,
                                    totalDurationMs = duration,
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
                        }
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
                                    inputTokens = null, outputTokens = null, totalTokens = null,
                                    cachedTokens = null, reasoningTokens = null, isTokenUsageEstimated = true,
                                    responseTimeMs = System.currentTimeMillis() - requestStart,
                                    timeToFirstTokenMs = firstTokenTime?.let { it - requestStart },
                                    tokensPerSecond = null, estimatedCostUsd = null,
                                    routingMode = decision.mode.name, routingReason = decision.reason,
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
