package com.modelflow.feature.chat

import com.modelflow.core.database.*
import com.modelflow.core.model.Readiness
import com.modelflow.core.model.BudgetConfig
import com.modelflow.core.network.ImageOutputModel
import com.modelflow.core.network.ImageProtocol
import org.junit.Assert.*
import org.junit.Test

class ImageRoutingTest {
    @Test fun explicitRequestsAndOverride() {
        for (input in listOf(
            "Create a picture of Mars", "Could you please make a poster without text?",
            "Draw a fox", "Generate an image of a tree", "एक पोस्टर बनाओ", "सूरज की तस्वीर बनाइए",
            "Ek photo bana do", "meri ek tasveer banao", "image generate karo", "एक लोगो डिजाइन करो"
        )) assertEquals(input, input, ImageIntent.prompt(input, false))
        assertEquals("An old town", ImageIntent.prompt("/image An old town", false))
    }

    @Test fun switchIsConservative() {
        for (input in listOf(
            "Can you describe this image?", "Create a prompt for an image", "Give me a poster idea",
            "What is in this picture?", "Image generation kaise hota hai?", "इस तस्वीर का वर्णन करो",
            "एक पोस्टर बनाओ के लिए प्रॉम्प्ट लिखो", "Is photo ko samjhao", "Generate a Docker image",
            "Please create an image classifier", "Explain how to draw a tree", "Hello there",
            "Don't generate an image", "Translate 'create an image' into French"
        )) assertNull(input, ImageIntent.prompt(input, false))
        assertNull(ImageIntent.prompt("Draw a cat", true))
    }

    @Test fun pinOnlyExplicitModelInstructions() {
        val ids = listOf("gemini-2.5-flash-image", "gpt-image-1", "google/gemini-3-pro-image-preview")
        for (s in listOf("Nano Banana se lion banao", "Nano Banana se ek poster banao",
            "नैनो बनाना से एक तस्वीर बनाओ", "Use Nano Banana to create an image of a lake")) {
            assertEquals(s, s, ImageIntent.prompt(s, false))
            assertEquals(s, ids[0], ImageModelRequest.resolve(s, ids))
        }
        assertEquals(ids[1], ImageModelRequest.resolve("Make an image using GPT Image 1", ids))
        assertEquals(ids[2], ImageModelRequest.resolve("Draw a fox using Nano Banana Pro", ids))
        assertEquals(ids[1], ImageModelRequest.resolve("--model gpt-image-1 a fox", ids))
        assertEquals("a fox", ImageModelRequest.description("--model gpt-image-1 a fox"))
        assertNull(ImageModelRequest.resolve("Draw a Nano Banana in a basket", ids))
        assertNull(ImageModelRequest.resolve("Create an image of GPT Image 1", ids))
        assertNull(ImageIntent.prompt("Nano Banana se poster banane ka prompt likho", false))
        assertThrows(ImageRouteError::class.java) { ImageModelRequest.resolve("Draw using Nano Banana 2", ids) }
        assertThrows(ImageRouteError::class.java) {
            ImageModelRequest.resolve("Use Nano Banana or GPT Image 1 to draw flowers", ids)
        }
    }

    @Test fun fastestReliableRecentSuccessWinsAndHardBudgetFiltersPaidModels() {
        val provider = ProviderEntity("openrouter", "openrouter", "OpenRouter", com.modelflow.core.model.ProviderType.OPENROUTER.defaultBaseUrl,
            true, "CONNECTED", 2, null)
        fun choice(id: String, latency: Long, successes: Int, free: Boolean = false) =
            ImageChoice(provider, "c", provider.baseUrl,
                ImageOutputModel(id, ImageProtocol.ROUTER_IMAGES, if (free) Long.MAX_VALUE else 0), false,
                ModelHealthEntity("scope", id, imageOp.name, successes = successes, attempts = 10, latencyMs = latency),
                if (successes > 0) Readiness.READY else Readiness.UNVERIFIED)
        val slow = choice("slow", 1500, 10)
        val fast = choice("fast", 800, 10)
        val unreliable = choice("unreliable", 500, 2)
        val free = choice("free", 0, 0, true)
        val all = listOf(free, slow, fast, unreliable)
        assertEquals(fast, orderedChoices(all, slow.identity, false, BudgetConfig()).first())
        assertEquals(listOf(free), orderedChoices(all, slow.identity, true, BudgetConfig()))
        assertEquals(listOf(free), orderedChoices(all, null, false,
            BudgetConfig(monthlyBudgetUsd = 2.0, hardLimitEnabled = true)))
    }
}
