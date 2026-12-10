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
    AMD_TOKEN_LAB(
        id = "amd_token_lab",
        displayName = "AMD Token Labs",
        defaultBaseUrl = "https://api.tokenlab.amd.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    NVIDIA_NIM(
        id = "nvidia_nim",
        displayName = "NVIDIA NIM",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    CEREBRAS(
        id = "cerebras",
        displayName = "Cerebras",
        defaultBaseUrl = "https://api.cerebras.ai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    XKIRO(
        id = "xkiro",
        displayName = "xKiro",
        defaultBaseUrl = "https://api.xkiro.com/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    APINEX(
        id = "apinex",
        displayName = "APInex",
        defaultBaseUrl = "https://api.apinex.bond/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    COHERE(
        id = "cohere",
        displayName = "Cohere",
        defaultBaseUrl = "https://api.cohere.ai/compatibility/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    HUGGINGFACE(
        id = "huggingface",
        displayName = "Hugging Face",
        defaultBaseUrl = "https://router.huggingface.co/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    REQUESTY(
        id = "requesty",
        displayName = "Requesty",
        defaultBaseUrl = "https://router.requesty.ai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    Z_AI(
        id = "z_ai",
        displayName = "Z.ai",
        defaultBaseUrl = "https://api.z.ai/api/paas/v4/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = true
    ),
    FREEMODEL(
        id = "freemodel",
        displayName = "FreeModel",
        defaultBaseUrl = "https://freemodel.in/v1/",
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
    HAL_X(
        id = "hal_x",
        displayName = "HAL-X (Keyless Decisions)",
        defaultBaseUrl = "https://api.hal-x.ai/v1/",
        supportsModelDiscovery = true,
        isOpenAiCompatible = false,
        requiresApiKey = false
    ),
    AI_SENSE(
        id = "ai_sense",
        displayName = "AI SENSE (Keyless Decisions)",
        defaultBaseUrl = "https://aisenseapi.com/services/v1/",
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
