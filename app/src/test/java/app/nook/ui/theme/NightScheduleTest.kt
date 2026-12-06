package app.nook.ui.theme

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightScheduleTest {
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    @Test fun autoBoundaries() {
        assertFalse(NightSchedule.isNight(NightSetting.AUTO, t(21, 59)))
        assertTrue(NightSchedule.isNight(NightSetting.AUTO, t(22, 0)))
        assertTrue(NightSchedule.isNight(NightSetting.AUTO, t(23, 59)))
        assertTrue(NightSchedule.isNight(NightSetting.AUTO, t(0, 0)))
        assertTrue(NightSchedule.isNight(NightSetting.AUTO, t(5, 59)))
        assertFalse(NightSchedule.isNight(NightSetting.AUTO, t(6, 0)))
        assertFalse(NightSchedule.isNight(NightSetting.AUTO, t(12, 0)))
    }

    @Test fun alwaysAndNeverIgnoreTheClock() {
        for (h in 0..23) {
            assertTrue(NightSchedule.isNight(NightSetting.ALWAYS, t(h)))
            assertFalse(NightSchedule.isNight(NightSetting.NEVER, t(h)))
        }
    }

    @Test fun settingKeysRoundTripAndDefaultToAuto() {
        NightSetting.entries.forEach { assertEquals(it, NightSetting.fromKey(it.key)) }
        assertEquals(NightSetting.AUTO, NightSetting.fromKey(null))
        assertEquals(NightSetting.AUTO, NightSetting.fromKey("bogus"))
    }

    @Test fun nightPaletteHasNoBlueDominance() {
        val p = NookPalette.Night
        listOf(p.amber, p.bulb, p.tv, p.fan, p.plug, p.led, p.text, p.muted).forEach {
            assertTrue("blue must not exceed red in $it", it.blue <= it.red)
        }
    }
}
