package app.nook.devices.tv

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.nook.devices.Device
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DeviceCommand
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class AdbWhitelistTest {
    @Test fun allowsOnlyTheKnownCommands() {
        listOf(
            "input keyevent 223",
            "input keyevent 26",
            "input text hello%sworld",
            "input text a\\.b\\&c",
            "pm list packages -3",
            "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER",
            "dumpsys media_session",
            "monkey -p com.google.android.youtube.tv -c android.intent.category.LEANBACK_LAUNCHER 1",
        ).forEach { assertTrue(it, AdbWhitelist.allows(it)) }
    }

    @Test fun refusesEverythingElse() {
        listOf(
            "",
            "reboot",
            "rm -rf /sdcard",
            "input keyevent 223; reboot",
            "input keyevent 223 && reboot",
            "input keyevent KEYCODE_SLEEP",
            "input keyevent 1234",
            "input text a;reboot",
            "input text a b",
            "input text $(reboot)",
            "input text `id`",
            "input text a|b",
            "input text %",
            "pm list packages -3; id",
            "pm list packages",
            "pm uninstall com.foo.bar",
            "dumpsys media_session; id",
            "dumpsys activity",
            "monkey -p com.foo;reboot -c android.intent.category.LEANBACK_LAUNCHER 1",
            "monkey -p com.foo.bar -c android.intent.category.LEANBACK_LAUNCHER 1000",
            "monkey -p nodots -c android.intent.category.LEANBACK_LAUNCHER 1",
            "am start -n com.foo/.Bar",
        ).forEach { assertFalse(it, AdbWhitelist.allows(it)) }
    }

    @Test fun builderRejectsBadInput() {
        assertEquals("input keyevent 223", AdbWhitelist.keyEvent(223))
        listOf({ AdbWhitelist.keyEvent(-1) }, { AdbWhitelist.keyEvent(1000) }, { AdbWhitelist.inputText("a;b") }, { AdbWhitelist.launch("x;y") }, { AdbWhitelist.launch("com.a b") })
            .forEach { try { it(); fail() } catch (_: IllegalArgumentException) { } }
    }
}

class TvTypingTest {
    @Test fun escapesForInputText() {
        assertEquals(listOf("input text hello%sWo", "input text rld"), TvTyping.commands("hello World"))
        assertEquals(listOf("input text a\\&b\\.c\\\\d"), TvTyping.commands("a&b.c\\d"))
        assertEquals(listOf("input text \\'q\\'\\\""), TvTyping.commands("'q'\""))
    }

    @Test fun chunksInEights() {
        val cmds = TvTyping.commands("abcdefghijklmnopqrst")
        assertEquals(listOf("input text abcdefgh", "input text ijklmnop", "input text qrst"), cmds)
        cmds.forEach { assertTrue(AdbWhitelist.allows(it)) }
    }

    @Test fun chunkOfAllSpecialsStaysWithinTheWhitelist() {
        val cmds = TvTyping.commands("!@#\$^&*()-_=+[]{}|;:,.<>?/~`\\\"' ")
        assertTrue(cmds.isNotEmpty())
        cmds.forEach { assertTrue(it, AdbWhitelist.allows(it)) }
    }

    @Test fun nonAsciiAndPercentAreNotTypeable() {
        assertFalse(TvTyping.canType("café"))
        assertFalse(TvTyping.canType("50%"))
        assertFalse(TvTyping.canType(""))
        assertTrue(TvTyping.canType("Hello, TV 42!"))
    }
}

