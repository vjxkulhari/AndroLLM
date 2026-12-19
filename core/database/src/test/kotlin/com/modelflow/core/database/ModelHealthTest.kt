package com.modelflow.core.database

import com.modelflow.core.model.*
import org.junit.Assert.*
import org.junit.Test

class ModelHealthTest {
    private val provider = ProviderEntity("openrouter", "openrouter", "Router",
        ProviderType.OPENROUTER.defaultBaseUrl, true, "CONNECTED", 800, 1)
    private val row = ModelEntity("openrouter/free", provider.id, "Art", "CHAT,VISION", null, null,
        0.0, 0.0, true, false, false, false, null, 0, true)
    private val scope = accountScope(provider.id, "a", provider.baseUrl)
    private val time = 1_000_000L
    private val success = ModelHealthEntity(scope, row.id, "CHAT").outcome(null, 10, time)

    @Test fun catalogDoesNotRequirePreviousUse() {
        val rows = AccountHealth(scope, emptyList()).projected(provider, listOf(row), time)
        assertEquals(2, rows.catalogModels(false).size)
        assertTrue(rows.catalogModels(true).isEmpty())
    }

    @Test fun expiredHealthDoesNotHideCatalog() {
        val account = AccountHealth(scope, listOf(success))
        assertEquals(2, account.projected(provider, listOf(row), time + EVIDENCE_TTL).catalogModels(false).size)
    }

    @Test fun canonicalScopePreservesPathAndIsolatesProvidersKeysAndOperations() {
        assertEquals(scope, accountScope(provider.id, "a", "HTTPS://OPENROUTER.AI:443/api/v1"))
        for (other in listOf(
            accountScope(provider.id, "b", provider.baseUrl), accountScope("other", "a", provider.baseUrl),
            accountScope(provider.id, "a", "https://openrouter.ai/api/V1/"),
            accountScope(provider.id, "a", "https://proxy.invalid/api/v1/"))) {
            assertNotEquals(scope, other)
            assertEquals(Readiness.UNVERIFIED, AccountHealth(other, listOf(success)).status(row.id, ModelCapability.CHAT, time))
        }
        val account = AccountHealth(scope, listOf(success))
        assertEquals(Readiness.UNVERIFIED, account.status(row.id, ModelCapability.VISION, time))
        assertEquals(Readiness.UNVERIFIED, account.status(row.id, ModelCapability.IMAGE_GENERATION, time))
    }

    @Test fun disabledMissingDeniedAndRateLimitedStayOutOfLists() {
        fun status(row: ModelEntity, item: ModelHealthEntity, at: Long = time) =
            AccountHealth(scope, listOf(item)).projected(provider, listOf(row), at).first().readiness
        assertEquals(Readiness.DISABLED, status(row.copy(isEnabled = false), success))
        assertEquals(Readiness.UNSUPPORTED, status(row.copy(isAvailable = false), success))
        assertEquals(Readiness.DENIED, status(row, success.outcome(ErrorCategory.MODEL_UNAVAILABLE, 12, time)))
        val rate = success.outcome(ErrorCategory.RATE_LIMIT_EXCEEDED, 12, time, 5000)
        assertEquals(Readiness.RATE_LIMITED, status(row, rate))
        assertEquals(Readiness.READY, status(row, rate, time + 5000))
        assertEquals(Readiness.UNVERIFIED, status(row, rate.copy(lastSuccessAt = null), time + 5000))
        assertEquals(Readiness.UNVERIFIED, status(row, rate, time + EVIDENCE_TTL))
        assertEquals(Readiness.READY, status(row, rate.outcome(null, 70, time + 5001), time + 5001))
    }

    @Test fun accountExhaustionInvalidatesPreviousSuccessEvenAfterBackoff() {
        val block = success.outcome(ErrorCategory.INSUFFICIENT_CREDITS, 1, time + 1)
            .copy(modelId = "", operation = "*")
        val account = AccountHealth(scope, listOf(success, block))
        assertEquals(Readiness.DENIED, account.status("other-model", ModelCapability.IMAGE_GENERATION, time + 2))
        assertEquals(Readiness.UNVERIFIED, account.status(row.id, ModelCapability.CHAT, block.validUntil))
        assertEquals(Readiness.READY, AccountHealth(scope, listOf(success, block.copy(scope = "other")))
            .status(row.id, ModelCapability.CHAT, time + 2))
    }

    @Test fun zeroCostEvidenceIsScopedAndMustStillBeValid() {
        val now = System.currentTimeMillis()
        fun ready(until: Long) = AccountHealth(scope, listOf(success.copy(observedAt = now,
            validUntil = now + 100_000, zeroCostUntil = until)))
            .projected(provider, listOf(row), now).catalogModels(true)
        assertTrue(ready(0).isEmpty())
        assertTrue(ready(now - 1).isEmpty())
        assertEquals(ModelCapability.CHAT, ready(now + 60_000).single().operation)
    }

    @Test fun freeOnlyOffBypassesManualAllowlistAndKeepsDiscoveredModels() {
        val nonAllowlisted = ModelEntity("paid-custom-model", provider.id, "Paid Custom", "CHAT", null, null,
            1.0, 2.0, true, false, false, false, null, 0, true)
        val projected = AccountHealth(scope, emptyList()).projected(provider, listOf(row, nonAllowlisted), time)
        assertTrue(projected.catalogModels(freeOnly = false).any { it.id == "paid-custom-model" })
        assertFalse(projected.catalogModels(freeOnly = true).any { it.id == "paid-custom-model" })
    }
}
