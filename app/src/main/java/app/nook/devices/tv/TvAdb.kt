package app.nook.devices.tv

import app.nook.devices.driver.Brand
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AdbException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind {
        /** Nothing listens on the TV's debugging port (USB debugging is off). */
        NotListening,

        /** The TV is listening but didn't let Nook in (Allow was not pressed in time, or was refused). */
        NotAllowed,

        /** The command is not on the whitelist; it never reached the TV. */
        Rejected,
        Failed,
    }
}

/** The only commands Nook may ever send to the TV's debugging port. */
object AdbWhitelist {
    const val SLEEP_KEYCODE = 223

    const val LIST_THIRD_PARTY = "pm list packages -3"
    const val QUERY_LEANBACK =
        "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER"
    const val MEDIA_SESSION = "dumpsys media_session"

    private val Exact = setOf(LIST_THIRD_PARTY, QUERY_LEANBACK, MEDIA_SESSION)

    /** Android package name. */
    val PackageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    private val KeyEvent = Regex("input keyevent [0-9]{1,3}")

    /**
     * `input text` followed by 1 to 64 pieces, each one letter or digit, `%s` (a space), or a backslash plus one
     * printable ASCII character other than `%` (the shell then takes it literally). Nothing else can pass.
     */
    private val InputText = Regex("input text (?:[A-Za-z0-9]|%s|\\\\[!-$&-~]){1,64}")

    private val Monkey =
        Regex("monkey -p ([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+) -c android\\.intent\\.category\\.LEANBACK_LAUNCHER 1")

    fun keyEvent(code: Int): String {
        require(code in 0..999) { "bad key" }
        return "input keyevent $code"
    }

    fun inputText(encoded: String): String {
        val c = "input text $encoded"
        require(InputText.matches(c)) { "bad text" }
        return c
    }

    fun launch(pkg: String): String {
        require(PackageName.matches(pkg)) { "bad package name" }
        return "monkey -p $pkg -c android.intent.category.LEANBACK_LAUNCHER 1"
    }

    fun allows(command: String): Boolean =
        command in Exact || KeyEvent.matches(command) || InputText.matches(command) || Monkey.matches(command)
}

/** Typing from the phone: ASCII only, escaped for `input text`, sent in small chunks (the TV keyboard drops fast input). */
object TvTyping {
    const val CHUNK_CHARS = 8
    const val CHUNK_DELAY_MS = 150L

    /** Printable ASCII except `%` (it can clash with the `%s` space code). */
    fun typeable(c: Char) = c.code in 0x20..0x7E && c != '%'

    fun canType(text: String) = text.isNotEmpty() && text.all(::typeable)

    fun escape(c: Char): String = when {
        c == ' ' -> "%s"
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' -> c.toString()
        else -> "\\" + c
    }

    /** One whitelisted `input text` command per chunk of [CHUNK_CHARS] typeable characters (others are dropped). */
    fun commands(text: String): List<String> =
        text.filter(::typeable).chunked(CHUNK_CHARS).map { chunk -> AdbWhitelist.inputText(chunk.map(::escape).joinToString("")) }
}

/** One open connection to the TV's debugging port. Commands are NOT checked here; [TvAdb] checks them. */
interface AdbSession {
    suspend fun shell(command: String): String
    fun close()
}

fun interface AdbConnector {
    /** Opens a session; throws [AdbException] ([AdbException.Kind.NotListening] / [AdbException.Kind.NotAllowed]). */
    suspend fun connect(host: String): AdbSession
}

/** An installed TV app: [label] is what the user sees. */
data class TvApp(val packageName: String, val label: String)

/** What is playing right now, from the TV's media sessions. */
data class NowPlaying(val packageName: String, val playing: Boolean, val title: String?)

/**
 * Extra TV controls over the TV's own debugging port, on top of the remote protocol. Everything here is optional:
 * callers fall back to the remote protocol when [isLinked] is false or a call throws.
 */
