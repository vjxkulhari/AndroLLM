package com.modelflow.core.routing

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProviderCooldownTracker @Inject constructor() {
    private val cooldownUntil = ConcurrentHashMap<String, Long>()
    private val failureCounts = ConcurrentHashMap<String, Int>()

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

    fun isInCooldown(providerId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = cooldownUntil[providerId] ?: return false
        if (nowMs >= until) {
            cooldownUntil.remove(providerId)
            return false
        }
        return true
    }
}
