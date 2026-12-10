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
    fun `zero price or keyless or free suffix is verified free`() {
        val zeroPriced = ModelInfo("m1", "openrouter", "M1", inputPricePerMillionUsd = 0.0, outputPricePerMillionUsd = 0.0)
        val freeSuffix = ModelInfo("llama:free", "openrouter", "Llama Free")
        val keyless = ModelInfo("kilo-auto/free", "kilo_gateway", "Kilo Auto")

        assertTrue(zeroPriced.isVerifiedFree(ProviderType.OPENROUTER))
        assertTrue(freeSuffix.isVerifiedFree(ProviderType.OPENROUTER))
        assertTrue(keyless.isVerifiedFree(ProviderType.KILO_GATEWAY))
        assertEquals(ModelPricingCategory.FREE, zeroPriced.pricingCategory(ProviderType.OPENROUTER))
    }
}
