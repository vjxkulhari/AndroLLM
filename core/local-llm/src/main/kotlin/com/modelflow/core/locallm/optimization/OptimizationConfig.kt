package com.modelflow.core.locallm.optimization

enum class OptimizationMode(val displayName: String) {
    OFF("Off"),
    BALANCED("Balanced"),
    AGGRESSIVE("Aggressive"),
    CUSTOM("Custom"),
}

enum class KvCachePrecision(val displayName: String, val nativeCode: Int) {
    AUTO("Auto", 0),
    F16("F16 (Default)", 1),
    Q8_0("Q8_0 (8-bit)", 2),
    Q4_0("Q4_0 (4-bit)", 3),
}

data class OptimizationConfig(
    val enabled: Boolean = true,
    val mode: OptimizationMode = OptimizationMode.BALANCED,
    val contextBudgetTokens: Int = 4096,
    val reservedOutputTokens: Int = 512,
    val safetyMarginTokens: Int = 128,
    val recentMessagesLimit: Int = 12,
    val autoSummarizationEnabled: Boolean = true,
    val summarizationThresholdRatio: Float = 0.75f,
    val kvCacheReuseEnabled: Boolean = true,
    val kvCachePrecision: KvCachePrecision = KvCachePrecision.AUTO,
    val adaptiveOutputLimitEnabled: Boolean = true,
    val showTokenUsage: Boolean = true,
) {
    fun effectiveRecentLimit(): Int = when (mode) {
        OptimizationMode.OFF -> Int.MAX_VALUE
        OptimizationMode.BALANCED -> recentMessagesLimit.coerceAtLeast(4)
        OptimizationMode.AGGRESSIVE -> (recentMessagesLimit / 2).coerceAtLeast(4)
        OptimizationMode.CUSTOM -> recentMessagesLimit.coerceAtLeast(2)
    }

    fun effectiveSummarizationThreshold(): Float = when (mode) {
        OptimizationMode.OFF -> 1.0f
        OptimizationMode.BALANCED -> summarizationThresholdRatio.coerceIn(0.5f, 0.9f)
        OptimizationMode.AGGRESSIVE -> 0.60f
        OptimizationMode.CUSTOM -> summarizationThresholdRatio.coerceIn(0.4f, 0.95f)
    }
}
