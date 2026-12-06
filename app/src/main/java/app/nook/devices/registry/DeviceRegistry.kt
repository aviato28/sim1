package app.nook.devices.registry

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.nook.devices.BEDROOM
import app.nook.devices.driver.Brand
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.registryDataStore: DataStore<Preferences> by preferencesDataStore("device_registry")

/** A device Nook has been set up with. Never holds secrets; those live in [app.nook.store.BrandSecrets]. */
@Serializable
data class ConfiguredDevice(
    val id: String,
    val brand: Brand,
    val name: String,
    val roomId: String = BEDROOM,
    /** MAC address or vendor device id: the stable identity, used to rediscover after an IP change. */
    val hardwareId: String,
    val lastKnownIp: String? = null,
    val extra: Map<String, String> = emptyMap(),
)

/** Persisted list of configured devices (DataStore + JSON). */
class DeviceRegistry(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.registryDataStore)

    val devices: Flow<List<ConfiguredDevice>> = dataStore.data.map { decode(it[KEY]) }

    fun observe(brand: Brand): Flow<List<ConfiguredDevice>> = devices.map { list -> list.filter { it.brand == brand } }

    suspend fun all(): List<ConfiguredDevice> = devices.first()

    /** Inserts, or replaces the entry with the same [ConfiguredDevice.id]. */
    suspend fun upsert(device: ConfiguredDevice) = update { list ->
        if (list.any { it.id == device.id }) list.map { if (it.id == device.id) device else it } else list + device
    }

    suspend fun remove(id: String) = update { list -> list.filterNot { it.id == id } }

    suspend fun findByHardwareId(hardwareId: String, brand: Brand? = null): ConfiguredDevice? =
        all().firstOrNull { it.hardwareId.equals(hardwareId, ignoreCase = true) && (brand == null || it.brand == brand) }

    private suspend fun update(change: (List<ConfiguredDevice>) -> List<ConfiguredDevice>) {
        dataStore.edit { it[KEY] = encode(change(decode(it[KEY]))) }
    }

    companion object {
        private val KEY = stringPreferencesKey("devices_json")
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val serializer = ListSerializer(ConfiguredDevice.serializer())

        internal fun encode(list: List<ConfiguredDevice>): String = json.encodeToString(serializer, list)

        internal fun decode(text: String?): List<ConfiguredDevice> =
            if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(serializer, text) }.getOrDefault(emptyList())
    }
}
