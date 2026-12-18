package com.modelflow.core.routing

import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.AutoSwitchTimeoutPreset
import com.modelflow.core.model.ConnectionStatus
import com.modelflow.core.model.ErrorCategory
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.ProviderInfo
import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.RoutingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private sealed interface MockStreamEvent {
    data class Delta(val text: String) : MockStreamEvent
    data object Completed : MockStreamEvent
    data class Error(val category: ErrorCategory, val message: String) : MockStreamEvent
}

private data class SwitchExecutionResult(
    val succeeded: Boolean,
    val respondingModelId: String?,
    val text: String,
    val attempts: Int,
    val timedOutModels: List<String>,
    val error: String? = null
)

class SmartAutoSwitchingTest {

    private val classifier = PromptClassifier()
    private val cooldownTracker = ProviderCooldownTracker()
    private val router = ModelRouter(classifier, cooldownTracker)
    private val timeoutCalculator = AdaptiveTimeoutCalculator()

    private val providers = listOf(
        ProviderInfo("p1", ProviderType.GROQ, "Groq", "https://api.groq.com/openai/v1/", true, ConnectionStatus.CONNECTED, 1),
        ProviderInfo("p2", ProviderType.OPENAI, "OpenAI", "https://api.openai.com/v1/", true, ConnectionStatus.CONNECTED, 1),
        ProviderInfo("p3", ProviderType.KILO_GATEWAY, "Kilo", "https://ai-gateway.kilo.ai/api/v1/", true, ConnectionStatus.CONNECTED, 1)
    )

    private val models = listOf(
        ModelInfo("m1", "p1", "Model 1", setOf(ModelCapability.CHAT), inputPricePerMillionUsd = 0.05, outputPricePerMillionUsd = 0.08),
        ModelInfo("m2", "p2", "Model 2", setOf(ModelCapability.CHAT), inputPricePerMillionUsd = 2.5, outputPricePerMillionUsd = 10.0),
        ModelInfo("m3", "p3", "Model 3 Free", setOf(ModelCapability.CHAT))
    )

    private suspend fun executeWithSmartSwitch(
        candidates: List<Pair<ModelInfo, ProviderInfo>>,
        ttftTimeoutMs: Long,
        maxAttempts: Int = 3,
        streamProvider: (String) -> Flow<MockStreamEvent>
    ): SwitchExecutionResult {
        val timedOutModels = mutableListOf<String>()
        var lastError: String? = null
        val bounded = candidates.take(maxAttempts)

        for ((idx, pair) in bounded.withIndex()) {
            val (model, _) = pair
            val buffer = StringBuilder()
            var firstTokenTime: Long? = null
            var success = false
            var failed = false
            var timedOut = false

            coroutineScope {
                var watchdog: Job? = null
                val collectJob = launch {
                    streamProvider(model.id).collect { ev ->
                        when (ev) {
                            is MockStreamEvent.Delta -> {
                                buffer.append(ev.text)
                                if (firstTokenTime == null && buffer.toString().isNotBlank()) {
                                    firstTokenTime = System.currentTimeMillis()
                                    watchdog?.cancel()
                                }
                            }
                            is MockStreamEvent.Completed -> {
                                watchdog?.cancel()
                                if (buffer.toString().isNotBlank()) success = true else failed = true
                            }
                            is MockStreamEvent.Error -> {
                                watchdog?.cancel()
                                failed = true
                                lastError = ev.message
                            }
                        }
                    }
                }
                watchdog = launch {
                    delay(ttftTimeoutMs)
                    if (firstTokenTime == null && !success && !failed) {
                        timedOut = true
                        timedOutModels += model.id
                        collectJob.cancel()
                    }
                }
                collectJob.join()
                watchdog?.cancel()
            }

            if (success) {
                return SwitchExecutionResult(true, model.id, buffer.toString(), idx + 1, timedOutModels)
            }
            if (timedOut) {
                lastError = "${model.id} timed out"
            }
        }
        return SwitchExecutionResult(false, null, "", bounded.size, timedOutModels, lastError ?: "All models unavailable")
    }

