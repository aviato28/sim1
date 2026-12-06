package app.nook.devices.tv

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.Device
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.driver.TvKey
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class TvDriverTest {
    private class FakeConnection(initial: TvLiveState) : RemoteConnection {
        override val state = MutableStateFlow(initial)
        override var isOpen = true
        val keys = mutableListOf<Int>()
        val launched = mutableListOf<String>()
        val texts = mutableListOf<String>()
        override suspend fun sendKey(code: Int) { keys += code }
        override suspend fun launch(link: String) { launched += link }
        override suspend fun sendText(text: String) { texts += text }
        override fun close() { isOpen = false }
    }

    private class FakeConnector(var next: (String) -> RemoteConnection) : RemoteConnector {
        val hosts = mutableListOf<String>()
        val pins = mutableListOf<String?>()
        override suspend fun connect(host: String, pin: String?): RemoteConnection {
            hosts += host
            pins += pin
            return next(host)
        }
    }

    private class FakeDiscovery(var result: TvService? = null) : TvDiscovery {
        override fun scan(): Flow<List<TvService>> = flowOf(listOfNotNull(result))
    }

    private val tvOn = TvLiveState(connected = true, on = true, appPackage = "com.google.android.youtube.tv", volume = 20, maxVolume = 100, muted = false)
    private val tvStandby = TvLiveState(connected = true, on = false)
    private val config = ConfiguredDevice(
        "tv", Brand.GOOGLE_TV, "TV", hardwareId = "test-tv", lastKnownIp = "10.0.0.5",
        extra = mapOf(TvDriver.EXTRA_PIN to "abc123"),
    )

    private class Rig(val driver: TvDriver, val registry: DeviceRegistry, val status: SetupStatus, val connector: FakeConnector, val discovery: FakeDiscovery)

    private suspend fun TestScope.rig(
        configured: ConfiguredDevice? = config,
        idleMs: Long = 60_000,
        ir: app.nook.devices.driver.IrTvPower? = null,
        connect: (String) -> RemoteConnection,
    ): Rig {
        val file = File.createTempFile("tvreg", ".preferences_pb").also { it.delete() }
        val registry = DeviceRegistry(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        val status = SetupStatus()
        val connector = FakeConnector(connect)
        val discovery = FakeDiscovery()
        val driver = TvDriver(registry, DebugLog(), status, connector, discovery, idleMs, irPower = { ir })
        return Rig(driver, registry, status, connector, discovery).also {
            if (configured != null) registry.upsert(configured)
            driver.start(backgroundScope)
            runCurrent()
        }
    }

    private fun Rig.tv() = driver.devices.value.filterIsInstance<Device.Tv>().singleOrNull()

    @Test fun unpairedHasNoDevices() = runTest {
        val r = rig(configured = null) { error("no connection expected") }
        assertTrue(r.driver.devices.value.isEmpty())
        assertEquals(SetupStatus.NOT_SET_UP, r.status.of(Brand.GOOGLE_TV).value)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(true)).isFailure)
    }

    @Test fun pairedTvAppearsOffUntilRefreshed() = runTest {
        val r = rig { FakeConnection(tvOn) }
        assertEquals("Paired", r.status.of(Brand.GOOGLE_TV).value)
        assertFalse(r.tv()!!.on)
        assertTrue(r.connector.hosts.isEmpty()) // nothing talks to the TV before it is needed
        r.driver.refresh()
        runCurrent()
        val tv = r.tv()!!
        assertTrue(tv.on)
        assertEquals("YouTube", tv.currentApp)
        assertEquals("com.google.android.youtube.tv", tv.currentAppPackage)
        assertEquals(20, tv.volume)
        assertEquals(100, tv.maxVolume)
        assertEquals(listOf("abc123"), r.connector.pins)
    }

    @Test fun powerOnlySendsKeyWhenStateDiffers() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig { conn }
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(true)).isSuccess)
        assertTrue(conn.keys.isEmpty())
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(listOf(26), conn.keys)
    }

    @Test fun unreachableTvWithoutIrExplainsHomeMate() = runTest {
        val r = rig { throw TvUnreachableException("down") }
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        val failure = r.driver.execute("tv", DeviceCommand.SetPower(true)).exceptionOrNull()
        assertTrue(failure is FriendlyDeviceException)
        assertEquals("TV is off. Set up HomeMate in Settings to turn it on from Nook.", failure!!.message)
        assertFalse(r.tv()!!.on)
    }

    @Test fun unreachableTvTurnsOnThroughIrOnlyWhenAskedForOn() = runTest {
        var sent = 0
        val ir = object : app.nook.devices.driver.IrTvPower {
            override suspend fun sendTvPower(): Result<Unit> { sent++; return Result.success(Unit) }
        }
        val r = rig(ir = ir) { throw TvUnreachableException("down") }
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(0, sent) // never toggle a TV that is already off
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(true)).isSuccess)
        assertEquals(1, sent)
    }

    @Test fun unreachableTvShowsAsOffNotCouldntReach() = runTest {
        var up = false
        val r = rig { if (up) FakeConnection(tvOn) else throw TvUnreachableException("down") }
        r.driver.refresh()
        runCurrent()
        assertTrue(r.tv()!!.reachable) // standby looks like "unreachable"; it is shown as Off
        assertFalse(r.tv()!!.on)
        assertTrue(r.driver.execute("tv", DeviceCommand.TvKey(TvKey.OK)).isFailure)
        up = true
        r.driver.refresh()
        runCurrent()
        assertTrue(r.tv()!!.reachable)
        assertTrue(r.tv()!!.on)
    }

    @Test fun rediscoversAfterAddressChange() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig { host -> if (host == "10.0.0.5") throw TvUnreachableException("moved") else conn }
        r.discovery.result = TvService("TV", "10.0.0.99", 6466, "test-tv")
        assertTrue(r.driver.execute("tv", DeviceCommand.TvKey(TvKey.OK)).isSuccess)
        assertEquals(listOf("10.0.0.5", "10.0.0.99"), r.connector.hosts)
        assertEquals(listOf(23), conn.keys)
        runCurrent()
        assertEquals("10.0.0.99", r.registry.all().single().lastKnownIp)
    }

    @Test fun keysAppsAndText() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig(config.copy(extra = config.extra + (TvApps.EXTRA_PENUMBRA_PACKAGE to "com.example.pp"))) { conn }
        r.driver.execute("tv", DeviceCommand.TvKey(TvKey.HOME))
        r.driver.execute("tv", DeviceCommand.TvKey(TvKey.MUTE))
        r.driver.execute("tv", DeviceCommand.TvLaunchApp(TvApps.YOUTUBE))
        r.driver.execute("tv", DeviceCommand.TvLaunchApp(TvApps.PENUMBRA))
        r.driver.execute("tv", DeviceCommand.TvText("matrix"))
        assertEquals(listOf(3, 164), conn.keys)
        assertEquals(listOf("https://www.youtube.com", "market://launch?id=com.example.pp"), conn.launched)
        assertEquals(listOf("matrix"), conn.texts)
        assertTrue(r.driver.execute("tv", DeviceCommand.TvText("")).isFailure)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetBrightness(5)).isFailure)
    }

    @Test fun penumbraNeedsLearningFirst() = runTest {
        val r = rig { FakeConnection(tvOn) }
        val failure = r.driver.execute("tv", DeviceCommand.TvLaunchApp(TvApps.PENUMBRA)).exceptionOrNull()
        assertTrue(failure is FriendlyDeviceException)
    }

    @Test fun learnedPenumbraPackageShowsAsNowPlaying() = runTest {
        val r = rig(config.copy(extra = config.extra + (TvApps.EXTRA_PENUMBRA_PACKAGE to "com.google.android.youtube.tv"))) { FakeConnection(tvOn) }
        r.driver.refresh()
        runCurrent()
        assertEquals("Penumbra Plus", r.tv()!!.currentApp)
    }

    @Test fun volumeStepsTowardTarget() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig { conn }
        assertTrue(r.driver.execute("tv", DeviceCommand.TvVolume(23)).isSuccess)
        assertEquals(List(3) { 24 }, conn.keys)
        conn.keys.clear()
        conn.state.value = conn.state.value.copy(volume = 23)
        assertTrue(r.driver.execute("tv", DeviceCommand.TvVolume(21)).isSuccess)
        assertEquals(List(2) { 25 }, conn.keys)
    }

    @Test fun liveStateUpdatesReachTheTile() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig { conn }
        r.driver.refresh()
        runCurrent()
        conn.state.value = conn.state.value.copy(appPackage = "com.spotify.tv.android", muted = true)
        runCurrent()
        assertEquals("Spotify", r.tv()!!.currentApp)
        assertEquals(true, r.tv()!!.muted)
        conn.state.value = conn.state.value.copy(on = false)
        runCurrent()
        assertFalse(r.tv()!!.on)
        assertNull(r.tv()!!.currentApp)
    }

    @Test fun closesAfterIdleAndReconnectsOnNextCommand() = runTest {
        val conns = mutableListOf<FakeConnection>()
        val r = rig(idleMs = 60_000) { FakeConnection(tvOn).also(conns::add) }
        r.driver.execute("tv", DeviceCommand.TvKey(TvKey.UP))
        assertTrue(conns.single().isOpen)
        advanceTimeBy(59_000)
        runCurrent()
        assertTrue(conns.single().isOpen)
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(conns.single().isOpen)
        r.driver.execute("tv", DeviceCommand.TvKey(TvKey.DOWN))
        assertEquals(2, conns.size)
        assertEquals(listOf(20), conns[1].keys)
    }

    @Test fun forgettingTheTvEmptiesTheDriver() = runTest {
        val conn = FakeConnection(tvOn)
        val r = rig { conn }
        r.driver.refresh()
        r.registry.remove("tv")
        runCurrent()
        assertTrue(r.driver.devices.value.isEmpty())
        assertFalse(conn.isOpen)
        assertEquals(SetupStatus.NOT_SET_UP, r.status.of(Brand.GOOGLE_TV).value)
    }
}
