package com.modelflow.feature.chat

import com.modelflow.core.model.*
import com.modelflow.core.locallm.optimization.TokenBudgetManager
import org.junit.Assert.*
import org.junit.Test

class SmartPlanTest {
    private fun message(i: Int) = ChatMessage(id = "$i", conversationId = "c",
        role = if (i % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT,
        content = "m$i " + "a".repeat(180), timestamp = i.toLong())
    private fun plan(s: AppSettings, window: Int = 4096) =
        smartPlan((0..40).map(::message), s, window, 512, { it.length / 4 }, TokenBudgetManager())

    @Test fun recentTurnsAndBudget() {
        val p = requireNotNull(plan(AppSettings(tokenMode = "Aggressive")))
        assertEquals((34..40).map { "$it" }, p.messages.map { it.id })
        assertEquals(message(40), p.messages.last())
        assertTrue(p.used + p.output + 128 <= p.context)
        assertTrue(p.output <= 512)
    }
    @Test fun noRoom() { assertNull(plan(AppSettings(), 200)) }
    @Test fun summaryAndPrivacy() {
        val s = AppSettings(tokenMode = "Custom", tokenThreshold = 50, tokenRecent = 4)
        assertTrue(requireNotNull(plan(s, 2048)).summary > 0)
        assertEquals(0, requireNotNull(plan(s.copy(privacyModeEnabled = true), 2048)).summary)
    }
}
