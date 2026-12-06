package app.nook.devices

typealias DeviceId = String

const val BEDROOM = "bedroom"

/** Light colour of a [Device.Bulb]: either a white temperature or an RGB colour. */
sealed interface BulbLight {
    data class Temperature(val kelvin: Int) : BulbLight
    data class Rgb(val rgb: Int) : BulbLight
}

sealed interface Device {
    val id: DeviceId
    val name: String
    val roomId: String

    /** False when the last refresh or command couldn't reach the device (the other fields are then last known values). */
    val reachable: Boolean

    data class Bulb(
        override val id: DeviceId,
        override val name: String,
        override val roomId: String,
        val on: Boolean,
        /** 1..100 */
        val brightness: Int,
        val light: BulbLight = BulbLight.Temperature(2700),
        /** Active built-in scene (driver-defined id), or null when a plain colour/white is set. */
        val sceneId: String? = null,
        override val reachable: Boolean = true,
    ) : Device

    data class Plug(
        override val id: DeviceId,
        override val name: String,
        override val roomId: String,
        val on: Boolean,
        val watts: Double? = null,
        val todayKwh: Double? = null,
        val monthKwh: Double? = null,
        /** Epoch millis when the plug's own countdown timer will switch it off, or null. */
        val countdownEndsAt: Long? = null,
        override val reachable: Boolean = true,
    ) : Device

    data class Tv(
        override val id: DeviceId,
        override val name: String,
        override val roomId: String,
        val on: Boolean,
        /** Display name of the app in front (e.g. "YouTube"). */
        val currentApp: String? = null,
        /** Android package of the app in front (e.g. "com.google.android.youtube.tv"). */
        val currentAppPackage: String? = null,
        /** Title of what is playing, when the debugging port is linked and an app has a media session. */
        val nowPlayingTitle: String? = null,
        /** True playing, false paused, null unknown. */
        val playing: Boolean? = null,
        val volume: Int? = null,
        val maxVolume: Int? = null,
        val muted: Boolean? = null,
        override val reachable: Boolean = true,
    ) : Device

    /** Infrared fan: state is unknown, only the last command sent is. */
    data class IrFan(
        override val id: DeviceId,
        override val name: String,
        override val roomId: String,
        val lastSent: String? = null,
        /** Shown instead of "Last sent" when set (e.g. the driver isn't available yet). */
        val statusNote: String? = null,
        /** Number of speed keys the fan remote has (0 when unknown / not set up). */
        val speedCount: Int = 0,
        override val reachable: Boolean = true,
    ) : Device

    /** Infrared LED strip with separate On/Off commands. */
    data class IrLights(
        override val id: DeviceId,
        override val name: String,
        override val roomId: String,
        val lastSent: String? = null,
        val statusNote: String? = null,
        override val reachable: Boolean = true,
    ) : Device
}

val Device.isInfrared: Boolean get() = this is Device.IrFan || this is Device.IrLights

/** Whether the tile should glow: real state for Wi-Fi devices, last command for IR devices. */
val Device.glows: Boolean
    get() = when (this) {
        is Device.Bulb -> on
        is Device.Plug -> on
        is Device.Tv -> on
        is Device.IrFan -> lastSent != null && lastSent != IR_OFF
        is Device.IrLights -> lastSent == IR_ON
    }

/** Whether the device supports an explicit power on/off command (used by "All off"). */
val Device.hasPower: Boolean get() = this is Device.Bulb || this is Device.Plug || this is Device.Tv

fun Device.withPower(on: Boolean): Device = when (this) {
    is Device.Bulb -> copy(on = on)
    is Device.Plug -> copy(on = on)
    is Device.Tv -> copy(on = on)
    else -> this
}

fun Device.withReachable(reachable: Boolean): Device = when (this) {
    is Device.Bulb -> copy(reachable = reachable)
    is Device.Plug -> copy(reachable = reachable)
    is Device.Tv -> copy(reachable = reachable)
    is Device.IrFan -> copy(reachable = reachable)
    is Device.IrLights -> copy(reachable = reachable)
}

/** The device as it will look after a tap on its tile. */
fun Device.toggled(): Device = when (this) {
    is Device.Bulb -> copy(on = !on)
    is Device.Plug -> copy(on = !on)
    is Device.Tv -> copy(on = !on)
    is Device.IrFan -> copy(lastSent = if (lastSent == IR_OFF) IR_FAN_DEFAULT_SPEED else IR_OFF)
    is Device.IrLights -> copy(lastSent = if (lastSent == IR_ON) IR_OFF else IR_ON)
}

const val IR_ON = "On"
const val IR_OFF = "Off"
const val IR_FAN_DEFAULT_SPEED = "Speed 3"
