package app.nook.devices

import kotlinx.coroutines.flow.StateFlow

class DeviceUnreachableException(val deviceName: String) :
    Exception("Couldn't reach $deviceName")

interface DeviceRepository {
    val devices: StateFlow<List<Device>>

    /** Tap action: flips Wi-Fi devices, sends the next IR command for IR devices. */
    suspend fun toggle(id: DeviceId): Result<Unit>

    /** Explicit power command; only for devices where [Device.hasPower] is true. */
    suspend fun setPower(id: DeviceId, on: Boolean): Result<Unit>

    suspend fun setBrightness(id: DeviceId, brightness: Int): Result<Unit>
}
