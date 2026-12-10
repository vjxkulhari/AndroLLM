package com.modelflow.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class KeystoreCryptoManager @Inject constructor() {

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(encodedPayload: String): String {
        val combined = Base64.decode(encodedPayload, Base64.NO_WRAP)
        require(combined.isNotEmpty()) { "Encrypted payload is empty." }
        val ivSize = combined[0].toInt() and 0xFF
        require(ivSize in 12..16 && combined.size > 1 + ivSize) {
            "Malformed encrypted payload."
        }
        val iv = combined.copyOfRange(1, 1 + ivSize)
        val ciphertext = combined.copyOfRange(1 + ivSize, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH, iv))
        val plaintextBytes = cipher.doFinal(ciphertext)
        return String(plaintextBytes, Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "modelflow_api_key_master"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128

        fun maskApiKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.length <= 8) return "••••••••"
            val prefix = trimmed.take(4)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••$suffix"
        }

        fun redactSecrets(input: String): String {
            return input
                .replace(Regex("(sk-[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(AIza[A-Za-z0-9_-]{10,})"), "[REDACTED_KEY]")
                .replace(Regex("(gsk_[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(fm_[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(nvapi-[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(hf_[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(xai-[A-Za-z0-9_-]{8,})"), "[REDACTED_KEY]")
                .replace(Regex("(AQ\\.[A-Za-z0-9_-]{10,})"), "[REDACTED_KEY]")
                .replace(Regex("([?&]key=)[^&\\s]+"), "$1[REDACTED]")
                .replace(Regex("(Bearer\\s+)[A-Za-z0-9._-]+"), "$1[REDACTED]")
        }
    }
}
