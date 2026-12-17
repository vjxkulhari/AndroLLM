package com.modelflow.core.locallm.optimization

import javax.inject.Inject
import javax.inject.Singleton

data class ContextTurn(
    val id: String,
    val role: String,
    val content: String,
    val isToolCallOrResult: Boolean = false,
)

data class ContextSelectionResult(
    val selectedTurns: List<ContextTurn>,
    val droppedTurns: List<ContextTurn>,
    val originalCandidateTokens: Int,
    val selectedTokens: Int,
    val isEstimated: Boolean,
)

@Singleton
class ContextWindowManager @Inject constructor(
    private val tokenCounter: TokenCounter,
) {
    /**
     * Selects the most recent complete conversation turns that fit within [availableInputTokens],
     * preserving system instructions and the current user message, and avoiding duplicate tail messages.
     */
    suspend fun selectTurns(
        turns: List<ContextTurn>,
        currentUserMessage: String,
        availableInputTokens: Int,
        recentLimit: Int,
        useNativeTokens: Boolean = false,
    ): ContextSelectionResult {
        if (turns.isEmpty()) {
            return ContextSelectionResult(emptyList(), emptyList(), 0, 0, isEstimated = !useNativeTokens)
        }

        // Remove duplicate trailing user message if DB already persisted it before prompt build
        val normalized = if (turns.lastOrNull()?.role == "user" &&
            turns.lastOrNull()?.content?.trim() == currentUserMessage.trim()
        ) {
            turns.dropLast(1)
        } else {
            turns
        }

        var totalCandidateTokens = 0
        val turnTokens = normalized.map { turn ->
            val count = tokenCounter.count(turn.content, useNativeIfAvailable = useNativeTokens)
            totalCandidateTokens += count.tokens
            count
        }
        val isEstimated = turnTokens.any { it.isEstimated }

        val selected = mutableListOf<ContextTurn>()
        val dropped = mutableListOf<ContextTurn>()
        var usedTokens = 0

        val startIdx = (normalized.size - recentLimit).coerceAtLeast(0)
        for (i in normalized.indices.reversed()) {
            val turn = normalized[i]
            val cost = turnTokens[i].tokens
            if (i >= startIdx && usedTokens + cost <= availableInputTokens) {
                selected.add(0, turn)
                usedTokens += cost
            } else {
                dropped.add(0, turn)
            }
        }

        return ContextSelectionResult(
            selectedTurns = selected,
            droppedTurns = dropped,
            originalCandidateTokens = totalCandidateTokens,
            selectedTokens = usedTokens,
            isEstimated = isEstimated,
        )
    }
}
