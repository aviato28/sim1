package app.nook.devices.tapo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Base64

/** What `get_device_info` tells us. */
data class TapoInfo(
    val deviceId: String,
    val mac: String,
    val model: String,
    val nickname: String,
    val on: Boolean,
    /** Plug's own "auto off" timer (fallback countdown): seconds left, or null when not running. */
    val autoOffRemainSeconds: Long?,
)

data class TapoEnergy(val watts: Double?, val todayKwh: Double?, val monthKwh: Double?)

/** Pure helpers: parsing, unit conversion, safety cap and cost. */
object TapoMath {
    const val SAFETY_CAP_MINUTES = 60
    val DURATIONS = listOf(15, 30, 45, 60)

    /** The countdown actually used: default 60 when unset, never above the safety cap, at least 1. */
    fun cappedMinutes(requested: Int?): Int = (requested ?: SAFETY_CAP_MINUTES).coerceIn(1, SAFETY_CAP_MINUTES)

    fun whToKwh(wh: Long?): Double? = wh?.let { it / 1000.0 }

    fun mwToWatts(mw: Long?): Double? = mw?.let { it / 1000.0 }

    fun cost(kwh: Double?, ratePerUnit: Double): Double? = kwh?.let { it * ratePerUnit }

    /** "₹1.74" for today-sized amounts. */
    fun rupees2(amount: Double): String = "₹" + "%.2f".format(java.util.Locale.US, amount)

    /** "₹58" for month-sized amounts. */
    fun rupees0(amount: Double): String = "₹" + "%.0f".format(java.util.Locale.US, amount)

    fun kwhText(kwh: Double): String = "%.2f kWh".format(java.util.Locale.US, kwh)

    fun countdownEndsAt(nowMillis: Long, remainSeconds: Long?): Long? =
        remainSeconds?.takeIf { it > 0 }?.let { nowMillis + it * 1000 }

    /** Plug models Nook accepts (P100 family; P3xx power strips and bulbs are not plugs). */
    fun isSupportedPlug(model: String): Boolean {
        val m = model.trim().uppercase()
        return listOf("P100", "P105", "P110", "P115").any { m.startsWith(it) }
    }

    /** Colon-less upper-case form, so "aa-bb:cc" and "AABBCC" compare equal. */
    fun normalizeMac(mac: String): String = mac.filter { it.isLetterOrDigit() }.uppercase()

    /** "AA:BB:CC:DD:EE:FF" for storing. */
    fun prettyMac(mac: String): String = normalizeMac(mac).chunked(2).joinToString(":")

    /** Last 4 chars only: safe for the debug log. */
    fun tail(secret: String): String = "…" + secret.takeLast(4)

    fun parseInfo(obj: JsonObject): TapoInfo {
        fun str(key: String) = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        val nick = str("nickname").let { raw ->
            runCatching { String(Base64.getDecoder().decode(raw), Charsets.UTF_8) }.getOrDefault(raw)
        }
        val autoOffOn = str("auto_off_status") == "on"
        return TapoInfo(
            deviceId = str("device_id"),
            mac = str("mac"),
            model = str("model"),
            nickname = nick,
            on = obj["device_on"]?.jsonPrimitive?.booleanOrNull ?: false,
            autoOffRemainSeconds = if (autoOffOn) obj["auto_off_remain_time"]?.jsonPrimitive?.longOrNull else null,
        )
    }

    fun parseEnergy(usage: JsonObject?, currentPowerW: JsonObject?): TapoEnergy {
        fun long(key: String) = usage?.get(key)?.jsonPrimitive?.longOrNull
        val mw = long("current_power") ?: currentPowerW?.get("current_power")?.jsonPrimitive?.longOrNull?.let { it * 1000 }
        return TapoEnergy(mwToWatts(mw), whToKwh(long("today_energy")), whToKwh(long("month_energy")))
    }

    /** One countdown rule: id and remaining seconds, only rules that switch the plug off. */
    data class Rule(val id: String, val remainSeconds: Long, val enabled: Boolean)