class TvAdb(
    private val registry: DeviceRegistry,
    private val connector: AdbConnector,
    private val log: DebugLog,
) {
    private val lock = Mutex()
    private var session: AdbSession? = null
    private var sessionHost: String? = null

    private suspend fun cfg(): ConfiguredDevice? = registry.all().firstOrNull { it.brand == Brand.GOOGLE_TV }

    suspend fun isLinked(): Boolean = cfg()?.let { isLinked(it) } == true

    /**
     * Opens the debugging connection and remembers the link. The first time the TV shows "Allow USB debugging?"
     * and this waits (up to ~30 s) for the answer. Throws [AdbException].
     */
    suspend fun link() {
        if (cfg() == null) throw AdbException(AdbException.Kind.Failed, "Pair the TV first.")
        close()
        run(AdbWhitelist.LIST_THIRD_PARTY)
        // Read again: the registry may have changed while the TV was asking.
        val c = cfg() ?: return
        registry.upsert(c.copy(extra = c.extra + (EXTRA_LINKED to "1")))
    }

    suspend fun unlink() {
        close()
        cfg()?.let { registry.upsert(it.copy(extra = it.extra - EXTRA_LINKED)) }
    }

    /** Puts the TV to sleep exactly (no toggle). */
    suspend fun sleep() {
        run(AdbWhitelist.keyEvent(AdbWhitelist.SLEEP_KEYCODE))
    }

    suspend fun key(code: Int) {
        run(AdbWhitelist.keyEvent(code))
    }

    /** Types [text] (must satisfy [TvTyping.canType]) in small chunks. */
    suspend fun type(text: String, chunkDelayMs: Long = TvTyping.CHUNK_DELAY_MS) {
        val commands = TvTyping.commands(text)
        commands.forEachIndexed { i, command ->
            run(command)
            if (i < commands.lastIndex) delay(chunkDelayMs)
        }
    }

    suspend fun launch(packageName: String) {
        run(AdbWhitelist.launch(packageName))
    }

    /** Launchable TV apps, third-party ones first, sorted by label. */
    suspend fun apps(): List<TvApp> {
        val thirdParty = TvAppList.parsePackages(run(AdbWhitelist.LIST_THIRD_PARTY)).toSet()
        val launchable = TvAppList.parseLeanback(run(AdbWhitelist.QUERY_LEANBACK))
        return TvAppList.build(launchable, thirdParty, cfg()?.extra?.get(TvApps.EXTRA_PENUMBRA_PACKAGE))
    }

    suspend fun nowPlaying(): NowPlaying? = MediaSessions.parse(run(AdbWhitelist.MEDIA_SESSION))

    private suspend fun run(command: String): String {
        if (!AdbWhitelist.allows(command)) throw AdbException(AdbException.Kind.Rejected, "Command not allowed")
        val host = cfg()?.lastKnownIp ?: throw AdbException(AdbException.Kind.Failed, "No TV address yet.")
        return lock.withLock {
            try {
                val s = session?.takeIf { sessionHost == host } ?: run {
                    closeLocked()
                    connector.connect(host).also { session = it; sessionHost = host }
                }
                s.shell(command)
            } catch (e: CancellationException) {
                closeLocked()
                throw e
            } catch (e: AdbException) {
                closeLocked()
                log.log(TAG, "${e.kind}: ${e.message}")
                throw e
            } catch (e: Exception) {
                closeLocked()
                log.log(TAG, "${e.javaClass.simpleName}: ${e.message}")
                throw AdbException(AdbException.Kind.Failed, e.message ?: "No answer from the TV's debugging port")
            }
        }
    }

    suspend fun close() = lock.withLock { closeLocked() }

    private fun closeLocked() {
        runCatching { session?.close() }
        session = null
        sessionHost = null
    }

    companion object {
        const val EXTRA_LINKED = "adbLinked"
        private const val TAG = "tv-adb"

        fun isLinked(cfg: ConfiguredDevice) = cfg.extra[EXTRA_LINKED] == "1"

        const val TURN_ON_HINT = "Turn on USB debugging on the TV (Developer options), then Link again."
        const val ALLOW_HINT = "The TV didn't allow Nook. Link again, then on the TV tick \"Always allow\" and press Allow."

        /** A message for the setup screen. */
        fun friendly(e: Throwable): String = when ((e as? AdbException)?.kind) {
            AdbException.Kind.NotListening -> TURN_ON_HINT
            AdbException.Kind.NotAllowed -> ALLOW_HINT
            else -> e.message ?: TURN_ON_HINT
        }
    }
}

/** Parsing and storage of the TV's app lists. */
object TvAppList {
    const val EXTRA_SHORTCUTS = "shortcuts"

    private val PackageLine = Regex("^package:([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)\\s*$")
    private val Component = Regex("^\\s*([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/(\\S+)\\s*$")

    /** `pm list packages` output: "package:com.foo" lines (a "=path" suffix after -f is ignored). */
    fun parsePackages(output: String): List<String> =
        output.lineSequence().map { it.trim().substringBefore('=') }
            .mapNotNull { PackageLine.find(it)?.groupValues?.get(1) }.distinct().toList()

