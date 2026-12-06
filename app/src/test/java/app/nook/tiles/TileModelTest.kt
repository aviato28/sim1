package app.nook.tiles

import app.nook.devices.BEDROOM
import app.nook.devices.Device
import app.nook.devices.driver.PendingIrDriver
import app.nook.devices.fake.FakeDeviceRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TileModelTest {
    private val now = 1_700_000_000_000L
    private val minute = 60_000L

    private val bulb = Device.Bulb("b", "Bedside bulb", BEDROOM, on = true, brightness = 80)
    private val plug = Device.Plug("p", "Geyser", BEDROOM, on = true, countdownEndsAt = now + 24 * minute - 1_000)
    private val tv = Device.Tv("t", "TV", BEDROOM, on = false)

    @Test fun onAndOffTiles() {
        val on = tileInfo(TileKind.BULB, bulb, now)
        assertEquals(TileState.ON, on.state)
        assertEquals("On", on.subtitle)
        assertEquals("Bedside bulb", on.label)
        assertTrue(on.togglable)

        val off = tileInfo(TileKind.TV, tv, now)
        assertEquals(TileState.OFF, off.state)
        assertEquals("Off", off.subtitle)
    }

    @Test fun geyserShowsMinutesLeftRoundedUp() {
        assertEquals("Off in 24 min", tileInfo(TileKind.GEYSER, plug, now).subtitle)
        assertEquals("Off in 1 min", tileInfo(TileKind.GEYSER, plug.copy(countdownEndsAt = now + 1), now).subtitle)
        assertEquals("Switching off", tileInfo(TileKind.GEYSER, plug.copy(countdownEndsAt = now - 5), now).subtitle)
        assertEquals("On", tileInfo(TileKind.GEYSER, plug.copy(countdownEndsAt = null), now).subtitle)
        assertEquals("Off", tileInfo(TileKind.GEYSER, plug.copy(on = false, countdownEndsAt = null), now).subtitle)
    }

    @Test fun unreachableDevicesAreGreyedButStillTappable() {
        val info = tileInfo(TileKind.BULB, bulb.copy(reachable = false), now)
        assertEquals(TileState.UNREACHABLE, info.state)
        assertEquals("Couldn't reach", info.subtitle)
        assertTrue(info.togglable)
        assertEquals(QsState.INACTIVE, info.qsState())
    }

    @Test fun missingDeviceIsNotSetUp() {
        val info = tileInfo(TileKind.GEYSER, null, now)
        assertEquals(TileState.NOT_SET_UP, info.state)
        assertEquals("Set up in Nook", info.subtitle)
        assertEquals("Geyser", info.label)
        assertFalse(info.togglable)
        assertEquals(QsState.UNAVAILABLE, info.qsState())
    }

    @Test fun placeholderIrDevicesSayLater() {
        val fan = PendingIrDriver().devices.value.first { it is Device.IrFan }
        val info = tileInfo(TileKind.IR, fan, now)
        assertEquals(TileState.LATER, info.state)
        assertEquals("Later", info.subtitle)
        assertFalse(info.togglable)
        assertEquals(QsState.UNAVAILABLE, info.qsState())
    }

    @Test fun realIrDeviceShowsLastCommand() {
        val fan = Device.IrFan("fan", "Fan", BEDROOM, lastSent = "Speed 3")
        val info = tileInfo(TileKind.IR, fan, now)
        assertEquals(TileState.ON, info.state)
        assertEquals("Sent Speed 3", info.subtitle)
        assertEquals(TileState.OFF, tileInfo(TileKind.IR, fan.copy(lastSent = "Off"), now).state)
    }

    @Test fun qsStateMapping() {
        assertEquals(QsState.ACTIVE, tileInfo(TileKind.BULB, bulb, now).qsState())
        assertEquals(QsState.INACTIVE, tileInfo(TileKind.TV, tv, now).qsState())
    }

    @Test fun fakeDevicesAreAllReachableWithPlausibleGeyserNumbers() {
        val devices = FakeDeviceRepository.initialDevices()
        assertTrue(devices.all { it.reachable })
        val geyser = devices.filterIsInstance<Device.Plug>().single()
        assertTrue(geyser.watts != null && geyser.todayKwh != null && geyser.monthKwh != null)
    }

    @Test fun widgetFollowsHomeTileOrder() {
        val tiles = tilesFor(FakeDeviceRepository.initialDevices(), now)
        assertEquals(listOf(TileKind.BULB, TileKind.GEYSER, TileKind.TV, TileKind.IR), tiles.map { it.kind })
        assertEquals(listOf("bedside-bulb", "geyser", "tv", "fan"), tiles.map { it.deviceId })
    }

    @Test fun widgetShowsSetUpHintsForMissingDevices() {
        val tiles = tilesFor(listOf(plug), now)
        assertEquals(listOf(TileState.NOT_SET_UP, TileState.ON, TileState.NOT_SET_UP, TileState.NOT_SET_UP), tiles.map { it.state })
        assertNull(pickDevice(listOf(plug), TileKind.TV))
    }
}
