package app.nook.devices.tuya

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.Device
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.store.AesGcmCipher
import app.nook.store.BrandSecrets
import app.nook.store.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.crypto.KeyGenerator

/** Fake blaster: one remote per mapping, keys named like the HomeMate app. */
private class FakeApi : TuyaIrApi {
    val sent = mutableListOf<String>()
    var fail: Exception? = null
    override suspend fun hubs() = listOf(TuyaHub("hub1", "Blaster"))
    override suspend fun remotes(hubId: String) = listOf(TuyaRemote(hubId, "rem1", "Fan"))
    override suspend fun keys(hubId: String, remoteId: String) =
        listOf("Power", "Speed 1", "Speed 2", "Speed 3", "On", "Off").map { IrKey(it.lowercase(), it) }
    override suspend fun sendKey(hubId: String, remoteId: String, key: IrKey) {
        fail?.let { throw it }
        sent += key.label
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TuyaTest {
    @Test fun signatureMatchesTinytuyaGet() {
        // Vectors from tinytuya Cloud._tuyaplatform with fixed fake id/secret/token/time.
        val sig = TuyaSign.sign("fakeclientid123", "fakesecret456abc", "faketoken789", 1700000000123, "", "GET", "", "/v2.0/infrareds/ir1/remotes")
        assertEquals("58BAB0BBEA991D309C9981CB29EACAEEEE0DC5F65FB9589584CAD278E8F5DCC2", sig)
    }

    @Test fun signatureMatchesTinytuyaPostWithBody() {
        val sig = TuyaSign.sign(
            "fakeclientid123", "fakesecret456abc", "faketoken789", 1700000000123, "", "POST",
            "{\"key\": \"power\"}", "/v2.0/infrareds/ir1/remotes/r1/command",
        )
        assertEquals("AA11EB908331DDB5DFADB0D3743CB14E6B80D962B51CDD84ECC35324B0E35D2C", sig)
    }

    @Test fun signatureMatchesTinytuyaTokenRequest() {
        val sig = TuyaSign.sign("fakeclientid123", "fakesecret456abc", null, 1700000000123, "", "GET", "", "/v1.0/token?grant_type=1")
        assertEquals("28CC4A0029D6A8F5EDD54B18B588F3AE3DB4BAC230ADCB2DBA0DFA6C0B397708", sig)
    }

    @Test fun signatureMatchesTinytuyaSortedQuery() {
        val sig = TuyaSign.sign(
            "fakeclientid123", "fakesecret456abc", "faketoken789", 1700000000123, "", "GET", "",
            "/v1.0/iot-01/associated-users/devices?last_row_key=abc&size=50",
        )
        assertEquals("0ED49F239A3503463EEE1C5CECC1D519CBAC0F3817F5019FA3E7AE39F73A0335", sig)
    }

    @Test fun apiErrorsAreFriendly() {
        val e = runCatching { TuyaCloud.parse("""{"success":false,"code":1004,"msg":"sign invalid"}""") }.exceptionOrNull()
        assertTrue(e is TuyaApiException)
        assertTrue(e!!.message!!.startsWith("Tuya says: sign invalid."))
    }

    @Test fun suggestsKeysByName() {
        val keys = listOf("Power", "Speed 3", "Speed 1", "Speed 2", "LED On", "LED Off").map { IrKey(it.lowercase(), it) }
        assertEquals("Power", TuyaKeySuggest.power(keys)?.name)
        assertEquals(listOf("Speed 1", "Speed 2", "Speed 3"), TuyaKeySuggest.speeds(keys).map { it.name })
        assertEquals("LED On", TuyaKeySuggest.on(keys)?.name)
        assertEquals("LED Off", TuyaKeySuggest.off(keys)?.name)
    }

    @Test fun suggestsDigitsAndLowMidHigh() {
        val digits = listOf("power", "1", "2", "3").map { IrKey(it, it) }
        assertEquals(listOf("1", "2", "3"), TuyaKeySuggest.speeds(digits).map { it.name })
        val words = listOf("High", "Low", "Medium", "Power").map { IrKey(it, it) }
        assertEquals(listOf("Low", "Medium", "High"), TuyaKeySuggest.speeds(words).map { it.name })
    }

    @Test fun suggestsCompactSpeedNamesAndRemotes() {
        val keys = listOf("Power", "Speed1", "S2", "SPEED 3").map { IrKey("", it, standard = false, code = "c") }
        assertEquals(listOf("Speed1", "S2", "SPEED 3"), TuyaKeySuggest.speeds(keys).map { it.name })
        assertEquals("Power", TuyaKeySuggest.power(keys)?.name)
        val remotes = listOf("TV backlight", "TV", "Fan").map { TuyaRemote("h", it, it) }
        assertEquals("Fan", TuyaKeySuggest.remoteFor("fan", remotes)?.name)
        assertEquals("TV backlight", TuyaKeySuggest.remoteFor("backlight", remotes)?.name)
        assertEquals("TV", TuyaKeySuggest.remoteFor("tv", remotes)?.name)
    }

    private class Harness(val driver: TuyaIrDriver, val api: FakeApi, val registry: DeviceRegistry, val pauses: MutableList<Long>)

    private suspend fun makeHarness(scope: CoroutineScope): Harness {
        fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { File.createTempFile(name, ".preferences_pb").also { it.delete() } }
        val registry = DeviceRegistry(store("reg"))
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = BrandSecrets(SecretStore(store("sec"), AesGcmCipher { key }))
        val api = FakeApi()
        val service = TuyaService(registry, secrets, SetupStatus(), DebugLog()) { api }
        service.saveCredentials(TuyaCredentials("id", "secret"))
        service.saveFan(FanMapping("hub1", "rem1", "power", listOf("speed 1", "speed 2", "speed 3")))
        service.saveLights(LightsMapping("hub1", "rem1", "on", "off"))
        service.saveTv(TvMapping("hub1", "rem1", "power"))
        val pauses = mutableListOf<Long>()
        val driver = TuyaIrDriver(service, null) { pauses += it }
        driver.start(scope)
        return Harness(driver, api, registry, pauses)
    }

    @Test fun fanSequences() = runTest(UnconfinedTestDispatcher()) {
        val h = makeHarness(backgroundScope)
        val fan = { h.driver.devices.value.first { it.id == "fan" } as Device.IrFan }
        assertEquals(3, fan().speedCount)
        assertNull(fan().statusNote)

        // First "on" lands on the default speed.
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("On")).isSuccess)
        assertEquals(listOf("Speed 3"), h.api.sent)
        assertEquals("Speed 3", fan().lastSent)

        // Pressing a speed sends it and becomes the one "on" uses.
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("Speed 2")).isSuccess)
        assertEquals("Speed 2", fan().lastSent)

        // Off = speed 1, pause, power.
        h.api.sent.clear()
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("Off")).isSuccess)
        assertEquals(listOf("Speed 1", "Power"), h.api.sent)
        assertEquals(listOf(600L), h.pauses)
        assertEquals("Off", fan().lastSent)

        // On again = last used speed (2), and it survived in the registry.
        h.api.sent.clear()
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("On")).isSuccess)
        assertEquals(listOf("Speed 2"), h.api.sent)
        assertEquals("2", h.registry.all().first { it.id == "fan" }.extra["last_speed"])
    }

    @Test fun badSpeedIsRejectedWithoutSending() = runTest(UnconfinedTestDispatcher()) {
        val h = makeHarness(backgroundScope)
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("Speed 9")).exceptionOrNull() is FriendlyDeviceException)
        assertTrue(h.api.sent.isEmpty())
    }

    @Test fun backlightAndTvPower() = runTest(UnconfinedTestDispatcher()) {
        val h = makeHarness(backgroundScope)
        assertTrue(h.driver.execute("tv-backlight", DeviceCommand.IrSend("On")).isSuccess)
        assertTrue(h.driver.execute("tv-backlight", DeviceCommand.IrSend("Off")).isSuccess)
        assertTrue(h.driver.sendTvPower().isSuccess)
        assertEquals(listOf("On", "Off", "Power"), h.api.sent)
        assertEquals("Off", (h.driver.devices.value.first { it.id == "tv-backlight" } as Device.IrLights).lastSent)
    }

    @Test fun failuresAreFriendlyAndLastSentUnchanged() = runTest(UnconfinedTestDispatcher()) {
        val h = makeHarness(backgroundScope)
        h.api.fail = TuyaApiException(1106, "permission deny")
        val r = h.driver.execute("tv-backlight", DeviceCommand.IrSend("On"))
        assertTrue(r.exceptionOrNull()!!.message!!.startsWith("Tuya says: permission deny"))
        assertNull((h.driver.devices.value.first { it.id == "tv-backlight" } as Device.IrLights).lastSent)
        h.api.fail = java.io.IOException("x")
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("On")).exceptionOrNull() is FriendlyDeviceException)
    }

    @Test fun unmappedDevicesShowSetupNote() = runTest(UnconfinedTestDispatcher()) {
        val h = makeHarness(backgroundScope)
        h.registry.remove("fan")
        val fan = h.driver.devices.value.first { it.id == "fan" } as Device.IrFan
        assertEquals(TuyaIrDriver.SETUP_NOTE, fan.statusNote)
        assertTrue(h.driver.execute("fan", DeviceCommand.IrSend("On")).isFailure)
        assertEquals(Brand.TUYA_IR, h.driver.brand)
    }
}
