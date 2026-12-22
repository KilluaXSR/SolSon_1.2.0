package com.solson.core.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure-JVM envelope codec for versioned encrypted credential storage.
 * Keeps wire framing and legacy-plaintext detection testable without Robolectric.
 *
 * Format: `enc_v1:<base64(iv[12] || ciphertext_with_gcm_tag)>`
 */
object SecretEnvelopeCodec {
    const val ENVELOPE_PREFIX = "enc_v1:"
    const val GCM_IV_LENGTH_BYTES = 12
    const val GCM_TAG_LENGTH_BITS = 128

    fun isEncryptedEnvelope(storedValue: String): Boolean =
        storedValue.startsWith(ENVELOPE_PREFIX) && storedValue.length > ENVELOPE_PREFIX.length

    fun isConfigured(storedValue: String?): Boolean = !storedValue.isNullOrBlank()

    fun encode(iv: ByteArray, ciphertext: ByteArray): String {
        require(iv.size == GCM_IV_LENGTH_BYTES) {
            "Expected $GCM_IV_LENGTH_BYTES-byte GCM IV, got ${iv.size}"
        }
        require(ciphertext.isNotEmpty()) { "Ciphertext must not be empty" }
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    /** Returns `iv to ciphertext`, or `null` if the stored string is malformed. */
    fun decode(storedValue: String): Pair<ByteArray, ByteArray>? {
        if (!isEncryptedEnvelope(storedValue)) return null
        val payload = storedValue.removePrefix(ENVELOPE_PREFIX)
        val combined = runCatching { Base64.getDecoder().decode(payload) }.getOrNull() ?: return null
        if (combined.size <= GCM_IV_LENGTH_BYTES) return null
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
        return iv to ciphertext
    }
}

interface CredentialCipher {
    /** Encrypts plaintext into an `enc_v1:` envelope, or returns null if encryption is unavailable. */
    fun encrypt(plaintext: String): String?

    /** Decrypts an `enc_v1:` envelope, or returns legacy plaintext unchanged during non-destructive migration. */
    fun decrypt(storedValue: String): String?
}

/**
 * Android Keystore-backed AES-256-GCM credential cipher.
 * Keys never leave the hardware/TEE-backed AndroidKeyStore where supported.
 */
class AndroidKeystoreCredentialCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : CredentialCipher {

    override fun encrypt(plaintext: String): String? {
        if (plaintext.isEmpty()) return ""
        return runCatching {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            SecretEnvelopeCodec.encode(iv, ciphertext)
        }.getOrNull()
    }

    override fun decrypt(storedValue: String): String? {
        if (storedValue.isBlank()) return ""
        if (!SecretEnvelopeCodec.isEncryptedEnvelope(storedValue)) {
            // Legacy plaintext stored by earlier versions: return intact so caller can migrate safely.
            return storedValue
        }
        val (iv, ciphertext) = SecretEnvelopeCodec.decode(storedValue) ?: return null
        return runCatching {
            val secretKey = getExistingSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(SecretEnvelopeCodec.GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "solson_credential_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
