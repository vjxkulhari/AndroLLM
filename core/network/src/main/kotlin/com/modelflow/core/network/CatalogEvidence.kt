package com.modelflow.core.network

import com.modelflow.core.model.ProviderType
import com.modelflow.core.model.ErrorCategory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal val blockedStatuses = setOf("deprecated", "discontinued", "inactive", "disabled", "unavailable",
    "denied", "unsupported", "decommissioned", "retired", "suspended", "offline", "rate_limited")

internal fun isZeroCostOvh(pricing: JsonObject?): Boolean {
    if (pricing == null || !pricing.keys.containsAll(listOf("prompt", "completion", "request"))) return false
    return pricing.all { (field, value) ->
        field == "currency_unit" || (value as? JsonPrimitive)?.content?.toBigDecimalOrNull()?.signum() == 0
    }
}

// Only official pricing applies. A compatible gateway can charge its own fees for the same ID.
internal fun routerZeroCost(
    base: String, id: String, pricing: JsonObject?, imageOutput: Boolean = false,
    now: Long = System.currentTimeMillis()
): Long {
    if (base.trimEnd('/') != ProviderType.OPENROUTER.defaultBaseUrl.trimEnd('/')) return 0
    val quoted = pricing.orEmpty()
    if (quoted.values.any { (it as? JsonPrimitive)?.content?.toBigDecimalOrNull()?.signum() != 0 }) return 0
    val freeVariant = id.endsWith(":free") || (!imageOutput && id == "openrouter/free")
    val complete = if (imageOutput) "output_image" in quoted || "image_output" in quoted
        else "prompt" in quoted && "completion" in quoted
    return if (freeVariant || complete) now + 15 * 60_000L else 0
}

internal fun okhttp3.Response.retryDelayMs(): Long? = header("Retry-After")?.trim()?.let { header ->
    header.toLongOrNull()?.coerceIn(1, Long.MAX_VALUE / 1000)?.times(1000)
        ?: runCatching {
            java.time.ZonedDateTime.parse(header, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().toEpochMilli() - System.currentTimeMillis()
        }.getOrNull()?.coerceAtLeast(1000L)
}

internal fun okhttp3.Response.providerError() =
    providerError(code, runCatching { peekBody(8192).string() }.getOrDefault(""))

internal fun providerError(status: Int, detail: String): ErrorCategory {
    val lower = detail.take(8192).lowercase()
    if (status !in listOf(400, 403, 429)) return mapHttpError(status)
    return when {
        "insufficient_quota" in lower || "insufficient credits" in lower ||
            "billing_hard_limit_reached" in lower || "insufficient_balance" in lower ||
            "insufficient balance" in lower || "credit balance is too low" in lower -> ErrorCategory.INSUFFICIENT_CREDITS
        "context_length_exceeded" in lower -> ErrorCategory.CONTEXT_LIMIT_EXCEEDED
        "invalid_api_key" in lower || "api_key_invalid" in lower -> ErrorCategory.INVALID_API_KEY
        "model_not_found" in lower || "invalid_model" in lower || "model not found" in lower ||
            "not a valid model" in lower || "model_access_denied" in lower -> ErrorCategory.MODEL_UNAVAILABLE
        status == 403 -> ErrorCategory.UNKNOWN
        else -> mapHttpError(status)
    }
}

internal fun ErrorCategory.safeMessage() = when (this) {
    ErrorCategory.INVALID_API_KEY -> "Check your saved API key."
    ErrorCategory.RATE_LIMIT_EXCEEDED -> "Rate limited. Try again later."
    ErrorCategory.INSUFFICIENT_CREDITS -> "Provider quota or credits exhausted."
    ErrorCategory.MODEL_UNAVAILABLE -> "Model unavailable. Refresh Providers."
    ErrorCategory.TIMEOUT -> "Request timed out."
    ErrorCategory.NETWORK_UNAVAILABLE -> "Network unavailable. Check your connection."
    ErrorCategory.CONTEXT_LIMIT_EXCEEDED -> "Shorten the conversation or input."
    else -> "Request failed. Check model permissions and provider status."
}