    /** `cmd package query-activities --brief` output: header lines, then "pkg/.Activity" lines. */
    fun parseLeanback(output: String): List<String> =
        output.lineSequence().mapNotNull { Component.find(it)?.groupValues?.get(1) }.distinct().toList()

    private val hidden = setOf(
        "app.nook", "app.nook.debug", "com.google.android.tvlauncher", "com.google.android.apps.tv.launcherx",
        "com.nbansal.afterglow", "com.android.tv.settings",
    )

    /** Third-party apps first, then the rest, each sorted by label. */
    fun build(launchable: List<String>, thirdParty: Set<String>, learnedPenumbra: String? = null): List<TvApp> =
        launchable.filter { it !in hidden }
            .map { TvApp(it, TvApps.appName(it, learnedPenumbra) ?: it) }
            .sortedWith(compareBy({ it.packageName !in thirdParty }, { it.label.lowercase() }))

    /** The app whose package or label contains [needle] (case-insensitive). */
    fun find(apps: List<TvApp>, needle: String): TvApp? =
        apps.firstOrNull { it.label.contains(needle, true) || it.packageName.contains(needle, true) }

    /** Shortcut storage: "pkg|Label;pkg|Label" in the registry. */
    fun encodeShortcuts(apps: List<TvApp>): String =
        apps.joinToString(";") { "${it.packageName}|${it.label.replace(';', ',').replace('|', ' ')}" }

    fun decodeShortcuts(s: String?): List<TvApp> =
        s.orEmpty().split(';').mapNotNull { part ->
            val pkg = part.substringBefore('|').trim()
            if (!AdbWhitelist.PackageName.matches(pkg)) null else TvApp(pkg, part.substringAfter('|', pkg).trim().ifEmpty { pkg })
        }

    /** Default shortcuts: Penumbra Plus, YouTube, Spotify, whichever are installed. */
    fun defaultShortcuts(apps: List<TvApp>): List<TvApp> {
        val youtube = apps.firstOrNull { it.packageName == "com.google.android.youtube.tv" } ?: find(apps, "youtube")
        return listOfNotNull(find(apps, "penumbra"), youtube, find(apps, "spotify")).distinct()
    }
}

/** Reads `dumpsys media_session` (Android 12 to 14 formats). */
object MediaSessions {
    private const val STATE_PAUSED = 2
    private const val STATE_PLAYING = 3
    private const val STATE_BUFFERING = 6
    private const val STATE_CONNECTING = 8

    private val PackageRe = Regex("^\\s*package=(\\S+)\\s*$")
    private val StateRe = Regex("PlaybackState\\s*\\{[^}]*?state=(?:[A-Z_]+\\()?(\\d+)")
    private val DescRe = Regex("metadata:.*?description=(.*)$")

    private class Session(val pkg: String, val state: Int, val title: String?) {
        val playing get() = state == STATE_PLAYING || state == STATE_BUFFERING || state == STATE_CONNECTING
        val paused get() = state == STATE_PAUSED
    }

    /** The session to show: the first (topmost) one playing, otherwise the first paused one; null if none. */
    fun parse(output: String): NowPlaying? {
        val all = blocks(output).mapNotNull(::session)
        all.firstOrNull { it.playing }?.let { return NowPlaying(it.pkg, true, it.title) }
        return all.firstOrNull { it.paused }?.let { NowPlaying(it.pkg, false, it.title) }
    }

    /** A session's lines: from its "ownerPid=" line to the next blank or unindented line. */
    private fun blocks(output: String): List<List<String>> {
        val blocks = mutableListOf<MutableList<String>>()
        var current: MutableList<String>? = null
        output.lines().forEachIndexed { i, line ->
            if (line.trim().startsWith("ownerPid=") && i > 0) current = mutableListOf<String>().also { blocks += it }
            val b = current
            if (b != null) {
                if (line.isBlank() || !line[0].isWhitespace()) current = null else b += line
            }
        }
        return blocks
    }

    private fun session(lines: List<String>): Session? {
        val pkg = lines.firstNotNullOfOrNull { PackageRe.find(it)?.groupValues?.get(1) } ?: return null
        if (lines.any { it.trim() == "active=false" }) return null
        val state = lines.firstNotNullOfOrNull { StateRe.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
        val desc = lines.firstNotNullOfOrNull { DescRe.find(it)?.groupValues?.get(1) }
        val title = desc?.substringBefore(", ")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        return Session(pkg, state, title)
    }
}
