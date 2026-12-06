package app.nook.devices.wiz

import app.nook.devices.BulbLight
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WizProtocolTest {
    @Test fun encodesGetPilot() {
        val o = Json.parseToJsonElement(WizProtocol.getPilot()).jsonObject
        assertEquals("getPilot", o["method"]!!.jsonPrimitive.content)
    }

    @Test fun encodesSetPilotWithTypedParams() {
        val o = Json.parseToJsonElement(WizProtocol.setPilot(mapOf("state" to true, "dimming" to 40))).jsonObject
        assertEquals("setPilot", o["method"]!!.jsonPrimitive.content)
        val p = o["params"]!!.jsonObject
        assertEquals("true", p["state"]!!.jsonPrimitive.content)
        assertEquals(40, p["dimming"]!!.jsonPrimitive.int)
    }

    @Test fun encodesRegistration() {
        val p = Json.parseToJsonElement(WizProtocol.registration("1.2.3.4")).jsonObject["params"]!!.jsonObject
        assertEquals("AAAAAAAAAAAA", p["phoneMac"]!!.jsonPrimitive.content)
        assertEquals("1.2.3.4", p["phoneIp"]!!.jsonPrimitive.content)
        assertEquals("false", p["register"]!!.jsonPrimitive.content)
    }

    @Test fun brightnessMapsOneToHundredOntoTenToHundred() {
        assertEquals(10, WizProtocol.toWizDimming(1))
        assertEquals(100, WizProtocol.toWizDimming(100))
        assertEquals(10, WizProtocol.toWizDimming(-5))
        assertEquals(100, WizProtocol.toWizDimming(500))
        assertEquals(55, WizProtocol.toWizDimming(50))
        assertEquals(1, WizProtocol.fromWizDimming(10))
        assertEquals(1, WizProtocol.fromWizDimming(3))
        assertEquals(100, WizProtocol.fromWizDimming(100))
        for (d in 10..100) assertEquals(d, WizProtocol.toWizDimming(WizProtocol.fromWizDimming(d)))
    }

    @Test fun parsesWhitePilot() {
        val p = WizProtocol.parsePilot(
            """{"method":"getPilot","env":"pro","result":{"mac":"A8:BB:50:12:34:56","rssi":-60,"state":true,"sceneId":0,"temp":2700,"dimming":55}}""",
        )!!
        assertEquals("a8bb50123456", p.mac)
        assertEquals(true, p.on)
        assertEquals(55, p.dimming)
        assertNull(p.sceneId)
        assertEquals(BulbLight.Temperature(2700), p.light)
    }

    @Test fun parsesColourAndScenePilot() {
        val c = WizProtocol.parsePilot("""{"result":{"mac":"a8bb50123456","state":false,"r":255,"g":0,"b":10,"dimming":10}}""")!!
        assertEquals(false, c.on)
        assertEquals(BulbLight.Rgb(0xFF000A), c.light)
        val s = WizProtocol.parsePilot("""{"result":{"mac":"a8bb50123456","state":true,"sceneId":6,"temp":2700}}""")!!
        assertEquals(6, s.sceneId)
    }

    @Test fun errorAndGarbageReplies() {
        val e = WizProtocol.parseReply("""{"method":"setPilot","error":{"code":-32601,"message":"Method not found"}}""")!!
        assertFalse(e.ok)
        assertEquals("Method not found", e.error)
        assertTrue(WizProtocol.parseReply("""{"method":"setPilot","result":{"success":true}}""")!!.ok)
        assertNull(WizProtocol.parseReply("not json"))
        assertNull(WizProtocol.parsePilot("""{"result":{"success":true}}""")!!.mac)
    }

    @Test fun macHelpers() {
        assertEquals("a8bb50123456", WizProtocol.normalizeMac("A8:BB:50:12:34:56"))
        assertNull(WizProtocol.normalizeMac("nope"))
        assertEquals("wiz-123456", WizProtocol.deviceId("a8bb50123456"))
        assertEquals("…3456", WizProtocol.maskMac("a8bb50123456"))
    }

    @Test fun curatedScenesUseWizIds() {
        val byName = WizScenes.presets.associate { it.name to it.id }
        assertEquals(6, byName["Cozy"])
        assertEquals(11, byName["Warm white"])
        assertEquals(12, byName["Daylight"])
        assertEquals(14, byName["Night light"])
        assertEquals(16, byName["Relax"])
        assertEquals(15, byName["Focus"])
    }
}
