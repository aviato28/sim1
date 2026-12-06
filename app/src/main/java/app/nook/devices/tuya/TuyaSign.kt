package app.nook.devices.tuya

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Request signing for the Tuya OpenAPI ("new" algorithm, HMAC-SHA256, upper-case hex). */
object TuyaSign {
    /**
     * [pathWithQuery] is the path plus the query with keys in alphabetical order, values NOT
     * url-encoded (e.g. "/v1.0/token?grant_type=1"). [accessToken] is null for the token request.
     */
    fun sign(
        clientId: String,
        secret: String,
        accessToken: String?,
        t: Long,
        nonce: String,
        method: String,
        body: String,
        pathWithQuery: String,
    ): String {
        val stringToSign = method.uppercase() + "\n" + sha256Hex(body) + "\n" + "" + "\n" + pathWithQuery
        val payload = clientId + (accessToken ?: "") + t + nonce + stringToSign
        return hmacSha256Hex(secret, payload).uppercase()
    }

    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).hex()

    private fun hmacSha256Hex(key: String, msg: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray(Charsets.UTF_8)).hex()
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
}
