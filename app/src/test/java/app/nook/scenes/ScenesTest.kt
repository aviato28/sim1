package app.nook.scenes

import app.nook.devices.BEDROOM
import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.fake.FakeDeviceRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScenesTest {
    private fun bulb(on: Boolean = true, light: BulbLight = BulbLight.Temperature(2700), scene: String? = null) =
        Device.Bulb("bulb", "Bulb", BEDROOM, on, 42, light, scene)
    private fun geyser(on: Boolean = true) = Device.Plug("geyser", "Geyser", BEDROOM, on)
    private fun tv(on: Boolean = true) = Device.Tv("tv", "TV", BEDROOM, on)
    private fun fan(last: String? = "Speed 2", note: String? = null) = Device.IrFan("fan", "Fan", BEDROOM, last, note)
    private fun leds(last: String? = "On", note: String? = null) = Device.IrLights("leds", "TV backlight", BEDROOM, last, note)

    private fun ScenePlan.cmds(id: String) = steps.firstOrNull { it.deviceId == id }?.commands
    private fun ScenePlan.restore(id: String) = steps.firstOrNull { it.deviceId == id }?.restore

    // --- Movie ---

    @Test fun movieFromTypicalStart() {
        val plan = Scenes.movie(listOf(bulb(), geyser(), tv(on = false), fan(), leds(last = "Off")))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(false)), plan.cmds("bulb"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("On")), plan.cmds("leds"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(true)), plan.cmds("tv"))
        assertNull(plan.cmds("geyser"))
        assertNull(plan.cmds("fan"))
    }

    @Test fun movieDoesNotPowerAnAlreadyOnTv() {
        val plan = Scenes.movie(listOf(bulb(), tv(on = true), leds()))
        assertNull(plan.cmds("tv"))
    }

    @Test fun movieSkipsBulbAlreadyOffButStillSendsExactBacklight() {
        val plan = Scenes.movie(listOf(bulb(on = false), tv(), leds(last = "On")))
        assertNull(plan.cmds("bulb"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("On")), plan.cmds("leds"))
        // Backlight was already On: nothing to restore.
        assertTrue(plan.restore("leds")!!.isEmpty())
    }

    @Test fun movieSkipsDevicesNotSetUp() {
        val plan = Scenes.movie(listOf(bulb(), tv(on = false), leds(last = null, note = "Set up in Settings")))
        assertNull(plan.cmds("leds"))
        assertEquals(setOf("bulb", "tv"), plan.steps.map { it.deviceId }.toSet())
        assertTrue(Scenes.movie(emptyList()).isEmpty)
    }

    @Test fun movieUndoTurnsTvOffOnlyIfMovieTurnedItOn() {
        val plan = Scenes.movie(listOf(tv(on = false)))
        val undo = SceneResult(SceneKind.MOVIE, plan.steps.map { StepResult(it, null) }).undoPlan()
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(false)), undo.steps.single().commands)
        val already = Scenes.movie(listOf(tv(on = true), bulb()))
        val undo2 = SceneResult(SceneKind.MOVIE, already.steps.map { StepResult(it, null) }).undoPlan()
        assertNull(undo2.steps.firstOrNull { it.deviceId == "tv" })
    }

    // --- All off ---

    @Test fun allOffFromEverythingOn() {
        val plan = Scenes.allOff(listOf(bulb(), geyser(), tv(), leds(), fan()))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(false)), plan.cmds("bulb"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(false)), plan.cmds("geyser"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(false)), plan.cmds("tv"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("Off")), plan.cmds("leds"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("Off")), plan.cmds("fan"))
    }

    @Test fun allOffNeverTouchesAnOffTv() {
        val plan = Scenes.allOff(listOf(tv(on = false), bulb(on = false), geyser(on = false)))
        assertNull(plan.cmds("tv"))
        assertNull(plan.cmds("bulb"))
        assertNull(plan.cmds("geyser"))
    }

    @Test fun allOffSendsNothingToAFanAlreadyOff() {
        assertNull(Scenes.allOff(listOf(fan(last = "Off"))).cmds("fan"))
        // Nothing sent yet means unknown, so it is sent.
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("Off")), Scenes.allOff(listOf(fan(last = null))).cmds("fan"))
    }

    @Test fun allOffSkipsDevicesNotSetUp() {
        val plan = Scenes.allOff(listOf(bulb(), fan(note = "Set up in Settings"), leds(note = "Set up in a later update")))
        assertEquals(listOf("bulb"), plan.steps.map { it.deviceId })
    }

    @Test fun allOffUndoRestoresBeforeState() {
        val before = listOf(
            bulb(light = BulbLight.Rgb(0x112233)), geyser(), tv(), leds(last = "On"), fan(last = "Speed 2"),
        )
        val plan = Scenes.allOff(before)
        assertEquals(
            listOf<DeviceCommand>(DeviceCommand.SetPower(true), DeviceCommand.SetColor(0x11, 0x22, 0x33), DeviceCommand.SetBrightness(42)),
            plan.restore("bulb"),
        )
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(true)), plan.restore("geyser"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.SetPower(true)), plan.restore("tv"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("On")), plan.restore("leds"))
        assertEquals(listOf<DeviceCommand>(DeviceCommand.IrSend("Speed 2")), plan.restore("fan"))
    }

    @Test fun bulbRestoreUsesSceneOrWhiteTemperature() {
        assertEquals(
            listOf<DeviceCommand>(DeviceCommand.SetPower(true), DeviceCommand.SetScene("cozy"), DeviceCommand.SetBrightness(42)),
            Scenes.bulbRestore(bulb(scene = "cozy")),
        )
        assertEquals(
            listOf<DeviceCommand>(DeviceCommand.SetPower(true), DeviceCommand.SetColorTemp(3000), DeviceCommand.SetBrightness(42)),
            Scenes.bulbRestore(bulb(light = BulbLight.Temperature(3000))),
        )
    }

    @Test fun undoSkipsFailedSteps() {
        val plan = Scenes.allOff(listOf(bulb(), tv()))
        val results = SceneResult(
            SceneKind.ALL_OFF,
            listOf(StepResult(plan.steps[0], IllegalStateException()), StepResult(plan.steps[1], null)),
        )
        assertEquals(listOf("tv"), results.undoPlan().steps.map { it.deviceId })
    }

    // --- messages ---

    @Test fun messages() {
        assertEquals("Movie on", Scenes.message(SceneKind.MOVIE, emptyList()))
        assertEquals("Movie on · couldn't reach Bulb", Scenes.message(SceneKind.MOVIE, listOf("Bulb")))
        assertEquals("All off · couldn't reach Bulb, TV", Scenes.message(SceneKind.ALL_OFF, listOf("Bulb", "TV")))
    }

    @Test fun movieActiveDetection() {
        assertTrue(Scenes.isMovieActive(listOf(bulb(on = false), leds("On"), tv())))
        assertFalse(Scenes.isMovieActive(listOf(bulb(on = true), leds("On"), tv())))
        assertFalse(Scenes.isMovieActive(listOf(tv())))
    }

    // --- runner ---

    @Test fun runnerGivesEachStepItsOwnResult() = runTest {
        val repo = FakeDeviceRepository(latencyMillis = 100L..100L, unreachableAfterMillis = 60_000)
        repo.setUnreachable(FakeDeviceRepository.BULB, true)
        val plan = Scenes.allOff(repo.devices.value)
        val result = SceneRunner(repo, stepTimeoutMillis = 2_000).run(plan)
        assertEquals(listOf("Bedside bulb"), result.failedNames)
        assertTrue(result.anyOk)
        assertEquals("All off · couldn't reach Bedside bulb", result.message())
        assertTrue(result.results.first { it.step.deviceId == FakeDeviceRepository.BULB }.error is SceneTimeoutException)
        // Unreachable bulb must not be in the undo plan.
        assertFalse(result.undoPlan().steps.any { it.deviceId == FakeDeviceRepository.BULB })
    }
}
