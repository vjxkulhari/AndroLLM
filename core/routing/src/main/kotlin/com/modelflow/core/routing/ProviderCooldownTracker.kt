package com.modelflow.core.routing

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProviderCooldownTracker @Inject constructor() {
    private val cooldownUntil = ConcurrentHashMap<String, Long>()
    private val failureCounts = ConcurrentHashMap<String, Int>()
    private val modelTimeouts = ConcurrentHashMap<Pair<String, String>, Int>()

    fun recordFailure(providerId: String, nowMs: Long = System.currentTimeMillis()) {
        val count = (failureCounts[providerId] ?: 0) + 1
        failureCounts[providerId] = count
        val backoffMs = (15_000L * (1 shl (count - 1).coerceAtMost(4))).coerceAtMost(300_000L)
        cooldownUntil[providerId] = nowMs + backoffMs
    }

    fun recordSuccess(providerId: String) {
        failureCounts.remove(providerId)
        cooldownUntil.remove(providerId)
    }

    fun recordModelTimeout(modelId: String, providerId: String) {
        val key = modelId to providerId
        modelTimeouts[key] = ((modelTimeouts[key] ?: 0) + 1).coerceAtMost(5)
    }

    fun recordModelSuccess(modelId: String, providerId: String) {
        modelTimeouts.remove(modelId to providerId)
    }

    fun timeoutPenalty(modelId: String, providerId: String): Double {
        val count = modelTimeouts[modelId to providerId] ?: 0
        return (count * 0.12).coerceAtMost(0.45)
    }

    fun isInCooldown(providerId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = cooldownUntil[providerId] ?: return false
        if (nowMs >= until) {
            cooldownUntil.remove(providerId)
            return false
        }
        return true
    }
}
