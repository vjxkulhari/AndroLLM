package com.modelflow.core.network

import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.MessageRole
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiHordeProviderAdapter @Inject constructor(
    private val baseClient: OkHttpClient,
    private val json: Json
) : AiProviderAdapter {

    override fun supports(providerType: ProviderType): Boolean = providerType == ProviderType.AI_HORDE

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
                .url("${normalizedBase}status/models?type=text")
                .header("Client-Agent", "AndroLLM:1.0.1:github.com/vjxkulhari/AndroLLM")
                .get()
                .build()

            baseClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw ApiHttpException(response.code, mapHttpError(response.code))
                }
                val body = response.body?.string().orEmpty()
                val arr = json.parseToJsonElement(body).jsonArray
                arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    if (name.trim().lowercase() !in ALLOWED_HORDE_MODEL_IDS) return@mapNotNull null
                    val count = obj["count"]?.jsonPrimitive?.intOrNull ?: 0
                    if (count <= 0) return@mapNotNull null
                    ModelInfo(
                        id = name,
                        providerId = providerId,
                        displayName = name,
                        capabilities = setOf(ModelCapability.CHAT)
                    )
                }.sortedBy { it.displayName }
            }
        }
    }

    override fun streamChat(request: ChatCompletionRequest): Flow<StreamEvent> = flow {
        val normalizedBase = ensureHttpsAndTrailingSlash(request.baseUrl)
        val effectiveKey = request.apiKey.ifBlank { ANONYMOUS_KEY }

        val promptBuilder = StringBuilder()
        if (!request.systemPrompt.isNullOrBlank()) {
            promptBuilder.append("System: ").append(request.systemPrompt).append("\n")
        }
        request.messages.forEach { msg ->
            val label = if (msg.role == MessageRole.ASSISTANT) "Assistant" else "User"
            promptBuilder.append("$label: ${msg.content}\n")
        }
        promptBuilder.append("Assistant:")

        val payload = buildJsonObject {
            put("prompt", JsonPrimitive(promptBuilder.toString()))
            put("models", buildJsonArray { add(JsonPrimitive(request.modelId)) })
            put("params", buildJsonObject {
                put("max_length", JsonPrimitive((request.maxOutputTokens ?: 512).coerceAtMost(1024)))
                request.temperature?.let { put("temperature", JsonPrimitive(it)) }
                request.topP?.let { put("top_p", JsonPrimitive(it)) }
            })
        }

        val submitReq = Request.Builder()
            .url("${normalizedBase}generate/text/async")
            .header("apikey", effectiveKey)
            .header("Client-Agent", "AndroLLM:1.0.1:github.com/vjxkulhari/AndroLLM")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val jobId = baseClient.newCall(submitReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                emit(StreamEvent.Error(mapHttpError(resp.code), "AI Horde error (HTTP ${resp.code})."))
                return@flow
            }
            val body = resp.body?.string().orEmpty()
            json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content
        }

        if (jobId.isNullOrBlank()) {
            emit(StreamEvent.Error(ErrorCategory.SERVER_ERROR, "AI Horde did not return a job ID."))
            return@flow
        }

        val maxPolls = (request.timeoutSeconds / 1.5).toInt().coerceAtLeast(20)
        repeat(maxPolls) {
            delay(1500L)
            val statusReq = Request.Builder()
                .url("${normalizedBase}generate/text/status/$jobId")
                .header("Client-Agent", "AndroLLM:1.0.1:github.com/vjxkulhari/AndroLLM")
                .get()
                .build()

            val statusJson = baseClient.newCall(statusReq).execute().use { resp ->
                if (!resp.isSuccessful) null
                else json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            } ?: return@repeat

            val faulted = statusJson["faulted"]?.jsonPrimitive?.booleanOrNull == true
            if (faulted) {
                emit(StreamEvent.Error(ErrorCategory.SERVER_ERROR, "AI Horde generation faulted."))
                return@flow
            }

            val done = statusJson["done"]?.jsonPrimitive?.booleanOrNull == true
            if (done) {
                val text = statusJson["generations"]?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("text")?.jsonPrimitive?.content.orEmpty()
                if (text.isNotEmpty()) {
                    emit(StreamEvent.Delta(text))
                }
                emit(StreamEvent.Completed(null, null, null, isTokenUsageEstimated = true))
                return@flow
            }
        }

        emit(StreamEvent.Error(ErrorCategory.TIMEOUT, "AI Horde request timed out."))
    }.catch { failure ->
        when (failure) {
            is kotlinx.coroutines.CancellationException -> throw failure
            is java.net.SocketTimeoutException ->
                emit(StreamEvent.Error(ErrorCategory.TIMEOUT, "AI Horde timed out. Try again later."))
            is java.io.IOException ->
                emit(StreamEvent.Error(ErrorCategory.NETWORK_UNAVAILABLE, "Could not reach AI Horde. Check your connection."))
            is IllegalArgumentException, is IllegalStateException ->
                emit(StreamEvent.Error(ErrorCategory.SERVER_ERROR, "AI Horde returned an invalid response."))
            else -> throw failure
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        private const val ANONYMOUS_KEY = "0000000000"
        private val ALLOWED_HORDE_MODEL_IDS = setOf(
            "koboldcpp/qwen3-1.7b",
            "koboldcpp/llama-3.2-3b-instruct",
            "aphrodite/thedrummer/skyfall-31b-v4.2",
            "glm-steam-320b-a18b-v2-3.14bpw-h6-sc-exl3",
            "koboldcpp/apertus-v1.5-8b",
            "koboldcpp/qwen3-vl-8b-instruct-q4_k_s"
        )
    }
}