class MediaSessionsTest {
    // Android 14 (TCL Google TV): PlaybackState with numeric state, "description=" is "title, subtitle, description".
    private val android14Playing = """
MEDIA SESSION SERVICE (dumpsys media_session)

Session Policies:
  Full user ids: [0]

User Records:
  Record for full_user=0
    Volume key long-press listener: None
    Volume key long-press listener package: None
    Media key listener: None
    Media key listener package: None
    Controller:
    Sessions Stack - have 2 sessions:
      Netflix/com.netflix.ninja/Netflix MediaSession (userId=0)
        ownerPid=4321, ownerUid=10120, userId=0
        package=com.netflix.ninja
        launchIntent=null
        mediaButtonReceiver=null
        link to death=null
        active=true
        flags=3
        rating type=0
        controllers: 1
        state=PlaybackState {state=3, position=123456, buffered position=130000, speed=1.0, updated=987654, actions=895, custom actions=[], active item id=-1, error=null}
        audioAttrs=AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MOVIE flags=0x0 tags= bformat=1
        volumeType=1, controlType=2, maxVolume=100, currentVolume=24
        metadata: size=3, description=Dark, Season 2, null
        queueTitle=null, size=0
      Spotify/com.spotify.tv.android/spotify (userId=0)
        ownerPid=999, ownerUid=10130, userId=0
        package=com.spotify.tv.android
        active=true
        flags=3
        state=PlaybackState {state=2, position=1000, buffered position=0, speed=0.0, updated=555, actions=1, custom actions=[], active item id=-1, error=null}
        metadata: size=2, description=Blinding Lights, The Weeknd, After Hours
        queueTitle=null, size=0

  Audio playback: none
""".trimIndent()

    // Android 13: the session is named by its tag, the playing state is spelled out in the older (enum + number) form.
    private val android13Paused = """
MEDIA SESSION SERVICE (dumpsys media_session)
User Records:
  Record for full_user=0
    Sessions Stack - have 1 sessions:
      YouTube/com.google.android.youtube.tv/Youtube Media Session (userId=0)
        ownerPid=2200, ownerUid=10090, userId=0
        package=com.google.android.youtube.tv
        launchIntent=PendingIntent{1a2b3c4: PendingIntentRecord{...}}
        active=true
        flags=3
        state=PlaybackState {state=PAUSED(2), position=42000, buffered position=60000, speed=0.0, updated=1, actions=2, custom actions=[], active item id=-1, error=null}
        metadata: size=4, description=Big Buck Bunny, Blender Foundation, null
""".trimIndent()

    // Android 12: no description line when nothing is loaded; stopped state.
    private val android12Stopped = """
MEDIA SESSION SERVICE (dumpsys media_session)
User Records:
  Record for full_user=0
    Sessions Stack - have 1 sessions:
      com.google.android.videos/Google TV (userId=0)
        ownerPid=11, ownerUid=10010, userId=0
        package=com.google.android.videos
        active=true
        state=PlaybackState {state=1, position=0, buffered position=0, speed=0.0, updated=1, actions=0, custom actions=[], active item id=-1, error=null}
        metadata: size=0, description=null
""".trimIndent()

    private val none = """
MEDIA SESSION SERVICE (dumpsys media_session)
User Records:
  Record for full_user=0
    Sessions Stack - have 0 sessions:

  Audio playback: none
""".trimIndent()

    @Test fun picksThePlayingSessionOverAPausedOne() {
        val np = MediaSessions.parse(android14Playing)!!
        assertEquals("com.netflix.ninja", np.packageName)
        assertTrue(np.playing)
        assertEquals("Dark", np.title)
    }

    @Test fun pausedSession() {
        val np = MediaSessions.parse(android13Paused)!!
        assertEquals("com.google.android.youtube.tv", np.packageName)
        assertFalse(np.playing)
        assertEquals("Big Buck Bunny", np.title)
    }

    @Test fun pausedIsUsedWhenNothingPlays() {
        val onlyPaused = android14Playing.replace("state=3,", "state=2,")
        val np = MediaSessions.parse(onlyPaused)!!
        assertEquals("com.netflix.ninja", np.packageName) // topmost paused session
        assertFalse(np.playing)
    }

    @Test fun stoppedAndEmptyMeanNothing() {
        assertNull(MediaSessions.parse(android12Stopped))
        assertNull(MediaSessions.parse(none))
        assertNull(MediaSessions.parse(""))
        assertNull(MediaSessions.parse("Can't find service: media_session"))
    }

    @Test fun nullDescriptionHasNoTitle() {
        val np = MediaSessions.parse(android13Paused.replace("Big Buck Bunny, Blender Foundation, null", "null, null, null"))!!
        assertNull(np.title)
    }

