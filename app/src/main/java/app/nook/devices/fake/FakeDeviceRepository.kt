package app.nook.devices.fake

import app.nook.devices.BEDROOM
import app.nook.devices.Device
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

    override suspend fun setPower(id: DeviceId, on: Boolean) =
        apply(id) { if (it.hasPower) it.withPower(on) else null }

    override suspend fun setBrightness(id: DeviceId, brightness: Int) = apply(id) {
        (it as? Device.Bulb)?.copy(brightness = brightness.coerceIn(1, 100))
    }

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
                change(current) ?: current.also { supported = false }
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

        fun initialDevices(): List<Device> = listOf(
            Device.Bulb(BULB, "Bedside bulb", BEDROOM, on = true, brightness = 80),
            Device.Plug(GEYSER, "Geyser", BEDROOM, on = false),
            Device.Tv(TV, "TV", BEDROOM, on = true, currentApp = "YouTube"),
            Device.IrFan(FAN, "Fan", BEDROOM, lastSent = "Speed 3"),
            Device.IrLights(TV_BACKLIGHT, "TV backlight", BEDROOM, lastSent = "On"),
        )
    }
}
