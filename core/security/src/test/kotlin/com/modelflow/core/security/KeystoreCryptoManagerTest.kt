package com.modelflow.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeystoreCryptoManagerTest {

    @Test
    fun `redactSecrets masks all supported provider key formats and query params`() {
        val raw = "Failed: key=AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz, " +
            "Bearer sk-proj-1234567890abcdef, " +
            "gsk_1234567890abcdef, " +
            "fm_55f986b8dff934d42b1223ee437c204ec0c7da4c, " +
            "nvapi-1234567890abcdef, " +
            "hf_1234567890abcdef, " +
            "AQ.Ab8RN6JOzcR3OCEewe_3G6tDClgtki5Qg2, " +
            "https://example.com/v1/models?key=secret123"
        val redacted = KeystoreCryptoManager.redactSecrets(raw)

        assertFalse(redacted.contains("AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz"))
        assertFalse(redacted.contains("sk-proj-1234567890abcdef"))
        assertFalse(redacted.contains("gsk_1234567890abcdef"))
        assertFalse(redacted.contains("fm_55f986b8dff934d42b1223ee437c204ec0c7da4c"))
        assertFalse(redacted.contains("nvapi-1234567890abcdef"))
        assertFalse(redacted.contains("hf_1234567890abcdef"))
        assertFalse(redacted.contains("AQ.Ab8RN6JOzcR3OCEewe_3G6tDClgtki5Qg2"))
        assertFalse(redacted.contains("secret123"))
        assertTrue(redacted.contains("[REDACTED_KEY]"))
        assertTrue(redacted.contains("?key=[REDACTED]"))
    }
}
