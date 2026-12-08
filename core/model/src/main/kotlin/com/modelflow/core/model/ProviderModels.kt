package com.modelflow.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val supportsModelDiscovery: Boolean,
    val isOpenAiCompatible: Boolean,
    val requiresApiKey: Boolean = true
) {
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = false
    ),
    ANTHROPIC(
        id = "anthropic",
        displayName = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = false
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    MISTRAL(
        id = "mistral",
        displayName = "Mistral AI",
        defaultBaseUrl = "https://api.mistral.ai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    XAI(
        id = "xai",
        displayName = "xAI",
        defaultBaseUrl = "https://api.x.ai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    TOGETHER(
        id = "together",
        displayName = "Together AI",
        defaultBaseUrl = "https://api.together.xyz/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    KILO_GATEWAY(
        id = "kilo_gateway",
        displayName = "Kilo Gateway (Free)",
        defaultBaseUrl = "https://ai-gateway.kilo.ai/api/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true,
        requiresApiKey = false
    ),
    OVH_AI(
        id = "ovh_ai",
        displayName = "OVH AI Endpoints (Free)",
        defaultBaseUrl = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true,
        requiresApiKey = false
    ),
    AI_HORDE(
        id = "ai_horde",
        displayName = "AI Horde (Free)",
        defaultBaseUrl = "https://aihorde.net/api/v2/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = false,
        requiresApiKey = false
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom OpenAI-Compatible",
        defaultBaseUrl = "",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    );

    companion object {
        fun fromId(id: String): ProviderType = entries.find { it.id == id } ?: CUSTOM
    }
}

enum class ConnectionStatus {
    CONNECTED,
    DISCONNECTED,
    ERROR,
    TESTING
}

data class ProviderInfo(
    val id: String,
    val type: ProviderType,
    val displayName: String,
    val baseUrl: String,
    val isEnabled: Boolean,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val availableModelsCount: Int = 0,
    val lastSuccessfulRequestAt: Long? = null
)

data class ApiKeyMetadata(
    val id: String,
    val providerId: String,
    val alias: String,
    val maskedKey: String,
    val isPreferred: Boolean,
    val isEnabled: Boolean,
    val customBaseUrl: String? = null,
    val createdAt: Long,
    val lastUsedAt: Long? = null
)
