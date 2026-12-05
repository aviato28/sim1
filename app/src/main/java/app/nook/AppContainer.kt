package app.nook

import android.content.Context
import app.nook.devices.fake.FakeDeviceRepository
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
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Manual dependency container; one per process. */
class AppContainer(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val log = DebugLog(file = RollingFileLog(context.filesDir.resolve("logs")))
    val settings = SettingsStore(context)
    val secrets = SecretStore(context)
    val devices = FakeDeviceRepository()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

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
