package com.modelflow.core.network

import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.Readiness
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
import kotlinx.serialization.json.booleanOrNull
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
class OpenAiCompatibleAdapter @Inject constructor(
    private val baseClient: OkHttpClient,
    private val json: Json
) : AiProviderAdapter {

    override fun supports(providerType: ProviderType): Boolean = providerType.isOpenAiCompatible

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
                .apply {
                    if (apiKey.isNotBlank()) {
                        header("Authorization", "Bearer $apiKey")
                    }
                }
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
                // Kilo explicitly grants anonymous access to free models only.
                // https://kilo.ai/docs/gateway/authentication#anonymous-access
                val publicKilo = providerId == ProviderType.KILO_GATEWAY.id && apiKey.isBlank() &&
                    normalizedBase == ProviderType.KILO_GATEWAY.defaultBaseUrl
                // OVH publishes a separate anonymous rate limit per model. Only use its
                // official endpoint's explicit zero-cost text completions as public evidence.
                val publicOvh = providerId == ProviderType.OVH_AI.id && apiKey.isBlank() &&
                    normalizedBase == ProviderType.OVH_AI.defaultBaseUrl
                val expiresAt = System.currentTimeMillis() + 15 * 60_000L
                data.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val isActive = obj["active"]?.jsonPrimitive?.booleanOrNull
                    val isDeprecated = obj["deprecated"]?.jsonPrimitive?.booleanOrNull == true
                    val status = obj["status"]?.jsonPrimitive?.content?.lowercase()
                    if (isActive == false || isDeprecated || status in blockedStatuses ||
                        listOf("available", "is_available", "enabled", "has_access").any {
                            (obj[it] as? JsonPrimitive)?.booleanOrNull == false
                        }) {
                        return@mapNotNull null
                    }
                    val modelType = obj["type"]?.jsonPrimitive?.content?.lowercase()
                    if (id.isBlank() || modelType in NON_CHAT_OBJECT_TYPES ||
                        !obj.supportsTextOutput(id))
                        return@mapNotNull null
                    val contextLen = obj["context_length"]?.jsonPrimitive?.content?.toIntOrNull()
                        ?: obj["max_context_length"]?.jsonPrimitive?.content?.toIntOrNull()
                    val pricingObj = runCatching { obj["pricing"]?.jsonObject }.getOrNull()
                    val promptPricePerToken = pricingObj?.get("prompt")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val completionPricePerToken = pricingObj?.get("completion")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val completionLimit = (obj["max_completion_tokens"] as? JsonPrimitive)?.intOrNull
                    val freeKilo = publicKilo && (obj["isFree"] as? JsonPrimitive)?.booleanOrNull == true &&
                        pricingObj != null && "prompt" in pricingObj && "completion" in pricingObj &&
                        pricingObj.values.all { (it as? JsonPrimitive)?.content?.toBigDecimalOrNull()?.signum() == 0 }
                    val freeOvh = publicOvh && (completionLimit ?: 0) > 0 && isZeroCostOvh(pricingObj)
                    val inputPerMillion = promptPricePerToken?.times(1_000_000.0)
                    val outputPerMillion = completionPricePerToken?.times(1_000_000.0)
                    ModelInfo(
                        id = id,
                        providerId = providerId,
                        displayName = id,
                        capabilities = inferCapabilities(id),
                        contextWindow = contextLen,
                        maxOutputTokens = completionLimit?.takeIf { it > 0 },
                        inputPricePerMillionUsd = inputPerMillion,
                        outputPricePerMillionUsd = outputPerMillion,
                        readiness = if (freeKilo || freeOvh) Readiness.READY else Readiness.UNVERIFIED,
                        zeroCostUntil = when {
                            freeKilo || freeOvh -> expiresAt
                            providerId == ProviderType.OPENROUTER.id -> routerZeroCost(normalizedBase, id, pricingObj)
                            else -> 0L
                        }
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
            if (!request.systemPrompt.isNullOrBlank()) {
                add(buildJsonObject {
                    put("role", JsonPrimitive("system"))
                    put("content", JsonPrimitive(request.systemPrompt))
                })
            }
            request.messages.forEach { msg ->
                add(buildJsonObject {
                    put(
                        "role",
                        JsonPrimitive(
                            when (msg.role) {
                                MessageRole.USER -> "user"
                                MessageRole.ASSISTANT -> "assistant"
                                MessageRole.SYSTEM -> "system"
                            }
                        )
                    )
                    put("content", JsonPrimitive(msg.content))
                })
            }
        }

        val payload = buildJsonObject {
            put("model", JsonPrimitive(request.modelId))
            put("messages", messagesJson)
            put("stream", JsonPrimitive(true))
            request.temperature?.let { put("temperature", JsonPrimitive(it)) }
            request.topP?.let { put("top_p", JsonPrimitive(it)) }
            request.maxOutputTokens?.let { put("max_tokens", JsonPrimitive(it)) }
            put("stream_options", buildJsonObject { put("include_usage", JsonPrimitive(true)) })
        }

        val httpRequest = Request.Builder()
            .url("${normalizedBase}chat/completions")
            .apply {
                if (request.apiKey.isNotBlank()) {
                    header("Authorization", "Bearer ${request.apiKey}")
                }
            }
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
                if (data == "[DONE]") {
                    if (!completedSent) {
                        completedSent = true
                        trySend(StreamEvent.Completed(inputTokens, outputTokens, totalTokens))
                    }
                    close()
                    return
                }
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    if (obj["error"] is JsonObject) {
                        val error = obj["error"]!!.jsonObject
                        val category = providerError((error["code"] as? JsonPrimitive)?.intOrNull ?: 400, data)
                        completedSent = true
                        trySend(StreamEvent.Error(category, category.safeMessage()))
                        close()
                        return
                    }
                    val usage = obj["usage"] as? JsonObject
                    if (usage != null) {
                        inputTokens = usage["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: inputTokens
                        outputTokens = usage["completion_tokens"]?.jsonPrimitive?.intOrNull ?: outputTokens
                        totalTokens = usage["total_tokens"]?.jsonPrimitive?.intOrNull ?: totalTokens
                    }
                    val choices = obj["choices"]?.jsonArray
                    val delta = choices?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject
                    val content = delta?.get("content")?.jsonPrimitive?.content
                    if (!content.isNullOrEmpty()) {
                        trySend(StreamEvent.Delta(content))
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

    private fun inferCapabilities(modelId: String): Set<ModelCapability> {
        val lower = modelId.lowercase()
        val caps = mutableSetOf(ModelCapability.CHAT, ModelCapability.STREAMING)
        if ("vision" in lower || "4o" in lower || "vl" in lower || "pixtral" in lower) {
            caps.add(ModelCapability.VISION)
        }
        if ("code" in lower || "coder" in lower || "codestral" in lower) {
            caps.add(ModelCapability.CODING)
        }
        if ("o1" in lower || "o3" in lower || "r1" in lower || "reason" in lower) {
            caps.add(ModelCapability.REASONING)
        }
        return caps
    }

    companion object {
        private val NON_CHAT_OBJECT_TYPES = setOf(
            "embedding",
            "embeddings",
            "image",
            "audio",
            "tts",
            "stt",
            "transcription",
            "moderation",
            "rerank",
            "video"
        )
    }
}

internal fun JsonObject.supportsTextOutput(id: String): Boolean {
    val arch = this["architecture"] as? JsonObject
    val modalities = (arch?.get("output_modalities") ?: this["output_modalities"]
        ?: this["outputModalities"]) as? JsonArray
    if (!modalities.isNullOrEmpty()) return modalities.any {
        val type = (it as? JsonPrimitive) ?: (it as? JsonObject)?.get("type") as? JsonPrimitive
        type?.content.equals("text", ignoreCase = true)
    }
    // Some catalogs omit modality metadata. Keep incompatible protocols out of chat.
    return NON_CHAT_KEYWORDS.none { id.contains(it, ignoreCase = true) }
}

private val NON_CHAT_KEYWORDS = listOf(
    "embedding",
    "text-embedding",
    "rerank",
    "whisper",
    "-tts",
    "tts-",
    "/tts",
    "transcribe",
    "speech",
    "realtime",
    "audio",
    "dall-e",
    "dalle",
    "imagen",
    "veo-",
    "sora",
    "lyria",
    "flux",
    "stable-diffusion",
    "sdxl",
    "midjourney",
    "moderation",
    "llama-guard",
    "prompt-guard",
    "shieldgemma",
    "safeguard",
    "guardrail",
    "computer-use",
    "deep-research",
    "robotics",
    "learnlm",
    "nano-banana",
    "-image",
    "image-gen",
    "txt2img",
    "img2img",
    "aqa",
    "bisheng"
)

class ApiHttpException(val code: Int, val category: ErrorCategory, val retryMs: Long? = null) : Exception("HTTP $code: $category")

internal fun ensureHttpsAndTrailingSlash(url: String): String {
    val trimmed = url.trim()
    require(trimmed.startsWith("https://", ignoreCase = true)) {
        "HTTPS is required for remote AI provider endpoints."
    }
    return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
}

internal fun mapHttpError(code: Int): ErrorCategory = when (code) {
    401, 403 -> ErrorCategory.INVALID_API_KEY
    402 -> ErrorCategory.INSUFFICIENT_CREDITS
    404 -> ErrorCategory.MODEL_UNAVAILABLE
    429 -> ErrorCategory.RATE_LIMIT_EXCEEDED
    in 500..599 -> ErrorCategory.SERVER_ERROR
    else -> ErrorCategory.UNKNOWN
}
