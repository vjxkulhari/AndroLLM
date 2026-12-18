package com.modelflow.core.network

import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.TaskCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pre-routing decision advice produced by HAL-X / AI SENSE for smart Auto routing.
 */
data class DecisionAdvice(
    val category: TaskCategory,
    val summary: String
)

/**
 * Adapter for keyless decision APIs: HAL-X (`api.hal-x.ai/v1/decide`)
 * and AI SENSE (`aisenseapi.com/services/v1/decide`).
 */
@Singleton
class DecisionProviderAdapter @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json
) : AiProviderAdapter {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Classifies user prompt via enabled keyless decision engines (HAL-X / AI SENSE)
     * with a short timeout so Auto routing picks the best specialist model without delay.
     */
    suspend fun adviseRouting(
        prompt: String,
        hasImageAttachment: Boolean,
        useHalX: Boolean,
        useAiSense: Boolean,
        onResult: suspend (ProviderType, ErrorCategory?) -> Unit = { _, _ -> }
    ): DecisionAdvice? {
        if (hasImageAttachment || (!useHalX && !useAiSense)) return null
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return null

        // Fast local path for short/simple prompts: avoid unnecessary remote LLM/decision calls
        if (trimmed.length <= 80 && !trimmed.contains("```")) {
            return null
        }

        suspend fun Result<DecisionAdvice>.report(type: ProviderType): DecisionAdvice? {
            val failure = exceptionOrNull()
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            onResult(type, if (failure == null) null else (failure as? ApiHttpException)?.category
                ?: ErrorCategory.NETWORK_UNAVAILABLE)
            return getOrNull()
        }
        return withTimeoutOrNull(300L) {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val halXDeferred = if (useHalX) {
                        async {
                            runCatching {
                                val raw = executeHalX(
                                    endpoint = "${ProviderType.HAL_X.defaultBaseUrl.trimEnd('/')}/decide",
                                    apiKey = "",
                                    text = trimmed.take(1500),
                                    options = listOf("coding", "math", "reasoning", "creative", "translation", "summarization", "general")
                                )
                                val ans = json.parseToJsonElement(raw).jsonObject["answers"]
                                    ?.jsonObject?.get("decision")?.jsonObject
                                val choice = ans?.get("choice")?.jsonPrimitive?.contentOrNull.orEmpty()
                                require(choice.isNotBlank())
                                val confidence = ans?.get("confidence")?.jsonPrimitive?.doubleOrNull
                                val category = when (choice.lowercase()) {
                                    "coding" -> TaskCategory.CODING
                                    "math" -> TaskCategory.MATHEMATICS
                                    "reasoning" -> TaskCategory.REASONING
                                    "creative" -> TaskCategory.CREATIVE_WRITING
                                    "translation" -> TaskCategory.TRANSLATION
                                    "summarization" -> TaskCategory.SUMMARIZATION
                                    else -> TaskCategory.GENERAL
                                }
                                val pct = confidence?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                                DecisionAdvice(
                                    category = category,
                                    summary = "HAL-X: ${category.displayName}$pct"
                                )
                            }.report(ProviderType.HAL_X)
                        }
                    } else null

                    val aiSenseDeferred = if (useAiSense) {
                        async {
                            runCatching {
                                val raw = executeAiSense(
                                    endpoint = "${ProviderType.AI_SENSE.defaultBaseUrl.trimEnd('/')}/decide",
                                    promptText = trimmed
                                )
                                val ans = json.parseToJsonElement(raw).jsonObject["answers"]
                                    ?.jsonObject?.get("decision")?.jsonObject
                                val choice = ans?.get("choice")?.jsonPrimitive?.contentOrNull.orEmpty()
                                require(choice.isNotBlank())
                                val confidence = ans?.get("confidence")?.jsonPrimitive?.doubleOrNull
                                val category = when (choice.lowercase()) {
                                    "coding" -> TaskCategory.CODING
                                    "qa" -> TaskCategory.REASONING
                                    else -> TaskCategory.GENERAL
                                }
                                val pct = confidence?.let { " ${(it * 100).toInt()}%" }.orEmpty()
                                DecisionAdvice(
                                    category = category,
                                    summary = "AI SENSE: ${category.displayName}$pct"
                                )
                            }.report(ProviderType.AI_SENSE)
                        }
                    } else null

                    halXDeferred?.await() ?: aiSenseDeferred?.await()
                }
            }
        }
    }

    override fun supports(providerType: ProviderType): Boolean =
        providerType == ProviderType.HAL_X || providerType == ProviderType.AI_SENSE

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
            val providerType = ProviderType.fromId(providerId)
            when (providerType) {
                ProviderType.HAL_X -> {
                    listOf(
                        ModelInfo(
                            id = "thx-01",
                            providerId = providerId,
                            displayName = "HAL-X THX-01 (Decision)",
                            capabilities = setOf(ModelCapability.DECISION),
                            operation = ModelCapability.DECISION,
                            contextWindow = 8192,
                            maxOutputTokens = 1024,
                            inputPricePerMillionUsd = 0.0,
                            outputPricePerMillionUsd = 0.0,
                            isExcludedFromAuto = true
                        )
                    )
                }
                ProviderType.AI_SENSE -> {
                    listOf(
                        ModelInfo(
                            id = "aisense-decide",
                            providerId = providerId,
                            displayName = "AI SENSE (Decision Engine)",
                            capabilities = setOf(ModelCapability.DECISION),
                            operation = ModelCapability.DECISION,
                            contextWindow = 8192,
                            maxOutputTokens = 1024,
                            inputPricePerMillionUsd = 0.0,
                            outputPricePerMillionUsd = 0.0,
                            isExcludedFromAuto = true
                        )
                    )
                }
                else -> emptyList()
            }
        }
    }

    override fun streamChat(request: ChatCompletionRequest): Flow<StreamEvent> = flow {
        val lastPrompt = request.messages.lastOrNull()?.content.orEmpty().trim()
        if (lastPrompt.isEmpty()) {
            emit(StreamEvent.Error(ErrorCategory.UNKNOWN, "Prompt cannot be empty."))
            return@flow
        }
        val cleanBase = request.baseUrl.trimEnd('/')
        val result = runCatching {
            when (request.providerType) {
                ProviderType.HAL_X -> {
                    val raw = executeHalX(
                        endpoint = "$cleanBase/decide",
                        apiKey = request.apiKey,
                        text = lastPrompt,
                        options = listOf("coding", "reasoning", "question", "creative", "general")
                    )
                    formatHalXResponse(raw)
                }
                ProviderType.AI_SENSE -> {
                    val raw = executeAiSense(
                        endpoint = "$cleanBase/decide",
                        promptText = lastPrompt
                    )
                    formatAiSenseResponse(raw)
                }
                else -> error("Unsupported decision provider")
            }
        }

        result.fold(
            onSuccess = { formatted ->
                emit(StreamEvent.Delta(formatted))
                emit(
                    StreamEvent.Completed(
                        inputTokens = (lastPrompt.length / 4).coerceAtLeast(1),
                        outputTokens = (formatted.length / 4).coerceAtLeast(1),
                        totalTokens = ((lastPrompt.length + formatted.length) / 4).coerceAtLeast(2),
                        isTokenUsageEstimated = true
                    )
                )
            },
            onFailure = { err ->
                emit(
                    StreamEvent.Error(
                        category = (err as? ApiHttpException)?.category ?: ErrorCategory.SERVER_ERROR,
                        message = "Decision request failed.",
                        retryMs = (err as? ApiHttpException)?.retryMs
                    )
                )
            }
        )
    }.flowOn(Dispatchers.IO)

    private fun executeHalX(
        endpoint: String,
        apiKey: String,
        text: String,
        options: List<String>
    ): String {
        val payload = buildJsonObject {
            put("model", "thx-01")
            put("state", buildJsonObject {
                put("text", text)
            })
            put("questions", buildJsonObject {
                put("decision", buildJsonObject {
                    put("type", "choice")
                    put("instructions", "Classify and evaluate the user input")
                    put("criteria", buildJsonObject {
                        options.forEach { opt ->
                            put(opt, "Input belongs to $opt")
                        }
                    })
                })
            })
        }.toString()

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
        if (apiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $apiKey")
        }

        okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ApiHttpException(resp.code, resp.providerError(), resp.retryDelayMs())
            }
            return body
        }
    }

    private fun executeAiSense(
        endpoint: String,
        promptText: String
    ): String {
        val lower = promptText.lowercase()
        val hasCode = listOf("code", "kotlin", "python", "java", "bug", "function", "api", "script")
            .any { lower.contains(it) }
        val isQuestion = lower.contains("?") ||
            lower.startsWith("what") || lower.startsWith("how") || lower.startsWith("why")

        val payload = buildJsonObject {
            put("state", buildJsonObject {
                put("has_code", hasCode)
                put("is_question", isQuestion)
                put("length", promptText.length)
            })
            put("questions", buildJsonObject {
                put("decision", buildJsonObject {
                    put("type", "choice")
                    put("options", buildJsonObject {
                        put("coding", buildJsonArray {
                            add(buildJsonObject {
                                put("if", buildJsonObject {
                                    put("has_code", buildJsonObject { put("eq", true) })
                                })
                                put("weight", 1.2)
                            })
                        })
                        put("qa", buildJsonArray {
                            add(buildJsonObject {
                                put("if", buildJsonObject {
                                    put("is_question", buildJsonObject { put("eq", true) })
                                })
                                put("weight", 0.9)
                            })
                        })
                        put("general", buildJsonArray {
                            add(buildJsonObject {
                                put("if", buildJsonObject {
                                    put("length", buildJsonObject { put("gte", 1) })
                                })
                                put("weight", 0.5)
                            })
                        })
                    })
                })
            })
        }.toString()

        val req = Request.Builder()
            .url(endpoint)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ApiHttpException(resp.code, resp.providerError(), resp.retryDelayMs())
            }
            return body
        }
    }

    private fun formatHalXResponse(raw: String): String {
        val root = json.parseToJsonElement(raw).jsonObject
        val ans = root["answers"]?.jsonObject?.get("decision")?.jsonObject
        val choice = ans?.get("choice")?.jsonPrimitive?.contentOrNull ?: "unknown"
        val confidence = ans?.get("confidence")?.jsonPrimitive?.doubleOrNull
        val probs = ans?.get("probabilities")?.jsonObject?.entries
            ?.joinToString(", ") { "${it.key}: ${(it.value.jsonPrimitive.doubleOrNull ?: 0.0) * 100.0}%" }
            .orEmpty()
        return buildString {
            append("**HAL-X Decision (`THX-01`)**\n")
            append("- **Choice:** `$choice`\n")
            if (confidence != null) {
                append("- **Confidence:** ${"%.1f".format(confidence * 100)}%\n")
            }
            if (probs.isNotBlank()) {
                append("- **Probabilities:** $probs")
            }
        }
    }

    private fun formatAiSenseResponse(raw: String): String {
        val root = json.parseToJsonElement(raw).jsonObject
        val ans = root["answers"]?.jsonObject?.get("decision")?.jsonObject
        val choice = ans?.get("choice")?.jsonPrimitive?.contentOrNull ?: "unknown"
        val confidence = ans?.get("confidence")?.jsonPrimitive?.doubleOrNull
        val action = ans?.get("action")?.jsonPrimitive?.contentOrNull
        return buildString {
            append("**AI SENSE Decision**\n")
            append("- **Choice:** `$choice`\n")
            if (confidence != null) {
                append("- **Confidence:** ${"%.1f".format(confidence * 100)}%\n")
            }
            if (!action.isNullOrBlank()) {
                append("- **Recommended Action:** `$action`")
            }
        }
    }
}
