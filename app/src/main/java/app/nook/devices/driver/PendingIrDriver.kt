package app.nook.devices.driver

import app.nook.devices.BEDROOM
import app.nook.devices.Device
import app.nook.devices.DeviceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Placeholder for the HomeMate IR devices until the Tuya driver exists: visible, but inert. */
class PendingIrDriver : DeviceDriver {
    override val brand = Brand.TUYA_IR

    private val _devices = MutableStateFlow<List<Device>>(
        listOf(
            Device.IrFan(FAN, "Fan", BEDROOM, statusNote = PENDING_NOTE),
            Device.IrLights(TV_BACKLIGHT, "TV backlight", BEDROOM, statusNote = PENDING_NOTE),
        ),
    )
    override val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    override suspend fun refresh() = Unit

    override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> =
        Result.failure(FriendlyDeviceException("Fan and TV backlight control comes in a later update"))

    override fun start(scope: CoroutineScope) = Unit
    override fun stop() = Unit

    companion object {
        const val FAN = "fan"
        const val TV_BACKLIGHT = "tv-backlight"
        const val PENDING_NOTE = "Set up in a later update"
    }
}
