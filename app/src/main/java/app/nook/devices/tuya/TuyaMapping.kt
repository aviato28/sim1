package app.nook.devices.tuya

import app.nook.devices.driver.Brand
import app.nook.devices.registry.ConfiguredDevice

/** Fan remote: one power toggle plus the speed keys in order (speed 1 first). */
data class FanMapping(val hubId: String, val remoteId: String, val power: String, val speeds: List<String>)

/** TV backlight remote with separate On and Off keys. */
data class LightsMapping(val hubId: String, val remoteId: String, val on: String, val off: String)

/** TV remote: power toggle only. */
data class TvMapping(val hubId: String, val remoteId: String, val power: String)

/** Reads and writes the key mapping in [ConfiguredDevice.extra]. Holds ids, never secrets. */
object TuyaMappings {
    const val FAN_ID = "fan"
    const val LIGHTS_ID = "tv-backlight"
    const val TV_ID = "tv-power"

    const val HUB = "hub"
    const val REMOTE = "remote"
    const val POWER = "power"
    const val SPEEDS = "speeds"
    const val ON = "on"
    const val OFF = "off"
    const val LAST_SPEED = "last_speed"
    const val LAST_SENT = "last_sent"

    private const val SEP = "\n"

    fun fan(d: ConfiguredDevice?): FanMapping? {
        val e = d?.extra ?: return null
        val hub = e[HUB]; val remote = e[REMOTE]; val power = e[POWER]
        if (hub.isNullOrBlank() || remote.isNullOrBlank() || power.isNullOrBlank()) return null
        val speeds = e[SPEEDS].orEmpty().split(SEP).filter { it.isNotBlank() }
        return FanMapping(hub, remote, power, speeds)
    }

    fun lights(d: ConfiguredDevice?): LightsMapping? {
        val e = d?.extra ?: return null
        val hub = e[HUB]; val remote = e[REMOTE]; val on = e[ON]; val off = e[OFF]
        if (hub.isNullOrBlank() || remote.isNullOrBlank() || on.isNullOrBlank() || off.isNullOrBlank()) return null
        return LightsMapping(hub, remote, on, off)
    }

    fun tv(d: ConfiguredDevice?): TvMapping? {
        val e = d?.extra ?: return null
        val hub = e[HUB]; val remote = e[REMOTE]; val power = e[POWER]
        if (hub.isNullOrBlank() || remote.isNullOrBlank() || power.isNullOrBlank()) return null
        return TvMapping(hub, remote, power)
    }

    fun fanDevice(m: FanMapping, keep: ConfiguredDevice? = null) = ConfiguredDevice(
        id = FAN_ID, brand = Brand.TUYA_IR, name = keep?.name ?: "Fan", hardwareId = m.remoteId,
        extra = (keep?.extra.orEmpty().filterKeys { it == LAST_SPEED || it == LAST_SENT }) +
            mapOf(HUB to m.hubId, REMOTE to m.remoteId, POWER to m.power, SPEEDS to m.speeds.joinToString(SEP)),
    )

    fun lightsDevice(m: LightsMapping, keep: ConfiguredDevice? = null) = ConfiguredDevice(
        id = LIGHTS_ID, brand = Brand.TUYA_IR, name = keep?.name ?: "TV backlight", hardwareId = m.remoteId,
        extra = (keep?.extra.orEmpty().filterKeys { it == LAST_SENT }) +
            mapOf(HUB to m.hubId, REMOTE to m.remoteId, ON to m.on, OFF to m.off),
    )

    fun tvDevice(m: TvMapping) = ConfiguredDevice(
        id = TV_ID, brand = Brand.TUYA_IR, name = "TV power (IR)", hardwareId = m.remoteId,
        extra = mapOf(HUB to m.hubId, REMOTE to m.remoteId, POWER to m.power),
    )
}

/** Guesses which key is which from names like "Power", "Speed 2", "LED On". */
object TuyaKeySuggest {
    private fun IrKey.text() = (name + " " + key).lowercase()
    private val onWord = Regex("(^|[^a-z])on([^a-z]|$)")
    private val offWord = Regex("(^|[^a-z])off([^a-z]|$)")

    /** The remote named for [role] ("fan", "backlight", "tv"); "tv" never matches the backlight remote. */
    fun remoteFor(role: String, remotes: List<TuyaRemote>): TuyaRemote? {
        fun n(r: TuyaRemote) = r.name.lowercase().trim()
        return when (role) {
            "fan" -> remotes.firstOrNull { "fan" in n(it) }
            "backlight" -> remotes.firstOrNull { n(it).let { x -> "backlight" in x || "led" in x || "light" in x } }
            else -> remotes.firstOrNull { n(it) == "tv" || n(it).startsWith("tv ") && "backlight" !in n(it) && "led" !in n(it) }
                ?: remotes.firstOrNull { "tv" in n(it) && "backlight" !in n(it) && "led" !in n(it) }
        }
    }

    fun power(keys: List<IrKey>): IrKey? =
        keys.firstOrNull { it.key.equals("power", true) || it.name.equals("power", true) }
            ?: keys.firstOrNull { val t = it.text(); t.contains("power") || t.contains("pwr") }
            ?: keys.firstOrNull { val t = it.text(); onWord.containsMatchIn(t) && offWord.containsMatchIn(t) }

    fun on(keys: List<IrKey>): IrKey? =
        keys.firstOrNull { val t = it.text(); onWord.containsMatchIn(t) && !offWord.containsMatchIn(t) }

    fun off(keys: List<IrKey>): IrKey? =
        keys.firstOrNull { val t = it.text(); offWord.containsMatchIn(t) && !onWord.containsMatchIn(t) }

    /** Speed keys in order: "speed 1/2/3", plain digits, or low/medium/high. */
    fun speeds(keys: List<IrKey>): List<IrKey> {
        val power = power(keys)
        val ranked = keys.filter { it != power }.mapNotNull { k ->
            val t = k.text().trim()
            val n = Regex("""\d+""").find(t)?.value?.toIntOrNull()
            val rank = when {
                t.contains("speed") || t.contains("fan") || t.matches(Regex("""\d+\s*\d*""")) || t.matches(Regex("""[a-z_]*\d+[a-z_ ]*""")) ->
                    if (n != null && n in 1..9) n else null
                else -> null
            } ?: when {
                Regex("(^|[^a-z])(low|min)").containsMatchIn(t) -> 1
                Regex("(^|[^a-z])(mid|medium)").containsMatchIn(t) -> 2
                Regex("(^|[^a-z])(high|max)").containsMatchIn(t) -> 3
                else -> null
            }
            rank?.let { it to k }
        }
        return ranked.sortedBy { it.first }.distinctBy { it.first }.map { it.second }
    }
}
