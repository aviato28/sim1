package app.nook.devices.wiz

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.BulbLight
import app.nook.devices.Device
import app.nook.devices.DeviceUnreachableException
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A pretend bulb on the LAN at [ip] (null = switched off the network) plus a Wi-Fi switch. */
class FakeWizTransport(var ip: String? = "10.0.0.5", var wifi: Boolean = true) : WizTransport {
    val mac = "a8bb50123456"
    var on = true
    var dimming = 100
    var temp: Int? = 2700
    var sceneId = 0
    var dropNext = 0
    val sent = mutableListOf<String>()
    var requests = 0

    override suspend fun request(ip: String, payload: String, timeoutMillis: Long): String? {
        requests++
        if (dropNext > 0) { dropNext--; return null }
        if (ip != this.ip) return null
        sent += payload
        val o = Json.parseToJsonElement(payload).jsonObject
        return when (o["method"]!!.jsonPrimitive.content) {
            "getPilot" -> pilotReply()
            "setPilot" -> {
                val p = o["params"]!!.jsonObject
                p["state"]?.let { on = it.jsonPrimitive.content.toBoolean() }
                p["dimming"]?.let { dimming = it.jsonPrimitive.int }
                p["temp"]?.let { temp = it.jsonPrimitive.int; sceneId = 0 }
                p["sceneId"]?.let { sceneId = it.jsonPrimitive.int }
                """{"method":"setPilot","env":"pro","result":{"success":true}}"""
            }
            else -> null
        }
    }

    override suspend fun broadcast(payload: String, timeoutMillis: Long): List<WizPacket> {
        val ip = ip ?: return emptyList()
        return listOf(WizPacket(ip, """{"method":"registration","env":"pro","result":{"mac":"$mac","success":true}}"""))
    }

    override fun phoneIp(): String? = if (wifi) "10.0.0.2" else null

    private fun pilotReply() =
        """{"method":"getPilot","env":"pro","result":{"mac":"$mac","state":$on,"sceneId":$sceneId,"temp":${temp ?: 0},"dimming":$dimming}}"""
}

