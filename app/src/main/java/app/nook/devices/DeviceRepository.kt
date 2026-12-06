package app.nook.devices

import app.nook.devices.driver.DeviceCommand
import kotlinx.coroutines.flow.StateFlow

class DeviceUnreachableException(val deviceName: String) :
    Exception("Couldn't reach $deviceName")

interface DeviceRepository {
    val devices: StateFlow<List<Device>>

    /** Tap action: flips Wi-Fi devices, sends the next IR command for IR devices. */
    suspend fun toggle(id: DeviceId): Result<Unit>

    /** Sends any [DeviceCommand]; completes when the device confirmed (or failed). */
    suspend fun execute(id: DeviceId, command: DeviceCommand): Result<Unit>

    /** Re-reads device state; called when the app comes to the front. */
    suspend fun refresh() = Unit

    /** Re-reads just one device (detail screens, widget and Quick Settings tiles). */
    suspend fun refresh(id: DeviceId) = refresh()

    /** Explicit power command; only for devices where [Device.hasPower] is true. */
    suspend fun setPower(id: DeviceId, on: Boolean): Result<Unit> = execute(id, DeviceCommand.SetPower(on))

    suspend fun setBrightness(id: DeviceId, brightness: Int): Result<Unit> =
        execute(id, DeviceCommand.SetBrightness(brightness))
}
