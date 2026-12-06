package app.nook.devices.tapo

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.Device
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.store.AesGcmCipher
import app.nook.store.BrandSecrets
import app.nook.store.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.crypto.KeyGenerator

/** In-memory plug that speaks the smart-protocol methods the driver uses. */
private class FakePlug(val mac: String = "AA-BB-CC-DD-EE-FF", var on: Boolean = false, val model: String = "P110") {
    val calls = mutableListOf<String>()
    val rules = mutableListOf<JsonObject>()
    var failAdd = false
    var failAutoOff = false
    /** Last `set_auto_off_config` the plug accepted: (enable, delay_min). */
    var autoOff: Pair<Boolean, Int>? = null
    private var nextId = 1

    fun handle(method: String, params: JsonObject?): JsonObject? {
        calls += method
        return when (method) {
            "get_device_info" -> buildJsonObject {
                put("device_id", "DEV1")
                put("mac", mac)
                put("model", model)
                put("nickname", Base64.getEncoder().encodeToString("Geyser".toByteArray()))
                put("device_on", on)
            }
            "set_device_info" -> { on = params!!["device_on"]!!.jsonPrimitive.booleanOrNull!!; null }
            "get_energy_usage" -> buildJsonObject {
                put("current_power", if (on) 1850000 else 0)
                put("today_energy", 1234)
                put("month_energy", 45600)
            }
            "get_countdown_rules" -> buildJsonObject {
                put("countdown_rules", buildJsonArray { rules.forEach { add(it) } })
                put("sum", rules.size)
            }
            "add_countdown_rule" -> {
                if (failAdd) throw TapoDeviceError(-1008, method)
                rules += buildJsonObject {
                    put("id", "r${nextId++}")
                    put("enable", true)
                    put("delay", params!!["delay"]!!.jsonPrimitive.content.toInt())
                    put("desired_states", params["desired_states"]!!.jsonObject)
                    put("remain", params["remain"]!!.jsonPrimitive.content.toInt())
                }
                null
            }
            "remove_countdown_rule" -> {
                val id = params!!["id"]!!.jsonPrimitive.contentOrNull
                rules.removeAll { it["id"]!!.jsonPrimitive.contentOrNull == id }
                null
            }
            "set_auto_off_config" -> {
                if (failAutoOff) throw TapoDeviceError(-1002, method)
                autoOff = params!!["enable"]!!.jsonPrimitive.booleanOrNull!! to params["delay_min"]!!.jsonPrimitive.content.toInt()
                null
            }
            else -> throw TapoDeviceError(-1002, method)
        }
    }