    @Test fun inactiveSessionIsIgnored() {
        assertNull(MediaSessions.parse(android13Paused.replace("active=true", "active=false")))
    }

    @Test fun bufferingCountsAsPlaying() {
        assertTrue(MediaSessions.parse(android13Paused.replace("state=PAUSED(2)", "state=BUFFERING(6)"))!!.playing)
    }
}

class TvAppListTest {
    private val leanback14 = """
5 activities found:
  priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
  com.netflix.ninja/.MainActivity
  priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
  com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity
  priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
  com.spotify.tv.android/.SpotifyTVActivity
  priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
  com.example.penumbraplus/.ui.Main
  priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
  com.android.tv.settings/.MainSettings
""".trimIndent()

    // Older format: component only, no header.
    private val leanback12 = "com.netflix.ninja/.MainActivity\ncom.google.android.youtube.tv/.Shell\n"

    private val packages = "package:com.netflix.ninja\npackage:com.spotify.tv.android\npackage:com.example.penumbraplus\n\n"

    @Test fun parsesPackagesAndComponents() {
        assertEquals(listOf("com.netflix.ninja", "com.spotify.tv.android", "com.example.penumbraplus"), TvAppList.parsePackages(packages))
        assertEquals(
            listOf("com.netflix.ninja", "com.google.android.youtube.tv", "com.spotify.tv.android", "com.example.penumbraplus", "com.android.tv.settings"),
            TvAppList.parseLeanback(leanback14),
        )
        assertEquals(listOf("com.netflix.ninja", "com.google.android.youtube.tv"), TvAppList.parseLeanback(leanback12))
        assertTrue(TvAppList.parseLeanback("Error: something\n").isEmpty())
        assertEquals(listOf("com.a.b"), TvAppList.parsePackages("package:com.a.b=/data/app/x.apk\n"))
    }

    @Test fun buildSortsThirdPartyFirstAndHidesSettings() {
        val apps = TvAppList.build(TvAppList.parseLeanback(leanback14), TvAppList.parsePackages(packages).toSet())
        assertEquals(listOf("com.netflix.ninja", "com.example.penumbraplus", "com.spotify.tv.android", "com.google.android.youtube.tv"), apps.map { it.packageName })
        assertEquals("Spotify", apps.first { it.packageName == "com.spotify.tv.android" }.label)
    }

    @Test fun defaultShortcutsAreFoundByLabel() {
        val apps = TvAppList.build(TvAppList.parseLeanback(leanback14), emptySet())
        val defaults = TvAppList.defaultShortcuts(apps)
        assertEquals(listOf("com.example.penumbraplus", "com.google.android.youtube.tv", "com.spotify.tv.android"), defaults.map { it.packageName })
        assertEquals(listOf("com.google.android.youtube.tv"), TvAppList.defaultShortcuts(TvAppList.build(listOf("com.google.android.youtube.tv"), emptySet())).map { it.packageName })
    }

