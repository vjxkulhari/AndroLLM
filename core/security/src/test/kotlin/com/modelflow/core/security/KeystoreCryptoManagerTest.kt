package com.modelflow.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KeystoreCryptoManagerTest {

    @Test
    fun `maskApiKey hides middle characters`() {
        assertEquals("sk-p••••1234", KeystoreCryptoManager.maskApiKey("sk-proj-abcdef1234"))
    }

    @Test
    fun `redactSecrets removes bearer tokens and api keys`() {
        val raw = "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abc.def failed with sk-1234567890abcdef"
        val redacted = KeystoreCryptoManager.redactSecrets(raw)
        assertFalse(redacted.contains("sk-1234567890abcdef"))
        assertFalse(redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
    }
}