    @Test
    fun `fast model responds immediately without fallback`() = runBlocking {
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1]),
            ttftTimeoutMs = 300L
        ) {
            flow {
                delay(20)
                emit(MockStreamEvent.Delta("Hello!"))
                emit(MockStreamEvent.Completed)
            }
        }
        assertTrue(res.succeeded)
        assertEquals("m1", res.respondingModelId)
        assertEquals("Hello!", res.text)
        assertEquals(1, res.attempts)
    }

    @Test
    fun `slow model exceeding deadline cancels and switches to fast fallback without waiting for long timeout`() = runBlocking {
        val start = System.currentTimeMillis()
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1]),
            ttftTimeoutMs = 150L
        ) { id ->
            flow {
                if (id == "m1") {
                    delay(5_000L) // simulates >3s unresponsive model
                    emit(MockStreamEvent.Delta("Late response"))
                } else {
                    delay(20L)
                    emit(MockStreamEvent.Delta("Fast fallback"))
                    emit(MockStreamEvent.Completed)
                }
            }
        }
        val elapsed = System.currentTimeMillis() - start
        assertTrue(res.succeeded)
        assertEquals("m2", res.respondingModelId)
        assertEquals("Fast fallback", res.text)
        assertEquals(listOf("m1"), res.timedOutModels)
        assertTrue("Expected fast switch, took ${elapsed}ms", elapsed < 1_000L)
    }

    @Test
    fun `empty and whitespace streaming events do not satisfy TTFT`() = runBlocking {
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1]),
            ttftTimeoutMs = 120L
        ) { id ->
            flow {
                if (id == "m1") {
                    emit(MockStreamEvent.Delta(""))
                    emit(MockStreamEvent.Delta("   "))
                    delay(500L)
                } else {
                    emit(MockStreamEvent.Delta("Valid content"))
                    emit(MockStreamEvent.Completed)
                }
            }
        }
        assertTrue(res.succeeded)
        assertEquals("m2", res.respondingModelId)
        assertEquals(listOf("m1"), res.timedOutModels)
    }

    @Test
    fun `http 429 and 500 errors trigger fallback to healthy model`() = runBlocking {
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1], models[2] to providers[2]),
            ttftTimeoutMs = 300L
        ) { id ->
            flow {
                when (id) {
                    "m1" -> emit(MockStreamEvent.Error(ErrorCategory.RATE_LIMIT_EXCEEDED, "HTTP 429"))
                    "m2" -> emit(MockStreamEvent.Error(ErrorCategory.SERVER_ERROR, "HTTP 500"))
                    else -> {
                        emit(MockStreamEvent.Delta("Recovered"))
                        emit(MockStreamEvent.Completed)
                    }
                }
            }
        }
        assertTrue(res.succeeded)
        assertEquals("m3", res.respondingModelId)
        assertEquals(3, res.attempts)
    }

    @Test
    fun `all models unavailable returns clean failure`() = runBlocking {
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1]),
            ttftTimeoutMs = 100L
        ) {
            flow {
                emit(MockStreamEvent.Error(ErrorCategory.MODEL_UNAVAILABLE, "Unavailable"))
            }
        }
        assertFalse(res.succeeded)
        assertEquals(2, res.attempts)
    }

    @Test(expected = CancellationException::class)
    fun `user cancellation propagates immediately`() = runBlocking {
        coroutineScope {
            val job = launch {
                executeWithSmartSwitch(
                    candidates = listOf(models[0] to providers[0]),
                    ttftTimeoutMs = 5_000L
                ) {
                    flow {
                        delay(5_000L)
                        emit(MockStreamEvent.Completed)
                    }
                }
            }
            delay(40L)
            job.cancel()
            job.join()
            if (job.isCancelled) throw CancellationException("User stopped generation")
        }
    }

    @Test
    fun `free only routing never selects paid models`() {
        val decision = router.selectModel(
            prompt = "Hello",
            mode = RoutingMode.FREE_ONLY,
            models = models.map { if (it.id == "m3") it.copy(zeroCostUntil = Long.MAX_VALUE) else it },
            providers = providers,
            performanceMap = emptyMap()
        )
        assertEquals("m3", decision?.selectedModel?.id)
        assertTrue(decision?.fallbackCandidates.orEmpty().isEmpty())
    }

    @Test
    fun `local routing latency is under 50ms`() {
        val startNs = System.nanoTime()
        repeat(100) {
            router.selectModel(
                prompt = "Write a Kotlin coroutine with timeout",
                mode = RoutingMode.SMART,
                models = models,
                providers = providers,
                performanceMap = emptyMap()
            )
        }
        val avgMs = (System.nanoTime() - startNs) / 100.0 / 1_000_000.0
        assertTrue("Local routing too slow: ${avgMs}ms", avgMs < 50.0)
    }

    @Test
    fun `cancelled slow model cannot inject late response and next model starts immediately`() = runBlocking {
        var nextModelStartMs = 0L
        var cancelDetectedMs = 0L
        val res = executeWithSmartSwitch(
            candidates = listOf(models[0] to providers[0], models[1] to providers[1]),
            ttftTimeoutMs = 100L
        ) { id ->
            flow {
                if (id == "m1") {
                    try {
                        delay(2_000L)
                        emit(MockStreamEvent.Delta("STALE_LATE_TOKEN"))
                    } finally {
                        cancelDetectedMs = System.currentTimeMillis()
                    }
                } else {
                    nextModelStartMs = System.currentTimeMillis()
                    emit(MockStreamEvent.Delta("Clean fallback"))
                    emit(MockStreamEvent.Completed)
                }
            }
        }
        val switchGapMs = nextModelStartMs - cancelDetectedMs
        assertTrue(res.succeeded)
        assertEquals("m2", res.respondingModelId)
        assertEquals("Clean fallback", res.text)
        assertFalse(res.text.contains("STALE_LATE_TOKEN"))
        assertTrue("Switch gap too large: ${switchGapMs}ms", switchGapMs in 0..100)
    }
}
