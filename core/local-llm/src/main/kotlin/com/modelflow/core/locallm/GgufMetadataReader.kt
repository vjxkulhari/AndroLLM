package com.modelflow.core.locallm

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufHeaderInfo(
    val isValid: Boolean,
    val version: Int = 0,
    val tensorCount: Long = 0L,
    val kvCount: Long = 0L,
    val error: String? = null
)

object GgufMetadataReader {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian

    fun readHeader(input: InputStream): GgufHeaderInfo {
        return runCatching {
            val header = ByteArray(24)
            var totalRead = 0
            while (totalRead < header.size) {
                val read = input.read(header, totalRead, header.size - totalRead)
                if (read <= 0) break
                totalRead += read
            }
            if (totalRead < 24) {
                return GgufHeaderInfo(isValid = false, error = "File too small to be a valid GGUF model.")
            }
            val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val magic = buf.int
            if (magic != GGUF_MAGIC) {
                return GgufHeaderInfo(isValid = false, error = "Invalid GGUF magic header.")
            }
            val version = buf.int
            if (version !in 1..3) {
                return GgufHeaderInfo(isValid = false, version = version, error = "Unsupported GGUF version: $version")
            }
            val tensorCount = buf.long
            val kvCount = buf.long
            GgufHeaderInfo(
                isValid = true,
                version = version,
                tensorCount = tensorCount,
                kvCount = kvCount
            )
        }.getOrElse {
            GgufHeaderInfo(isValid = false, error = it.message ?: "Failed to read GGUF header.")
        }
    }
}
