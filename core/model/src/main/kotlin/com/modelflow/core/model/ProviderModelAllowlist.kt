package com.modelflow.core.model

enum class AllowlistMode {
    DEFAULT,
    RESTRICTED,
}

enum class ModelCapabilityCategory {
    TEXT_CHAT,
    REASONING,
    CODING,
    VISION,
    IMAGE_GENERATION,
    TEXT_TO_SPEECH,
    SPEECH_TO_TEXT,
    TRANSLATION,
    MODERATION,
    DECISION,
}

data class ProviderAllowlistPolicy(
    val providerType: ProviderType,
    val mode: AllowlistMode,
    val allowedModelIds: Set<String> = emptySet(),
    val aliases: Map<String, String> = emptyMap(),
    val caseSensitiveIds: Boolean = false,
    val stripBackendPrefixes: Set<String> = emptySet(),
    val capabilityRestrictedIds: Map<ModelCapabilityCategory, Set<String>> = emptyMap(),
    val freeFamilyMatcher: ((ModelInfo) -> Boolean)? = null,
)

/**
 * Centralized, provider-specific manual model allowlist for AndroLLM.
 * All 25 providers are configured here in one place.
 */
object ProviderModelAllowlist {

    private val aiHordePrefixes = setOf("koboldcpp/", "aphrodite/")

    private val geminiTtsIds = setOf(
        "gemini-3.8-flash-tts",
        "gemini-3.8-flash-lite-tts",
        "gemini-3.1-flash-tts-preview",
    )

    private val geminiImageIds = setOf(
        "gemini-nano-banana-3",
        "gemini-nano-banana-2.1",
        "gemini-3.1-flash-image",
        "gemini-3.1-flash-lite-image",
        "gemini-3-pro-image",
        "gemini-2.5-flash-image",
    )

    private val policies: Map<ProviderType, ProviderAllowlistPolicy> = mapOf(
        // ── DEFAULT (Unrestricted) Providers (9) ─────────────────────────────────────────
        ProviderType.OPENAI to ProviderAllowlistPolicy(ProviderType.OPENAI, AllowlistMode.DEFAULT),
        ProviderType.ANTHROPIC to ProviderAllowlistPolicy(ProviderType.ANTHROPIC, AllowlistMode.DEFAULT),
        ProviderType.XAI to ProviderAllowlistPolicy(ProviderType.XAI, AllowlistMode.DEFAULT),
        ProviderType.TOGETHER to ProviderAllowlistPolicy(ProviderType.TOGETHER, AllowlistMode.DEFAULT),
        ProviderType.HUGGINGFACE to ProviderAllowlistPolicy(ProviderType.HUGGINGFACE, AllowlistMode.DEFAULT),
        ProviderType.FREEMODEL to ProviderAllowlistPolicy(ProviderType.FREEMODEL, AllowlistMode.DEFAULT),
        ProviderType.HAL_X to ProviderAllowlistPolicy(ProviderType.HAL_X, AllowlistMode.DEFAULT),
        ProviderType.AI_SENSE to ProviderAllowlistPolicy(ProviderType.AI_SENSE, AllowlistMode.DEFAULT),
        ProviderType.CUSTOM to ProviderAllowlistPolicy(ProviderType.CUSTOM, AllowlistMode.DEFAULT),

        // ── Google Gemini (TTS & Image restricted; Text/Chat default) ────────────────────
        ProviderType.GEMINI to ProviderAllowlistPolicy(
            providerType = ProviderType.GEMINI,
            mode = AllowlistMode.RESTRICTED,
            capabilityRestrictedIds = mapOf(
                ModelCapabilityCategory.TEXT_TO_SPEECH to geminiTtsIds,
                ModelCapabilityCategory.IMAGE_GENERATION to geminiImageIds,
            ),
        ),

        // ── Groq (10 models) ─────────────────────────────────────────────────────────────
        ProviderType.GROQ to ProviderAllowlistPolicy(
            providerType = ProviderType.GROQ,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "qwen/qwen3.8-27b",
                "whisper-large-v3",
                "whisper-large-v3-turbo",
                "canopylabs/orpheus-v1-english",
                "canopylabs/orpheus-arabic-saudi",
                "openai/gpt-oss-safeguard-20b",
                "meta-llama/llama-prompt-guard-2-86m",
                "meta-llama/llama-prompt-guard-2-22m",
            ),
        ),