    fun parseRules(result: JsonObject?): List<Rule> {
        val array = (result?.get("countdown_rules") ?: result?.get("rule_list")) as? JsonArray ?: return emptyList()
        return array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val off = (o["desired_states"] as? JsonObject)?.get("on")?.jsonPrimitive?.booleanOrNull == false
            if (!off) return@mapNotNull null
            val remain = o["remain"]?.jsonPrimitive?.let { it.longOrNull ?: it.doubleOrNull?.toLong() } ?: 0L
            Rule(id, remain, o["enable"]?.jsonPrimitive?.booleanOrNull ?: true)
        }
    }

    fun addCountdownParams(minutes: Int): JsonObject = buildJsonObject {
        put("delay", minutes * 60)
        put("desired_states", buildJsonObject { put("on", false) })
        put("enable", true)
        put("remain", minutes * 60)
    }
}

/**
 * Request shapes of the P100/P110 "smart" protocol on top of a [TapoLink].
 *
 * Countdown: the plug's own rule list (`add_countdown_rule`, `get_countdown_rules`,
 * `remove_countdown_rule`). python-kasa does not implement these for smart plugs, so if a firmware
 * answers "unknown method" we fall back to the verified `auto_off` config (`set_auto_off_config`,
 * `auto_off_status` / `auto_off_remain_time` in device info), which also runs on the plug.
 */
class TapoApi(private val link: TapoLink, private val clock: () -> Long = System::currentTimeMillis) {
    private var useAutoOff = false

    suspend fun info(): TapoInfo = TapoMath.parseInfo(link.call("get_device_info") ?: JsonObject(emptyMap()))

    suspend fun setPower(on: Boolean) {
        link.call("set_device_info", buildJsonObject { put("device_on", on) })
    }

    /** Energy numbers; null fields for plugs that do not measure (P100/P105). */
    suspend fun energy(): TapoEnergy {
        val usage = try {
            link.call("get_energy_usage")
        } catch (e: TapoDeviceError) {
            return TapoEnergy(null, null, null)
        }
        return TapoMath.parseEnergy(usage, null)
    }

    /** Just the live watts (cheap call used by the detail screen's 5 s refresh). */
    suspend fun watts(): Double? = try {
        TapoMath.parseEnergy(link.call("get_energy_usage"), null).watts
    } catch (e: TapoDeviceError) {
        null
    }

    /** Epoch millis when the plug's own timer will switch it off, or null when none runs. */
    suspend fun countdownEndsAt(info: TapoInfo): Long? {
        if (useAutoOff) return TapoMath.countdownEndsAt(clock(), info.autoOffRemainSeconds)
        return try {
            val rules = TapoMath.parseRules(link.call("get_countdown_rules"))
            val remain = rules.filter { it.enabled }.maxOfOrNull { it.remainSeconds }
            TapoMath.countdownEndsAt(clock(), remain) ?: TapoMath.countdownEndsAt(clock(), info.autoOffRemainSeconds)
        } catch (e: TapoDeviceError) {
            if (e.code == UNKNOWN_METHOD) useAutoOff = true
            TapoMath.countdownEndsAt(clock(), info.autoOffRemainSeconds)
        }
    }

    /** Replaces the plug's countdown with [minutes] (already capped), or removes it when null. */
    suspend fun setCountdown(minutes: Int?) {
        if (!useAutoOff) {
            try {
                clearRules()
                if (minutes != null) link.call("add_countdown_rule", TapoMath.addCountdownParams(minutes))
                return
            } catch (e: TapoDeviceError) {
                if (e.code != UNKNOWN_METHOD) throw e
                useAutoOff = true
            }
        }
        link.call(
            "set_auto_off_config",
            buildJsonObject {
                // Never disabled: with no chosen countdown the plug keeps the safety cap.
                put("enable", true)
                put("delay_min", minutes ?: TapoMath.SAFETY_CAP_MINUTES)
            },
        )
    }

    /**
     * Safety cap on the plug itself: its auto-off config (`enable`, `delay_min` = 60). This runs on
     * the plug whenever it is switched on, so it also covers the physical button and the Tapo app.
     */
    suspend fun setSafetyCap() {
        link.call(
            "set_auto_off_config",
            buildJsonObject {
                put("enable", true)
                put("delay_min", TapoMath.SAFETY_CAP_MINUTES)
            },
        )
    }

    private suspend fun clearRules() {
        TapoMath.parseRules(link.call("get_countdown_rules")).forEach { rule ->
            link.call("remove_countdown_rule", buildJsonObject { put("id", rule.id) })
        }
    }

    companion object {
        const val UNKNOWN_METHOD = -1002
    }
}
