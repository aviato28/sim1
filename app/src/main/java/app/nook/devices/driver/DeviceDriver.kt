package app.nook.devices.driver

import app.nook.devices.Device
import app.nook.devices.DeviceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class Brand { WIZ, TAPO, GOOGLE_TV, TUYA_IR }

/** Everything the UI can ask a device to do. A driver returns failure for what it doesn't support. */
sealed interface DeviceCommand {
    data class SetPower(val on: Boolean) : DeviceCommand
    /** 1..100 */
    data class SetBrightness(val pct: Int) : DeviceCommand
    data class SetColorTemp(val kelvin: Int) : DeviceCommand
    data class SetColor(val r: Int, val g: Int, val b: Int) : DeviceCommand
    data class SetScene(val id: String) : DeviceCommand
    /** Switch off after this many minutes (on the device itself); null cancels the countdown. */
    data class SetCountdown(val minutes: Int?) : DeviceCommand
    data class TvKey(val key: app.nook.devices.driver.TvKey) : DeviceCommand
    data class TvVolume(val level: Int) : DeviceCommand
    data class TvLaunchApp(val appId: String) : DeviceCommand
    data class TvText(val text: String) : DeviceCommand
    /** [code] is the IR label the tile shows ("On", "Off", "Speed 3", ...); the Tuya driver maps it. */
    data class IrSend(val code: String) : DeviceCommand
}

enum class TvKey {
    POWER, UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, MENU,
    PLAY_PAUSE, VOLUME_UP, VOLUME_DOWN, MUTE,
}

/** An error whose message is safe to show to the user as is (instead of "Couldn't reach ..."). */
class FriendlyDeviceException(message: String) : Exception(message)

/**
 * One driver per brand. Owns discovery, state and commands for that brand's devices and exposes
 * them as [Device]s. Must not talk to the network before [start] and must stop all work in [stop].
 */
interface DeviceDriver {
    val brand: Brand

    /** Current devices of this brand (empty when not set up / not found). */
    val devices: StateFlow<List<Device>>

    /** Re-read state (and rediscover by hardware id if the address changed). Called when the app comes to the front. */
    suspend fun refresh()

    /** Re-read only [deviceId]; drivers with several devices override this to avoid touching the others. */
    suspend fun refresh(deviceId: DeviceId) = refresh()

    /** Applies [command] to the device with [deviceId] and completes when the device confirmed it. */
    suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit>

    fun start(scope: CoroutineScope)
    fun stop()
}
