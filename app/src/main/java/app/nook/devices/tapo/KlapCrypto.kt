package app.nook.devices.tapo

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Wrong credentials, or the plug rejected the login. */
class TapoAuthException(message: String) : Exception(message)

/** The plug answered, but not in a way KLAP allows (bad signature, bad status, ...). */
class KlapException(message: String) : Exception(message)

/** The plug answered a request with a non-zero `error_code`. */
class TapoDeviceError(val code: Int, method: String) : Exception("Plug refused $method (error $code)")

/** TP-Link account login used for the plug. Never logged. */
class TapoCredentials(val username: String, val password: String)

/** Pure KLAP v2 crypto (see python-kasa `klaptransport.py`). */
object Klap {
    private fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

    private fun sha1(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)

    /** KLAP v2 auth hash: sha256(sha1(username) + sha1(password)). */
    fun authHash(username: String, password: String): ByteArray =
        sha256(sha1(username.toByteArray()), sha1(password.toByteArray()))

    /** What the plug sends after its remote seed in handshake1. */
    fun handshake1Hash(local: ByteArray, remote: ByteArray, authHash: ByteArray): ByteArray =
        sha256(local, remote, authHash)

    /** Body of the handshake2 request. */
    fun handshake2Hash(local: ByteArray, remote: ByteArray, authHash: ByteArray): ByteArray =
        sha256(remote, local, authHash)

    // Public, well-known TP-Link defaults that python-kasa also tries (base64 decoded there).
    private const val KASA_SETUP_USER = "kasa@tp-link.net"
    private const val KASA_SETUP_PASS = "kasaSetup"
    private const val TAPO_DEFAULT_USER = "test@tp-link.net"
    private const val TAPO_DEFAULT_PASS = "test"

    /**
     * Auth hashes to try, in order: the user's own login first, then the same fallbacks as
     * python-kasa (the plug sometimes answers with its default credentials instead).
     */
    fun candidateAuthHashes(username: String, password: String): List<ByteArray> {
        val trimmed = username.trim().lowercase()
        val list = mutableListOf(authHash(username, password))
        if (trimmed != username) list += authHash(trimmed, password)
        for (name in listOf(username, trimmed).distinct()) {
            if (name.isNotEmpty()) list += authHash(name, KASA_SETUP_PASS)
        }
        list += authHash(KASA_SETUP_USER, KASA_SETUP_PASS)
        list += authHash(TAPO_DEFAULT_USER, TAPO_DEFAULT_PASS)
        list += authHash("", "")
        return list
    }

    /** The first of [candidates] the plug's handshake1 answer matches, or null. */
    fun matchAuthHash(candidates: List<ByteArray>, local: ByteArray, remote: ByteArray, serverHash: ByteArray): ByteArray? =
        candidates.firstOrNull { MessageDigest.isEqual(handshake1Hash(local, remote, it), serverHash) }
}

/** Encrypts requests and decrypts responses of one KLAP session. Not thread-safe; callers serialise. */
class KlapSession(local: ByteArray, remote: ByteArray, authHash: ByteArray) {
    private val key: ByteArray = sha256Of("lsk", local, remote, authHash).copyOf(16)
    private val ivPrefix: ByteArray
    private val sig: ByteArray = sha256Of("ldk", local, remote, authHash).copyOf(28)

    /** Sequence number of the last request (starts at a value derived from the seeds). */
    var seq: Int
        private set

    init {
        val iv = sha256Of("iv", local, remote, authHash)
        ivPrefix = iv.copyOf(12)
        seq = beInt(iv, 28)
    }

    /** Encrypts [plain], advancing the sequence number. Returns signature + ciphertext and the seq used. */
    fun encrypt(plain: ByteArray): Pair<ByteArray, Int> {
        seq += 1
        val ct = cipher(Cipher.ENCRYPT_MODE, seq).doFinal(plain)
        val signature = sha256Of(sig, intBytes(seq), ct)
        return (signature + ct) to seq
    }

    /** Verifies the signature of [message] for request [seq] and decrypts it. */
    fun decrypt(message: ByteArray, seq: Int): String {
        if (message.size < 48 || (message.size - 32) % 16 != 0) throw KlapException("Not a KLAP message")
        val ct = message.copyOfRange(32, message.size)
        val expected = sha256Of(sig, intBytes(seq), ct)
        if (!MessageDigest.isEqual(expected, message.copyOf(32))) throw KlapException("Bad KLAP signature")
        return String(cipher(Cipher.DECRYPT_MODE, seq).doFinal(ct), Charsets.UTF_8)
    }

    private fun cipher(mode: Int, seq: Int): Cipher =
        Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(ivPrefix + intBytes(seq)))
        }

    /** Key, IV prefix and signature key (exposed for tests). */
    internal fun derived(): Triple<ByteArray, ByteArray, ByteArray> = Triple(key, ivPrefix, sig)

    private companion object {
        fun sha256Of(vararg parts: Any): ByteArray = MessageDigest.getInstance("SHA-256").run {
            parts.forEach { update(if (it is String) it.toByteArray() else it as ByteArray) }
            digest()
        }

        fun intBytes(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

        fun beInt(b: ByteArray, off: Int) =
            ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
    }
}
