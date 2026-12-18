package com.modelflow.core.model

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM
}

data class Attachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val localUri: String,
    val sizeBytes: Long
)

data class MessageMetadata(
    val modelId: String,
    val modelName: String,
    val providerId: String,
    val providerName: String,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val totalTokens: Int? = null,
    val cachedTokens: Int? = null,
    val reasoningTokens: Int? = null,
    val isTokenUsageEstimated: Boolean = false,
    val responseTimeMs: Long? = null,
    val timeToFirstTokenMs: Long? = null,
    val tokensPerSecond: Double? = null,
    val estimatedCostUsd: Double? = null,
    val routingMode: RoutingMode? = null,
    val routingReason: String? = null
)

// Private sessions keep the original bytes exclusively in memory.
class ChatImage(val prompt: String, val mimeType: String, val memory: ByteArray? = null)

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val timestamp: Long,
    val attachments: List<Attachment> = emptyList(),
    val metadata: MessageMetadata? = null,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val errorMessage: String? = null,
    val image: ChatImage? = null
)

data class ChatConversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val lastMessagePreview: String = "",
    val selectedModelId: String? = null,
    val selectedProviderId: String? = null,
    val routingMode: RoutingMode = RoutingMode.SMART,
    val messageCount: Int = 0
)
