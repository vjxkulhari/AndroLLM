package com.modelflow.core.locallm.optimization

data class OptimizationStats(
    val contextSize: Int = 2048,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val originalCandidateTokens: Int = 0,
    val optimizedPromptTokens: Int = 0,
    val cachedPrefixTokens: Int = 0,
    val newlyEvaluatedTokens: Int = 0,
    val tokensPerSecond: Float = 0f,
    val ttftMs: Long = 0L,
    val summarizationOverheadTokens: Int = 0,
    val isEstimated: Boolean = true,
) {
    val contextUsagePercent: Float
        get() = if (contextSize > 0) ((inputTokens + outputTokens).toFloat() / contextSize.toFloat() * 100f).coerceIn(0f, 100f) else 0f

    val inputTokensAvoided: Int
        get() = (originalCandidateTokens - optimizedPromptTokens - summarizationOverheadTokens).coerceAtLeast(0)
}