/** Waits (in real time) until the driver exposes [n] devices; the datastore does its IO off the test clock. */
private suspend fun awaitCount(driver: WizDriver, n: Int) = withContext(Dispatchers.Default) {
    withTimeout(10_000) { driver.devices.first { it.size == n } }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WizDriverTest {
    private fun TestScope.fixture(transport: FakeWizTransport, ip: String? = "10.0.0.5"): Triple<WizDriver, DeviceRegistry, SetupStatus> {
        val file = File.createTempFile("wiz", ".preferences_pb").also { it.delete() }
        val registry = DeviceRegistry(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        val status = SetupStatus()
        val client = WizClient(transport, pause = {})
        return Triple(WizDriver(registry, client, DebugLog(), status), registry, status)
    }

    private val cfg = ConfiguredDevice("wiz-123456", Brand.WIZ, "Bedside bulb", hardwareId = "a8bb50123456", lastKnownIp = "10.0.0.5")

    @Test fun refreshReadsStateAndStatusLine() = runTest {
        val t = FakeWizTransport().apply { dimming = 55; on = true }
        val (driver, registry, status) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        driver.refresh()
        val bulb = driver.devices.value.single() as Device.Bulb
        assertEquals("wiz-123456", bulb.id)
        assertTrue(bulb.on)
        assertEquals(WizProtocol.fromWizDimming(55), bulb.brightness)
        assertEquals("1 bulb", status.of(Brand.WIZ).value)
    }

    @Test fun commandsReachTheBulb() = runTest {
        val t = FakeWizTransport()
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)

        assertTrue(driver.execute(cfg.id, DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(false, t.on)
        assertEquals(false, (driver.devices.value.single() as Device.Bulb).on)

        assertTrue(driver.execute(cfg.id, DeviceCommand.SetBrightness(1)).isSuccess)
        assertEquals(10, t.dimming)
        assertTrue(t.on) // brightness change turns it on
        assertEquals(1, (driver.devices.value.single() as Device.Bulb).brightness)

        assertTrue(driver.execute(cfg.id, DeviceCommand.SetColorTemp(9000)).isSuccess)
        assertEquals(6500, t.temp)
        assertEquals(BulbLight.Temperature(6500), (driver.devices.value.single() as Device.Bulb).light)

        assertTrue(driver.execute(cfg.id, DeviceCommand.SetScene("6")).isSuccess)
        assertEquals(6, t.sceneId)
        assertEquals("6", (driver.devices.value.single() as Device.Bulb).sceneId)
    }

    @Test fun retriesLostDatagrams() = runTest {
        val t = FakeWizTransport()
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        t.dropNext = 2
        assertTrue(driver.execute(cfg.id, DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(false, t.on)
    }

    @Test fun rediscoversWhenTheAddressChanges() = runTest {
        val t = FakeWizTransport(ip = "10.0.0.77")
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg) // stale 10.0.0.5
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        driver.refresh()
        assertEquals("10.0.0.77", registry.all().single().lastKnownIp)
        assertTrue(driver.execute(cfg.id, DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(false, t.on)
    }

    @Test fun timeoutIsReportedAsUnreachable() = runTest {
        val t = FakeWizTransport(ip = null)
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        val r = driver.execute(cfg.id, DeviceCommand.SetPower(true))
        assertTrue(r.exceptionOrNull() is DeviceUnreachableException)
    }

    @Test fun offWifiAndUnsupportedCommands() = runTest {
        val t = FakeWizTransport(wifi = false)
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        val off = driver.execute(cfg.id, DeviceCommand.SetPower(true)).exceptionOrNull()
        assertTrue(off is FriendlyDeviceException)
        assertEquals(0, t.requests)
        t.wifi = true
        assertTrue(driver.execute(cfg.id, DeviceCommand.SetCountdown(5)).exceptionOrNull() is FriendlyDeviceException)
        assertTrue(driver.execute("nope", DeviceCommand.SetPower(true)).isFailure)
    }

    @Test fun removalClearsDevicesAndStatus() = runTest {
        val t = FakeWizTransport()
        val (driver, registry, status) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        registry.remove(cfg.id)
        awaitCount(driver, 0)
        assertTrue(driver.devices.value.isEmpty())
        assertEquals(SetupStatus.NOT_SET_UP, status.of(Brand.WIZ).value)
    }

    @Test fun reachableFollowsTheLastRefreshOrCommand() = runTest {
        val t = FakeWizTransport()
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        driver.refresh(cfg.id)
        assertTrue((driver.devices.value.single() as Device.Bulb).reachable)

        t.ip = null // bulb vanishes from the network
        driver.refresh(cfg.id)
        assertEquals(false, (driver.devices.value.single() as Device.Bulb).reachable)

        t.ip = "10.0.0.5"
        driver.refresh(cfg.id)
        assertTrue((driver.devices.value.single() as Device.Bulb).reachable)

        t.ip = null
        assertTrue(driver.execute(cfg.id, DeviceCommand.SetPower(false)).isFailure)
        assertEquals(false, (driver.devices.value.single() as Device.Bulb).reachable)
        t.ip = "10.0.0.5"
        assertTrue(driver.execute(cfg.id, DeviceCommand.SetPower(false)).isSuccess)
        assertTrue((driver.devices.value.single() as Device.Bulb).reachable)
    }

    @Test fun offWifiMarksBulbUnreachable() = runTest {
        val t = FakeWizTransport(wifi = false)
        val (driver, registry, _) = fixture(t)
        registry.upsert(cfg)
        driver.start(backgroundScope)
        awaitCount(driver, 1)
        driver.refresh()
        assertEquals(false, (driver.devices.value.single() as Device.Bulb).reachable)
    }

    @Test fun paramsMapping() {
        assertEquals(mapOf("state" to true, "r" to 255, "g" to 0, "b" to 0), WizDriver.paramsFor(DeviceCommand.SetColor(300, -1, 0)))
        assertNull(WizDriver.paramsFor(DeviceCommand.SetScene("abc")))
        assertNull(WizDriver.paramsFor(DeviceCommand.IrSend("On")))
    }
}

class WizClientTest {
    @Test fun discoveryParsesAndDedupesReplies() = kotlinx.coroutines.test.runTest {
        val t = FakeWizTransport(ip = "10.0.0.5")
        val found = WizClient(t, pause = {}).discover()
        assertEquals(listOf(FoundBulb("a8bb50123456", "10.0.0.5")), found)
        val twice = WizClient.collect(
            listOf(
                WizPacket("10.0.0.5", """{"result":{"mac":"A8BB50123456"}}"""),
                WizPacket("10.0.0.5", """{"result":{"mac":"a8:bb:50:12:34:56"}}"""),
                WizPacket("10.0.0.9", "garbage"),
                WizPacket("10.0.0.9", """{"result":{"success":true}}"""),
            ),
        )
        assertEquals(1, twice.size)
    }

    @Test fun discoveryWithoutWifiExplainsItself() = kotlinx.coroutines.test.runTest {
        val e = runCatching { WizClient(FakeWizTransport(wifi = false), pause = {}).discover() }.exceptionOrNull()
        assertTrue(e is FriendlyDeviceException)
    }

    @Test fun givesUpAfterThreeAttempts() = kotlinx.coroutines.test.runTest {
        val t = FakeWizTransport(ip = null)
        val r = WizClient(t, pause = {}).getPilot("10.0.0.5")
        assertTrue(r.exceptionOrNull() is WizTimeoutException)
        assertEquals(3, t.requests)
    }
}
