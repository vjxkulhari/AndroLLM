package com.modelflow.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ModelCapability {
    CHAT,
    STREAMING,
    VISION,
    CODING,
    REASONING,
    LONG_CONTEXT,
    FUNCTION_CALLING,
    JSON_MODE
}

enum class ModelPricingCategory(val displayName: String) {
    FREE("Free"),
    PAID("Paid"),
    TRIAL("Trial"),
    UNKNOWN_PRICING("Unknown Pricing"),
    DEPRECATED("Deprecated"),
    UNAVAILABLE("Unavailable")
}

data class ModelInfo(
    val id: String,
    val providerId: String,
    val displayName: String,
    val capabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT, ModelCapability.STREAMING),
    val contextWindow: Int? = null,
    val maxOutputTokens: Int? = null,
    val inputPricePerMillionUsd: Double? = null,
    val outputPricePerMillionUsd: Double? = null,
    val isEnabled: Boolean = true,
    val isFavorite: Boolean = false,
    val isExcludedFromAuto: Boolean = false,
    val isDefault: Boolean = false,
    val averageLatencyMs: Long? = null,
    val usageCount: Int = 0,
    val isAvailable: Boolean = true
) {
    fun isVerifiedFree(providerType: ProviderType): Boolean {
        if (!providerType.requiresApiKey) return true
        if (id.endsWith(":free", ignoreCase = true)) return true
        return inputPricePerMillionUsd == 0.0 && outputPricePerMillionUsd == 0.0
    }

    fun pricingCategory(providerType: ProviderType): ModelPricingCategory {
        if (!isAvailable) return ModelPricingCategory.UNAVAILABLE
        if (isVerifiedFree(providerType)) return ModelPricingCategory.FREE
        val inp = inputPricePerMillionUsd
        val out = outputPricePerMillionUsd
        if (inp != null && out != null) {
            return if (inp > 0.0 || out > 0.0) ModelPricingCategory.PAID else ModelPricingCategory.FREE
        }
        return ModelPricingCategory.UNKNOWN_PRICING
    }
}
