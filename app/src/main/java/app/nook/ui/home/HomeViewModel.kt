package app.nook.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.isInfrared
import app.nook.devices.toggled
import app.nook.log.DebugLog
import app.nook.scenes.SceneKind
import app.nook.scenes.ScenePlan
import app.nook.scenes.SceneRunner
import app.nook.scenes.SceneStep
import app.nook.scenes.Scenes
import app.nook.scenes.StepResult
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

data class HomeUiState(
    val tiles: List<TileUi> = emptyList(),
    val offWifi: Boolean = false,
    /** The scene currently being applied, for the chip's brief running state. */
    val runningScene: SceneKind? = null,
    /** Everything Movie sets up is already the way Movie leaves it. */
    val movieActive: Boolean = false,
)

sealed interface HomeMessage {
    data class Info(val text: String) : HomeMessage
    /** A scene finished; show an Undo action for a few seconds when [canUndo]. */
    data class SceneDone(val text: String, val canUndo: Boolean) : HomeMessage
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
    /** Each scene step (one device) gets this long before it counts as unreachable. */
    sceneStepTimeoutMillis: Long = 10_000,
    /** Emits true while local devices are unreachable because the phone isn't on Wi-Fi. */
    offWifi: Flow<Boolean> = flowOf(false),
) : ViewModel() {

    private val optimistic = MutableStateFlow<Map<DeviceId, Device>>(emptyMap())
    private val flashing = MutableStateFlow<Set<DeviceId>>(emptySet())
    private val running = MutableStateFlow<SceneKind?>(null)
    private val sceneRunner = SceneRunner(repository, sceneStepTimeoutMillis)
    private var lastUndo: ScenePlan? = null

    private val messageChannel = Channel<HomeMessage>(Channel.BUFFERED)
    val messages: Flow<HomeMessage> = messageChannel.receiveAsFlow()

    val uiState: StateFlow<HomeUiState> =
        combine(repository.devices, optimistic, flashing, offWifi, running) { devices, pending, sent, off, scene ->
            val shown = devices.map { pending[it.id] ?: it }
            HomeUiState(devices.map { TileUi(pending[it.id] ?: it, it.id in sent) }, off, scene, Scenes.isMovieActive(shown))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    val updateState: StateFlow<UpdateState> =
        updates?.state ?: MutableStateFlow(UpdateState.Idle)

    private val updateManager = updates

    fun onTileClick(id: DeviceId) {
        val device = repository.devices.value.firstOrNull { it.id == id } ?: return
        run(device, device.toggled()) { repository.toggle(id) }
    }

    fun onAllOff() = startScene(SceneKind.ALL_OFF)

    fun onMovie() = startScene(SceneKind.MOVIE)

    private fun startScene(kind: SceneKind) {
        if (running.value != null) return
        val plan = Scenes.plan(kind, repository.devices.value)
        if (plan.isEmpty) {
            messageChannel.trySend(HomeMessage.Info(if (kind == SceneKind.ALL_OFF) "Everything is already off" else "Nothing to do for ${kind.title}"))
            return
        }
        running.value = kind
        lastUndo = null
        log.log("home", "${kind.title}: ${plan.steps.joinToString { it.deviceName }}")
        viewModelScope.launch {
            val result = try {
                sceneRunner.run(plan, ::sceneStepStart, ::sceneStepDone)
            } finally {
                running.value = null
            }
            lastUndo = result.undoPlan().takeIf { !it.isEmpty }
            log.log("home", result.message())
            messageChannel.trySend(HomeMessage.SceneDone(result.message(), canUndo = lastUndo != null))
        }
    }

    private fun sceneStepStart(step: SceneStep) {
        step.expected?.let { expected -> optimistic.update { it + (step.deviceId to expected) } }
    }

    private fun sceneStepDone(result: StepResult) {
        val step = result.step
        optimistic.update { it - step.deviceId }
        if (!result.ok) {
            log.log("device", "${step.deviceName}: scene step failed (${result.error?.javaClass?.simpleName})")
        } else {
            repository.devices.value.firstOrNull { it.id == step.deviceId }?.takeIf { it.isInfrared }?.let { flashSent(it.id) }
        }
    }

    /** Undo the last scene: restores only what it changed, only where restoring is exact. */
    fun onUndoScene() {
        val plan = lastUndo ?: return
        lastUndo = null
        log.log("home", "Undo ${plan.kind.title}")
        viewModelScope.launch {
            val failed = sceneRunner.run(plan, onStepDone = ::sceneStepDone).failedNames
            messageChannel.trySend(
                HomeMessage.Info(if (failed.isEmpty()) "Undone" else "Undone \u00b7 couldn't reach ${failed.joinToString(", ")}"),
            )
        }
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
}
