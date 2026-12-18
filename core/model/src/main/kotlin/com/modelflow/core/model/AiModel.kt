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
    JSON_MODE,
    IMAGE_GENERATION,
    DECISION
}

enum class ModelPricingCategory(val displayName: String) {
    FREE("Free"),
    PAID("Paid"),
    TRIAL("Trial"),
    UNKNOWN_PRICING("Unknown Pricing"),
    DEPRECATED("Deprecated"),
    UNAVAILABLE("Unavailable")
}

enum class Readiness(val canTry: Boolean) {
    READY(true), UNVERIFIED(true), TEMPORARY(false), RATE_LIMITED(false),
    DENIED(false), UNSUPPORTED(false), DISABLED(false)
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
    val isAvailable: Boolean = true,
    val readiness: Readiness = Readiness.UNVERIFIED,
    val zeroCostUntil: Long = 0L,
    val scope: String = "",
    val operation: ModelCapability = ModelCapability.CHAT,
    val verifiedByUse: Boolean = false
) {
    fun isVerifiedFree(providerType: ProviderType, now: Long = System.currentTimeMillis()): Boolean =
        providerType != ProviderType.CUSTOM && zeroCostUntil > now

    fun availabilityLabel(): String = buildList {
        if (isVerifiedFree(ProviderType.fromId(providerId))) add("Free")
        if (readiness == Readiness.READY) {
            add("Ready")
            if (verifiedByUse) add("Verified")
        }
    }.joinToString(" · ")

    fun pricingCategory(providerType: ProviderType): ModelPricingCategory {
        if (!isAvailable) return ModelPricingCategory.UNAVAILABLE
        if (isVerifiedFree(providerType)) return ModelPricingCategory.FREE
        val inp = inputPricePerMillionUsd
        val out = outputPricePerMillionUsd
        if (inp != null && out != null) {
            return if (inp > 0.0 || out > 0.0) ModelPricingCategory.PAID else ModelPricingCategory.UNKNOWN_PRICING
        }
        return ModelPricingCategory.UNKNOWN_PRICING
    }
}
