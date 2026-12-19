package com.modelflow.core.routing

import com.modelflow.core.database.ModelPerformanceEntity
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.RoutingDecision
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.model.RoutingWeights
import com.modelflow.core.model.TaskCategory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModelRouter @Inject constructor(
    private val classifier: PromptClassifier,
    private val cooldownTracker: ProviderCooldownTracker
) {
    fun selectModel(
        prompt: String,
        mode: RoutingMode,
        models: List<ModelInfo>,
        providers: List<ProviderInfo>,
        performanceMap: Map<Pair<String, String>, ModelPerformanceEntity>,
        manualModelId: String? = null,
        manualProviderId: String? = null,
        hasImageAttachment: Boolean = false,
        weights: RoutingWeights = RoutingWeights(),
        overrideCategory: TaskCategory? = null,
        decisionNote: String? = null
    ): RoutingDecision? {
        val providerById = providers.associateBy { it.id }
        val taskCategory = overrideCategory ?: classifier.classify(prompt, hasImageAttachment, prompt.length / 4)

        val eligible = models.filter { model ->
            val provider = providerById[model.providerId] ?: return@filter false
            val lower = model.id.lowercase()
            val isExcludedSpecialModel = lower.contains("whisper") ||
                lower.contains("tts") ||
                lower.contains("guard") ||
                lower.contains("embed") ||
                lower.contains("allam") ||
                lower.contains("orpheus") ||
                lower.contains("canopylabs") ||
                lower.contains("playai") ||
                lower.contains("moderation")

            provider.isEnabled &&
                model.isEnabled && model.readiness.canTry &&
                (mode != RoutingMode.FREE_ONLY || com.modelflow.core.model.ProviderModelAllowlist.isAllowed(provider.type, model.id, modelInfo = model)) &&
                model.operation in setOf(ModelCapability.CHAT, ModelCapability.VISION) &&
                model.isAvailable &&
                !isExcludedSpecialModel &&
                !cooldownTracker.isInCooldown(model.scope.ifBlank { provider.id }) &&
                (!hasImageAttachment || ModelCapability.VISION in model.capabilities)
        }

        if (eligible.isEmpty()) return null

        if (mode == RoutingMode.MANUAL && manualModelId != null && manualProviderId != null) {
            val manualModel = eligible.find { it.id == manualModelId && it.providerId == manualProviderId }
            val manualProvider = providerById[manualProviderId]
            if (manualModel != null && manualProvider != null && manualProvider.isEnabled) {
                return RoutingDecision(
                    selectedModel = manualModel,
                    selectedProvider = manualProvider,
                    mode = RoutingMode.MANUAL,
                    taskCategory = taskCategory,
                    reason = "Manually selected ${manualModel.displayName} (${manualProvider.displayName})."
                )
            }
            return null
        }

        val autoCandidates = eligible.filter { !it.isExcludedFromAuto }
        val modeCandidates = if (mode == RoutingMode.FREE_ONLY) {
            autoCandidates.filter { model ->
                val p = providerById[model.providerId] ?: return@filter false
                model.isVerifiedFree(p.type)
            }
        } else {
            autoCandidates
        }
        if (modeCandidates.isEmpty()) return null

        val scored = modeCandidates.map { model ->
            val perf = performanceMap[model.id to model.providerId]
            val speedScore = computeSpeedScore(perf)
            val costScore = computeCostScore(model, providerById[model.providerId]?.type)
            val capabilityScore = computeCapabilityScore(model, taskCategory)
            val reliabilityScore = computeReliabilityScore(perf)

            val baseScore = when (mode) {
                RoutingMode.FASTEST -> speedScore * 0.75 + reliabilityScore * 0.25
                RoutingMode.FREE_ONLY -> capabilityScore * 0.45 + speedScore * 0.30 + reliabilityScore * 0.25
                RoutingMode.ECONOMICAL -> costScore * 0.75 + reliabilityScore * 0.25
                RoutingMode.RELIABLE -> reliabilityScore * 0.70 + speedScore * 0.20 + capabilityScore * 0.10
                RoutingMode.SMART -> capabilityScore * 0.65 + reliabilityScore * 0.20 + speedScore * 0.15
                RoutingMode.BALANCED, RoutingMode.MANUAL -> {
                    speedScore * weights.speedWeight +
                        costScore * weights.costWeight +
                        capabilityScore * weights.capabilityWeight +
                        reliabilityScore * weights.reliabilityWeight
                }
            }
            val totalScore = (baseScore - cooldownTracker.timeoutPenalty(model.id, model.providerId)).coerceAtLeast(0.01)
            Triple(model, totalScore, perf == null)
        }.sortedByDescending { it.second }.sortedByDescending { it.first.readiness == com.modelflow.core.model.Readiness.READY }

        val best = scored.first()
        val bestModel = best.first
        val bestProvider = providerById.getValue(bestModel.providerId)
        val remaining = scored.drop(1)
        val prioritizedFallbacks = remaining.filter { it.first.providerId != bestModel.providerId } +
            remaining.filter { it.first.providerId == bestModel.providerId }
        val fallbacks = prioritizedFallbacks.sortedByDescending {
            it.first.readiness == com.modelflow.core.model.Readiness.READY
        }.take(6).map { it.first to providerById.getValue(it.first.providerId) }

        val categoryTag = if (!decisionNote.isNullOrBlank()) decisionNote else taskCategory.displayName
        val reason = when (mode) {
            RoutingMode.FASTEST -> "Fastest mode: selected ${bestModel.displayName} for lowest predicted latency."
            RoutingMode.FREE_ONLY -> "Free Only mode: selected verified zero-cost model ${bestModel.displayName}."
            RoutingMode.ECONOMICAL -> "Economical mode: selected ${bestModel.displayName} for lowest estimated cost."
            RoutingMode.RELIABLE -> "Reliable mode: selected ${bestModel.displayName} for highest historical success rate."
            RoutingMode.SMART -> "Smart mode ($categoryTag): matched ${bestModel.displayName} capabilities."
            RoutingMode.BALANCED -> "Balanced mode ($categoryTag): optimal speed, cost, and capability score."
            RoutingMode.MANUAL -> "Fallback to ${bestModel.displayName} (${bestProvider.displayName})."
        }

        return RoutingDecision(
            selectedModel = bestModel,
            selectedProvider = bestProvider,
            mode = mode,
            taskCategory = taskCategory,
            reason = reason,
            isUncertainEstimate = best.third,
            fallbackCandidates = fallbacks
        )
    }

    private fun computeSpeedScore(perf: ModelPerformanceEntity?): Double {
        val latency = perf?.avgLatencyMs ?: 3000.0
        val latencyScore = (1.0 - (latency / 10_000.0)).coerceIn(0.05, 1.0)
        val ttft = perf?.avgTtftMs
        if (ttft == null || ttft <= 0.0) return latencyScore
        val ttftScore = (1.0 - (ttft / 6_000.0)).coerceIn(0.05, 1.0)
        return ttftScore * 0.60 + latencyScore * 0.40
    }

    private fun computeCostScore(model: ModelInfo, providerType: ProviderType?): Double {
        if (providerType != null && model.isVerifiedFree(providerType)) return 1.0
        val input = model.inputPricePerMillionUsd
        val output = model.outputPricePerMillionUsd
        // Never assume unknown-price models are free
        if (input == null || output == null) return 0.35
        val blended = (input + output) / 2.0
        return (1.0 - (blended / 30.0)).coerceIn(0.05, 0.99)
    }

    private fun computeCapabilityScore(model: ModelInfo, category: TaskCategory): Double {
        var score = 0.5
        when (category) {
            TaskCategory.CODING -> if (ModelCapability.CODING in model.capabilities) score += 0.4
            TaskCategory.MATHEMATICS, TaskCategory.REASONING -> if (ModelCapability.REASONING in model.capabilities) score += 0.4
            TaskCategory.IMAGE_UNDERSTANDING -> if (ModelCapability.VISION in model.capabilities) score += 0.45
            TaskCategory.LONG_CONTEXT, TaskCategory.DOCUMENT_ANALYSIS -> if (ModelCapability.LONG_CONTEXT in model.capabilities) score += 0.4
            else -> if (ModelCapability.CHAT in model.capabilities) score += 0.25
        }
        if (model.isFavorite) score += 0.1
        val lower = model.id.lowercase()
        if (lower.contains("llama-3.3") || lower.contains("llama-3.1") ||
            lower.contains("gpt-4") || lower.contains("gemini") ||
            lower.contains("claude") || lower.contains("deepseek")
        ) {
            score += 0.15
        }
        return score.coerceAtMost(1.0)
    }

    private fun computeReliabilityScore(perf: ModelPerformanceEntity?): Double {
        if (perf == null || perf.totalRequests == 0) return 0.75
        return (perf.successfulRequests.toDouble() / perf.totalRequests.toDouble()).coerceIn(0.1, 1.0)
    }
}
