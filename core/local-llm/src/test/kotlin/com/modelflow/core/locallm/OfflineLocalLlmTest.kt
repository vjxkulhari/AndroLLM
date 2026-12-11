package com.modelflow.core.locallm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OfflineLocalLlmTest {

    @Test
    fun `built-in catalog only contains lightweight 2-6GB RAM models`() {
        assertEquals(11, OfflineModelCatalog.builtInModels.size)
        assertTrue(OfflineModelCatalog.builtInModels.all { it.parameterBillions <= 4.0 })
        assertTrue(OfflineModelCatalog.builtInModels.all { it.recommendedTotalRamGb in 2..6 })
        assertTrue(OfflineModelCatalog.builtInModels.all { it.quantization.isNotBlank() })
    }

    @Test
    fun `gguf metadata reader validates magic header and rejects invalid files`() {
        val validBytes = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46554747) // GGUF
            .putInt(3)          // v3
            .putLong(42L)       // tensorCount
            .putLong(12L)       // kvCount
            .array()

        val valid = GgufMetadataReader.readHeader(ByteArrayInputStream(validBytes))
        assertTrue(valid.isValid)
        assertEquals(3, valid.version)
        assertEquals(42L, valid.tensorCount)
        assertEquals(12L, valid.kvCount)

        val invalid = GgufMetadataReader.readHeader(ByteArrayInputStream("NOT_GGUF_FILE_1234567890".toByteArray()))
        assertFalse(invalid.isValid)
    }
}
