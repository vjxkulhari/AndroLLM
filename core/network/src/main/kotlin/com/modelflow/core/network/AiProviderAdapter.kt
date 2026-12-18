package com.modelflow.core.network

import com.modelflow.core.model.ChatMessage
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import kotlinx.coroutines.flow.Flow

data class ChatCompletionRequest(
    val providerType: ProviderType,
    val providerId: String,
    val baseUrl: String,
    val apiKey: String,
    val modelId: String,
    val messages: List<ChatMessage>,
    val systemPrompt: String? = null,
    val temperature: Float? = 0.7f,
    val topP: Float? = 1.0f,
    val maxOutputTokens: Int? = 4096,
    val stream: Boolean = true,
    val timeoutSeconds: Int = 60
)

sealed interface StreamEvent {
    data class Delta(val text: String) : StreamEvent
    data class Completed(
        val inputTokens: Int?,
        val outputTokens: Int?,
        val totalTokens: Int?,
        val cachedTokens: Int? = null,
        val reasoningTokens: Int? = null,
        val isTokenUsageEstimated: Boolean = false
    ) : StreamEvent
    data class Error(
        val category: ErrorCategory,
        val message: String,
        val retryMs: Long? = null
    ) : StreamEvent
}

interface AiProviderAdapter {
    fun supports(providerType: ProviderType): Boolean
    suspend fun validateApiKey(providerId: String, baseUrl: String, apiKey: String): Result<Int>
    suspend fun discoverModels(providerId: String, baseUrl: String, apiKey: String): Result<List<ModelInfo>>
    fun streamChat(request: ChatCompletionRequest): Flow<StreamEvent>
}
