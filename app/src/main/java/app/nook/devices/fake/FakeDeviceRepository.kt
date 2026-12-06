package app.nook.devices.fake

import app.nook.devices.BEDROOM
import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.TvKey
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.DeviceUnreachableException
import app.nook.devices.hasPower
import app.nook.devices.toggled
import app.nook.devices.withPower
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.random.Random

/** Simulated copies of the real devices, with network-like latency. */
class FakeDeviceRepository(
    private val latencyMillis: LongRange = 150L..400L,
    /** How long an unreachable device keeps us waiting before giving up. */
    private val unreachableAfterMillis: Long = 10_000,
    private val random: Random = Random.Default,
) : DeviceRepository {

    private val _devices = MutableStateFlow(initialDevices())
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _unreachable = MutableStateFlow<Set<DeviceId>>(emptySet())
    val unreachable: StateFlow<Set<DeviceId>> = _unreachable.asStateFlow()

    fun setUnreachable(id: DeviceId, unreachable: Boolean) {
        _unreachable.update { if (unreachable) it + id else it - id }
    }

    override suspend fun toggle(id: DeviceId) = apply(id) { it.toggled() }

    override suspend fun execute(id: DeviceId, command: DeviceCommand) = apply(id) { d -> d.applying(command) }

    private fun Device.applying(command: DeviceCommand): Device? = when (command) {
        is DeviceCommand.SetPower -> if (hasPower) withPower(command.on) else null
        is DeviceCommand.SetBrightness ->
            (this as? Device.Bulb)?.copy(brightness = command.pct.coerceIn(1, 100))
        is DeviceCommand.SetColorTemp ->
            (this as? Device.Bulb)?.copy(on = true, light = BulbLight.Temperature(command.kelvin), sceneId = null)
        is DeviceCommand.SetColor ->
            (this as? Device.Bulb)?.copy(
                on = true,
                light = BulbLight.Rgb((command.r shl 16) or (command.g shl 8) or command.b),
                sceneId = null,
            )
        is DeviceCommand.SetScene -> (this as? Device.Bulb)?.copy(on = true, sceneId = command.id)
        is DeviceCommand.SetCountdown -> (this as? Device.Plug)?.copy(
            countdownEndsAt = command.minutes?.let { System.currentTimeMillis() + it * 60_000L },
        )
        is DeviceCommand.TvKey -> (this as? Device.Tv)?.let { tv ->
            when (command.key) {
                TvKey.VOLUME_UP -> tv.copy(volume = tv.volume?.plus(1)?.coerceAtMost(tv.maxVolume ?: 100))
                TvKey.VOLUME_DOWN -> tv.copy(volume = tv.volume?.minus(1)?.coerceAtLeast(0))
                TvKey.MUTE -> tv.copy(muted = tv.muted?.not())
                TvKey.POWER -> tv.copy(on = !tv.on)
                else -> tv
            }
        }
        is DeviceCommand.TvVolume -> (this as? Device.Tv)?.copy(volume = command.level.coerceIn(0, maxVolumeOf()))
        is DeviceCommand.TvLaunchApp -> (this as? Device.Tv)?.copy(on = true, currentApp = command.appId, currentAppPackage = command.appId)
        is DeviceCommand.TvText -> this as? Device.Tv
        is DeviceCommand.IrSend -> when (this) {
            is Device.IrFan -> copy(lastSent = command.code)
            is Device.IrLights -> copy(lastSent = command.code)
            else -> null
        }
    }

    /** A plug that switches on draws power and starts its safety timer; switching off clears both. */
    private fun Device.settled(next: Device): Device {
        if (this !is Device.Plug || next !is Device.Plug || on == next.on) return next
        return if (next.on) {
            next.copy(watts = FAKE_GEYSER_WATTS, countdownEndsAt = next.countdownEndsAt ?: (System.currentTimeMillis() + 60 * 60_000L))
        } else {
            next.copy(watts = 0.0, countdownEndsAt = null)
        }
    }

    private fun Device.maxVolumeOf() = (this as? Device.Tv)?.maxVolume ?: 100

    private suspend fun apply(id: DeviceId, change: (Device) -> Device?): Result<Unit> {
        val device = _devices.value.firstOrNull { it.id == id }
            ?: return Result.failure(IllegalArgumentException("Unknown device $id"))
        if (id in _unreachable.value) {
            // Like a real UDP/TCP timeout: wait, then fail.
            delay(unreachableAfterMillis)
            return Result.failure(DeviceUnreachableException(device.name))
        }
        delay(random.nextLong(latencyMillis.first, latencyMillis.last + 1))
        var supported = true
        _devices.update { list ->
            list.map { current ->
                if (current.id != id) return@map current
                change(current)?.let { current.settled(it) } ?: current.also { supported = false }
            }
        }
        return if (supported) Result.success(Unit)
        else Result.failure(UnsupportedOperationException("Not supported by ${device.name}"))
    }

    companion object {
        const val BULB = "bedside-bulb"
        const val GEYSER = "geyser"
        const val TV = "tv"
        const val FAN = "fan"
        const val TV_BACKLIGHT = "tv-backlight"
        private const val FAKE_GEYSER_WATTS = 1850.0

        fun initialDevices(): List<Device> = listOf(
            Device.Bulb(BULB, "Bedside bulb", BEDROOM, on = true, brightness = 80),
            Device.Plug(GEYSER, "Geyser", BEDROOM, on = false, watts = 0.0, todayKwh = 1.2, monthKwh = 38.5),
            Device.Tv(TV, "TV", BEDROOM, on = true, currentApp = "YouTube", currentAppPackage = "com.google.android.youtube.tv", volume = 20, maxVolume = 60, muted = false),
            Device.IrFan(FAN, "Fan", BEDROOM, lastSent = "Speed 3"),
            Device.IrLights(TV_BACKLIGHT, "TV backlight", BEDROOM, lastSent = "On"),
        )
    }
}
