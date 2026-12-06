package app.nook.ui.home

import app.nook.devices.Device
import app.nook.devices.fake.FakeDeviceRepository
import app.nook.log.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repo: FakeDeviceRepository
    private lateinit var vm: HomeViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        repo = FakeDeviceRepository(latencyMillis = 300L..300L, unreachableAfterMillis = 10_000)
        vm = HomeViewModel(repo, updates = null, log = DebugLog())
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun HomeViewModel.device(id: String) = uiState.value.tiles.first { it.device.id == id }.device
    private fun TestScope.collectMessages(): MutableList<HomeMessage> {
        val list = mutableListOf<HomeMessage>()
        backgroundScope.launch { vm.messages.collect { list += it } }
        runCurrent()
        return list
    }

    @Test
    fun tapAppliesImmediatelyThenConfirms() = runTest(dispatcher) {
        runCurrent()
        vm.onTileClick(FakeDeviceRepository.BULB)
        runCurrent()
        assertFalse((vm.device(FakeDeviceRepository.BULB) as Device.Bulb).on)
        assertTrue((repo.devices.value.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb).on)
        advanceTimeBy(350)
        runCurrent()
        assertFalse((repo.devices.value.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb).on)
        assertFalse((vm.device(FakeDeviceRepository.BULB) as Device.Bulb).on)
    }

    @Test
    fun unreachableDeviceRevertsAfterTwoSecondsWithMessage() = runTest(dispatcher) {
        val messages = collectMessages()
        repo.setUnreachable(FakeDeviceRepository.BULB, true)
        vm.onTileClick(FakeDeviceRepository.BULB)
        runCurrent()
        assertFalse((vm.device(FakeDeviceRepository.BULB) as Device.Bulb).on)
        advanceTimeBy(1_900)
        assertFalse((vm.device(FakeDeviceRepository.BULB) as Device.Bulb).on)
        assertTrue(messages.isEmpty())
        advanceTimeBy(200)
        runCurrent()
        assertTrue((vm.device(FakeDeviceRepository.BULB) as Device.Bulb).on)
        assertEquals(listOf<HomeMessage>(HomeMessage.Info("Couldn't reach Bedside bulb")), messages)
    }

    @Test
    fun failureBeforeTimeoutAlsoReverts() = runTest(dispatcher) {
        val failing = vmWithFailingRepo()
        val messages = mutableListOf<HomeMessage>()
        backgroundScope.launch { failing.messages.collect { messages += it } }
        runCurrent()
        failing.onTileClick(FakeDeviceRepository.TV)
        runCurrent()
        assertFalse((failing.device(FakeDeviceRepository.TV) as Device.Tv).on)
        advanceTimeBy(10)
        runCurrent()
        assertTrue((failing.device(FakeDeviceRepository.TV) as Device.Tv).on)
        assertEquals(listOf<HomeMessage>(HomeMessage.Info("Couldn't reach TV")), messages)
    }

    @Test
    fun irTapShowsSentBrieflyAndDoesNotRevert() = runTest(dispatcher) {
        runCurrent()
        vm.onTileClick(FakeDeviceRepository.FAN)
        advanceTimeBy(350)
        runCurrent()
        assertTrue(vm.uiState.value.tiles.first { it.device.id == FakeDeviceRepository.FAN }.justSent)
        assertEquals("Off", (vm.device(FakeDeviceRepository.FAN) as Device.IrFan).lastSent)
        advanceTimeBy(1_600)
        runCurrent()
        assertFalse(vm.uiState.value.tiles.first { it.device.id == FakeDeviceRepository.FAN }.justSent)
    }

    @Test
    fun allOffThenUndoRestores() = runTest(dispatcher) {
        val messages = collectMessages()
        vm.onAllOff()
        advanceTimeBy(500)
        runCurrent()
        val off = repo.devices.value
        assertFalse((off.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb).on)
        assertFalse((off.first { it.id == FakeDeviceRepository.TV } as Device.Tv).on)
        assertEquals("Off", (off.first { it.id == FakeDeviceRepository.FAN } as Device.IrFan).lastSent)
        assertEquals("Off", (off.first { it.id == FakeDeviceRepository.TV_BACKLIGHT } as Device.IrLights).lastSent)
        assertEquals(listOf<HomeMessage>(HomeMessage.SceneDone("All off", canUndo = true)), messages)
        vm.onUndoScene()
        advanceTimeBy(1_500)
        runCurrent()
        val back = repo.devices.value
        val bulb = back.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb
        assertTrue(bulb.on)
        assertEquals(80, bulb.brightness)
        assertTrue((back.first { it.id == FakeDeviceRepository.TV } as Device.Tv).on)
        assertEquals("Speed 3", (back.first { it.id == FakeDeviceRepository.FAN } as Device.IrFan).lastSent)
        assertEquals("On", (back.first { it.id == FakeDeviceRepository.TV_BACKLIGHT } as Device.IrLights).lastSent)
        assertFalse((back.first { it.id == FakeDeviceRepository.GEYSER } as Device.Plug).on)
    }

    @Test
    fun movieSetsTheSceneAndUndoOnlyRestoresWhatChanged() = runTest(dispatcher) {
        val messages = collectMessages()
        vm.onMovie()
        runCurrent()
        assertEquals(app.nook.scenes.SceneKind.MOVIE, vm.uiState.value.runningScene)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(null, vm.uiState.value.runningScene)
        assertTrue(vm.uiState.value.movieActive)
        assertFalse((repo.devices.value.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb).on)
        assertTrue((repo.devices.value.first { it.id == FakeDeviceRepository.TV } as Device.Tv).on)
        assertEquals(listOf<HomeMessage>(HomeMessage.SceneDone("Movie on", canUndo = true)), messages)
        vm.onUndoScene()
        advanceTimeBy(500)
        runCurrent()
        // The TV was already on before Movie, so undo leaves it alone.
        assertTrue((repo.devices.value.first { it.id == FakeDeviceRepository.TV } as Device.Tv).on)
        assertTrue((repo.devices.value.first { it.id == FakeDeviceRepository.BULB } as Device.Bulb).on)
    }

    @Test
    fun movieReportsUnreachableDevicesByName() = runTest(dispatcher) {
        val messages = collectMessages()
        repo.setUnreachable(FakeDeviceRepository.BULB, true)
        vm.onMovie()
        advanceTimeBy(10_500)
        runCurrent()
        assertEquals(listOf<HomeMessage>(HomeMessage.SceneDone("Movie on \u00b7 couldn't reach Bedside bulb", canUndo = false)), messages)
    }

    private fun vmWithFailingRepo(): HomeViewModel {
        val failing = object : app.nook.devices.DeviceRepository by repo {
            override suspend fun toggle(id: String): Result<Unit> {
                kotlinx.coroutines.delay(5)
                return Result.failure(app.nook.devices.DeviceUnreachableException("TV"))
            }
        }
        return HomeViewModel(failing, updates = null, log = DebugLog())
    }
}
