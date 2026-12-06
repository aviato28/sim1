package app.nook.devices

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.driver.Brand
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DeviceRegistryTest {
    private val wiz = ConfiguredDevice("wiz-1", Brand.WIZ, "Bedside bulb", hardwareId = "AA:BB", lastKnownIp = "192.168.1.5", extra = mapOf("fw" to "1.2"))

    @Test fun jsonRoundTrip() {
        val list = listOf(wiz, ConfiguredDevice("tv", Brand.GOOGLE_TV, "TV", hardwareId = "tv-id"))
        assertEquals(list, DeviceRegistry.decode(DeviceRegistry.encode(list)))
        assertEquals(emptyList<ConfiguredDevice>(), DeviceRegistry.decode("not json"))
        assertEquals(emptyList<ConfiguredDevice>(), DeviceRegistry.decode(null))
    }

    @Test fun upsertRemoveAndFind() = runTest {
        val file = File.createTempFile("registry", ".preferences_pb").also { it.delete() }
        val registry = DeviceRegistry(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })

        registry.upsert(wiz)
        registry.upsert(wiz.copy(lastKnownIp = "192.168.1.9"))
        registry.upsert(ConfiguredDevice("p", Brand.TAPO, "Geyser", hardwareId = "CC:DD"))

        assertEquals(2, registry.all().size)
        assertEquals("192.168.1.9", registry.findByHardwareId("aa:bb")?.lastKnownIp)
        assertNull(registry.findByHardwareId("aa:bb", Brand.TAPO))
        registry.remove("wiz-1")
        assertEquals(listOf("p"), registry.all().map { it.id })
    }
}
