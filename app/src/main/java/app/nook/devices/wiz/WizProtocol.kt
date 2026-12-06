package app.nook.devices.wiz

import app.nook.devices.BulbLight
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** WiZ local protocol: JSON over UDP port 38899. Pure encode/decode, no I/O. */
object WizProtocol {
    const val PORT = 38899
    const val MIN_DIMMING = 10
    const val MIN_KELVIN = 2200
    const val MAX_KELVIN = 6500

    private val json = Json { ignoreUnknownKeys = true }

    fun getPilot(): String = message("getPilot", buildJsonObject {})

    fun setPilot(params: Map<String, Any>): String =
        message(
            "setPilot",
            buildJsonObject {
                params.forEach { (k, v) ->
                    when (v) {
                        is Boolean -> put(k, v)
                        is Int -> put(k, v)
                        else -> put(k, v.toString())
                    }
                }
            },
        )

    /** Discovery probe; replies carry the bulb's MAC. [phoneIp] is only sent on the LAN, never logged. */
    fun registration(phoneIp: String): String = message(
        "registration",
        buildJsonObject {
            put("phoneMac", "AAAAAAAAAAAA")
            put("register", false)
            put("phoneIp", phoneIp)
            put("id", "1")
        },
    )

    private fun message(method: String, params: JsonObject): String =
        buildJsonObject {
            put("method", method)
            put("params", params)
        }.toString()

    /** App brightness 1..100 -> WiZ dimming 10..100 (the bulb rejects anything below 10). */
    fun toWizDimming(pct: Int): Int {
        val p = pct.coerceIn(1, 100)
        return MIN_DIMMING + Math.round((p - 1) * (100 - MIN_DIMMING) / 99f)
    }

    /** WiZ dimming 10..100 -> app brightness 1..100. */
    fun fromWizDimming(dimming: Int): Int {
        val d = dimming.coerceIn(MIN_DIMMING, 100)
        return (1 + Math.round((d - MIN_DIMMING) * 99 / (100 - MIN_DIMMING).toFloat())).coerceIn(1, 100)
    }

    /** Decodes any reply. Returns null if it is not a JSON object. */
    fun parseReply(text: String): WizReply? {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val error = root["error"] as? JsonObject
        if (error != null) return WizReply(root.str("method"), null, error.str("message") ?: "error")
        return WizReply(root.str("method"), root["result"] as? JsonObject, null)
    }

    /** Decodes a getPilot (or registration) reply; null if it is something else. */
    fun parsePilot(text: String): WizPilot? {
        val result = parseReply(text)?.result ?: return null
        val r = result.int("r")
        val g = result.int("g")
        val b = result.int("b")
        return WizPilot(
            mac = result.str("mac")?.let(::normalizeMac),
            on = result.bool("state"),
            dimming = result.int("dimming"),
            temp = result.int("temp"),
            rgb = if (r != null && g != null && b != null) (r shl 16) or (g shl 8) or b else null,
            sceneId = result.int("sceneId")?.takeIf { it > 0 },
        )
    }

    /** MAC as 12 lowercase hex digits, no separators; null when it isn't a MAC. */
    fun normalizeMac(raw: String): String? =
        raw.filter { it.isLetterOrDigit() }.lowercase()
            .takeIf { it.length == 12 && it.all { c -> c in "0123456789abcdef" } }

    /** Stable device id: last 6 hex digits of the MAC. */
    fun deviceId(mac: String) = "wiz-" + mac.takeLast(6)

    /** Safe-to-log form: last 4 hex digits only. */
    fun maskMac(mac: String) = "…" + mac.takeLast(4)

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}

data class WizReply(val method: String?, val result: JsonObject?, val error: String?) {
    val ok: Boolean get() = error == null
}

/** What a bulb reports in getPilot. Every field may be absent depending on firmware/mode. */
data class WizPilot(
    val mac: String? = null,
    val on: Boolean? = null,
    val dimming: Int? = null,
    val temp: Int? = null,
    val rgb: Int? = null,
    val sceneId: Int? = null,
) {
    val light: BulbLight
        get() = when {
            rgb != null && temp == null -> BulbLight.Rgb(rgb)
            else -> BulbLight.Temperature(temp ?: 2700)
        }
}

/** The curated scenes shown as presets; ids from the WiZ scene table. */
object WizScenes {
    data class Scene(val id: Int, val name: String)

    val presets = listOf(
        Scene(6, "Cozy"),
        Scene(11, "Warm white"),
        Scene(12, "Daylight"),
        Scene(14, "Night light"),
        Scene(16, "Relax"),
        Scene(15, "Focus"),
    )
}
