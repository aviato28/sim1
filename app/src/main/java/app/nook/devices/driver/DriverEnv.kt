package app.nook.devices.driver

import android.content.Context
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.net.LocalNetwork
import app.nook.store.BrandSecrets
import app.nook.store.SettingsStore
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/** Everything a driver may need, handed to it from [registeredDrivers]. */
class DriverEnv(
    val context: Context,
    val scope: CoroutineScope,
    val log: DebugLog,
    val http: OkHttpClient,
    val settings: SettingsStore,
    val registry: DeviceRegistry,
    val secrets: BrandSecrets,
    val network: LocalNetwork,
    val setupStatus: SetupStatus,
) {
    /** Set by the Tuya driver once it exists; null until then or when HomeMate isn't set up. */
    @Volatile
    var irTvPower: IrTvPower? = null
}
