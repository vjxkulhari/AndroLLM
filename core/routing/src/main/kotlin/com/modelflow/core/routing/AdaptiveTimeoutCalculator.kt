package com.modelflow.core.routing

import com.modelflow.core.database.ModelPerformanceEntity
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.AutoSwitchTimeoutPreset
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.TaskCategory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AdaptiveTimeoutCalculator @Inject constructor() {

    fun isReasoningModel(model: ModelInfo): Boolean {
        if (ModelCapability.REASONING in model.capabilities) return true
        val lower = model.id.lowercase()
        return lower.contains("o1") ||
            lower.contains("o3") ||
            lower.contains("o4") ||
            lower.contains("r1") ||
            lower.contains("reason") ||
            lower.contains("thinking") ||
            lower.contains("qwq")
    }

    fun calculateTtftTimeoutMs(
        settings: AppSettings,
        model: ModelInfo,
        taskCategory: TaskCategory,
        performance: ModelPerformanceEntity?
    ): Long {
        return when (settings.autoSwitchTimeoutPreset) {
            AutoSwitchTimeoutPreset.ULTRA_FAST,
            AutoSwitchTimeoutPreset.FAST,
            AutoSwitchTimeoutPreset.BALANCED,
            AutoSwitchTimeoutPreset.PATIENT -> settings.autoSwitchTimeoutPreset.fixedTimeoutMs
            AutoSwitchTimeoutPreset.CUSTOM -> settings.customAutoSwitchTimeoutMs.coerceIn(1_000L, 60_000L)
            AutoSwitchTimeoutPreset.ADAPTIVE -> {
                var timeoutMs = 3_000L
                if (isReasoningModel(model)) {
                    timeoutMs += 6_000L
                }
                when (taskCategory) {
                    TaskCategory.REASONING,
                    TaskCategory.MATHEMATICS,
                    TaskCategory.CODING -> timeoutMs += 2_000L
                    TaskCategory.LONG_CONTEXT,
                    TaskCategory.DOCUMENT_ANALYSIS -> timeoutMs += 2_500L
                    else -> Unit
                }
                val historicalTtft = performance?.avgTtftMs
                if (historicalTtft != null && historicalTtft > 0.0 && (performance.successfulRequests > 0)) {
                    val buffered = (historicalTtft * 1.5).toLong()
                    timeoutMs = maxOf(timeoutMs, buffered)
                }
                timeoutMs.coerceIn(2_500L, 20_000L)
            }
        }
    }
}
