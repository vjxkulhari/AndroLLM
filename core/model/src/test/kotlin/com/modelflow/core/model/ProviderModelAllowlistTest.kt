package com.modelflow.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderModelAllowlistTest {
    @Test fun configuredCountsSurviveEmptyCatalogAndRestart() {
        val counts = mapOf(
            "GEMINI" to 9, "GROQ" to 10, "DEEPSEEK" to 2, "OPENROUTER" to 13,
            "MISTRAL" to 9, "AMD_TOKEN_LAB" to 11, "NVIDIA_NIM" to 26, "CEREBRAS" to 3,
            "XKIRO" to 7, "APINEX" to 16, "COHERE" to 7, "REQUESTY" to 4, "Z_AI" to 3,
            "KILO_GATEWAY" to 7, "OVH_AI" to 3, "AI_HORDE" to 10
        )
        assertEquals(25, ProviderType.entries.size)
        for (type in ProviderType.entries) {
            val cards = ProviderModelAllowlist.managementModels(type, emptyList())
            assertEquals(type.name, counts[type.name] ?: 0, cards.size)
            assertTrue(cards.all { it.metadata == null })
            if (type.name !in counts) {
                val live = fakeModel("dynamic")
                assertEquals(live, ProviderModelAllowlist.managementModels(type, listOf(live)).single().metadata)
            }
        }
    }

    @Test fun partialCatalogOnlySuppliesOneRequestId() {
        val type = ProviderType.AI_HORDE
        val live = fakeModel("KoboldCpp/l3-8b-STHENO-v3.2").copy(contextWindow = 4096)
        val rows = listOf(live, fakeModel("unconfigured"))
        val cards = ProviderModelAllowlist.managementModels(type, rows)
        assertEquals(10, cards.size)
        assertEquals(listOf(live), cards.mapNotNull { it.metadata })
        assertEquals(listOf(live), ProviderModelAllowlist.filterModels(type, rows))
        val stale = live.copy(isAvailable = false, isEnabled = false, zeroCostUntil = 1L)
        val restarted = ProviderModelAllowlist.managementModels(type, listOf(stale))
        assertEquals(cards.map { it.name }, restarted.map { it.name })
        assertFalse(restarted.any { it.metadata?.isAvailable == true })
    }

    @Test fun aliasesMergeWithoutChangingWireId() {
        fun check(type: ProviderType, id: String, count: Int) {
            val model = fakeModel(id)
            val cards = ProviderModelAllowlist.managementModels(type, listOf(model))
            assertEquals(count, cards.size)
            assertEquals(model, cards.mapNotNull { it.metadata }.single())
        }
        check(ProviderType.GEMINI, "models/gemini-2.5-flash-image", 9)
        check(ProviderType.GEMINI, "models/gemini-2.5-flash", 10)
        check(ProviderType.MISTRAL, "mistral-small-latest", 9)
        check(ProviderType.XKIRO, "iceman-contributor:free", 7)
        check(ProviderType.XKIRO, "qwen/qwen3.8-27b:free", 8)
        check(ProviderType.KILO_GATEWAY, "kilo-auto/free", 7)
    }


    private fun fakeModel(id: String, isImage: Boolean = false): ModelInfo =
        ModelInfo(
            id = id,
            providerId = "test",
            displayName = id,
            capabilities = if (isImage) setOf(ModelCapability.IMAGE_GENERATION) else setOf(ModelCapability.CHAT),
            operation = if (isImage) ModelCapability.IMAGE_GENERATION else ModelCapability.CHAT,
        )

    @Test
    fun `unrestricted default providers allow any discovered model`() {
        val unrestricted = listOf(
            ProviderType.OPENAI,
            ProviderType.ANTHROPIC,
            ProviderType.XAI,
            ProviderType.TOGETHER,
            ProviderType.HUGGINGFACE,
            ProviderType.FREEMODEL,
            ProviderType.HAL_X,
            ProviderType.AI_SENSE,
            ProviderType.CUSTOM,
        )
        for (provider in unrestricted) {
            assertEquals(AllowlistMode.DEFAULT, ProviderModelAllowlist.getPolicy(provider).mode)
            assertTrue(ProviderModelAllowlist.isAllowed(provider, "brand-new-model-2026"))
        }
    }

    @Test
    fun `gemini restricts tts and image generation but keeps text chat default`() {
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GEMINI, "gemini-2.5-pro"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GEMINI, "gemini-3.8-flash-tts", ModelCapabilityCategory.TEXT_TO_SPEECH))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.GEMINI, "gemini-2.5-pro-tts", ModelCapabilityCategory.TEXT_TO_SPEECH))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GEMINI, "gemini-nano-banana-3", ModelCapabilityCategory.IMAGE_GENERATION))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.GEMINI, "imagen-3.0-generate", ModelCapabilityCategory.IMAGE_GENERATION))
    }

    @Test
    fun `groq allows exactly 10 configured models and excludes unknown`() {
        val policy = ProviderModelAllowlist.getPolicy(ProviderType.GROQ)
        assertEquals(10, policy.allowedModelIds.size)
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GROQ, "openai/gpt-oss-120b"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GROQ, "whisper-large-v3-turbo"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GROQ, "canopylabs/orpheus-v1-english"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.GROQ, "meta-llama/llama-prompt-guard-2-86m"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.GROQ, "llama-3.1-8b-instant"))
    }

    @Test
    fun `mistral resolves official aliases and deduplicates`() {
        val discovered = listOf(
            fakeModel("mistral-5-flash"),
            fakeModel("mistral-5-flash-latest"),
            fakeModel("codestral-2508"),
            fakeModel("mistral-unrelated-999"),
        )
        val filtered = ProviderModelAllowlist.filterModels(ProviderType.MISTRAL, discovered)
        assertEquals(2, filtered.size)
        assertEquals(listOf("mistral-5-flash", "codestral-2508"), filtered.map { it.id })
    }

    @Test
    fun `openrouter allows only 13 free models and excludes paid`() {
        assertEquals(13, ProviderModelAllowlist.getPolicy(ProviderType.OPENROUTER).allowedModelIds.size)
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.OPENROUTER, "openrouter/free"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.OPENROUTER, "~z-ai/glm-latest:free"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.OPENROUTER, "z-ai/glm-5.3"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.OPENROUTER, "openai/gpt-4o"))
    }

    @Test
    fun `xkiro matches free qwen and minimax families without matching paid`() {
        val freeQwen = fakeModel("qwen/qwen-3.8-72b:free")
        val paidQwen = fakeModel("qwen/qwen-3.8-72b")
        val freeMiniMax = fakeModel("minimax/minimax-m3:free")
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.XKIRO, freeQwen.id, modelInfo = freeQwen))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.XKIRO, paidQwen.id, modelInfo = paidQwen))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.XKIRO, freeMiniMax.id, modelInfo = freeMiniMax))
    }

    @Test
    fun `ovh ai is case sensitive and excludes olala translate`() {
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.OVH_AI, "Olala-v1.0-mini-7A1B"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.OVH_AI, "olala-v1.0-mini-7a1b"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.OVH_AI, "Olala-v1.0-translate"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.OVH_AI, "Qwen3Guard-Gen-0.6B"))
    }

    @Test
    fun `ai horde normalizes backend prefixes for matching`() {
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.AI_HORDE, "koboldcpp/gemma-4-12B-it-QAT-Q4_0"))
        assertTrue(ProviderModelAllowlist.isAllowed(ProviderType.AI_HORDE, "aphrodite/L3-8B-Stheno-v3.2"))
        assertFalse(ProviderModelAllowlist.isAllowed(ProviderType.AI_HORDE, "koboldcpp/some-unknown-model"))
    }
}
