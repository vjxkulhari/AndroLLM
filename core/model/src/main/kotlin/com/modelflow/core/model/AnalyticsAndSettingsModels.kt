package com.modelflow.core.model

enum class RequestStatus {
    SUCCESS,
    FAILED,
    CANCELLED
}

enum class ErrorCategory {
    INVALID_API_KEY,
    NETWORK_UNAVAILABLE,
    RATE_LIMIT_EXCEEDED,
    INSUFFICIENT_CREDITS,
    MODEL_UNAVAILABLE,
    UNSUPPORTED_ATTACHMENT,
    TIMEOUT,
    CONTEXT_LIMIT_EXCEEDED,
    SERVER_ERROR,
    CANCELLED,
    UNKNOWN
}

data class RequestLog(
    val requestId: String,
    val conversationId: String?,
    val messageId: String?,
    val providerId: String,
    val modelId: String,
    val apiKeyAlias: String,
    val requestTimestamp: Long,
    val completionTimestamp: Long?,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val totalTokens: Int?,
    val cachedTokens: Int? = null,
    val reasoningTokens: Int? = null,
    val isTokenUsageEstimated: Boolean = false,
    val timeToFirstTokenMs: Long? = null,
    val totalDurationMs: Long? = null,
    val tokensPerSecond: Double? = null,
    val estimatedCostUsd: Double? = null,
    val status: RequestStatus,
    val errorCategory: ErrorCategory? = null,
    val routingMode: RoutingMode,
    val routingReason: String? = null,
    val retryCount: Int = 0,
    val fallbackFromModelId: String? = null
)

data class PromptTemplate(
    val id: String,
    val title: String,
    val content: String,
    val category: String,
    val isSystemPrompt: Boolean = false,
    val isFavorite: Boolean = false,
    val createdAt: Long
)

data class BudgetConfig(
    val dailyBudgetUsd: Double? = null,
    val monthlyBudgetUsd: Double? = null,
    val perRequestMaxOutputTokens: Int = 4096,
    val hardLimitEnabled: Boolean = false,
    val warningThresholdPercent: Int = 80,
    val usdToInrRate: Double = 84.5,
    val showInr: Boolean = false
)

enum class ThemeMode {
    SYSTEM, LIGHT, DARK
}

enum class GlassIntensity(val alphaMultiplier: Float, val blurRadiusDp: Float) {
    SUBTLE(0.75f, 12f),
    BALANCED(1.0f, 20f),
    VIBRANT(1.25f, 28f)
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val glassIntensity: GlassIntensity = GlassIntensity.BALANCED,
    val animationsEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val defaultRoutingMode: RoutingMode = RoutingMode.SMART,
    val temperature: Float = 0.7f,
    val topP: Float = 1.0f,
    val maxOutputTokens: Int = 4096,
    val defaultSystemPrompt: String = "",
    val streamingEnabled: Boolean = true,
    val autoFallbackEnabled: Boolean = true,
    val requestTimeoutSeconds: Int = 60,
    val privacyModeEnabled: Boolean = false,
    val blockScreenshots: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val playgroundWebSearchEnabled: Boolean = false,
    val playgroundSearchProviderId: String = "auto",
    val parallelSearchEnabled: Boolean = true,
    val keenableSearchEnabled: Boolean = true,
    val deletedDefaultProviderIds: Set<String> = emptySet()
)
