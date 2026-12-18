package com.modelflow.core.network

import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AnthropicProviderAdapter @Inject constructor(
    private val baseClient: OkHttpClient,
    private val json: Json
) : AiProviderAdapter {

    override fun supports(providerType: ProviderType): Boolean = providerType == ProviderType.ANTHROPIC

    override suspend fun validateApiKey(
        providerId: String,
        baseUrl: String,
        apiKey: String
    ): Result<Int> = discoverModels(providerId, baseUrl, apiKey).map { it.size }

    override suspend fun discoverModels(
        providerId: String,
        baseUrl: String,
        apiKey: String
    ): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedBase = ensureHttpsAndTrailingSlash(baseUrl)
            val request = Request.Builder()
                .url("${normalizedBase}models")
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .get()
                .build()

            baseClient.newCall(request).apply {
                timeout().timeout(12, java.util.concurrent.TimeUnit.SECONDS)
            }.execute().use { response ->
                if (!response.isSuccessful) {
                    throw ApiHttpException(response.code, response.providerError(), response.retryDelayMs())
                }
                val body = response.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val data = root["data"]?.jsonArray ?: JsonArray(emptyList())
                data.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val displayName = obj["display_name"]?.jsonPrimitive?.content ?: id
                    if (isNonChatOrUselessModel(id, displayName)) {
                        return@mapNotNull null
                    }
                    ModelInfo(
                        id = id,
                        providerId = providerId,
                        displayName = displayName,
                        capabilities = setOf(
                            ModelCapability.CHAT,
                            ModelCapability.STREAMING,
                            ModelCapability.VISION,
                            ModelCapability.CODING
                        )
                    )
                }.sortedBy { it.displayName }
            }
        }
    }

    override fun streamChat(request: ChatCompletionRequest): Flow<StreamEvent> = callbackFlow {
        val normalizedBase = try {
            ensureHttpsAndTrailingSlash(request.baseUrl)
        } catch (e: Exception) {
            trySend(StreamEvent.Error(ErrorCategory.UNKNOWN, e.message ?: "Invalid URL"))
            close()
            return@callbackFlow
        }

        val messagesJson = buildJsonArray {
            request.messages.filter { it.role != MessageRole.SYSTEM }.forEach { msg ->
                add(buildJsonObject {
                    put("role", JsonPrimitive(if (msg.role == MessageRole.ASSISTANT) "assistant" else "user"))
                    put("content", JsonPrimitive(msg.content))
                })
            }
        }

        val payload = buildJsonObject {
            put("model", JsonPrimitive(request.modelId))
            put("messages", messagesJson)
            put("max_tokens", JsonPrimitive(request.maxOutputTokens ?: 4096))
            put("stream", JsonPrimitive(true))
            if (!request.systemPrompt.isNullOrBlank()) {
                put("system", JsonPrimitive(request.systemPrompt))
            }
            request.temperature?.let { put("temperature", JsonPrimitive(it)) }
            request.topP?.let { put("top_p", JsonPrimitive(it)) }
        }

        val httpRequest = Request.Builder()
            .url("${normalizedBase}messages")
            .header("x-api-key", request.apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val client = baseClient.newBuilder()
            .readTimeout(request.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var completedSent = false

        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    when (obj["type"]?.jsonPrimitive?.content) {
                        "message_start" -> {
                            val usage = obj["message"]?.jsonObject?.get("usage") as? JsonObject
                            inputTokens = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: inputTokens
                        }
                        "content_block_delta" -> {
                            val delta = obj["delta"]?.jsonObject
                            val text = delta?.get("text")?.jsonPrimitive?.content
                            if (!text.isNullOrEmpty()) {
                                trySend(StreamEvent.Delta(text))
                            }
                        }
                        "message_delta" -> {
                            val usage = obj["usage"] as? JsonObject
                            outputTokens = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: outputTokens
                        }
                        "message_stop" -> {
                            if (!completedSent) {
                                completedSent = true
                                val total = if (inputTokens != null && outputTokens != null) inputTokens!! + outputTokens!! else null
                                trySend(StreamEvent.Completed(inputTokens, outputTokens, total))
                            }
                            close()
                        }
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (!completedSent) {
                    completedSent = true
                    val total = if (inputTokens != null && outputTokens != null) inputTokens!! + outputTokens!! else null
                    trySend(StreamEvent.Completed(inputTokens, outputTokens, total))
                }
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val category = when {
                    response != null -> response.providerError()
                    t is SocketTimeoutException -> ErrorCategory.TIMEOUT
                    t is IOException -> ErrorCategory.NETWORK_UNAVAILABLE
                    else -> ErrorCategory.UNKNOWN
                }
                trySend(StreamEvent.Error(category, "Anthropic request failed (${response?.code ?: category.name}).", response?.retryDelayMs()))
                close()
            }
        }

        val eventSource = EventSources.createFactory(client).newEventSource(httpRequest, listener)
        awaitClose { eventSource.cancel() }
    }

    companion object {
        private const val ANTHROPIC_VERSION = "2023-06-01"
    }
}
