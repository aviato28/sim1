package app.nook.devices.tapo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapoMathTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun countdownCap() {
        assertEquals(60, TapoMath.cappedMinutes(null))
        assertEquals(60, TapoMath.cappedMinutes(90))
        assertEquals(60, TapoMath.cappedMinutes(60))
        assertEquals(15, TapoMath.cappedMinutes(15))
        assertEquals(1, TapoMath.cappedMinutes(0))
    }

    @Test fun energyAndCost() {
        val e = TapoMath.parseEnergy(obj("""{"current_power":1850500,"today_energy":1234,"month_energy":45600}"""), null)
        assertEquals(1850.5, e.watts!!, 1e-9)
        assertEquals(1.234, e.todayKwh!!, 1e-9)
        assertEquals(45.6, e.monthKwh!!, 1e-9)
        assertEquals(1.234 * 5.80, TapoMath.cost(e.todayKwh, 5.80)!!, 1e-9)
        assertEquals("₹7.16", TapoMath.rupees2(1.234 * 5.80))
        assertEquals("₹264", TapoMath.rupees0(45.6 * 5.80))
        assertEquals("1.23 kWh", TapoMath.kwhText(1.234))
        assertNull(TapoMath.cost(null, 5.8))
    }

    @Test fun energyFallsBackToCurrentPowerWatts() {
        val e = TapoMath.parseEnergy(obj("""{"today_energy":0,"month_energy":0}"""), obj("""{"current_power":12}"""))
        assertEquals(12.0, e.watts!!, 1e-9)
    }

    @Test fun deviceInfoParsing() {
        val info = TapoMath.parseInfo(
            obj("""{"device_id":"ID1","mac":"AA-BB-CC-DD-EE-FF","model":"P110","nickname":"R2V5c2Vy","device_on":true,"auto_off_status":"on","auto_off_remain_time":120}"""),
        )
        assertEquals("Geyser", info.nickname)
        assertTrue(info.on)
        assertEquals(120L, info.autoOffRemainSeconds)
        assertNull(TapoMath.parseInfo(obj("""{"auto_off_status":"off","auto_off_remain_time":0}""")).autoOffRemainSeconds)
    }

    @Test fun modelsAndMacs() {
        assertTrue(TapoMath.isSupportedPlug("P110"))
        assertTrue(TapoMath.isSupportedPlug("P115"))
        assertTrue(TapoMath.isSupportedPlug("P100"))
        assertFalse(TapoMath.isSupportedPlug("L530"))
        assertFalse(TapoMath.isSupportedPlug("P300"))
        assertEquals("AABBCCDDEEFF", TapoMath.normalizeMac("aa-bb:cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", TapoMath.prettyMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("…E:FF", TapoMath.tail("AA:BB:CC:DD:EE:FF"))
    }

    @Test fun countdownRulesParsing() {
        val rules = TapoMath.parseRules(
            obj("""{"countdown_rules":[{"id":"a","enable":true,"delay":1800,"desired_states":{"on":false},"remain":1500},{"id":"b","desired_states":{"on":true},"remain":9}],"sum":2}"""),
        )
        assertEquals(listOf(TapoMath.Rule("a", 1500, true)), rules)
        assertEquals(emptyList<TapoMath.Rule>(), TapoMath.parseRules(null))
        assertEquals(1_000_000L + 1_500_000L, TapoMath.countdownEndsAt(1_000_000L, 1500))
        assertNull(TapoMath.countdownEndsAt(1_000_000L, 0))
    }

    @Test fun addRuleRequestShape() {
        assertEquals(
            """{"delay":1800,"desired_states":{"on":false},"enable":true,"remain":1800}""",
            TapoMath.addCountdownParams(30).toString(),
        )
    }

    @Test fun subnetHostsAndStatus() {
        val hosts = TapoService.subnetHosts("192.168.7.20")
        assertEquals(253, hosts.size)
        assertFalse("192.168.7.20" in hosts)
        assertEquals("192.168.7.1", hosts.first())
        assertEquals("Not set up", TapoService.statusText(false, 0))
        assertEquals("Signed in, no plugs yet", TapoService.statusText(true, 0))
        assertEquals("1 plug", TapoService.statusText(true, 1))
        assertEquals("2 plugs", TapoService.statusText(true, 2))
        assertEquals("tapo-aabbccddeeff", TapoService.deviceIdFor("AA:BB:CC:DD:EE:FF"))
    }
}
