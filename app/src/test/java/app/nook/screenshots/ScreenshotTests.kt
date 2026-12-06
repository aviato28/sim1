package app.nook.screenshots

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.nook.ui.components.BigPowerButton
import app.nook.ui.components.ChipRow
import app.nook.ui.components.DetailScaffold
import app.nook.ui.components.InfoNote
import app.nook.ui.components.NookSlider
import app.nook.ui.components.StatusPill
import app.nook.ui.components.SwatchRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import app.nook.R
import app.nook.devices.Device
import app.nook.devices.DeviceRepository
import app.nook.devices.fake.FakeDeviceRepository
import app.nook.devices.withReachable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.nook.log.DebugLog
import app.nook.store.SettingsStore
import app.nook.ui.home.HomeScreen
import app.nook.ui.home.HomeViewModel
import app.nook.ui.settings.SettingsScreen
import app.nook.ui.settings.SettingsViewModel
import app.nook.ui.theme.NookColors
import app.nook.ui.theme.NookTheme
import app.nook.update.ApkDownloader
import app.nook.update.ApkInstaller
import app.nook.update.CheckResult
import app.nook.update.ReleaseInfo
import app.nook.update.UpdateChecker
import app.nook.update.UpdateManager
import app.nook.update.UpdateState
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screens on the JVM (Robolectric native graphics) so the UI can be reviewed
 * without a device. PNGs are only written by `./gradlew recordRoborazziDebug`; a plain
 * `testDebugUnitTest` runs these as ordinary smoke tests and writes nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi", sdk = [35])
class ScreenshotTests {
    @get:Rule val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val log = DebugLog()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val release = ReleaseInfo(
        versionCode = 105,
        versionName = "0.1.105",
        notes = "Faster tile response\nFixes the update prompt getting stuck\nSmaller APK",
        apkUrl = "https://example.invalid/nook.apk",
        apkSize = 12_000_000,
    )

    @After fun tearDown() = scope.cancel()

    private fun shot(name: String) =
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun updates(available: Boolean, lastCheck: Long? = null): UpdateManager {
        val store = SettingsStore(
            PreferenceDataStoreFactory.create(scope = scope) {
                File.createTempFile("shots", ".preferences_pb").also { it.delete() }
            },
        )
        val checker = object : UpdateChecker(OkHttpClient(), "o", "r", 1, log) {
            override suspend fun check() = if (available) CheckResult.Available(release) else CheckResult.UpToDate
        }
        val downloader = object : ApkDownloader(context, OkHttpClient(), log) {
            override fun cleanOld(currentVersionCode: Int) = Unit
        }
        val installer = object : ApkInstaller(context, log) {
            override fun canInstall() = true
        }
        return UpdateManager(checker, downloader, installer, store, log, scope, 1, clock = { lastCheck ?: 0L })
    }

    private fun homeVm(updates: UpdateManager?) =
        HomeViewModel(FakeDeviceRepository(latencyMillis = 0L..0L), updates, log)

