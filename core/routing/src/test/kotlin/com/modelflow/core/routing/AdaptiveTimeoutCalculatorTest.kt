package com.modelflow.core.routing

import com.modelflow.core.database.ModelPerformanceEntity
import com.modelflow.core.model.AppSettings
import com.modelflow.core.model.AutoSwitchTimeoutPreset
import com.modelflow.core.model.ModelCapability
import com.modelflow.core.model.ModelInfo
import com.modelflow.core.model.TaskCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveTimeoutCalculatorTest {

    private val calculator = AdaptiveTimeoutCalculator()

    private val chatModel = ModelInfo(
        id = "llama-3.1-8b-instant",
        providerId = "groq",
        displayName = "Llama 3.1 8B"
    )

    private val reasoningModel = ModelInfo(
        id = "deepseek-r1",
        providerId = "openrouter",
        displayName = "DeepSeek R1",
        capabilities = setOf(ModelCapability.CHAT, ModelCapability.REASONING)
    )

    @Test
    fun `fixed presets and custom timeout are respected`() {
        assertEquals(
            2_000L,
            calculator.calculateTtftTimeoutMs(
                AppSettings(autoSwitchTimeoutPreset = AutoSwitchTimeoutPreset.ULTRA_FAST),
                chatModel,
                TaskCategory.GENERAL,
                null
            )
        )
        assertEquals(
            3_000L,
            calculator.calculateTtftTimeoutMs(
                AppSettings(autoSwitchTimeoutPreset = AutoSwitchTimeoutPreset.FAST),
                chatModel,
                TaskCategory.GENERAL,
                null
            )
        )
        assertEquals(
            7_500L,
            calculator.calculateTtftTimeoutMs(
                AppSettings(
                    autoSwitchTimeoutPreset = AutoSwitchTimeoutPreset.CUSTOM,
                    customAutoSwitchTimeoutMs = 7_500L
                ),
                chatModel,
                TaskCategory.GENERAL,
                null
            )
        )
    }

    @Test
    fun `adaptive mode gives reasoning models longer timeout than standard chat models`() {
        val adaptiveSettings = AppSettings(autoSwitchTimeoutPreset = AutoSwitchTimeoutPreset.ADAPTIVE)
        val chatTimeout = calculator.calculateTtftTimeoutMs(adaptiveSettings, chatModel, TaskCategory.GENERAL, null)
        val reasoningTimeout = calculator.calculateTtftTimeoutMs(adaptiveSettings, reasoningModel, TaskCategory.REASONING, null)

        assertTrue(reasoningTimeout > chatTimeout)
        assertTrue(reasoningTimeout >= 9_000L)
    }

    @Test
    fun `adaptive mode incorporates historical TTFT headroom`() {
        val adaptiveSettings = AppSettings(autoSwitchTimeoutPreset = AutoSwitchTimeoutPreset.ADAPTIVE)
        val perf = ModelPerformanceEntity(
            modelId = chatModel.id,
            providerId = chatModel.providerId,
            totalRequests = 5,
            successfulRequests = 5,
            avgLatencyMs = 6000.0,
            avgTtftMs = 4000.0,
            avgTokensPerSecond = 40.0,
            lastUpdatedAt = 0L
        )
        val timeout = calculator.calculateTtftTimeoutMs(adaptiveSettings, chatModel, TaskCategory.GENERAL, perf)
        assertTrue(timeout >= 6_000L)
    }
}