    @Test fun shortcutsRoundTripAndRejectGarbage() {
        val list = listOf(TvApp("com.a.b", "A; B | C"), TvApp("com.x.y", "Xy"))
        val back = TvAppList.decodeShortcuts(TvAppList.encodeShortcuts(list))
        assertEquals(listOf("com.a.b", "com.x.y"), back.map { it.packageName })
        assertTrue(TvAppList.decodeShortcuts("rm -rf|x;nodots|y").isEmpty())
        assertTrue(TvAppList.decodeShortcuts(null).isEmpty())
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TvAdbDriverTest {
    private class FakeSession(val host: String, val shell: MutableList<String>, val answers: Map<String, String>, val failing: () -> Boolean) : AdbSession {
        override suspend fun shell(command: String): String {
            if (failing()) throw AdbException(AdbException.Kind.Failed, "gone")
            if (!command.startsWith("dumpsys")) shell += command
            return answers[command].orEmpty()
        }
        override fun close() = Unit
    }

    private class FakeAdb {
        val commands = mutableListOf<String>()
        var failing = false
        var refuse: AdbException? = null
        var answers = mutableMapOf<String, String>()
        val connector = AdbConnector { host ->
            refuse?.let { throw it }
            FakeSession(host, commands, answers) { failing }
        }
    }

    private class FakeConn(initial: TvLiveState) : RemoteConnection {
        override val state = MutableStateFlow(initial)
        override var isOpen = true
        val keys = mutableListOf<Int>()
        val texts = mutableListOf<String>()
        val launched = mutableListOf<String>()
        override suspend fun sendKey(code: Int) { keys += code }
        override suspend fun launch(link: String) { launched += link }
        override suspend fun sendText(text: String) { texts += text }
        override fun close() { isOpen = false }
    }

    private val tvOn = TvLiveState(connected = true, on = true, appPackage = "com.netflix.ninja", volume = 10, maxVolume = 100, muted = false)
    private fun config(linked: Boolean) = ConfiguredDevice(
        "tv", Brand.GOOGLE_TV, "TV", hardwareId = "test-tv", lastKnownIp = "10.0.0.5",
        extra = mapOf(TvDriver.EXTRA_PIN to "abc") + if (linked) mapOf(TvAdb.EXTRA_LINKED to "1") else emptyMap(),
    )

    private class Rig(val driver: TvDriver, val adb: TvAdb, val registry: DeviceRegistry, val conn: FakeConn, val fake: FakeAdb)

    private suspend fun TestScope.rig(linked: Boolean, withAdb: Boolean = true, fake: FakeAdb = FakeAdb(), conn: FakeConn = FakeConn(tvOn)): Rig {
        val file = File.createTempFile("tvadb", ".preferences_pb").also { it.delete() }
        val registry = DeviceRegistry(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        val log = DebugLog()
        val adb = TvAdb(registry, fake.connector, log)
        val discovery = object : TvDiscovery { override fun scan(): Flow<List<TvService>> = flowOf(emptyList()) }
        val connector = object : RemoteConnector { override suspend fun connect(host: String, pin: String?): RemoteConnection = conn }
        val driver = TvDriver(registry, log, SetupStatus(), connector, discovery, 60_000, if (withAdb) adb else null)
        registry.upsert(config(linked))
        driver.start(backgroundScope)
        runCurrent()
        return Rig(driver, adb, registry, conn, fake)
    }

    @Test fun offUsesSleepKeyWhenLinked() = runTest {
        val r = rig(linked = true)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(listOf("input keyevent 223"), r.fake.commands)
        assertTrue(r.conn.keys.isEmpty())
    }

    @Test fun offUsesRemotePowerWhenNotLinked() = runTest {
        val r = rig(linked = false)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertTrue(r.fake.commands.isEmpty())
        assertEquals(listOf(26), r.conn.keys)
    }

    @Test fun offFallsBackToRemoteWhenAdbFails() = runTest {
        val fake = FakeAdb().apply { refuse = AdbException(AdbException.Kind.NotListening, "off") }
        val r = rig(linked = true, fake = fake)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(listOf(26), r.conn.keys)
    }

    @Test fun onNeverUsesAdbAndNoopWhenAlreadyOn() = runTest {
        val r = rig(linked = true)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(true)).isSuccess)
        assertTrue(r.fake.commands.isEmpty())
        assertTrue(r.conn.keys.isEmpty())
    }

    @Test fun noAdbObjectMeansPlainRemote() = runTest {
        val r = rig(linked = true, withAdb = false)
        assertTrue(r.driver.execute("tv", DeviceCommand.SetPower(false)).isSuccess)
        assertEquals(listOf(26), r.conn.keys)
    }

    @Test fun typingUsesAdbChunksElseIme() = runTest {
        val r = rig(linked = true)
        assertTrue(r.driver.execute("tv", DeviceCommand.TvText("hello world!")).isSuccess)
        assertEquals(listOf("input text hello%swo", "input text rld\\!"), r.fake.commands)
        assertTrue(r.conn.texts.isEmpty())
        r.fake.commands.clear()
        assertTrue(r.driver.execute("tv", DeviceCommand.TvText("café")).isSuccess) // not typeable by `input text`
        assertEquals(listOf("café"), r.conn.texts)
        assertTrue(r.fake.commands.isEmpty())
        r.fake.failing = true
        assertTrue(r.driver.execute("tv", DeviceCommand.TvText("abc")).isSuccess)
        assertEquals(listOf("café", "abc"), r.conn.texts)
    }

    @Test fun typingUsesImeWhenNotLinked() = runTest {
        val r = rig(linked = false)
        r.driver.execute("tv", DeviceCommand.TvText("abc"))
        assertEquals(listOf("abc"), r.conn.texts)
        assertTrue(r.fake.commands.isEmpty())
    }

    @Test fun launchByPackageViaAdbElseMarketLink() = runTest {
        val r = rig(linked = true)
        r.driver.execute("tv", DeviceCommand.TvLaunchApp("com.netflix.ninja"))
        assertEquals(listOf("monkey -p com.netflix.ninja -c android.intent.category.LEANBACK_LAUNCHER 1"), r.fake.commands.filter { it.startsWith("monkey") })
        assertTrue(r.conn.launched.isEmpty())
        r.fake.failing = true
        r.driver.execute("tv", DeviceCommand.TvLaunchApp("com.netflix.ninja"))
        assertEquals(listOf("market://launch?id=com.netflix.ninja"), r.conn.launched)
        val plain = rig(linked = false)
        plain.driver.execute("tv", DeviceCommand.TvLaunchApp("com.netflix.ninja"))
        assertEquals(listOf("market://launch?id=com.netflix.ninja"), plain.conn.launched)
    }

    @Test fun nowPlayingShowsOnTheDevice() = runTest {
        val fake = FakeAdb()
        fake.answers[AdbWhitelist.MEDIA_SESSION] = """
            Sessions Stack - have 1 sessions:
              Netflix/com.netflix.ninja/x (userId=0)
                ownerPid=1, ownerUid=2, userId=0
                package=com.netflix.ninja
                active=true
                state=PlaybackState {state=3, position=1, buffered position=1, speed=1.0, updated=1, actions=1, custom actions=[], active item id=-1, error=null}
                metadata: size=3, description=Dark, Season 2, null
        """.trimIndent()
        val r = rig(linked = true, fake = fake)
        r.driver.refresh()
        runCurrent()
        val tv = r.driver.devices.value.filterIsInstance<Device.Tv>().single()
        assertEquals("Dark", tv.nowPlayingTitle)
        assertEquals(true, tv.playing)
        assertEquals("Netflix", tv.currentApp)
    }

    @Test fun noNowPlayingWhenNotLinked() = runTest {
        val r = rig(linked = false)
        r.driver.refresh()
        runCurrent()
        val tv = r.driver.devices.value.filterIsInstance<Device.Tv>().single()
        assertNull(tv.nowPlayingTitle)
        assertNull(tv.playing)
        assertTrue(r.fake.commands.isEmpty())
    }

    @Test fun linkRemembersAndUnlinkForgets() = runTest {
        val r = rig(linked = false)
        r.adb.link()
        assertTrue(r.adb.isLinked())
        assertEquals(listOf("pm list packages -3"), r.fake.commands)
        r.adb.unlink()
        assertFalse(r.adb.isLinked())
    }

    @Test fun failedLinkGivesFriendlyHints() = runTest {
        val fake = FakeAdb().apply { refuse = AdbException(AdbException.Kind.NotListening, "refused") }
        val r = rig(linked = false, fake = fake)
        try { r.adb.link(); fail() } catch (e: AdbException) {
            assertEquals("Turn on USB debugging on the TV (Developer options), then Link again.", TvAdb.friendly(e))
        }
        assertFalse(r.adb.isLinked())
        assertTrue(TvAdb.friendly(AdbException(AdbException.Kind.NotAllowed, "x")).contains("Always allow"))
    }

    @Test fun appsListFromTv() = runTest {
        val fake = FakeAdb()
        fake.answers[AdbWhitelist.LIST_THIRD_PARTY] = "package:com.spotify.tv.android\n"
        fake.answers[AdbWhitelist.QUERY_LEANBACK] = "2 activities found:\n  com.netflix.ninja/.Main\n  com.spotify.tv.android/.Main\n"
        val r = rig(linked = true, fake = fake)
        assertEquals(listOf("Spotify", "Netflix"), r.adb.apps().map { it.label })
    }
}
