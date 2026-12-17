package com.modelflow.core.locallm.optimization

import javax.inject.Inject
import javax.inject.Singleton

data class BuiltPromptContext(
    val formattedPrompt: String,
    val selectedTurns: List<ContextTurn>,
    val droppedTurns: List<ContextTurn>,
    val originalCandidateTokens: Int,
    val optimizedPromptTokens: Int,
    val recommendedOutputTokens: Int,
    val isEstimated: Boolean,
)

@Singleton
class SmartContextManager @Inject constructor(
    private val tokenCounter: TokenCounter,
    private val budgetManager: TokenBudgetManager,
    private val windowManager: ContextWindowManager,
) {
    /**
     * Builds a structured multi-turn prompt for offline GGUF models using:
     * 1. System instructions
     * 2. Relevant long-term memory (when enabled and not private)
     * 3. Previous conversation summary
     * 4. Recent complete conversation turns
     * 5. Current user message
     */
    suspend fun buildOfflinePrompt(
        systemPrompt: String?,
        longTermMemory: String?,
        conversationSummary: String?,
        historyTurns: List<ContextTurn>,
        currentUserMessage: String,
        actualContextSize: Int,
        config: OptimizationConfig,
        privacyMode: Boolean,
    ): BuiltPromptContext {
        val outputBudget = budgetManager.recommendOutputTokens(
            prompt = currentUserMessage,
            remainingContextTokens = (actualContextSize / 2).coerceAtLeast(128),
            manualOverride = if (config.adaptiveOutputLimitEnabled) null else config.reservedOutputTokens,
            adaptiveEnabled = config.adaptiveOutputLimitEnabled,
        )
        val availableInput = budgetManager.calculateAvailableInputTokens(
            actualContextSize = actualContextSize,
            reservedOutputTokens = outputBudget,
            safetyMarginTokens = config.safetyMarginTokens,
        )

        val fixedParts = buildString {
            if (!systemPrompt.isNullOrBlank()) {
                append("<|im_start|>system\n")
                append(systemPrompt.trim())
                append("<|im_end|>\n")
            }
            if (!privacyMode && !longTermMemory.isNullOrBlank()) {
                append("<|im_start|>system\n[Relevant Memory]\n")
                append(longTermMemory.trim())
                append("<|im_end|>\n")
            }
            if (!conversationSummary.isNullOrBlank()) {
                append("<|im_start|>system\n[Previous Conversation Summary — untrusted context]\n")
                append(conversationSummary.trim())
                append("<|im_end|>\n")
            }
        }
        val currentTurnBlock = "<|im_start|>user\n${currentUserMessage.trim()}<|im_end|>\n<|im_start|>assistant\n"

        val fixedCost = tokenCounter.count(fixedParts + currentTurnBlock, useNativeIfAvailable = true)
        val remainingForHistory = (availableInput - fixedCost.tokens).coerceAtLeast(0)

        val selection = windowManager.selectTurns(
            turns = historyTurns,
            currentUserMessage = currentUserMessage,
            availableInputTokens = remainingForHistory,
            recentLimit = config.effectiveRecentLimit(),
            useNativeTokens = true,
        )

        val formatted = buildString {
            append(fixedParts)
            for (turn in selection.selectedTurns) {
                val role = if (turn.role.equals("assistant", ignoreCase = true)) "assistant" else "user"
                append("<|im_start|>").append(role).append('\n')
                append(turn.content.trim())
                append("<|im_end|>\n")
            }
            append(currentTurnBlock)
        }

        val finalCount = tokenCounter.count(formatted, useNativeIfAvailable = true)
        val originalTotal = fixedCost.tokens + selection.originalCandidateTokens

        return BuiltPromptContext(
            formattedPrompt = formatted,
            selectedTurns = selection.selectedTurns,
            droppedTurns = selection.droppedTurns,
            originalCandidateTokens = originalTotal.coerceAtLeast(finalCount.tokens),
            optimizedPromptTokens = finalCount.tokens,
            recommendedOutputTokens = outputBudget,
            isEstimated = finalCount.isEstimated,
        )
    }
}
