package com.modelflow.core.locallm.optimization

import javax.inject.Inject
import javax.inject.Singleton

data class RollingSummaryState(
    val conversationId: String,
    val summaryText: String,
    val coveredMessageCount: Int,
    val overheadTokens: Int,
)

/**
 * Incrementally summarizes older conversation turns when context usage reaches ~75%
 * of the available input budget, preserving key facts, requirements, file paths, and tasks.
 * Never deletes original messages and falls back to sliding-window selection on failure.
 */
@Singleton
class RollingSummaryManager @Inject constructor(
    private val tokenCounter: TokenCounter,
) {
    private val cache = mutableMapOf<String, RollingSummaryState>()

    fun getSummary(conversationId: String): RollingSummaryState? = cache[conversationId]

    fun invalidate(conversationId: String) {
        cache.remove(conversationId)
    }

    fun clearAll() {
        cache.clear()
    }

    fun shouldSummarize(
        currentTokens: Int,
        availableInputTokens: Int,
        config: OptimizationConfig,
    ): Boolean {
        if (!config.enabled || !config.autoSummarizationEnabled) return false
        if (availableInputTokens <= 0) return false
        return currentTokens.toFloat() / availableInputTokens.toFloat() >= config.effectiveSummarizationThreshold()
    }

    /**
     * Lightweight extractive incremental summary of dropped older turns, keeping recent turns untouched.
     * Does not invoke extra paid cloud calls or corrupt the active KV cache.
     */
    suspend fun updateIncrementalSummary(
        conversationId: String,
        droppedTurns: List<ContextTurn>,
    ): RollingSummaryState? {
        if (droppedTurns.isEmpty()) return cache[conversationId]
        val existing = cache[conversationId]
        val newlyCovered = droppedTurns.joinToString("\n") { turn ->
            val prefix = if (turn.role.equals("assistant", ignoreCase = true)) "A" else "U"
            val snippet = turn.content.trim().replace(Regex("\\s+"), " ").take(240)
            "- [$prefix] $snippet"
        }
        val combined = buildString {
            if (!existing?.summaryText.isNullOrBlank()) {
                append(existing!!.summaryText.trim())
                append('\n')
            }
            append(newlyCovered)
        }.take(2000)

        val overhead = tokenCounter.count(combined, useNativeIfAvailable = false).tokens
        val updated = RollingSummaryState(
            conversationId = conversationId,
            summaryText = combined,
            coveredMessageCount = (existing?.coveredMessageCount ?: 0) + droppedTurns.size,
            overheadTokens = overhead,
        )
        cache[conversationId] = updated
        return updated
    }
}
