package com.modelflow.core.locallm

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class LocalGenerationConfig(
    val contextLength: Int = 2048,
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val topP: Float = 0.9f,
    val maxOutputTokens: Int = 512,
    val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
)

sealed interface LocalStreamEvent {
    data class Token(val text: String) : LocalStreamEvent
    data class Completed(val inputTokens: Int, val outputTokens: Int) : LocalStreamEvent
    data class Error(val message: String) : LocalStreamEvent
}

@Singleton
class LocalLlmEngine @Inject constructor() {

    private var loadedModelPath: String? = null
    private var nativeHandle: Long = 0L
    private var liteRtEngine: Engine? = null
    private var liteRtConversation: Conversation? = null

    val isNativeRuntimeAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("androllm_llama")
            true
        }.getOrDefault(false)
    }

    fun loadedModel(): String? = loadedModelPath

    suspend fun loadModel(file: File, config: LocalGenerationConfig): Result<Long> = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            return@withContext Result.failure(IllegalStateException("Model file not found: ${file.name}"))
        }
        val start = System.currentTimeMillis()
        unloadModel()
        if (file.extension.equals("litertlm", ignoreCase = true)) {
            val engineResult = runCatching {
                val gpuConfig = EngineConfig(modelPath = file.absolutePath, backend = Backend.GPU())
                Engine(gpuConfig).apply { initialize() }
            }.recoverCatching {
                val cpuConfig = EngineConfig(modelPath = file.absolutePath, backend = Backend.CPU())
                Engine(cpuConfig).apply { initialize() }
            }
            val engine = engineResult.getOrElse { err ->
                return@withContext Result.failure(
                    IllegalStateException("Failed to initialize LiteRT-LM model: ${err.message}", err)
                )
            }
            liteRtEngine = engine
            liteRtConversation = engine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(
                        topK = config.topK,
                        topP = config.topP.toDouble(),
                        temperature = config.temperature.toDouble()
                    )
                )
            )
            loadedModelPath = file.absolutePath
            return@withContext Result.success(System.currentTimeMillis() - start)
        }
        if (!isNativeRuntimeAvailable) {
            return@withContext Result.failure(
                IllegalStateException("Native llama.cpp runtime (libandrollm_llama.so) is not bundled in this build.")
            )
        }
        val handle = nativeLoadModel(file.absolutePath, config.contextLength, config.threads)
        if (handle == 0L) {
            return@withContext Result.failure(IllegalStateException("Failed to initialize GGUF model in native runtime."))
        }
        nativeHandle = handle
        loadedModelPath = file.absolutePath
        Result.success(System.currentTimeMillis() - start)
    }

    fun unloadModel() {
        runCatching { liteRtConversation?.close() }
        runCatching { liteRtEngine?.close() }
        liteRtConversation = null
        liteRtEngine = null
        if (nativeHandle != 0L && isNativeRuntimeAvailable) {
            runCatching { nativeUnloadModel(nativeHandle) }
        }
        nativeHandle = 0L
        loadedModelPath = null
    }

    fun streamGenerate(prompt: String, config: LocalGenerationConfig): Flow<LocalStreamEvent> = callbackFlow {
        val conv = liteRtConversation
        if (conv != null) {
            var outputTokens = 0
            runCatching {
                conv.sendMessageAsync(Message.of(prompt)).collect { msg ->
                    val text = msg.toString()
                    if (text.isNotEmpty()) {
                        outputTokens++
                        trySend(LocalStreamEvent.Token(text))
                    }
                }
                trySend(LocalStreamEvent.Completed(inputTokens = (prompt.length / 4).coerceAtLeast(1), outputTokens = outputTokens))
            }.onFailure { err ->
                trySend(LocalStreamEvent.Error(err.message ?: "LiteRT-LM generation failed"))
            }
            close()
            awaitClose { runCatching { conv.cancelProcess() } }
            return@callbackFlow
        }
        if (!isNativeRuntimeAvailable || nativeHandle == 0L) {
            trySend(LocalStreamEvent.Error("Native llama.cpp runtime is not loaded. Install NDK build or load a valid GGUF model."))
            close()
            return@callbackFlow
        }
        var outputTokens = 0
        nativeGenerate(
            handle = nativeHandle,
            prompt = prompt,
            temperature = config.temperature,
            topK = config.topK,
            topP = config.topP,
            maxTokens = config.maxOutputTokens
        ) { token ->
            outputTokens++
            trySend(LocalStreamEvent.Token(token))
        }
        val evalStats = runCatching { nativeGetLastEvalStats(nativeHandle) }.getOrNull()
        val actualInputTokens = evalStats?.getOrNull(0)?.takeIf { it > 0 }
            ?: (prompt.length / 4).coerceAtLeast(1)
        val actualOutputTokens = evalStats?.getOrNull(3)?.takeIf { it > 0 } ?: outputTokens
        trySend(LocalStreamEvent.Completed(inputTokens = actualInputTokens, outputTokens = actualOutputTokens))
        close()
        awaitClose { stopGeneration() }
    }.flowOn(Dispatchers.IO)

    fun stopGeneration() {
        runCatching { liteRtConversation?.cancelProcess() }
        if (nativeHandle != 0L && isNativeRuntimeAvailable) {
            runCatching { nativeStopGeneration(nativeHandle) }
        }
    }

    private external fun nativeLoadModel(modelPath: String, contextLength: Int, threads: Int): Long
    private external fun nativeUnloadModel(handle: Long)
    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        temperature: Float,
        topK: Int,
        topP: Float,
        maxTokens: Int,
        onToken: (String) -> Unit
    )
    fun countTokensAccurate(text: String): Pair<Int, Boolean> {
        if (nativeHandle != 0L && isNativeRuntimeAvailable) {
            val count = runCatching { nativeCountTokens(nativeHandle, text) }.getOrDefault(-1)
            if (count >= 0) return count to false
        }
        return (text.length / 4).coerceAtLeast(1) to true
    }

    fun clearKvCache() {
        if (nativeHandle != 0L && isNativeRuntimeAvailable) {
            runCatching { nativeClearKvCache(nativeHandle) }
        }
    }

    fun getLastNativeEvalStats(): IntArray? {
        if (nativeHandle == 0L || !isNativeRuntimeAvailable) return null
        return runCatching { nativeGetLastEvalStats(nativeHandle) }.getOrNull()
    }

    private external fun nativeStopGeneration(handle: Long)
    private external fun nativeCountTokens(handle: Long, text: String): Int
    private external fun nativeClearKvCache(handle: Long)
    private external fun nativeGetLastEvalStats(handle: Long): IntArray
}