        // ── DeepSeek (2 models) ──────────────────────────────────────────────────────────
        ProviderType.DEEPSEEK to ProviderAllowlistPolicy(
            providerType = ProviderType.DEEPSEEK,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "deepseek-flash",
                "deepseek-v4-pro",
            ),
        ),

        // ── OpenRouter (13 free models) ──────────────────────────────────────────────────
        ProviderType.OPENROUTER to ProviderAllowlistPolicy(
            providerType = ProviderType.OPENROUTER,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "openrouter/free",
                "meta/muse-ember-1.1:free",
                "nvidia/nemotron-3.5-super-vl:free",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
                "google/gemma-4-31b-it:free",
                "google/gemma-4-26b-a4b-it:free",
                "z-ai/glm-5.3:free",
                "~z-ai/glm-latest:free",
                "nvidia/nemotron-3-ultra-550b-a55b:free",
                "nvidia/nemotron-3.5-lightning:free",
                "recursive/flint-v1.1:free",
                "~recursive/flint-latest:free",
                "liquid/lfm-3-1.7b:free",
            ),
            aliases = mapOf(
                "z-ai/glm-latest:free" to "~z-ai/glm-latest:free",
                "recursive/flint-latest:free" to "~recursive/flint-latest:free",
            ),
        ),

        // ── Mistral AI (9 models + 4 official latest aliases) ────────────────────────────
        ProviderType.MISTRAL to ProviderAllowlistPolicy(
            providerType = ProviderType.MISTRAL,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "mistral-large-4",
                "mistral-5-flash",
                "mistral-5-nano",
                "mistral-small-2603",
                "mistral-medium-3-5",
                "ministral-14b-2512",
                "ministral-8b-2512",
                "ministral-3b-2512",
                "codestral-2508",
            ),
            aliases = mapOf(
                "mistral-5-flash-latest" to "mistral-5-flash",
                "mistral-5-nano-latest" to "mistral-5-nano",
                "mistral-small-latest" to "mistral-small-2603",
                "mistral-medium-latest" to "mistral-medium-3-5",
            ),
        ),

        // ── AMD Token Labs (11 models) ───────────────────────────────────────────────────
        ProviderType.AMD_TOKEN_LAB to ProviderAllowlistPolicy(
            providerType = ProviderType.AMD_TOKEN_LAB,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "DeepSeek-V4-Flash-0731",
                "DeepSeek-V4.1-Flash-1214",
                "Gemma-4-31B-IT",
                "MiniCPM-V-4.7-1B",
                "MiniCPM-V-4.7-35B-A3B",
                "MiniCPM5-2B",
                "Qwen3.8-27B",
                "Qwen4-35B-A3B",
                "Clef",
                "d3",
                "d3-flash",
            ),
        ),

        // ── NVIDIA NIM (26 models: 7 Image + 19 Text/Vision/Reasoning) ───────────────────
        ProviderType.NVIDIA_NIM to ProviderAllowlistPolicy(
            providerType = ProviderType.NVIDIA_NIM,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                // Image Generation (7)
                "black-forest-labs/flux-3-image-klein",
                "black-forest-labs/flux.2-klein-4b",
                "black-forest-labs/flux.1-kontext-dev",
                "black-forest-labs/flux.1-schnell",
                "black-forest-labs/flux.1-dev",
                "stabilityai/stable-diffusion-3.5-large",
                "nvidia/cosmos3-nano",
                // Text, Vision and Reasoning (19)
                "nvidia/nemotron-3-ultra-550b-a55b",
                "nvidia/nemotron-3.5-super-vl-120b-a12b",
                "nvidia/nemotron-3.5-lightning-30b-a3b",
                "nvidia/nemotron-3.5-bolt-e4b",
                "deepseek-ai/deepseek-v4.1-flash",
                "deepseek-ai/deepseek-v4-pro-0813",
                "moonshotai/kimi-k3.1-pro",
                "zhipuai/glm-5.3",
                "zhipuai/glm-5.3-flash",
                "qwen/qwen4-35b-a3b",
                "qwen/qwen3.8-27b",
                "mistralai/mistral-large-4",
                "mistralai/mistral-small-4-119b-2603",
                "google/gemma-4-31b-it",
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "stepfun-ai/step-5-preview",
                "thinkingmachines/inkling-2-small",
                "thinkingmachines/inkling-2-mini",
            ),
        ),

        // ── Cerebras (3 models) ──────────────────────────────────────────────────────────
        ProviderType.CEREBRAS to ProviderAllowlistPolicy(
            providerType = ProviderType.CEREBRAS,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "gpt-oss-120b",
                "qwen-3.8-27b",
                "inkling-2-small",
            ),
        ),

        // ── xKiro (Selected free models + verified free Qwen/MiniMax families) ───────────
        ProviderType.XKIRO to ProviderAllowlistPolicy(
            providerType = ProviderType.XKIRO,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "deepseek/deepseek-v4.1-flash-free",
                "iceman-contributor",
                "beam-1.0-contributor",
                "subq-savant-1.4",
                "stealth/tinsel-alpha:free",
                "glyph-cluster",
                "flint-1.1",
            ),
            freeFamilyMatcher = { model ->
                val idLower = model.id.lowercase()
                val isFree = idLower.endsWith(":free") || idLower.endsWith("-free")
                val isQwen = idLower.contains("qwen") &&
                    (idLower.contains("3.8") || idLower.contains("3.7") || idLower.contains("3.6"))
                val isMiniMax = idLower.contains("minimax")
                isFree && (isQwen || isMiniMax)
            },
        ),

        // ── Apinex (16 free models) ──────────────────────────────────────────────────────
        ProviderType.APINEX to ProviderAllowlistPolicy(
            providerType = ProviderType.APINEX,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "free/gemini-4-hydrogen",
                "free/gemini-3.8-flash",
                "free/gpt-6-luna",
                "free/deepseek-v4.1-flash",
                "free/deepseek-v4-flash-0731",
                "free/glm-5.3-flash",
                "free/glm-5.3",
                "free/minimax-m3.1-flash",
                "free/kimi-k3",
                "free/muse-spark-1.3",
                "free/qwen-3.8-max",
                "free/mimo-v2.6-flash",
                "free/hy4",
                "free/hy4-flash",
                "free/jev-1.13",
                "free/drex-2.0",
            ),
        ),

        // ── Cohere (7 models) ────────────────────────────────────────────────────────────
        ProviderType.COHERE to ProviderAllowlistPolicy(
            providerType = ProviderType.COHERE,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "command-a-plus",
                "command-a-03-2025",
                "command-a-reasoning-08-2025",
                "command-a-translate",
                "command-r7b-12-2024",
                "north-mini-code-1.0",
                "north-small-translate-1.0",
            ),
        ),

        // ── Requesty (4 models) ──────────────────────────────────────────────────────────
        ProviderType.REQUESTY to ProviderAllowlistPolicy(
            providerType = ProviderType.REQUESTY,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "nvidia/nemotron-3-ultra-550b-a55b",
                "nvidia/nemotron-3.5-lightning-30b-a3b",
                "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
                "google/gemma-4-31b-it",
            ),
        ),

        // ── Z.ai (3 models) ──────────────────────────────────────────────────────────────
        ProviderType.Z_AI to ProviderAllowlistPolicy(
            providerType = ProviderType.Z_AI,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "glm-4.7-flash",
                "glm-4.5-flash",
                "glm-4.6v-flash",
            ),
        ),

        // ── Kilo Gateway (7 free models) ─────────────────────────────────────────────────
        ProviderType.KILO_GATEWAY to ProviderAllowlistPolicy(
            providerType = ProviderType.KILO_GATEWAY,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "kilo-auto/free",
                "nvidia/nemotron-3.5-super-vl:free",
                "nvidia/nemotron-3-ultra:free",
                "minimax/minimax-m3.1-flash:free",
                "minimax/minimax-m3:free",
                "z-ai/glm-latest:free",
                "recursive/flint-latest:free",
            ),
        ),

        // ── OVH AI Endpoints (3 models, case-sensitive) ──────────────────────────────────
        ProviderType.OVH_AI to ProviderAllowlistPolicy(
            providerType = ProviderType.OVH_AI,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "Olala-v1.0-mini-7A1B",
                "Olala-v1.0-summarise",
                "Qwen3Guard-Gen-0.6B",
            ),
            caseSensitiveIds = true,
        ),

        // ── AI Horde (10 model variants, backend-prefix normalization) ───────────────────
        ProviderType.AI_HORDE to ProviderAllowlistPolicy(
            providerType = ProviderType.AI_HORDE,
            mode = AllowlistMode.RESTRICTED,
            allowedModelIds = setOf(
                "gemma-4-12B-it-QAT-Q4_0",
                "Qwen/Qwen3.5-35B-A3B-Base",
                "mistralai/Mistral-Large-Instruct-2411",
                "mistralai/Mistral-Large-Instruct-2407",
                "mistralai/Mistral-Small-3.1-24B-Base-2503",
                "ConicCat/Mistral-Small-3.2-AntiRep-24B",
                "mistralai/Magistral-Small-2509",
                "meta-llama/Llama-3.1-70B",
                "deepcogito/cogito-v2-preview-llama-70B",
                "L3-8B-Stheno-v3.2",
            ),
            stripBackendPrefixes = aiHordePrefixes,
        ),
    )

    fun getPolicy(providerType: ProviderType): ProviderAllowlistPolicy =
        policies[providerType] ?: ProviderAllowlistPolicy(providerType, AllowlistMode.DEFAULT)

    fun normalizeModelId(providerType: ProviderType, modelId: String): String {
        val policy = getPolicy(providerType)
        var normalized = modelId.trim()
        if (providerType == ProviderType.GEMINI && normalized.startsWith("models/", true)) {
            normalized = normalized.substringAfter('/')
        }
        if (providerType == ProviderType.XKIRO) {
            val bare = normalized.lowercase().removeSuffix(":free").removeSuffix("-free")
            if (bare in policy.allowedModelIds) normalized = bare
        }
        for (prefix in policy.stripBackendPrefixes) {
            if (normalized.startsWith(prefix, ignoreCase = true)) {
                normalized = normalized.removePrefix(normalized.substring(0, prefix.length))
                break
            }
        }
        return if (policy.caseSensitiveIds) normalized else normalized.lowercase()
    }

    fun resolveAlias(providerType: ProviderType, modelId: String): String {
        val policy = getPolicy(providerType)
        val normalized = normalizeModelId(providerType, modelId)
        val aliasMatch = policy.aliases.entries.firstOrNull { (alias, _) ->
            if (policy.caseSensitiveIds) alias == normalized else alias.equals(normalized, ignoreCase = true)
        }
        return aliasMatch?.value ?: modelId.trim()
    }

    fun identity(type: ProviderType, id: String): String =
        if (getPolicy(type).mode == AllowlistMode.DEFAULT) id
        else normalizeModelId(type, resolveAlias(type, id))

    // A card entry is deliberately not a ModelInfo. Only discovery supplies request IDs.
    data class CardEntry(val name: String, val metadata: ModelInfo?)

    fun managementModels(type: ProviderType, catalog: List<ModelInfo>): List<CardEntry> {
        val policy = getPolicy(type)
        val fixed = policy.allowedModelIds + policy.capabilityRestrictedIds.values.flatten()
        val entries = linkedMapOf<String, CardEntry>()
        for (id in fixed) entries[identity(type, id)] = CardEntry(id, null)
        for (model in catalog) {
            val key = identity(type, model.id)
            val previous = entries[key]
            if (previous == null && (!model.isAvailable || !isAllowed(type, model.id, modelInfo = model))) continue
            if (previous?.metadata?.isAvailable == true || (previous?.metadata != null && !model.isAvailable)) continue
            entries[key] = CardEntry(previous?.name ?: model.displayName.ifBlank { model.id }, model)
        }
        return entries.values.toList()
    }

    fun isAllowed(
        providerType: ProviderType,
        modelId: String,
        capability: ModelCapabilityCategory? = null,
        modelInfo: ModelInfo? = null,
    ): Boolean {
        val policy = getPolicy(providerType)
        if (policy.mode == AllowlistMode.DEFAULT) return true

        val resolved = resolveAlias(providerType, modelId)
        val normalized = normalizeModelId(providerType, resolved)

        if (capability != null && policy.capabilityRestrictedIds.containsKey(capability)) {
            val capSet = policy.capabilityRestrictedIds[capability].orEmpty()
            return capSet.any { allowed ->
                if (policy.caseSensitiveIds) allowed == normalized else allowed.equals(normalized, ignoreCase = true)
            }
        }

        // For Gemini, if capability is not TTS or Image Generation, allow default text/chat discovery
        if (providerType == ProviderType.GEMINI) {
            val isTts = geminiTtsIds.any { it.equals(normalized, ignoreCase = true) } ||
                normalized.contains("tts", ignoreCase = true)
            val isImage = geminiImageIds.any { it.equals(normalized, ignoreCase = true) } ||
                normalized.contains("image", ignoreCase = true) ||
                normalized.contains("banana", ignoreCase = true)
            if (isTts) return geminiTtsIds.any { it.equals(normalized, ignoreCase = true) }
            if (isImage) return geminiImageIds.any { it.equals(normalized, ignoreCase = true) }
            return true
        }

        val matchesExplicit = policy.allowedModelIds.any { allowed ->
            if (policy.caseSensitiveIds) allowed == normalized else allowed.equals(normalized, ignoreCase = true)
        }
        if (matchesExplicit) return true

        if (modelInfo != null && policy.freeFamilyMatcher?.invoke(modelInfo) == true) {
            return true
        }

        return false
    }

    fun filterModels(providerType: ProviderType, discoveredModels: List<ModelInfo>): List<ModelInfo> {
        val policy = getPolicy(providerType)
        if (policy.mode == AllowlistMode.DEFAULT) return discoveredModels

        val seenCanonical = LinkedHashSet<String>()
        val result = ArrayList<ModelInfo>(discoveredModels.size)
        for (model in discoveredModels) {
            val capability = when {
                ModelCapability.IMAGE_GENERATION in model.capabilities ||
                    model.operation == ModelCapability.IMAGE_GENERATION -> ModelCapabilityCategory.IMAGE_GENERATION
                else -> null
            }
            if (!isAllowed(providerType, model.id, capability, model)) continue
            val canonical = normalizeModelId(providerType, resolveAlias(providerType, model.id))
            if (seenCanonical.add(canonical)) {
                result.add(model)
            }
        }
        return result
    }
}
