package app.nook.tiles

import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.driver.FriendlyDeviceException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Result of a tap on a widget tile or Quick Settings tile. */
sealed interface ToggleOutcome {
    data object Done : ToggleOutcome
    data object NotSetUp : ToggleOutcome
    data object Later : ToggleOutcome
    data class Failed(val message: String) : ToggleOutcome
}

/**
 * Shared logic for the widget and Quick Settings tiles: finds the device behind a slot (waiting
 * briefly after a cold start, while the drivers load their devices), refreshes it when its state
 * may be stale, and toggles it through the app's [DeviceRepository]. Never polls.
 *
 * @param configuredKinds which slots have a device set up; null means "don't check" (simulated devices).
 */
class TileController(
    private val repository: DeviceRepository,
    private val configuredKinds: suspend () -> Set<TileKind>?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val freshMillis: Long = FRESH_MS,
    private val settleMillis: Long = SETTLE_MS,
    private val refreshTimeoutMillis: Long = REFRESH_TIMEOUT_MS,
    private val toggleTimeoutMillis: Long = TOGGLE_TIMEOUT_MS,
) {
    private val lastFresh = HashMap<DeviceId, Long>()

    /** The slot's tile as last known; waits up to [settleMillis] for a set-up device to show up. */
    suspend fun info(kind: TileKind): TileInfo = tileInfo(kind, find(kind), clock())

    /** All widget tiles as last known. */
    suspend fun infos(): List<TileInfo> {
        val configured = configuredKinds()
        awaitPublished(configured)
        val devices = repository.devices.value
        return WIDGET_KINDS.map { kind ->
            val device = if (isMissing(configured, kind)) null else pickDevice(devices, kind)
            tileInfo(kind, device, clock())
        }
    }

    /** Re-reads the slot's device (short timeout) and returns its tile. */
    suspend fun refresh(kind: TileKind): TileInfo {
        val device = find(kind) ?: return tileInfo(kind, null, clock())
        refreshDevice(device.id)
        return info(kind)
    }

    suspend fun toggle(kind: TileKind): ToggleOutcome {
        val device = find(kind) ?: return ToggleOutcome.NotSetUp
        if (tileInfo(kind, device, clock()).state == TileState.LATER) return ToggleOutcome.Later
        // The state is unknown after a cold start or a long pause: read it before flipping it.
        if (!isFresh(device.id)) refreshDevice(device.id)
        val result = withTimeoutOrNull(toggleTimeoutMillis) { repository.toggle(device.id) }
        return when {
            result == null -> ToggleOutcome.Failed("Couldn't reach ${device.name}")
            result.isSuccess -> ToggleOutcome.Done.also { markFresh(device.id) }
            else -> ToggleOutcome.Failed(failureText(device, result.exceptionOrNull()))
        }
    }

    private suspend fun find(kind: TileKind): Device? {
        val configured = configuredKinds()
        if (isMissing(configured, kind)) return null
        awaitPublished(configured, only = kind)
        return pickDevice(repository.devices.value, kind)
    }

    /** Infrared devices come from a placeholder driver and aren't in the registry, so they're never "missing". */
    private fun isMissing(configured: Set<TileKind>?, kind: TileKind) =
        configured != null && kind != TileKind.IR && kind !in configured

    /** After a cold start the repository fills in a moment later; wait (briefly) for set-up slots. */
    private suspend fun awaitPublished(configured: Set<TileKind>?, only: TileKind? = null) {
        val needed = (configured ?: emptySet()).filter { only == null || it == only }
        if (needed.isEmpty()) return
        withTimeoutOrNull(settleMillis) {
            repository.devices.first { list -> needed.all { k -> pickDevice(list, k) != null } }
        }
    }

    private suspend fun refreshDevice(id: DeviceId) {
        withTimeoutOrNull(refreshTimeoutMillis) { repository.refresh(id) }
        markFresh(id)
    }

    private fun isFresh(id: DeviceId): Boolean = lastFresh[id]?.let { clock() - it < freshMillis } == true
    private fun markFresh(id: DeviceId) { lastFresh[id] = clock() }

    private fun failureText(device: Device, error: Throwable?): String =
        (error as? FriendlyDeviceException)?.message ?: "Couldn't reach ${device.name}"

    companion object {
        const val FRESH_MS = 30_000L
        const val SETTLE_MS = 1_500L
        const val REFRESH_TIMEOUT_MS = 3_000L
        const val TOGGLE_TIMEOUT_MS = 4_000L
    }
}
