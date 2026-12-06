package app.nook.tiles

import app.nook.devices.BEDROOM
import app.nook.devices.Device
import app.nook.devices.DeviceId
import app.nook.devices.DeviceRepository
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.toggled
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TileControllerTest {
    private class Repo(initial: List<Device>) : DeviceRepository {
        override val devices = MutableStateFlow(initial)
        val refreshed = mutableListOf<DeviceId>()
        var toggleResult: Result<Unit> = Result.success(Unit)
        var toggleDelay = 0L
        var toggles = 0

        /** What the device really is, revealed by refresh(id). */
        var truth: Map<DeviceId, Device> = emptyMap()

        override suspend fun refresh(id: DeviceId) {
            refreshed += id
            truth[id]?.let { real -> devices.value = devices.value.map { if (it.id == id) real else it } }
        }

        override suspend fun toggle(id: DeviceId): Result<Unit> {
            toggles++
            delay(toggleDelay)
            if (toggleResult.isSuccess) devices.value = devices.value.map { if (it.id == id) it.toggled() else it }
            return toggleResult
        }

        override suspend fun execute(id: DeviceId, command: DeviceCommand) = Result.success(Unit)
    }

    private val plug = Device.Plug("p", "Geyser", BEDROOM, on = false)
    private val bulb = Device.Bulb("b", "Bedside bulb", BEDROOM, on = true, brightness = 80)

    @Test fun refreshesFirstWhenStateIsUnknownThenToggles() = runTest {
        val repo = Repo(listOf(plug)).apply { truth = mapOf("p" to plug.copy(on = true)) }
        val c = TileController(repo, { setOf(TileKind.GEYSER) }, clock = { currentTime })
        assertEquals(ToggleOutcome.Done, c.toggle(TileKind.GEYSER))
        assertEquals(listOf("p"), repo.refreshed)
        // The plug was really on, so the toggle switched it off.
        assertEquals(false, (repo.devices.value.single() as Device.Plug).on)
    }

    @Test fun skipsRefreshWhileStateIsFresh() = runTest {
        val repo = Repo(listOf(bulb))
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime }, freshMillis = 30_000)
        c.toggle(TileKind.BULB)
        c.toggle(TileKind.BULB)
        assertEquals(1, repo.refreshed.size)
        advanceTimeBy(31_000)
        c.toggle(TileKind.BULB)
        assertEquals(2, repo.refreshed.size)
    }

    @Test fun notSetUpDoesNothing() = runTest {
        val repo = Repo(listOf(bulb))
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime })
        assertEquals(ToggleOutcome.NotSetUp, c.toggle(TileKind.GEYSER))
        assertEquals(0, repo.toggles)
        assertEquals(TileState.NOT_SET_UP, c.info(TileKind.GEYSER).state)
    }

    @Test fun placeholderIrTileDoesNothing() = runTest {
        val fan = Device.IrFan("fan", "Fan", BEDROOM, statusNote = "Set up in a later update")
        val repo = Repo(listOf(fan))
        val c = TileController(repo, { emptySet() }, clock = { currentTime })
        assertEquals(ToggleOutcome.Later, c.toggle(TileKind.IR))
        assertEquals(0, repo.toggles)
        assertTrue(repo.refreshed.isEmpty())
    }

    @Test fun failuresAreReportedWithTheDriversMessage() = runTest {
        val repo = Repo(listOf(bulb)).apply { toggleResult = Result.failure(FriendlyDeviceException("Not on home Wi-Fi")) }
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime })
        assertEquals(ToggleOutcome.Failed("Not on home Wi-Fi"), c.toggle(TileKind.BULB))

        repo.toggleResult = Result.failure(java.io.IOException("x"))
        assertEquals(ToggleOutcome.Failed("Couldn't reach Bedside bulb"), c.toggle(TileKind.BULB))
    }

    @Test fun slowToggleTimesOut() = runTest {
        val repo = Repo(listOf(bulb)).apply { toggleDelay = 60_000 }
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime }, toggleTimeoutMillis = 4_000)
        assertEquals(ToggleOutcome.Failed("Couldn't reach Bedside bulb"), c.toggle(TileKind.BULB))
    }

    @Test fun waitsBrieflyForDriversToPublishAfterColdStart() = runTest {
        val repo = Repo(emptyList())
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime }, settleMillis = 1_500)
        backgroundScope.launch { delay(500); repo.devices.value = listOf(bulb) }
        val info = c.info(TileKind.BULB)
        assertEquals(TileState.ON, info.state)
        assertEquals(500L, currentTime)
    }

    @Test fun givesUpWaitingAndStillAnswers() = runTest {
        val repo = Repo(emptyList())
        val c = TileController(repo, { setOf(TileKind.BULB) }, clock = { currentTime }, settleMillis = 1_500)
        assertEquals(TileState.NOT_SET_UP, c.info(TileKind.BULB).state)
        assertEquals(1_500L, currentTime)
    }

    @Test fun simulatedDevicesAreNotGatedByTheRegistry() = runTest {
        val repo = Repo(listOf(bulb, plug))
        val c = TileController(repo, { null }, clock = { currentTime })
        assertEquals(listOf(TileState.ON, TileState.OFF, TileState.NOT_SET_UP, TileState.NOT_SET_UP), c.infos().map { it.state })
    }
}
