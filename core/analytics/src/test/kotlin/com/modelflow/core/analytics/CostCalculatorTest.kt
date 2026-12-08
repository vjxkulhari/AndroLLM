package com.modelflow.core.analytics

import com.modelflow.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CostCalculatorTest {

    private val calculator = CostCalculator()

    @Test
    fun `returns null when pricing is unavailable`() {
        val model = ModelInfo(id = "custom", providerId = "custom", displayName = "Custom")
        assertNull(calculator.estimateCostUsd(model, 1000, 500))
        assertEquals("Unknown", calculator.formatCost(null, false, 84.5))
    }

    @Test
    fun `calculates accurate USD cost`() {
        val model = ModelInfo(
            id = "gpt-4o",
            providerId = "openai",
            displayName = "GPT-4o",
            inputPricePerMillionUsd = 2.5,
            outputPricePerMillionUsd = 10.0
        )
        val cost = calculator.estimateCostUsd(model, 1_000_000, 1_000_000)
        assertEquals(12.5, cost!!, 0.0001)
    }
}
