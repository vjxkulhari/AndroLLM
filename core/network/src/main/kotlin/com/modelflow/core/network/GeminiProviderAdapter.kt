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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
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
class GeminiProviderAdapter @Inject constructor(
    private val baseClient: OkHttpClient,
    private val json: Json
) : AiProviderAdapter {

    override fun supports(providerType: ProviderType): Boolean = providerType == ProviderType.GEMINI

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
            val found = mutableListOf<ModelInfo>()
            val seen = mutableSetOf<String?>()
            var page: String? = null
            do {
                check(seen.add(page)) { "Repeated catalog page" }
                val url = (normalizedBase + "models").toHttpUrl().newBuilder()
                    .addQueryParameter("pageSize", "100")
                    .apply { page?.let { addQueryParameter("pageToken", it) } }
                    .build()
                val request = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", apiKey)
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
                    val models = root["models"]?.jsonArray ?: JsonArray(emptyList())
                    page = (root["nextPageToken"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    models.mapNotNullTo(found) { elem ->
                        val obj = elem.jsonObject
                        val methods = obj["supportedGenerationMethods"]?.jsonArray
                            ?.mapNotNull { it.jsonPrimitive.content }
                            .orEmpty()
                        if ("generateContent" !in methods) return@mapNotNullTo null
                        if (obj.containsKey("deprecationTime")) return@mapNotNullTo null

                        val fullName = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNullTo null
                        val id = fullName.removePrefix("models/")
                        val displayName = obj["displayName"]?.jsonPrimitive?.content ?: id
                        if (id.isBlank() || !obj.supportsTextOutput(id) ||
                            (obj["status"] as? JsonPrimitive)?.content?.lowercase() in blockedStatuses ||
                            listOf("active", "available", "enabled", "has_access").any {
                                (obj[it] as? JsonPrimitive)?.content == "false"
                            }) return@mapNotNullTo null
                        val inputLimit = obj["inputTokenLimit"]?.jsonPrimitive?.intOrNull
                        val outputLimit = obj["outputTokenLimit"]?.jsonPrimitive?.intOrNull
                        ModelInfo(
                            id = id,
                            providerId = providerId,
                            displayName = displayName,
                            capabilities = setOf(
                                ModelCapability.CHAT,
                                ModelCapability.STREAMING,
                                ModelCapability.VISION,
                                ModelCapability.LONG_CONTEXT
                            ),
                            contextWindow = inputLimit,
                            maxOutputTokens = outputLimit
                        )
                    }
                }
            } while (page != null)
            found.distinctBy { it.id }.sortedBy { it.displayName }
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

        val contents = buildJsonArray {
            request.messages.forEach { msg ->
                val role = if (msg.role == MessageRole.ASSISTANT) "model" else "user"
                add(buildJsonObject {
                    put("role", JsonPrimitive(role))
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", JsonPrimitive(msg.content)) })
                    })
                })
            }
        }

        val payload = buildJsonObject {
            put("contents", contents)
            if (!request.systemPrompt.isNullOrBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", JsonPrimitive(request.systemPrompt)) })
                    })
                })
            }
            put("generationConfig", buildJsonObject {
                request.temperature?.let { put("temperature", JsonPrimitive(it)) }
                request.topP?.let { put("topP", JsonPrimitive(it)) }
                request.maxOutputTokens?.let { put("maxOutputTokens", JsonPrimitive(it)) }
            })
        }

        val url = "${normalizedBase}models/${request.modelId}:streamGenerateContent?alt=sse"
        val httpRequest = Request.Builder()
            .url(url)
            .header("x-goog-api-key", request.apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val client = baseClient.newBuilder()
            .readTimeout(request.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var totalTokens: Int? = null
        var completedSent = false

        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    val usage = obj["usageMetadata"] as? JsonObject
                    if (usage != null) {
                        inputTokens = usage["promptTokenCount"]?.jsonPrimitive?.intOrNull ?: inputTokens
                        outputTokens = usage["candidatesTokenCount"]?.jsonPrimitive?.intOrNull ?: outputTokens
                        totalTokens = usage["totalTokenCount"]?.jsonPrimitive?.intOrNull ?: totalTokens
                    }
                    val candidates = obj["candidates"]?.jsonArray
                    val parts = candidates?.firstOrNull()?.jsonObject
                        ?.get("content")?.jsonObject
                        ?.get("parts")?.jsonArray
                    val text = parts?.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
                    if (!text.isNullOrEmpty()) {
                        trySend(StreamEvent.Delta(text))
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (!completedSent) {
                    completedSent = true
                    trySend(StreamEvent.Completed(inputTokens, outputTokens, totalTokens))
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
                trySend(StreamEvent.Error(category, category.safeMessage(), response?.retryDelayMs()))
                close()
            }
        }

        val eventSource = EventSources.createFactory(client).newEventSource(httpRequest, listener)
        awaitClose { eventSource.cancel() }
    }
}
