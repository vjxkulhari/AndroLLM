package com.modelflow.core.routing

import com.modelflow.core.database.ModelPerformanceEntity
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.RoutingMode
import com.modelflow.core.model.TaskCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRouterTest {

    private val classifier = PromptClassifier()
    private val cooldownTracker = ProviderCooldownTracker()
    private val router = ModelRouter(classifier, cooldownTracker)

    private val providers = listOf(
        ProviderInfo("openai", ProviderType.OPENAI, "OpenAI", "https://api.openai.com/v1/", true, ConnectionStatus.CONNECTED, 2),
        ProviderInfo("groq", ProviderType.GROQ, "Groq", "https://api.groq.com/openai/v1/", true, ConnectionStatus.CONNECTED, 1)
    )

    private val models = listOf(
        ModelInfo(
            id = "gpt-4o",
            providerId = "openai",
            displayName = "GPT-4o",
            capabilities = setOf(ModelCapability.CHAT, ModelCapability.CODING, ModelCapability.VISION),
            inputPricePerMillionUsd = 2.5,
            outputPricePerMillionUsd = 10.0
        ),
        ModelInfo(
            id = "llama-3.1-8b-instant",
            providerId = "groq",
            displayName = "Llama 3.1 8B",
            capabilities = setOf(ModelCapability.CHAT),
            inputPricePerMillionUsd = 0.05,
            outputPricePerMillionUsd = 0.08
        )
    )

    @Test
    fun `classifier detects coding prompt`() {
        val category = classifier.classify("Write a Kotlin Jetpack Compose function to animate a card")
        assertEquals(TaskCategory.CODING, category)
    }

    @Test
    fun `economical mode selects lowest cost model`() {
        val decision = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.ECONOMICAL,
            models = models,
            providers = providers,
            performanceMap = emptyMap()
        )
        assertNotNull(decision)
        assertEquals("llama-3.1-8b-instant", decision!!.selectedModel.id)
    }

    @Test
    fun `fastest mode selects lowest latency model from performance history`() {
        val perf = mapOf(
            ("gpt-4o" to "openai") to ModelPerformanceEntity("gpt-4o", "openai", 10, 10, 1800.0, 400.0, 50.0, 0L),
            ("llama-3.1-8b-instant" to "groq") to ModelPerformanceEntity("llama-3.1-8b-instant", "groq", 10, 10, 450.0, 120.0, 180.0, 0L)
        )
        val decision = router.selectModel(
            prompt = "Quick question",
            mode = RoutingMode.FASTEST,
            models = models,
            providers = providers,
            performanceMap = perf
        )
        assertNotNull(decision)
        assertEquals("llama-3.1-8b-instant", decision!!.selectedModel.id)
    }

    @Test
    fun `cooldown excludes failing provider`() {
        cooldownTracker.recordFailure("groq")
        assertTrue(cooldownTracker.isInCooldown("groq"))
        val decision = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.ECONOMICAL,
            models = models,
            providers = providers,
            performanceMap = emptyMap()
        )
        assertNotNull(decision)
        assertEquals("openai", decision!!.selectedProvider.id)
    }

    @Test
    fun `free only mode never selects or falls back to paid or unknown models`() {
        val mixedProviders = providers + ProviderInfo(
            "kilo_gateway",
            ProviderType.KILO_GATEWAY,
            "Kilo Gateway (Free)",
            "https://ai-gateway.kilo.ai/api/v1/",
            true,
            ConnectionStatus.CONNECTED,
            1
        )
        val mixedModels = models + listOf(
            ModelInfo(
                id = "unknown-price-model",
                providerId = "openai",
                displayName = "Unknown Price",
                inputPricePerMillionUsd = null,
                outputPricePerMillionUsd = null
            ),
            ModelInfo(
                id = "kilo-auto/free",
                providerId = "kilo_gateway",
                displayName = "Kilo Auto Free",
                zeroCostUntil = System.currentTimeMillis() + 60_000
            )
        )
        val decision = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.FREE_ONLY,
            models = mixedModels,
            providers = mixedProviders,
            performanceMap = emptyMap()
        )
        assertNotNull(decision)
        assertEquals("kilo-auto/free", decision!!.selectedModel.id)
        assertTrue(decision.fallbackCandidates.isEmpty())
    }

    @Test
    fun `reliable mode selects model with highest success rate`() {
        val perf = mapOf(
            ("gpt-4o" to "openai") to ModelPerformanceEntity("gpt-4o", "openai", 10, 10, 1500.0, 300.0, 50.0, 0L),
            ("llama-3.1-8b-instant" to "groq") to ModelPerformanceEntity("llama-3.1-8b-instant", "groq", 10, 4, 300.0, 100.0, 180.0, 0L)
        )
        val decision = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.RELIABLE,
            models = models,
            providers = providers,
            performanceMap = perf
        )
        assertNotNull(decision)
        assertEquals("gpt-4o", decision!!.selectedModel.id)
    }

    @Test
    fun `repeated timeouts reduce model priority and success restores it`() {
        cooldownTracker.recordModelTimeout("llama-3.1-8b-instant", "groq")
        cooldownTracker.recordModelTimeout("llama-3.1-8b-instant", "groq")
        cooldownTracker.recordModelTimeout("llama-3.1-8b-instant", "groq")

        val demoted = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.FASTEST,
            models = models,
            providers = providers,
            performanceMap = emptyMap()
        )
        assertNotNull(demoted)
        assertEquals("gpt-4o", demoted!!.selectedModel.id)

        cooldownTracker.recordModelSuccess("llama-3.1-8b-instant", "groq")
        assertEquals(0.0, cooldownTracker.timeoutPenalty("llama-3.1-8b-instant", "groq"), 0.001)
    }

    @Test fun readyWinsBeforeScoresAndUnverifiedCanBootstrap() {
        val known = models.first().copy(readiness = com.modelflow.core.model.Readiness.READY)
        val unknown = models.last()
        fun select(candidates: List<ModelInfo>) = router.selectModel(
            "hi", RoutingMode.ECONOMICAL, candidates, providers, emptyMap())
        assertEquals(known.id, select(listOf(unknown, known))?.selectedModel?.id)
        assertEquals(unknown.id, select(listOf(unknown))?.selectedModel?.id)
        for (state in com.modelflow.core.model.Readiness.entries.filterNot { it.canTry }) {
            val decision = select(listOf(unknown, known.copy(readiness = state)))
            assertEquals(unknown.id, decision?.selectedModel?.id)
            assertTrue(decision!!.fallbackCandidates.isEmpty())
        }
        org.junit.Assert.assertNull(select(listOf(unknown.copy(isExcludedFromAuto = true))))
    }
}
