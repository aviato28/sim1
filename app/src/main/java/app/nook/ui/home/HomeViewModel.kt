package app.nook.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.hasPower
import app.nook.devices.isInfrared
import app.nook.devices.toggled
import app.nook.devices.withPower
import app.nook.log.DebugLog
import app.nook.update.UpdateManager
import app.nook.update.UpdateState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class TileUi(val device: Device, val justSent: Boolean)

data class HomeUiState(val tiles: List<TileUi> = emptyList(), val offWifi: Boolean = false)

sealed interface HomeMessage {
    data class Info(val text: String) : HomeMessage
    /** "All off" finished; show an Undo action for a few seconds. */
    data class AllOffDone(val text: String) : HomeMessage
}

/**
 * Optimistic UI: a tap changes the tile immediately; the repository call then confirms it.
 * If the call fails or takes longer than [commandTimeoutMillis] the change is reverted and a
 * "Couldn't reach <name>" message is emitted.
 */
class HomeViewModel(
    private val repository: DeviceRepository,
    updates: UpdateManager?,
    private val log: DebugLog,
    private val commandTimeoutMillis: Long = 2_000,
    private val sentFlashMillis: Long = 1_500,
    /** Emits true while local devices are unreachable because the phone isn't on Wi-Fi. */
    offWifi: Flow<Boolean> = flowOf(false),
) : ViewModel() {

    private val optimistic = MutableStateFlow<Map<DeviceId, Device>>(emptyMap())
    private val flashing = MutableStateFlow<Set<DeviceId>>(emptySet())
    private var lastAllOff: List<DeviceId> = emptyList()

    private val messageChannel = Channel<HomeMessage>(Channel.BUFFERED)
    val messages: Flow<HomeMessage> = messageChannel.receiveAsFlow()

    val uiState: StateFlow<HomeUiState> =
        combine(repository.devices, optimistic, flashing, offWifi) { devices, pending, sent, off ->
            HomeUiState(devices.map { TileUi(pending[it.id] ?: it, it.id in sent) }, off)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    val updateState: StateFlow<UpdateState> =
        updates?.state ?: MutableStateFlow(UpdateState.Idle)

    private val updateManager = updates

    fun onTileClick(id: DeviceId) {
        val device = repository.devices.value.firstOrNull { it.id == id } ?: return
        run(device, device.toggled()) { repository.toggle(id) }
    }

    fun onAllOff() {
        val targets = repository.devices.value.filter { it.hasPower && it.isOn() && it.id !in optimistic.value }
        if (targets.isEmpty()) {
            messageChannel.trySend(HomeMessage.Info("Everything is already off"))
            return
        }
        lastAllOff = targets.map { it.id }
        log.log("home", "All off: ${targets.joinToString { it.name }}")
        targets.forEach { device -> run(device, device.withPower(false)) { repository.setPower(device.id, false) } }
        messageChannel.trySend(HomeMessage.AllOffDone("All off"))
    }

    fun onUndoAllOff() {
        val ids = lastAllOff
        lastAllOff = emptyList()
        log.log("home", "Undo all off")
        ids.mapNotNull { id -> repository.devices.value.firstOrNull { it.id == id } }
            .forEach { device -> run(device, device.withPower(true)) { repository.setPower(device.id, true) } }
    }

    fun onComingSoon(what: String) {
        messageChannel.trySend(HomeMessage.Info("$what coming soon"))
    }

    fun onUpdateClick() = updateManager?.startUpdate()

    private fun run(device: Device, expected: Device, command: suspend () -> Result<Unit>) {
        if (device.id in optimistic.value) return
        optimistic.update { it + (device.id to expected) }
        log.log("device", "Command ${device.name}: start")
        viewModelScope.launch {
            val result = withTimeoutOrNull(commandTimeoutMillis) { command() }
            optimistic.update { it - device.id }
            when {
                result == null -> fail(device, null, "timed out after ${commandTimeoutMillis}ms")
                result.isFailure -> fail(device, result.exceptionOrNull())
                else -> {
                    log.log("device", "Command ${device.name}: ok")
                    if (device.isInfrared) flashSent(device.id)
                }
            }
        }
    }

    private fun fail(device: Device, error: Throwable?, reason: String = error?.message ?: "failed") {
        log.log("device", "Command ${device.name}: $reason")
        val text = (error as? FriendlyDeviceException)?.message ?: "Couldn't reach ${device.name}"
        messageChannel.trySend(HomeMessage.Info(text))
    }

    private fun flashSent(id: DeviceId) {
        flashing.update { it + id }
        viewModelScope.launch {
            delay(sentFlashMillis)
            flashing.update { it - id }
        }
    }

    private fun Device.isOn(): Boolean = when (this) {
        is Device.Bulb -> on
        is Device.Plug -> on
        is Device.Tv -> on
        else -> false
    }
}