    private fun settle() {
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    @Test fun home_default() {
        rule.setContent { NookTheme { HomeScreen(homeVm(null), onOpenSettings = {}) } }
        settle()
        shot("home_default")
    }

    @Test fun home_unreachable_device() {
        val base = FakeDeviceRepository(latencyMillis = 0L..0L)
        val repo = object : DeviceRepository by base {
            override val devices: StateFlow<List<Device>> = MutableStateFlow(
                base.devices.value.map { if (it.id == FakeDeviceRepository.TV) it.withReachable(false) else it },
            )
        }
        rule.setContent { NookTheme { HomeScreen(HomeViewModel(repo, null, log), onOpenSettings = {}) } }
        settle()
        rule.onNodeWithText("Couldn't reach").assertExists()
        shot("home_unreachable_device")
    }

    @Test fun home_update_available() {
        val updates = updates(available = true)
        updates.checkNow()
        rule.setContent { NookTheme { HomeScreen(homeVm(updates), onOpenSettings = {}) } }
        rule.waitUntil(5_000) { updates.state.value is UpdateState.Available }
        settle()
        shot("home_update_available")
    }

    @Test fun home_all_off_undo() {
        rule.setContent { NookTheme { HomeScreen(homeVm(null), onOpenSettings = {}) } }
        settle()
        rule.onNodeWithText("All off").performClick()
        settle()
        rule.onNodeWithText("Undo").assertExists()
        shot("home_all_off_undo")
    }

    @Test fun settings() {
        val updates = updates(available = false)
        updates.checkNow()
        val vm = SettingsViewModel(updates, FakeDeviceRepository(), log)
        rule.setContent { NookTheme { SettingsScreen(vm, log, onBack = {}) } }
        rule.waitUntil(5_000) { vm.lastChecked.value != null }
        settle()
        shot("settings")
    }

    @Test fun detail_scaffold() {
        rule.setContent {
            NookTheme {
                var minutes by remember { mutableIntStateOf(30) }
                var level by remember { mutableFloatStateOf(0.6f) }
                DetailScaffold("Geyser", "Tapo plug", onBack = {}, accent = NookColors.Plug) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                        StatusPill("Auto-off in 24 min")
                    }
                    InfoNote("Auto-off is recommended for the geyser.")
                    BigPowerButton(on = true, accent = NookColors.Plug, onClick = {}, label = "On \u00b7 1850 W")
                    ChipRow(listOf(15, 30, 45, 60), minutes, { minutes = it }, label = { "$it min" })
                    NookSlider("Brightness", level, { level = it }, "${(level * 100).toInt()}%")
                    SwatchRow(listOf(NookColors.Bulb, NookColors.Tv, NookColors.Fan, NookColors.Led), NookColors.Tv, {})
                }
            }
        }
        settle()
        shot("detail_scaffold")
    }

    @Test fun app_icon() {
        rule.setContent {
            // 144dp at xxhdpi (3x) = 432px; the 108dp vectors are scaled to fill it.
            Box(Modifier.requiredSize(144.dp).background(NookColors.Ground)) {
                Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            }
        }
        settle()
        shot("app_icon")
    }

    @Test fun bulb_detail() {
        rule.setContent {
            NookTheme {
                app.nook.ui.bulb.BulbContent(
                    bulb = app.nook.devices.Device.Bulb("wiz-123456", "Bedside bulb", "bedroom", on = true, brightness = 80),
                    offWifi = false,
                    message = null,
                    onBack = {},
                    onCommand = {},
                )
            }
        }
        settle()
        shot("bulb_detail")
    }

    @Test fun tv_remote() {
        rule.setContent {
            NookTheme {
                app.nook.ui.tv.TvContent(
                    tv = app.nook.devices.Device.Tv(
                        "tv", "TV", app.nook.devices.BEDROOM, on = true, currentApp = "YouTube",
                        currentAppPackage = "com.google.android.youtube.tv", volume = 28, maxVolume = 100, muted = false,
                    ),
                    message = null,
                    onCommand = {},
                    onLearnPenumbra = {},
                    onBack = {},
                )
            }
        }
        settle()
        shot("tv_remote")
    }

    @Test fun geyser_on() {
        rule.setContent {
            NookTheme {
                app.nook.ui.geyser.GeyserContent(
                    name = "Geyser", found = true, on = true, watts = 1850.0, remainingMin = 23, error = null,
                    todayKwh = 1.234, monthKwh = 45.6, rate = 5.80, minutes = 30,
                    onPower = {}, onPick = {}, onBack = {},
                )
            }
        }
        settle()
        shot("geyser_on")
    }

    @Test fun home_night() {
        rule.setContent { NookTheme(night = true) { HomeScreen(homeVm(null), onOpenSettings = {}) } }
        settle()
        shot("home_night")
    }

    @Test fun bulb_detail_night() {
        rule.setContent {
            NookTheme(night = true) {
                app.nook.ui.bulb.BulbContent(
                    bulb = app.nook.devices.Device.Bulb("wiz-123456", "Bedside bulb", "bedroom", on = true, brightness = 12),
                    offWifi = false,
                    message = null,
                    onBack = {},
                    onCommand = {},
                )
            }
        }
        settle()
        shot("bulb_detail_night")
    }

    @Test fun wizard_welcome() {
        rule.setContent {
            NookTheme {
                app.nook.ui.setup.SetupWizardContent(
                    state = app.nook.ui.setup.WizardState(),
                    status = null,
                    onAction = {},
                    onContinue = {},
                    onSkip = {},
                )
            }
        }
        settle()
        shot("wizard_welcome")
    }

    @Test fun home_movie() {
        rule.setContent { NookTheme { HomeScreen(homeVm(null), onOpenSettings = {}) } }
        settle()
        rule.onNodeWithText("Movie").performClick()
        settle()
        rule.onNodeWithText("Movie on").assertExists()
        shot("home_movie")
    }
}
