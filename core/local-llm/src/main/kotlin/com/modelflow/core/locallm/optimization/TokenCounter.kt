package com.modelflow.core.locallm.optimization

import com.modelflow.core.locallm.LocalLlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class TokenCountResult(
    val tokens: Int,
    val isEstimated: Boolean,
)

@Singleton
class TokenCounter @Inject constructor(
    private val localLlmEngine: LocalLlmEngine,
) {
    suspend fun count(text: String, useNativeIfAvailable: Boolean = true): TokenCountResult =
        withContext(Dispatchers.Default) {
            if (text.isEmpty()) return@withContext TokenCountResult(0, isEstimated = !useNativeIfAvailable)
            if (useNativeIfAvailable) {
                val (count, estimated) = localLlmEngine.countTokensAccurate(text)
                return@withContext TokenCountResult(count, isEstimated = estimated)
            }
            TokenCountResult(estimateTokens(text), isEstimated = true)
        }

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        // Unicode-aware lightweight heuristic: CJK/Devanagari/emoji dense scripts use more tokens per char.
        var units = 0f
        for (ch in text) {
            units += when {
                ch.code > 0x2E80 -> 0.85f // CJK / emoji / non-Latin dense blocks
                ch.code in 0x0900..0x097F -> 0.65f // Devanagari (Hindi)
                else -> 0.25f // Latin / ASCII (~4 chars/token)
            }
        }
        return units.toInt().coerceAtLeast(1)
    }
}
