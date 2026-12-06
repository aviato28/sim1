package app.nook.devices.driver

import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.IR_OFF
import app.nook.devices.IR_ON
import app.nook.devices.toggled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The real [DeviceRepository]: merges every driver's devices and routes each command to the
 * driver that owns the device id. Works with zero drivers. Optimistic UI stays in the
 * view-models; this class only has to return promptly with success or a failure.
 */
class CompositeDeviceRepository(
    private val drivers: List<DeviceDriver>,
    scope: CoroutineScope,
) : DeviceRepository {

    override val devices: StateFlow<List<Device>> =
        if (drivers.isEmpty()) {
            MutableStateFlow(emptyList())
        } else {
            combine(drivers.map { it.devices }) { lists -> lists.toList().flatten().sortedBy { it.rank() } }
                .stateIn(scope, SharingStarted.Eagerly, emptyList())
        }

    private val scope = scope
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        drivers.forEach { it.start(scope) }
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        drivers.forEach { it.stop() }
    }

    override suspend fun refresh() {
        coroutineScope {
            drivers.forEach { d -> launch { runCatching { d.refresh() } } }
        }
    }

    override suspend fun refresh(id: DeviceId) {
        val driver = drivers.firstOrNull { d -> d.devices.value.any { it.id == id } } ?: return
        try {
            driver.refresh(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    override suspend fun toggle(id: DeviceId): Result<Unit> {
        val device = devices.value.firstOrNull { it.id == id }
            ?: return Result.failure(IllegalArgumentException("Unknown device $id"))
        val command = when (device) {
            // "On" lets the driver pick the last used speed; "Off" is the safe speed-1-then-power sequence.
            is Device.IrFan -> DeviceCommand.IrSend(if (device.lastSent == IR_OFF) IR_ON else IR_OFF)
            is Device.IrLights -> DeviceCommand.IrSend(device.toggled().let { (it as Device.IrLights).lastSent.orEmpty() })
            is Device.Bulb -> DeviceCommand.SetPower(!device.on)
            is Device.Plug -> DeviceCommand.SetPower(!device.on)
            is Device.Tv -> DeviceCommand.SetPower(!device.on)
        }
        return execute(id, command)
    }

    override suspend fun execute(id: DeviceId, command: DeviceCommand): Result<Unit> {
        val driver = drivers.firstOrNull { d -> d.devices.value.any { it.id == id } }
            ?: return Result.failure(IllegalArgumentException("Unknown device $id"))
        return try {
            driver.execute(id, command)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun Device.rank() = when (this) {
        is Device.Bulb -> 0
        is Device.Plug -> 1
        is Device.Tv -> 2
        is Device.IrFan -> 3
        is Device.IrLights -> 4
    }
}
