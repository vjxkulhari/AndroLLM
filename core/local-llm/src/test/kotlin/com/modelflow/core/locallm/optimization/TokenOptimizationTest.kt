package com.modelflow.core.locallm.optimization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenOptimizationTest {

    @Test
    fun `token budget manager respects safety margin and reserved output`() {
        val manager = TokenBudgetManager()
        val available = manager.calculateAvailableInputTokens(
            actualContextSize = 4096,
            reservedOutputTokens = 512,
            safetyMarginTokens = 128,
        )
        assertEquals(3456, available)
    }

    @Test
    fun `adaptive output heuristics classify greeting, question, and code`() {
        val manager = TokenBudgetManager()
        assertEquals(64, manager.recommendOutputTokens("hello", remainingContextTokens = 2048))
        assertEquals(256, manager.recommendOutputTokens("What is photosynthesis?", remainingContextTokens = 2048))
        assertEquals(2048, manager.recommendOutputTokens("Implement a Kotlin function to sort a list", remainingContextTokens = 4096))
    }

    @Test
    fun `optimization stats calculates context usage and avoided tokens accurately`() {
        val stats = OptimizationStats(
            contextSize = 2048,
            inputTokens = 512,
            outputTokens = 128,
            originalCandidateTokens = 1000,
            optimizedPromptTokens = 512,
            cachedPrefixTokens = 400,
            newlyEvaluatedTokens = 112,
            summarizationOverheadTokens = 40,
            isEstimated = false,
        )
        assertEquals(448, stats.inputTokensAvoided)
        assertTrue(stats.contextUsagePercent > 30f && stats.contextUsagePercent < 32f)
    }
}
