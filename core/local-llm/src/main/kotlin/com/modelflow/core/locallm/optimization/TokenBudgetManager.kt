package com.modelflow.core.locallm.optimization

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenBudgetManager @Inject constructor() {

    fun calculateAvailableInputTokens(
        actualContextSize: Int,
        reservedOutputTokens: Int,
        safetyMarginTokens: Int = 128,
    ): Int {
        val safeContext = actualContextSize.coerceAtLeast(256)
        val safeOutput = reservedOutputTokens.coerceIn(64, safeContext / 2)
        return (safeContext - safeOutput - safetyMarginTokens).coerceAtLeast(128)
    }

    /**
     * Lightweight local heuristic for adaptive output token budgeting without extra LLM calls.
     */
    fun recommendOutputTokens(
        prompt: String,
        remainingContextTokens: Int,
        manualOverride: Int? = null,
        adaptiveEnabled: Boolean = true,
    ): Int {
        val maxAllowed = remainingContextTokens.coerceAtLeast(64)
        if (manualOverride != null && manualOverride > 0) {
            return manualOverride.coerceAtMost(maxAllowed)
        }
        if (!adaptiveEnabled) {
            return 512.coerceAtMost(maxAllowed)
        }
        val lower = prompt.trim().lowercase()
        val recommended = when {
            lower.length <= 24 && (lower.startsWith("hi") || lower.startsWith("hello") ||
                lower.startsWith("hey") || lower.startsWith("namaste") || lower == "thanks" || lower == "ok") -> 64
            lower.contains("```") || lower.contains("code") || lower.contains("kotlin") ||
                lower.contains("python") || lower.contains("function") || lower.contains("implement") ||
                lower.contains("debug") || lower.contains("fix") -> 2048
            lower.contains("write a") || lower.contains("essay") || lower.contains("article") ||
                lower.contains("full ") || lower.contains("complete ") -> maxAllowed
            lower.contains("explain in detail") || lower.contains("detailed") ||
                lower.contains("step by step") || lower.contains("architecture") -> 1024
            lower.length <= 80 && lower.endsWith("?") -> 256
            else -> 512
        }
        return recommended.coerceAtMost(maxAllowed)
    }
}