    /** Remaining delay of the single off-rule, in minutes. */
    fun ruleMinutes(): List<Int> = rules.map { it["delay"]!!.jsonPrimitive.content.toInt() / 60 }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TapoDriverTest {
    private val now = 1_700_000_000_000L
    private val plug = FakePlug()
    private val reachable = mutableSetOf("10.0.0.6")

    private val factory = TapoLinkFactory { ip, _ ->
        object : TapoLink {
            override suspend fun call(method: String, params: JsonObject?): JsonObject? {
                if (ip !in reachable) throw IOException("unreachable")
                return plug.handle(method, params)
            }
        }
    }

    private class Harness(val driver: TapoDriver, val registry: DeviceRegistry, val service: TapoService, val status: SetupStatus)

    private suspend fun CoroutineScope.harness(
        scanHosts: List<String> = listOf("10.0.0.5", "10.0.0.6"),
        ip: String? = "10.0.0.6",
        links: TapoLinkFactory = factory,
    ): Harness {
        fun store(name: String) = PreferenceDataStoreFactory.create(scope = this) { File.createTempFile(name, ".preferences_pb").also { it.delete() } }
        val registry = DeviceRegistry(store("reg"))
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = BrandSecrets(SecretStore(store("sec"), AesGcmCipher { key }))
        val status = SetupStatus()
        val service = TapoService(
            registry, secrets, status, DebugLog(), links,
            hosts = { scanHosts },
            probe = { it in reachable },
        )
        service.saveCredentials("user@example.com", "pw")
        registry.upsert(
            ConfiguredDevice("tapo-aabbccddeeff", Brand.TAPO, "Geyser", hardwareId = "AA:BB:CC:DD:EE:FF", lastKnownIp = ip),
        )
        return Harness(TapoDriver(service) { now }, registry, service, status)
    }

    private suspend fun Harness.started(scope: CoroutineScope): Device.Plug {
        driver.start(scope)
        return driver.devices.first { list -> list.any { it is Device.Plug && it.watts != null } }
            .filterIsInstance<Device.Plug>().first()
    }

    @Test fun turningOnArmsSixtyMinuteCountdownByDefault() = runTest {
        val h = harness()
        h.started(backgroundScope)
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true)).isSuccess)
        assertTrue(plug.on)
        assertEquals(listOf(60), plug.ruleMinutes())
        val p = h.driver.devices.value.single() as Device.Plug
        assertTrue(p.on)
        assertEquals(1850.0, p.watts!!, 1e-9)
        assertEquals(1.234, p.todayKwh!!, 1e-9)
        assertEquals(now + 3_600_000L, p.countdownEndsAt)
    }

    @Test fun turnOnAlsoSetsThePlugsOwnAutoOff() = runTest {
        val h = harness()
        h.started(backgroundScope)
        plug.autoOff = null
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true)).isSuccess)
        assertEquals(true to 60, plug.autoOff)
        assertEquals(listOf(60), plug.ruleMinutes())
    }

    @Test fun addedPlugGetsTheAutoOffCapRightAway() = runTest {
        val h = harness()
        h.started(backgroundScope)
        withContext(Dispatchers.Default) { withTimeout(10_000) { while (plug.autoOff == null) delay(10) } }
        assertEquals(true to 60, plug.autoOff)
        assertFalse(plug.on)
    }

    @Test fun autoOffFailureIsNotFatal() = runTest {
        val h = harness()
        h.started(backgroundScope)
        plug.failAutoOff = true
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true)).isSuccess)
        assertTrue(plug.on)
        assertEquals(listOf(60), plug.ruleMinutes())
    }

    @Test fun reachableFollowsTheLastContact() = runTest {
        val h = harness()
        h.started(backgroundScope)
        assertTrue((h.driver.devices.value.single() as Device.Plug).reachable)

        reachable.remove("10.0.0.6")
        h.driver.refresh("tapo-aabbccddeeff")
        assertFalse((h.driver.devices.value.single() as Device.Plug).reachable)

        reachable.add("10.0.0.6")
        h.driver.refresh("tapo-aabbccddeeff")
        assertTrue((h.driver.devices.value.single() as Device.Plug).reachable)
    }

    @Test fun failedCommandMarksPlugUnreachable() = runTest {
        val h = harness()
        h.started(backgroundScope)
        reachable.remove("10.0.0.6")
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true)).isFailure)
        assertFalse((h.driver.devices.value.single() as Device.Plug).reachable)
    }

    @Test fun refreshOneDeviceUpdatesThatPlug() = runTest {
        val h = harness()
        h.started(backgroundScope)
        plug.on = true
        h.driver.refresh("tapo-aabbccddeeff")
        assertTrue((h.driver.devices.value.single() as Device.Plug).on)
        h.driver.refresh("unknown")
    }

    @Test fun chosenDurationIsStoredWhileOffAndUsedAtTurnOn() = runTest {
        val h = harness()
        h.started(backgroundScope)
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetCountdown(30)).isSuccess)
        assertTrue(plug.rules.isEmpty())
        assertFalse(plug.on)
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true))
        assertEquals(listOf(30), plug.ruleMinutes())
    }

    @Test fun changingDurationWhileOnReplacesTheRule() = runTest {
        val h = harness()
        h.started(backgroundScope)
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true))
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetCountdown(45))
        assertEquals(listOf(45), plug.ruleMinutes())
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetCountdown(90))
        assertEquals("capped at 60", listOf(60), plug.ruleMinutes())
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetCountdown(null))
        assertTrue(plug.rules.isEmpty())
        assertNull((h.driver.devices.value.single() as Device.Plug).countdownEndsAt)
    }

    @Test fun turningOffRemovesCountdown() = runTest {
        val h = harness()
        h.started(backgroundScope)
        h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true))
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(false)).isSuccess)
        assertFalse(plug.on)
        assertTrue(plug.rules.isEmpty())
    }

    @Test fun neverLeavesPlugOnWithoutTimer() = runTest {
        val h = harness()
        h.started(backgroundScope)
        plug.failAdd = true
        val r = h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true))
        assertTrue(r.exceptionOrNull() is FriendlyDeviceException)
        assertFalse(plug.on)
    }

    @Test fun rediscoversByMacWhenAddressChanged() = runTest {
        val h = harness(ip = "10.0.0.99")
        driverStart(h)
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true)).isSuccess)
        assertTrue(plug.on)
        assertEquals("10.0.0.6", h.registry.all().single().lastKnownIp)
    }

    @Test fun plugAtOldAddressWithDifferentMacIsNotControlled() = runTest {
        // 10.0.0.6 now belongs to a different plug; the real one is nowhere on the network.
        val other = FakePlug(mac = "11-22-33-44-55-66")
        val otherFactory = TapoLinkFactory { _, _ ->
            object : TapoLink { override suspend fun call(method: String, params: JsonObject?) = other.handle(method, params) }
        }
        val h = harness(links = otherFactory)
        driverStart(h)
        val r = h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetPower(true))
        assertTrue(r.isFailure)
        assertFalse(other.on)
        assertFalse(other.calls.contains("set_device_info"))
    }

    @Test fun statusLineAndUnknownDevice() = runTest {
        val h = harness()
        h.driver.start(backgroundScope)
        h.driver.devices.first { it.isNotEmpty() }
        h.service.updateStatus()
        assertEquals("1 plug", h.status.of(Brand.TAPO).value)
        assertTrue(h.driver.execute("nope", DeviceCommand.SetPower(true)).isFailure)
        assertTrue(h.driver.execute("tapo-aabbccddeeff", DeviceCommand.SetBrightness(5)).isFailure)
    }

    @Test fun discoveryFindsOnlySupportedPlugsAndReportsBadLogin() = runTest {
        val h = harness()
        val found = h.service.discover(TapoCredentials("user@example.com", "pw"))
        assertEquals(listOf("10.0.0.6"), found.map { it.ip })
        assertEquals("AA:BB:CC:DD:EE:FF", found.single().mac)
        assertEquals("Geyser", found.single().nickname)

        val badFactory = TapoLinkFactory { _, _ -> object : TapoLink { override suspend fun call(method: String, params: JsonObject?): JsonObject? = throw TapoAuthException(KlapLink.AUTH_MESSAGE) } }
        val bad = TapoService(h.registry, BrandSecrets(SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File.createTempFile("b", ".preferences_pb").also { it.delete() } }, AesGcmCipher { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() })), SetupStatus(), DebugLog(), badFactory, hosts = { listOf("10.0.0.6") }, probe = { true })
        val e = runCatching { bad.discover(TapoCredentials("x@y.z", "no")) }.exceptionOrNull()
        assertEquals("TP-Link email or password didn't match the plug.", (e as TapoAuthException).message)

        val lightFactory = TapoLinkFactory { _, _ -> object : TapoLink { override suspend fun call(method: String, params: JsonObject?) = FakePlug(model = "L530").handle(method, params) } }
        val bulbs = TapoService(h.registry, BrandSecrets(SecretStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { File.createTempFile("c", ".preferences_pb").also { it.delete() } }, AesGcmCipher { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() })), SetupStatus(), DebugLog(), lightFactory, hosts = { listOf("10.0.0.6") }, probe = { true })
        assertTrue(bulbs.discover(TapoCredentials("x@y.z", "no")).isEmpty())
    }

    @Test fun addAndSignOut() = runTest {
        val h = harness()
        val found = h.service.discover(h.service.credentials()!!).single()
        val added = h.service.add(found, "  Bathroom geyser ")
        assertEquals("Bathroom geyser", added.name)
        assertEquals("tapo-aabbccddeeff", added.id)
        assertEquals(1, h.registry.all().size)
        h.service.signOut()
        assertNull(h.service.credentials())
        assertTrue(h.registry.all().isEmpty())
        assertEquals(SetupStatus.NOT_SET_UP, h.status.of(Brand.TAPO).value)
        assertNotNull(found)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.driverStart(h: Harness) {
        h.driver.start(backgroundScope)
        h.driver.devices.first { it.isNotEmpty() }
    }
}
