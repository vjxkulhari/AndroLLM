package com.modelflow.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelInfoTest {

    @Test
    fun `unknown pricing is never treated as free`() {
        val model = ModelInfo(
            id = "gpt-5-unknown",
            providerId = "openai",
            displayName = "GPT-5",
            inputPricePerMillionUsd = null,
            outputPricePerMillionUsd = null
        )
        assertFalse(model.isVerifiedFree(ProviderType.OPENAI))
        assertEquals(ModelPricingCategory.UNKNOWN_PRICING, model.pricingCategory(ProviderType.OPENAI))
    }

    @Test
    fun `only current scoped pricing evidence establishes free access`() {
        val zeroPriced = ModelInfo("m1", "openrouter", "M1", inputPricePerMillionUsd = 0.0, outputPricePerMillionUsd = 0.0)
        val freeSuffix = ModelInfo("llama:free", "openrouter", "Llama Free")
        val keyless = ModelInfo("kilo-auto/free", "kilo_gateway", "Kilo Auto")

        assertFalse(zeroPriced.isVerifiedFree(ProviderType.OPENROUTER))
        assertFalse(freeSuffix.isVerifiedFree(ProviderType.OPENROUTER))
        assertFalse(keyless.isVerifiedFree(ProviderType.KILO_GATEWAY))
        val accountEvidence = zeroPriced.copy(zeroCostUntil = 101)
        assertTrue(accountEvidence.isVerifiedFree(ProviderType.OPENROUTER, 100))
        assertFalse(accountEvidence.isVerifiedFree(ProviderType.OPENROUTER, 101))
        assertFalse(accountEvidence.isVerifiedFree(ProviderType.CUSTOM, 100))
    }
}
