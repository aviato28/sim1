package app.nook.tiles

import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.glows
import kotlin.math.ceil

/** The four slots shared by the home-screen widget and the Quick Settings tiles. */
enum class TileKind(val defaultLabel: String) {
    BULB("Bedside bulb"),
    GEYSER("Geyser"),
    TV("TV"),

    /** First infrared device (fan, later the TV backlight). */
    IR("Fan"),
}

enum class TileState { ON, OFF, UNREACHABLE, NOT_SET_UP, LATER }

/** What one tile shows. Pure data so the mapping can be unit-tested without Android. */
data class TileInfo(
    val kind: TileKind,
    val deviceId: DeviceId?,
    val label: String,
    val subtitle: String,
    val state: TileState,
) {
    /** A tap toggles the device. */
    val togglable: Boolean
        get() = deviceId != null && (state == TileState.ON || state == TileState.OFF || state == TileState.UNREACHABLE)
}

const val SUBTITLE_NOT_SET_UP = "Set up in Nook"
const val SUBTITLE_UNREACHABLE = "Couldn't reach"
const val SUBTITLE_LATER = "Later"

/** Widget order: the same as the Home tiles (bulb, geyser, TV, then the infrared devices). */
val WIDGET_KINDS: List<TileKind> = listOf(TileKind.BULB, TileKind.GEYSER, TileKind.TV, TileKind.IR)

fun Device.tileKind(): TileKind = when (this) {
    is Device.Bulb -> TileKind.BULB
    is Device.Plug -> TileKind.GEYSER
    is Device.Tv -> TileKind.TV
    is Device.IrFan, is Device.IrLights -> TileKind.IR
}

/** The first device (in repository order) filling the slot, or null when it isn't set up. */
fun pickDevice(devices: List<Device>, kind: TileKind): Device? = devices.firstOrNull { it.tileKind() == kind }

fun tileInfo(kind: TileKind, device: Device?, nowMillis: Long): TileInfo {
    if (device == null) {
        return TileInfo(kind, null, kind.defaultLabel, SUBTITLE_NOT_SET_UP, TileState.NOT_SET_UP)
    }
    val label = device.name.ifBlank { kind.defaultLabel }
    val pendingIr = (device is Device.IrFan && device.statusNote != null) ||
        (device is Device.IrLights && device.statusNote != null)
    if (pendingIr) return TileInfo(kind, device.id, label, SUBTITLE_LATER, TileState.LATER)
    if (!device.reachable) return TileInfo(kind, device.id, label, SUBTITLE_UNREACHABLE, TileState.UNREACHABLE)

    val on = device.glows
    val subtitle = when (device) {
        is Device.Plug -> if (on) countdownText(device.countdownEndsAt, nowMillis) else "Off"
        is Device.IrFan -> device.lastSent?.let { "Sent $it" } ?: "Not sent yet"
        is Device.IrLights -> device.lastSent?.let { "Sent $it" } ?: "Not sent yet"
        else -> if (on) "On" else "Off"
    }
    return TileInfo(kind, device.id, label, subtitle, if (on) TileState.ON else TileState.OFF)
}

/** "Off in N min" while the plug's own timer runs, plain "On" when none is known. */
fun countdownText(endsAt: Long?, nowMillis: Long): String {
    if (endsAt == null) return "On"
    val minutes = ceil((endsAt - nowMillis) / 60_000.0).toInt()
    return if (minutes <= 0) "Switching off" else "Off in $minutes min"
}

fun tilesFor(devices: List<Device>, nowMillis: Long): List<TileInfo> =
    WIDGET_KINDS.map { kind -> tileInfo(kind, pickDevice(devices, kind), nowMillis) }

/** Quick Settings tile state (kept free of android.* so it can be tested on the JVM). */
enum class QsState { ACTIVE, INACTIVE, UNAVAILABLE }

fun TileInfo.qsState(): QsState = when (state) {
    TileState.ON -> QsState.ACTIVE
    TileState.OFF, TileState.UNREACHABLE -> QsState.INACTIVE
    TileState.NOT_SET_UP, TileState.LATER -> QsState.UNAVAILABLE
}
