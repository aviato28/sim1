package app.nook.devices

import app.nook.devices.driver.Brand
import app.nook.devices.driver.CompositeDeviceRepository
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.DeviceDriver
import app.nook.devices.driver.PendingIrDriver
import app.nook.devices.driver.FriendlyDeviceException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompositeDeviceRepositoryTest {
    private class RecordingDriver(override val brand: Brand, initial: List<Device>) : DeviceDriver {
        override val devices: StateFlow<List<Device>> = MutableStateFlow(initial)
        val received = mutableListOf<Pair<DeviceId, DeviceCommand>>()
        var started = 0
        var stopped = 0
        var refreshed = 0
        val refreshedIds = mutableListOf<DeviceId>()
        override suspend fun refresh() { refreshed++ }
        override suspend fun refresh(deviceId: DeviceId) { refreshedIds += deviceId }
        override suspend fun execute(deviceId: DeviceId, command: DeviceCommand): Result<Unit> {
            received += deviceId to command
            return Result.success(Unit)
        }
        override fun start(scope: CoroutineScope) { started++ }
        override fun stop() { stopped++ }
    }

    private val bulb = Device.Bulb("b", "Bulb", BEDROOM, on = true, brightness = 50)
    private val plug = Device.Plug("p", "Geyser", BEDROOM, on = false)

    @Test fun zeroDriversWorks() = runTest {
        val repo = CompositeDeviceRepository(emptyList(), backgroundScope)
        assertTrue(repo.devices.value.isEmpty())
        repo.start()
        repo.refresh()
        assertTrue(repo.toggle("x").isFailure)
        repo.stop()
    }

    @Test fun mergesDevicesInTileOrder() = runTest(UnconfinedTestDispatcher()) {
        val tapo = RecordingDriver(Brand.TAPO, listOf(plug))
        val wiz = RecordingDriver(Brand.WIZ, listOf(bulb))
        val repo = CompositeDeviceRepository(listOf(PendingIrDriver(), tapo, wiz), backgroundScope)
        assertEquals(listOf("b", "p", "fan", "tv-backlight"), repo.devices.value.map { it.id })
    }

    @Test fun routesCommandsToOwningDriver() = runTest(UnconfinedTestDispatcher()) {
        val tapo = RecordingDriver(Brand.TAPO, listOf(plug))
        val wiz = RecordingDriver(Brand.WIZ, listOf(bulb))
        val repo = CompositeDeviceRepository(listOf(wiz, tapo), backgroundScope)

        assertTrue(repo.toggle("b").isSuccess)
        assertTrue(repo.setPower("p", true).isSuccess)
        assertTrue(repo.setBrightness("b", 20).isSuccess)

        assertEquals(listOf("b" to DeviceCommand.SetPower(false), "b" to DeviceCommand.SetBrightness(20)), wiz.received)
        assertEquals(listOf("p" to DeviceCommand.SetPower(true)), tapo.received)
        assertTrue(repo.execute("nope", DeviceCommand.SetPower(true)).isFailure)
    }

    @Test fun refreshOfOneDeviceGoesOnlyToItsDriver() = runTest(UnconfinedTestDispatcher()) {
        val tapo = RecordingDriver(Brand.TAPO, listOf(plug))
        val wiz = RecordingDriver(Brand.WIZ, listOf(bulb))
        val repo = CompositeDeviceRepository(listOf(wiz, tapo), backgroundScope)
        repo.refresh("p")
        assertEquals(listOf("p"), tapo.refreshedIds)
        assertTrue(wiz.refreshedIds.isEmpty())
        assertEquals(0, tapo.refreshed + wiz.refreshed)
        repo.refresh("nope") // unknown ids are ignored
        assertEquals(listOf("p"), tapo.refreshedIds)
    }

    @Test fun driverRefreshOfOneDeviceDefaultsToRefreshingAll() = runTest(UnconfinedTestDispatcher()) {
        var all = 0
        val driver = object : DeviceDriver {
            override val brand = Brand.WIZ
            override val devices: StateFlow<List<Device>> = MutableStateFlow(listOf(bulb))
            override suspend fun refresh() { all++ }
            override suspend fun execute(deviceId: DeviceId, command: DeviceCommand) = Result.success(Unit)
            override fun start(scope: CoroutineScope) = Unit
            override fun stop() = Unit
        }
        CompositeDeviceRepository(listOf(driver), backgroundScope).refresh("b")
        assertEquals(1, all)
    }

    @Test fun pendingIrRejectsWithFriendlyMessage() = runTest(UnconfinedTestDispatcher()) {
        val repo = CompositeDeviceRepository(listOf(PendingIrDriver()), backgroundScope)
        val fan = repo.devices.value.first { it.id == "fan" } as Device.IrFan
        assertEquals("Set up in a later update", fan.statusNote)
        val error = repo.toggle("fan").exceptionOrNull()
        assertTrue(error is FriendlyDeviceException)
    }

    @Test fun startStopAndRefreshReachEveryDriverOnce() = runTest(UnconfinedTestDispatcher()) {
        val a = RecordingDriver(Brand.WIZ, listOf(bulb))
        val b = RecordingDriver(Brand.TAPO, listOf(plug))
        val repo = CompositeDeviceRepository(listOf(a, b), backgroundScope)
        repo.start(); repo.start()
        repo.refresh()
        repo.stop(); repo.stop()
        assertEquals(listOf(1, 1), listOf(a.started, b.started))
        assertEquals(listOf(1, 1), listOf(a.stopped, b.stopped))
        assertEquals(listOf(1, 1), listOf(a.refreshed, b.refreshed))
    }
}
