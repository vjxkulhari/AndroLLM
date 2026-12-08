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
)
