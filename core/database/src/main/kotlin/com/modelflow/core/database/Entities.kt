package com.modelflow.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val type: String,
    val displayName: String,
    val baseUrl: String,
    val isEnabled: Boolean,
    val connectionStatus: String,
    val availableModelsCount: Int,
    val lastSuccessfulRequestAt: Long?
)

@Entity(
    tableName = "api_credential_metadata",
    foreignKeys = [
        ForeignKey(
            entity = ProviderEntity::class,
            parentColumns = ["id"],
            childColumns = ["providerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("providerId")]
)
data class ApiCredentialMetadataEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val alias: String,
    val maskedKey: String,
    val isPreferred: Boolean,
    val isEnabled: Boolean,
    val customBaseUrl: String?,
    val createdAt: Long,
    val lastUsedAt: Long?
)

@Entity(
    tableName = "models",
    primaryKeys = ["id", "providerId"],
    foreignKeys = [
        ForeignKey(
            entity = ProviderEntity::class,
            parentColumns = ["id"],
            childColumns = ["providerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("providerId")]
)
data class ModelEntity(
    val id: String,
    val providerId: String,
    val displayName: String,
    val capabilitiesCsv: String,
    val contextWindow: Int?,
    val maxOutputTokens: Int?,
    val inputPricePerMillionUsd: Double?,
    val outputPricePerMillionUsd: Double?,
    val isEnabled: Boolean,
    val isFavorite: Boolean,
    val isExcludedFromAuto: Boolean,
    val isDefault: Boolean,
    val averageLatencyMs: Long?,
    val usageCount: Int,
    val isAvailable: Boolean,
    val autoDisableLocked: Boolean = false
)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val lastMessagePreview: String,
    val selectedModelId: String?,
    val selectedProviderId: String?,
    val routingMode: String,
    val messageCount: Int
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId"), Index("timestamp")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val modelId: String?,
    val modelName: String?,
    val providerId: String?,
    val providerName: String?,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val totalTokens: Int?,
    val cachedTokens: Int?,
    val reasoningTokens: Int?,
    val isTokenUsageEstimated: Boolean,
    val responseTimeMs: Long?,
    val timeToFirstTokenMs: Long?,
    val tokensPerSecond: Double?,
    val estimatedCostUsd: Double?,
    val routingMode: String?,
    val routingReason: String?,
    val isError: Boolean,
    val errorMessage: String?,
    val imagePrompt: String? = null,
    val imageMimeType: String? = null
)

// Keep binary data out of history queries. Small rows also fit Android's CursorWindow.
@Entity(
    tableName = "image_chunks",
    primaryKeys = ["messageId", "part"],
    foreignKeys = [ForeignKey(
        entity = MessageEntity::class,
        parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE
    )]
)
data class ImageChunk(val messageId: String, val part: Int, val bytes: ByteArray)

@Entity(
    tableName = "request_logs",
    indices = [Index("requestTimestamp"), Index("providerId"), Index("modelId"), Index("status")]
)
data class RequestLogEntity(
    @PrimaryKey val requestId: String,
    val conversationId: String?,
    val messageId: String?,
    val providerId: String,
    val modelId: String,
    val apiKeyAlias: String,
    val requestTimestamp: Long,
    val completionTimestamp: Long?,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val totalTokens: Int?,
    val cachedTokens: Int?,
    val reasoningTokens: Int?,
    val isTokenUsageEstimated: Boolean,
    val timeToFirstTokenMs: Long?,
    val totalDurationMs: Long?,
    val tokensPerSecond: Double?,
    val estimatedCostUsd: Double?,
    val status: String,
    val errorCategory: String?,
    val routingMode: String,
    val routingReason: String?,
    val retryCount: Int,
    val fallbackFromModelId: String?
)

@Entity(
    tableName = "model_performance",
    primaryKeys = ["modelId", "providerId"]
)
data class ModelPerformanceEntity(
    val modelId: String,
    val providerId: String,
    val totalRequests: Int,
    val successfulRequests: Int,
    val avgLatencyMs: Double,
    val avgTtftMs: Double,
    val avgTokensPerSecond: Double,
    val lastUpdatedAt: Long
)

@Entity(tableName = "prompt_templates")
data class PromptTemplateEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val category: String,
    val isSystemPrompt: Boolean,
    val isFavorite: Boolean,
    val createdAt: Long
)

// Contains opaque account scopes and outcome statistics only. No prompts, keys or provider errors.
@Entity(tableName = "model_health", primaryKeys = ["scope", "modelId", "operation"])
data class ModelHealthEntity(
    val scope: String,
    val modelId: String,
    val operation: String,
    val state: String = "UNVERIFIED",
    val observedAt: Long = 0,
    val validUntil: Long = 0,
    val zeroCostUntil: Long = 0,
    val successes: Int = 0,
    val attempts: Int = 0,
    val latencyMs: Long = 0,
    val lastSuccessAt: Long? = null
)
