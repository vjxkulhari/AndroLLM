package com.modelflow.core.network

import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.security.KeystoreCryptoManager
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

            baseClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw ApiHttpException(response.code, mapHttpError(response.code))
                }
                val body = response.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val data = root["data"]?.jsonArray ?: JsonArray(emptyList())
                val isKiloGateway = providerId == ProviderType.KILO_GATEWAY.id ||
                    normalizedBase.contains("kilo.ai", ignoreCase = true)
                val isOvhAi = providerId == ProviderType.OVH_AI.id ||
                    normalizedBase.contains("ovh.net", ignoreCase = true)
                data.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val isActive = obj["active"]?.jsonPrimitive?.booleanOrNull
                    val isDeprecated = obj["deprecated"]?.jsonPrimitive?.booleanOrNull == true
                    val status = obj["status"]?.jsonPrimitive?.content?.lowercase()
                    if (isActive == false || isDeprecated || status == "deprecated" || status == "discontinued") {
                        return@mapNotNull null
                    }
                    val lower = id.lowercase()
                    when {
                        isKiloGateway -> {
                            if (lower !in ALLOWED_KILO_MODEL_IDS) return@mapNotNull null
                        }
                        isOvhAi -> {
                            if (lower !in ALLOWED_OVH_MODEL_IDS) return@mapNotNull null
                        }
                        else -> {
                            val modelType = obj["type"]?.jsonPrimitive?.content?.lowercase()
                            if (modelType in NON_CHAT_OBJECT_TYPES || isNonChatOrUselessModel(id)) {
                                return@mapNotNull null
                            }
                        }
                    }
                    val contextLen = obj["context_length"]?.jsonPrimitive?.content?.toIntOrNull()
                        ?: obj["max_context_length"]?.jsonPrimitive?.content?.toIntOrNull()
                    val pricingObj = runCatching { obj["pricing"]?.jsonObject }.getOrNull()
                    val promptPricePerToken = pricingObj?.get("prompt")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val completionPricePerToken = pricingObj?.get("completion")?.jsonPrimitive?.content?.toDoubleOrNull()
                    val inputPerMillion = promptPricePerToken?.times(1_000_000.0)
                    val outputPerMillion = completionPricePerToken?.times(1_000_000.0)
                    ModelInfo(
                        id = id,
                        providerId = providerId,
                        displayName = id,
                        capabilities = inferCapabilities(id),
                        contextWindow = contextLen,
                        inputPricePerMillionUsd = inputPerMillion,
                        outputPricePerMillionUsd = outputPerMillion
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
                    response != null -> mapHttpError(response.code)
                    t is SocketTimeoutException -> ErrorCategory.TIMEOUT
                    t is IOException -> ErrorCategory.NETWORK_UNAVAILABLE
                    else -> ErrorCategory.UNKNOWN
                }
                val rawErrBody = runCatching { response?.body?.string() }.getOrNull().orEmpty()
                val parsedApiMsg = runCatching {
                    json.parseToJsonElement(rawErrBody).jsonObject["error"]
                        ?.jsonObject?.get("message")?.jsonPrimitive?.content
                }.getOrNull()
                val msg = when (category) {
                    ErrorCategory.INVALID_API_KEY -> "Invalid API key or unauthorized access."
                    ErrorCategory.RATE_LIMIT_EXCEEDED -> "Rate limit exceeded. Please wait or switch models."
                    ErrorCategory.INSUFFICIENT_CREDITS -> "Insufficient API credits for this provider."
                    ErrorCategory.TIMEOUT -> "Request timed out."
                    ErrorCategory.NETWORK_UNAVAILABLE -> "Network unavailable. Check your connection."
                    else -> {
                        val detail = parsedApiMsg ?: t?.message ?: "HTTP ${response?.code ?: "error"}"
                        KeystoreCryptoManager.redactSecrets("Provider error: $detail")
                    }
                }
                trySend(StreamEvent.Error(category, msg))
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
        private val ALLOWED_KILO_MODEL_IDS = setOf(
            "kilo-auto/free",
            "baidu/ernie-5.5-flash-preview:free",
            "liquid/lfm-3-1.7b:free",
            "particle-ai/particle-1:free",
            "recursive/flint-v1.0:free",
            "nvidia/nemotron-3.5-super-vl:free",
            "nvidia/nemotron-3.5-lightning:free",
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
            "openrouter/free",
            "reflection/beam-free",
            "stealth/glyph-cluster"
        )

        private val ALLOWED_OVH_MODEL_IDS = setOf(
            "olala-v1.0-mini-7a1b",
            "olala-v1.0-summarise",
            "olala-v1.0-translate",
            "qwen3guard-gen-0.6b",
            "qwen3guard-gen-8b"
        )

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

private val DEPRECATED_MODEL_PREFIXES = listOf(
    "text-davinci",
    "code-davinci",
    "text-curie",
    "text-babbage",
    "text-ada",
    "davinci-002",
    "babbage-002",
    "gpt-3.5-turbo-instruct",
    "llama3-8b-8192",
    "llama3-70b-8192",
    "mixtral-8x7b-32768",
    "gemma-7b-it",
    "gemma2-9b-it",
    "llama-3.2-1b-preview",
    "llama-3.2-3b-preview",
    "llama-3.2-11b-vision-preview",
    "llama-3.2-90b-vision-preview",
    "gemini-1.0",
    "gemini-1.5",
    "gemini-2.0",
    "gemini-exp",
    "claude-2",
    "claude-instant"
)

internal fun isNonChatOrUselessModel(id: String, displayName: String = id): Boolean {
    val lowerId = id.trim().lowercase()
    val lowerName = displayName.trim().lowercase()
    if (lowerId == "gemini-pro" || lowerId == "gemini-pro-vision") return true
    if (DEPRECATED_MODEL_PREFIXES.any { lowerId.startsWith(it) || "/$it" in lowerId }) return true
    if (NON_CHAT_KEYWORDS.any { it in lowerId || it in lowerName }) return true
    // Skip dated/numbered Gemini snapshot duplicates when canonical alias exists
    if ((lowerId.startsWith("gemini-") || lowerId.startsWith("gemma-")) &&
        (lowerId.endsWith("-001") || lowerId.endsWith("-002"))
    ) {
        return true
    }
    return false
}

class ApiHttpException(val code: Int, val category: ErrorCategory) : Exception("HTTP $code: $category")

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
