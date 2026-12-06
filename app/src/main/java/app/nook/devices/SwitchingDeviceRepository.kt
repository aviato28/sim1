package app.nook.devices

import app.nook.devices.driver.DeviceCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Debug builds only: flips between simulated and real devices from a Settings switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchingDeviceRepository(
    private val simulated: StateFlow<Boolean>,
    private val fake: DeviceRepository,
    private val real: DeviceRepository,
    scope: CoroutineScope,
) : DeviceRepository {
    private val active: DeviceRepository get() = if (simulated.value) fake else real

    override val devices: StateFlow<List<Device>> =
        simulated.flatMapLatest { if (it) fake.devices else real.devices }
            .stateIn(scope, SharingStarted.Eagerly, active.devices.value)

    override suspend fun toggle(id: DeviceId) = active.toggle(id)
    override suspend fun execute(id: DeviceId, command: DeviceCommand) = active.execute(id, command)
    override suspend fun refresh() = active.refresh()
    override suspend fun refresh(id: DeviceId) = active.refresh(id)
}
