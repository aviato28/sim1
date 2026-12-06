package app.nook.store

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM encryption of short strings. Output is Base64(iv || ciphertext+tag).
 * The key is supplied by [keyProvider] so tests can use a plain in-memory key while the app
 * uses a non-exportable Android Keystore key.
 */
class AesGcmCipher(private val keyProvider: () -> SecretKey) {
    private val random = SecureRandom()

    fun encrypt(plain: String): String {
        // Let the cipher pick the IV: Android Keystore keys refuse a caller-provided IV
        // ("Caller-provided IV not permitted"), and GCM providers generate a fresh random one.
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider(), random)
        val iv = cipher.iv
        check(iv != null && iv.size == IV_BYTES) { "Unexpected IV length ${iv?.size}" }
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + body)
    }

    /** Throws if the data was tampered with or the key is wrong. */
    fun decrypt(encoded: String): String {
        val raw = Base64.getDecoder().decode(encoded)
        require(raw.size > IV_BYTES) { "Ciphertext too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            keyProvider(),
            GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES),
        )
        return String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
