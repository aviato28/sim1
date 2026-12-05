package app.nook.update

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import app.nook.log.DebugLog
import app.nook.store.SettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateManagerStaleInstallTest {
    private val release = ReleaseInfo(106, "0.1.106", "notes", "https://example.invalid/a.apk", 10)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var now = 1_000_000L
    private var installs = 0
    private var checks = 0

    private fun TestScope.manager(): UpdateManager {
        val log = DebugLog()
        val downloader = object : ApkDownloader(context, OkHttpClient(), log) {
            override fun cleanOld(currentVersionCode: Int) = Unit
            override suspend fun download(release: ReleaseInfo, onProgress: (Long, Long) -> Unit) =
                Result.success(File("fake.apk"))
        }
        val installer = object : ApkInstaller(context, log) {
            override fun canInstall() = true
            override suspend fun install(apk: File): Result<Unit> { installs++; return Result.success(Unit) }
        }
        val checker = object : UpdateChecker(OkHttpClient(), "o", "r", 1, log) {
            override suspend fun check(): CheckResult { checks++; return CheckResult.Available(release) }
        }
        val store = SettingsStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File.createTempFile("settings", ".preferences_pb").also { it.delete() } },
        )
        return UpdateManager(checker, downloader, installer, store, log, backgroundScope, 1, clock = { now })
    }

    @Test
    fun installingWithNoEventReturnsToAvailableAfterThirtySeconds() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.checkNow()
        assertEquals(UpdateState.Available(release), m.state.value)
        m.startUpdate()
        assertEquals(UpdateState.Installing(release), m.state.value)

        now += 29_000
        m.onResume()
        assertTrue("still within the window", m.state.value is UpdateState.Installing)

        now += 2_000
        m.onResume()
        assertEquals(UpdateState.Available(release), m.state.value)
    }

    @Test
    fun checkNowProceedsWhenInstallIsStale() = runTest(UnconfinedTestDispatcher()) {
        val m = manager()
        m.checkNow()
        m.startUpdate()
        assertEquals(1, checks)

        m.checkNow()
        assertEquals("fresh install blocks checks", 1, checks)

        now += 31_000
        m.checkNow()
        assertEquals(2, checks)
    }
}
