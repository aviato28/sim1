package app.nook.devices.tapo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** One authenticated conversation with one plug. */
interface TapoLink {
    /** Sends one request and returns its `result` object (null if the plug sent none). */
    suspend fun call(method: String, params: JsonObject? = null): JsonObject?

    fun close() = Unit
}

fun interface TapoLinkFactory {
    fun create(ip: String, creds: TapoCredentials): TapoLink
}

internal val tapoJson = Json { ignoreUnknownKeys = true }

/** Builds the JSON request body the plug expects (see python-kasa `SmartProtocol.get_smart_request`). */
internal fun buildTapoRequest(method: String, params: JsonObject?, nowMillis: Long, terminalUuid: String): String =
    buildJsonObject {
        put("method", method)
        put("request_time_milis", nowMillis)
        put("terminal_uuid", terminalUuid)
        if (params != null && params.isNotEmpty()) put("params", params)
    }.toString()

/** Real transport: KLAP v2 over plain HTTP on port 80. Sessions are re-established once on 403/expiry. */
class KlapLink(
    http: OkHttpClient,
    private val ip: String,
    private val creds: TapoCredentials,
    private val clock: () -> Long = System::currentTimeMillis,
) : TapoLink {
    private val client = http.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(14, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val mutex = Mutex()
    private val random = SecureRandom()
    private val terminalUuid = Base64.getEncoder().encodeToString(ByteArray(16).also(random::nextBytes))

    private var session: KlapSession? = null
    private var cookie: String? = null
    private var expiresAt = 0L

    /** Thrown inside [send] when the plug dropped our session; triggers one re-handshake. */
    private class SessionLost : Exception()

    override suspend fun call(method: String, params: JsonObject?): JsonObject? = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                send(method, params)
            } catch (_: SessionLost) {
                session = null
                try {
                    send(method, params)
                } catch (_: SessionLost) {
                    session = null
                    throw KlapException("Plug keeps refusing the session")
                }
            }
        }
    }

    override fun close() {
        session = null
    }

    private fun send(method: String, params: JsonObject?): JsonObject? {
        if (session == null || clock() >= expiresAt) handshake()
        val s = session!!
        val body = buildTapoRequest(method, params, clock(), terminalUuid)
        val (payload, seq) = s.encrypt(body.toByteArray())
        val url = baseUrl().addPathSegments("app/request").addQueryParameter("seq", seq.toString()).build()
        val request = Request.Builder().url(url)
            .header("Cookie", cookie.orEmpty())
            .post(payload.toRequestBody(OCTET))
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.code == 403) throw SessionLost()
            if (resp.code != 200) throw KlapException("Plug answered HTTP ${resp.code}")
            val text = s.decrypt(resp.body.bytes(), seq)
            val root = tapoJson.parseToJsonElement(text).jsonObject
            val code = root["error_code"]?.jsonPrimitive?.intOrNull ?: 0
            if (code == SESSION_EXPIRED || code == SESSION_TIMEOUT) throw SessionLost()
            if (code != 0) throw TapoDeviceError(code, method)
            return root["result"] as? JsonObject
        }
    }

    private fun handshake() {
        session = null
        val local = ByteArray(16).also(random::nextBytes)
        val h1 = client.newCall(
            Request.Builder().url(baseUrl().addPathSegments("app/handshake1").build()).post(local.toRequestBody(OCTET)).build(),
        ).execute().use { resp ->
            if (resp.code != 200) throw KlapException("Plug answered HTTP ${resp.code} to handshake1")
            val bytes = resp.body.bytes()
            if (bytes.size != 48) throw KlapException("Unexpected handshake1 answer")
            val cookies = resp.headers("Set-Cookie")
            Triple(bytes, parseCookie(cookies, SESSION_COOKIE), parseCookie(cookies, "TIMEOUT")?.toLongOrNull())
        }
        val remote = h1.first.copyOfRange(0, 16)
        val serverHash = h1.first.copyOfRange(16, 48)
        val auth = Klap.matchAuthHash(Klap.candidateAuthHashes(creds.username, creds.password), local, remote, serverHash)
            ?: throw TapoAuthException(AUTH_MESSAGE)
        val sessionCookie = h1.second?.let { "$SESSION_COOKIE=$it" }.orEmpty()
        client.newCall(
            Request.Builder().url(baseUrl().addPathSegments("app/handshake2").build())
                .header("Cookie", sessionCookie)
                .post(Klap.handshake2Hash(local, remote, auth).toRequestBody(OCTET)).build(),
        ).execute().use { resp ->
            if (resp.code != 200) throw KlapException("Plug answered HTTP ${resp.code} to handshake2")
        }
        cookie = sessionCookie
        // The plug's session lasts about a day; renew a bit early like python-kasa.
        val timeout = h1.third ?: DAY_SECONDS
        expiresAt = clock() + (timeout - EXPIRE_BUFFER_SECONDS).coerceAtLeast(60) * 1000
        session = KlapSession(local, remote, auth)
    }

    private fun baseUrl() = HttpUrl.Builder().scheme("http").host(ip).port(80)

    companion object {
        private val OCTET = "application/octet-stream".toMediaType()
        const val SESSION_COOKIE = "TP_SESSIONID"
        const val AUTH_MESSAGE = "TP-Link email or password didn't match the plug."
        private const val DAY_SECONDS = 86_400L
        private const val EXPIRE_BUFFER_SECONDS = 1_200L
        private const val SESSION_EXPIRED = -40401
        private const val SESSION_TIMEOUT = 9999

        internal fun parseCookie(setCookieHeaders: List<String>, name: String): String? =
            setCookieHeaders.asSequence()
                .flatMap { it.split(';').asSequence() }
                .map { it.trim() }
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
    }
}

/** Real factory used by the app. */
class KlapLinkFactory(private val http: OkHttpClient) : TapoLinkFactory {
    override fun create(ip: String, creds: TapoCredentials): TapoLink = KlapLink(http, ip, creds)
}
