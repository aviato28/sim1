package app.nook.devices.tuya

import app.nook.devices.driver.FriendlyDeviceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Tuya data centres (each has its own API host; the project must be created in the matching one). */
enum class TuyaRegion(val label: String, val host: String) {
    INDIA("India", "openapi.tuyain.com"),
    EUROPE("Europe", "openapi.tuyaeu.com"),
    US("US (West)", "openapi.tuyaus.com"),
    CHINA("China", "openapi.tuyacn.com"),
    ;

    companion object {
        fun fromName(name: String?): TuyaRegion = entries.firstOrNull { it.name == name } ?: INDIA
    }
}

/** Tuya answered with success=false. Message is already user-friendly ("Tuya says: ..."). */
class TuyaApiException(val code: Int, val rawMsg: String) : Exception(friendlyMessage(code, rawMsg)) {
    companion object {
        fun friendlyMessage(code: Int, msg: String): String {
            val hint = when (code) {
                1004 -> " Check the Access ID and Access Secret, and the data center."
                1106, 28841105, 28841107 -> " Make sure the project is subscribed to \"IoT Core\" and \"IR Control Hub Open Service\" and your app account is linked."
                1013, 1010 -> " Check the phone's clock is set automatically."
                else -> ""
            }
            return "Tuya says: ${msg.ifBlank { "error $code" }}.$hint".replace("..", ".")
        }
    }
}

/** Credentials for one Tuya cloud project. Never log these. */
data class TuyaCredentials(
    val accessId: String,
    val accessSecret: String,
    val region: TuyaRegion = TuyaRegion.INDIA,
    /** Linked app account uid; blank means "use the project's associated users". */
    val uid: String = "",
)

/**
 * Minimal Tuya OpenAPI client: token fetch/refresh and signed requests. Cloud only.
 * TODO(later step): local Tuya control (device local key fetched once from the cloud) tried first.
 */
class TuyaCloud(
    private val http: OkHttpClient,
    private val creds: TuyaCredentials,
    private val clock: () -> Long = System::currentTimeMillis,
    private val baseUrl: String = "https://${creds.region.host}",
) {
    private val lock = Mutex()
    private var token: String? = null
    private var tokenExpiresAt = 0L

    /** GET/POST/PUT/DELETE; returns the "result" element. Throws [TuyaApiException] or [IOException]. */
    suspend fun call(method: String, path: String, query: Map<String, String> = emptyMap(), body: JsonElement? = null): JsonElement {
        val bodyText = body?.toString().orEmpty()
        return try {
            send(method, path, query, bodyText, ensureToken())
        } catch (e: TuyaApiException) {
            if (e.code != CODE_TOKEN_INVALID && e.code != CODE_TOKEN_EXPIRED) throw e
            lock.withLock { token = null }
            send(method, path, query, bodyText, ensureToken())
        }
    }

    suspend fun ensureToken(): String = lock.withLock {
        val current = token
        if (current != null && clock() < tokenExpiresAt) return current
        val result = send("GET", "/v1.0/token", mapOf("grant_type" to "1"), "", null).jsonObject
        val fresh = result["access_token"]?.jsonPrimitive?.contentOrNull
            ?: throw FriendlyDeviceException("Tuya didn't return a token. Check the Access ID and Secret.")
        val ttlSec = result["expire_time"]?.jsonPrimitive?.longOrNull ?: 7200L
        token = fresh
        // Renew a few minutes early.
        tokenExpiresAt = clock() + (ttlSec - 300).coerceAtLeast(60) * 1000
        fresh
    }

    private suspend fun send(method: String, path: String, query: Map<String, String>, bodyText: String, accessToken: String?): JsonElement =
        withContext(Dispatchers.IO) {
            val sorted = query.toSortedMap()
            val pathWithQuery = if (sorted.isEmpty()) path else path + "?" + sorted.entries.joinToString("&") { "${it.key}=${it.value}" }
            val t = clock()
            val sign = TuyaSign.sign(creds.accessId, creds.accessSecret, accessToken, t, "", method, bodyText, pathWithQuery)
            val url = (baseUrl + path).toHttpUrl().newBuilder().apply { sorted.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val builder = Request.Builder().url(url)
                .header("client_id", creds.accessId)
                .header("sign", sign)
                .header("t", t.toString())
                .header("sign_method", "HMAC-SHA256")
            if (accessToken != null) builder.header("access_token", accessToken)
            val rb = if (method == "GET") null else bodyText.toRequestBody(JSON)
            builder.method(method, rb)
            parse(http.newCall(builder.build()).execute().use { it.body.string() })
        }

    companion object {
        const val CODE_TOKEN_INVALID = 1010
        const val CODE_TOKEN_EXPIRED = 1011
        private val JSON = "application/json".toMediaType()
        private val parser = Json { ignoreUnknownKeys = true }

        internal fun parse(text: String): JsonElement {
            val obj = try {
                parser.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw FriendlyDeviceException("Tuya sent an answer Nook couldn't read. Try again later.")
            }
            val ok = obj["success"]?.jsonPrimitive?.booleanOrNull ?: false
            if (!ok) {
                val code = obj["code"]?.jsonPrimitive?.intOrNull ?: -1
                val msg = obj["msg"]?.jsonPrimitive?.contentOrNull.orEmpty()
                throw TuyaApiException(code, msg)
            }
            return obj["result"] ?: JsonPrimitive(true)
        }
    }
}

/** Last four characters only, for logs. */
fun String.tail4(): String = "…" + takeLast(4)
