package app.nook

import android.content.Context
import app.nook.devices.DeviceRepository
import app.nook.devices.SwitchingDeviceRepository
import app.nook.devices.driver.CompositeDeviceRepository
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.SetupStatus
import app.nook.devices.driver.registeredDrivers
import app.nook.devices.fake.FakeDeviceRepository
import app.nook.devices.driver.Brand
import app.nook.devices.registry.DeviceRegistry
import app.nook.tiles.TileController
import app.nook.tiles.TileKind
import app.nook.widget.WidgetUpdater
import app.nook.net.LocalNetwork
import app.nook.store.BrandSecrets
import app.nook.log.DebugLog
import app.nook.log.RollingFileLog
import app.nook.store.SecretStore
import app.nook.store.SettingsStore
import app.nook.update.ApkDownloader
import app.nook.update.ApkInstaller
import app.nook.update.UpdateChecker
import app.nook.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Manual dependency container; one per process. */
class AppContainer(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val log = DebugLog(file = RollingFileLog(context.filesDir.resolve("logs")))
    val settings = SettingsStore(context)
    val secrets = SecretStore(context)
    val registry = DeviceRegistry(context)
    val brandSecrets = BrandSecrets(secrets)
    val network = LocalNetwork(context)
    val setupStatus = SetupStatus()

    /** Simulated devices; only used by debug builds (see [devices]). */
    val fakeDevices: FakeDeviceRepository by lazy { FakeDeviceRepository() }

    val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val driverEnv = DriverEnv(
        context = context.applicationContext,
        scope = scope,
        log = log,
        http = http,
        settings = settings,
        registry = registry,
        secrets = brandSecrets,
        network = network,
        setupStatus = setupStatus,
    )

    private val realDevices = CompositeDeviceRepository(registeredDrivers(driverEnv), scope)

    /** True while debug builds show simulated devices (always false in release). */
    val simulated: StateFlow<Boolean> =
        if (BuildConfig.DEBUG_TOOLS) {
            settings.useSimulatedDevices.stateIn(scope, SharingStarted.Eagerly, true)
        } else {
            kotlinx.coroutines.flow.MutableStateFlow(false)
        }

    /** What the UI talks to: the composite of real drivers, or (debug) the simulated devices. */
    val devices: DeviceRepository = if (BuildConfig.DEBUG_TOOLS) {
        SwitchingDeviceRepository(simulated, fakeDevices, realDevices, scope)
    } else {
        realDevices
    }

    /** True when local devices can't be reached because the phone isn't on Wi-Fi. */
    val offHomeWifi: Flow<Boolean> =
        combine(network.isOnHomeWifi, simulated) { onWifi, sim -> !onWifi && !sim }

    init {
        // Real drivers only run while they are the ones in use.
        scope.launch {
            simulated.collect { sim -> if (sim) realDevices.stop() else realDevices.start() }
        }
    }

    /** Shared by the home-screen widget and the Quick Settings tiles. */
    val tiles = TileController(
        repository = devices,
        configuredKinds = {
            if (simulated.value) {
                null
            } else {
                registry.all().mapNotNull { d ->
                    when (d.brand) {
                        Brand.WIZ -> TileKind.BULB
                        Brand.TAPO -> TileKind.GEYSER
                        Brand.GOOGLE_TV -> TileKind.TV
                        Brand.TUYA_IR -> null
                    }
                }.toSet()
            }
        },
    )

    /** Redraws the widget while the process is alive and device state changes (no timers). */
    @Suppress("unused")
    private val widgetUpdater = WidgetUpdater(context.applicationContext, devices, scope, log)

    val updates = UpdateManager(
        checker = UpdateChecker(
            client = http,
            owner = BuildConfig.UPDATE_OWNER,
            repo = BuildConfig.UPDATE_REPO,
            currentVersionCode = BuildConfig.VERSION_CODE,
            log = log,
        ),
        downloader = ApkDownloader(context, http, log),
        installer = ApkInstaller(context, log),
        settings = settings,
        log = log,
        scope = scope,
        currentVersionCode = BuildConfig.VERSION_CODE,
    )
}
