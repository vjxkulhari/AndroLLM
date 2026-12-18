package com.modelflow.feature.chat

import com.modelflow.core.database.ProviderEntity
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

    @Test fun rankSelectionThenPriorChoiceAndNeverAssumeFreeFromTextRates() {
        val provider = ProviderEntity("openrouter", "openrouter", "OpenRouter", "https://openrouter.ai/api/v1/",
            true, "CONNECTED", 2, null)
        fun choice(id: String) = ImageChoice(provider, "c", provider.baseUrl,
            ImageOutputModel(id, ImageProtocol.ROUTER_IMAGES), false)
        val paid = choice("vendor/one")
        val last = choice("vendor/two")
        val free = choice("vendor/three:free")
        val all = listOf(free, last, paid)
        assertEquals(paid, orderedChoices(all, paid.identity, last.identity, false, BudgetConfig()).first())
        assertEquals(last, orderedChoices(all, null, last.identity, false, BudgetConfig()).first())
        assertEquals(listOf(free), orderedChoices(all, paid.identity, null, true, BudgetConfig()))
        assertEquals(listOf(free), orderedChoices(all, null, null, false,
            BudgetConfig(monthlyBudgetUsd = 2.0, hardLimitEnabled = true)))
    }
}
