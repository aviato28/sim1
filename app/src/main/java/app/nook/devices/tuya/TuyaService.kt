package app.nook.devices.tuya

import app.nook.devices.driver.Brand
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.store.BrandSecrets
import okhttp3.OkHttpClient

/**
 * Credentials, API access and mapping storage for HomeMate/Tuya, shared by the driver and the
 * setup screen. Credentials live only in [BrandSecrets] ("tuya_ir.*"); they are never logged.
 */
class TuyaService(
    val registry: DeviceRegistry,
    private val secrets: BrandSecrets,
    private val setupStatus: SetupStatus,
    val log: DebugLog,
    private val apiFactory: (TuyaCredentials) -> TuyaIrApi,
) {
    suspend fun credentials(): TuyaCredentials? {
        val id = secrets.get(Brand.TUYA_IR, K_ID)?.takeIf { it.isNotBlank() } ?: return null
        val secret = secrets.get(Brand.TUYA_IR, K_SECRET)?.takeIf { it.isNotBlank() } ?: return null
        return TuyaCredentials(
            id, secret, TuyaRegion.fromName(secrets.get(Brand.TUYA_IR, K_REGION)), secrets.get(Brand.TUYA_IR, K_UID).orEmpty(),
        )
    }

    suspend fun saveCredentials(c: TuyaCredentials) {
        secrets.put(Brand.TUYA_IR, K_ID, c.accessId.trim())
        secrets.put(Brand.TUYA_IR, K_SECRET, c.accessSecret.trim())
        secrets.put(Brand.TUYA_IR, K_REGION, c.region.name)
        secrets.put(Brand.TUYA_IR, K_UID, c.uid.trim())
    }

    fun apiFor(c: TuyaCredentials): TuyaIrApi = apiFactory(c)

    suspend fun api(): TuyaIrApi? = credentials()?.let(apiFactory)

    /** Forgets the credentials and the key mapping. */
    suspend fun disconnect() {
        secrets.clearAll(Brand.TUYA_IR)
        listOf(TuyaMappings.FAN_ID, TuyaMappings.LIGHTS_ID, TuyaMappings.TV_ID).forEach { registry.remove(it) }
        setupStatus.set(Brand.TUYA_IR, SetupStatus.NOT_SET_UP)
    }

    suspend fun fanMapping() = TuyaMappings.fan(registry.all().firstOrNull { it.id == TuyaMappings.FAN_ID })
    suspend fun lightsMapping() = TuyaMappings.lights(registry.all().firstOrNull { it.id == TuyaMappings.LIGHTS_ID })
    suspend fun tvMapping() = TuyaMappings.tv(registry.all().firstOrNull { it.id == TuyaMappings.TV_ID })

    suspend fun saveFan(m: FanMapping) {
        registry.upsert(TuyaMappings.fanDevice(m, registry.all().firstOrNull { it.id == TuyaMappings.FAN_ID }))
        updateStatus()
    }

    suspend fun saveLights(m: LightsMapping) {
        registry.upsert(TuyaMappings.lightsDevice(m, registry.all().firstOrNull { it.id == TuyaMappings.LIGHTS_ID }))
        updateStatus()
    }

    suspend fun saveTv(m: TvMapping) {
        registry.upsert(TuyaMappings.tvDevice(m))
        updateStatus()
    }

    suspend fun updateStatus() {
        val parts = buildList {
            if (fanMapping() != null) add("Fan")
            if (lightsMapping() != null) add("TV backlight")
            if (tvMapping() != null) add("TV power")
        }
        setupStatus.set(
            Brand.TUYA_IR,
            when {
                parts.isNotEmpty() -> "Set up: ${parts.joinToString(", ")}"
                credentials() != null -> "Connected to Tuya, buttons not mapped yet"
                else -> SetupStatus.NOT_SET_UP
            },
        )
    }

    companion object {
        const val TAG = "tuya"
        private const val K_ID = "access_id"
        private const val K_SECRET = "access_secret"
        private const val K_REGION = "region"
        private const val K_UID = "uid"

        fun create(env: DriverEnv): TuyaService = create(env.registry, env.secrets, env.setupStatus, env.log, env.http)

        fun create(
            registry: DeviceRegistry,
            secrets: BrandSecrets,
            setupStatus: SetupStatus,
            log: DebugLog,
            http: OkHttpClient,
        ): TuyaService = TuyaService(registry, secrets, setupStatus, log) { c ->
            TuyaCloudIrApi(TuyaCloud(http, c), c.uid)
        }
    }
}
