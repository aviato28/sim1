package app.nook.devices.tv

import android.annotation.SuppressLint
import app.nook.devices.driver.Brand
import app.nook.store.BrandSecrets
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

/** Nook's client identity towards TVs: a self-signed RSA-2048 certificate and its private key (both DER). */
class TvIdentity(val certDer: ByteArray, val keyPkcs8: ByteArray) {
    val certificate: X509Certificate by lazy {
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }
    val privateKey: PrivateKey by lazy { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyPkcs8)) }

    companion object {
        /** Generates a new identity valid for ten years. Takes about a second; call off the main thread. */
        fun generate(now: Long = System.currentTimeMillis(), commonName: String = "nook"): TvIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = der(0x30, der(0x31, der(0x30, der(0x06, byteArrayOf(0x55, 0x04, 0x03)) + der(0x0C, commonName.toByteArray()))))
            val sigAlg = der(0x30, der(0x06, SHA256_WITH_RSA) + der(0x05, ByteArray(0)))
            val basicConstraints = der(
                0x30,
                der(0x06, byteArrayOf(0x55, 0x1D, 0x13)) + der(0x04, der(0x30, der(0x01, byteArrayOf(0xFF.toByte())) + der(0x02, byteArrayOf(0)))),
            )
            val tbs = der(
                0x30,
                der(0xA0, der(0x02, byteArrayOf(2))) +
                    der(0x02, byteArrayOf(0x03, 0xE8.toByte())) +
                    sigAlg + name +
                    der(0x30, utcTime(now - DAY_MS) + utcTime(now + 10 * 365 * DAY_MS)) +
                    name + pair.public.encoded +
                    der(0xA3, der(0x30, basicConstraints)),
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(pair.private)
                update(tbs)
                sign()
            }
            val cert = der(0x30, tbs + sigAlg + der(0x03, byteArrayOf(0) + signature))
            return TvIdentity(cert, pair.private.encoded)
        }

        private val SHA256_WITH_RSA = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)
        private const val DAY_MS = 86_400_000L

        private fun utcTime(millis: Long): ByteArray {
            val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            return der(0x17, format.format(Date(millis)).toByteArray())
        }

        private fun der(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val n = content.size
            when {
                n < 0x80 -> out.write(n)
                n < 0x100 -> { out.write(0x81); out.write(n) }
                else -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xFF) }
            }
            out.write(content)
            return out.toByteArray()
        }
    }
}

/** Keeps the [TvIdentity] in the encrypted brand secrets (keys "tv.cert" and "tv.key", base64 DER). */
class TvIdentityStore(private val secrets: BrandSecrets) {
    private var cached: TvIdentity? = null

    suspend fun get(): TvIdentity {
        cached?.let { return it }
        val cert = secrets.get(Brand.GOOGLE_TV, CERT_KEY)
        val key = secrets.get(Brand.GOOGLE_TV, KEY_KEY)
        val loaded = if (cert != null && key != null) {
            runCatching { TvIdentity(Base64.getDecoder().decode(cert), Base64.getDecoder().decode(key)).also { it.certificate } }.getOrNull()
        } else {
            null
        }
        val identity = loaded ?: TvIdentity.generate().also {
            secrets.put(Brand.GOOGLE_TV, CERT_KEY, Base64.getEncoder().encodeToString(it.certDer))
            secrets.put(Brand.GOOGLE_TV, KEY_KEY, Base64.getEncoder().encodeToString(it.keyPkcs8))
        }
        cached = identity
        return identity
    }

    companion object {
        const val CERT_KEY = "tv.cert"
        const val KEY_KEY = "tv.key"
    }
}

/** The TV's certificate changed since pairing (or isn't the paired TV). */
class TvPinMismatchException : CertificateException("TV certificate changed")

fun fingerprint(cert: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

/** TLS sockets to a TV: presents [identity] as client certificate and hands the TV's certificate to [onServerCert]. */
object TvTls {
    const val REMOTE_PORT = 6466
    const val PAIRING_PORT = 6467

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    fun connect(
        host: String,
        port: Int,
        identity: TvIdentity,
        timeoutMs: Int = 5_000,
        onServerCert: (X509Certificate) -> Unit,
    ): SSLSocket {
        val keys = object : X509KeyManager {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = null
            override fun getCertificateChain(alias: String?) = arrayOf(identity.certificate)
            override fun getPrivateKey(alias: String?) = identity.privateKey
        }
        // The TV's certificate is self-signed; trust is established by pairing (pinned fingerprint), not by a CA.
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("No TV certificate")
                onServerCert(leaf)
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(trust), null) }
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(host, port), timeoutMs)
            raw.soTimeout = timeoutMs
            val socket = context.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            socket.startHandshake()
            socket.soTimeout = 0
            socket.tcpNoDelay = true
            return socket
        } catch (e: Exception) {
            runCatching { raw.close() }
            if (e is IOException) throw e
            throw IOException(e.message, e)
        }
    }

    private const val ALIAS = "nook"
}
