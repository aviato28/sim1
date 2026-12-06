package app.nook.devices.tv

import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.TvKey
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest

/** Protobuf messages on the TV sockets are prefixed with their length as a varint. */
object Framing {
    fun encode(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 5)
        var n = payload.size
        while (n and 0x7F.inv() != 0) {
            out.write((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        out.write(n)
        out.write(payload)
        return out.toByteArray()
    }
}

/** Reassembles length-prefixed frames from arbitrary chunks (split anywhere, even inside the varint). */
class FrameDecoder {
    private var buffer = ByteArray(0)

    /** Adds [length] bytes and returns every frame that is now complete. Throws on a corrupt length. */
    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): List<ByteArray> {
        buffer += bytes.copyOfRange(offset, offset + length)
        val frames = mutableListOf<ByteArray>()
        while (true) {
            var pos = 0
            var size = 0
            var shift = 0
            var complete = false
            while (pos < buffer.size && pos < MAX_VARINT_BYTES) {
                val b = buffer[pos++].toInt() and 0xFF
                size = size or ((b and 0x7F) shl shift)
                shift += 7
                if (b and 0x80 == 0) {
                    complete = true
                    break
                }
            }
            if (!complete) {
                if (pos >= MAX_VARINT_BYTES) throw IOException("Corrupt frame length")
                return frames
            }
            if (size < 0 || size > MAX_FRAME) throw IOException("Frame too large")
            if (buffer.size < pos + size) return frames
            frames += buffer.copyOfRange(pos, pos + size)
            buffer = buffer.copyOfRange(pos + size, buffer.size)
        }
    }

    private companion object {
        const val MAX_VARINT_BYTES = 5
        const val MAX_FRAME = 1 shl 20
    }
}

/** Pairing code check: the TV shows 6 hex digits; the first byte is a checksum of the rest plus both public keys. */
object PairingSecret {
    /** Minimal big-endian bytes of a positive number (no sign byte), as the TV computes them. */
    fun unsignedBytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
    }

    /**
     * @return the secret to send to the TV.
     * @throws FriendlyDeviceException if [code] is not 6 hex digits or its checksum byte doesn't match.
     */
    fun compute(
        clientModulus: BigInteger,
        clientExponent: BigInteger,
        serverModulus: BigInteger,
        serverExponent: BigInteger,
        code: String,
    ): ByteArray {
        val clean = code.trim()
        val bad = FriendlyDeviceException("That code doesn't look right. Check the TV and try again.")
        if (clean.length != 6 || !clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw bad
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(unsignedBytes(clientModulus))
        digest.update(unsignedBytes(clientExponent))
        digest.update(unsignedBytes(serverModulus))
        digest.update(unsignedBytes(serverExponent))
        digest.update(clean.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val hash = digest.digest()
        if ((hash[0].toInt() and 0xFF) != clean.substring(0, 2).toInt(16)) throw bad
        return hash
    }
}

/** Android key codes (KeyEvent.KEYCODE_*) used on the remote socket. */
object TvKeyCodes {
    const val HOME = 3
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val VOLUME_UP = 24
    const val VOLUME_DOWN = 25
    const val POWER = 26
    const val MENU = 82
    const val MEDIA_PLAY_PAUSE = 85
    const val VOLUME_MUTE = 164

    fun of(key: TvKey): Int = when (key) {
        TvKey.POWER -> POWER
        TvKey.UP -> DPAD_UP
        TvKey.DOWN -> DPAD_DOWN
        TvKey.LEFT -> DPAD_LEFT
        TvKey.RIGHT -> DPAD_RIGHT
        TvKey.OK -> DPAD_CENTER
        TvKey.BACK -> BACK
        TvKey.HOME -> HOME
        TvKey.MENU -> MENU
        TvKey.PLAY_PAUSE -> MEDIA_PLAY_PAUSE
        TvKey.VOLUME_UP -> VOLUME_UP
        TvKey.VOLUME_DOWN -> VOLUME_DOWN
        TvKey.MUTE -> VOLUME_MUTE
    }
}

/** App shortcuts, launch links and package-to-name mapping. */
object TvApps {
    /** App id for the Penumbra Plus shortcut; its package is learned (see [EXTRA_PENUMBRA_PACKAGE]). */
    const val PENUMBRA = "nook:penumbra"
    const val YOUTUBE = "https://www.youtube.com"
    const val SPOTIFY = "spotify://"

    /** Registry extra holding the package of Penumbra Plus once the user taught it. */
    const val EXTRA_PENUMBRA_PACKAGE = "penumbraPackage"
    const val PENUMBRA_NAME = "Penumbra Plus"

    private val known = mapOf(
        "com.google.android.youtube.tv" to "YouTube",
        "com.google.android.youtube.tvunplugged" to "YouTube TV",
        "com.spotify.tv.android" to "Spotify",
        "com.netflix.ninja" to "Netflix",
        "com.amazon.amazonvideo.livingroom" to "Prime Video",
        "com.disney.disneyplus" to "Disney+",
        "com.apple.atve.androidtv.appletv" to "Apple TV",
        "com.google.android.videos" to "Google TV",
        "com.google.android.tvlauncher" to "Home",
        "com.google.android.apps.tv.launcherx" to "Home",
        "com.android.vending" to "Play Store",
        "com.android.tv.settings" to "Settings",
    )

    private val generic = setOf("tv", "android", "androidtv", "app", "apps", "mobile", "ninja", "google")

    /** Display name for the app with [packageName]; [learnedPenumbra] is the user-taught Penumbra Plus package. */
    fun appName(packageName: String?, learnedPenumbra: String? = null): String? {
        if (packageName.isNullOrBlank()) return null
        if (!learnedPenumbra.isNullOrBlank() && packageName == learnedPenumbra) return PENUMBRA_NAME
        known[packageName]?.let { return it }
        val segments = packageName.split('.').filter { it.isNotBlank() }
        val segment = segments.lastOrNull { it.lowercase() !in generic } ?: segments.lastOrNull() ?: return packageName
        return prettify(segment)
    }

    private fun prettify(segment: String): String =
        segment.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .split('_', '-', ' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }

    /** Launch link for [appId]: a link as is, otherwise a package name opened via the Play Store launch scheme. */
    fun launchLink(appId: String, learnedPenumbra: String?): String = when {
        appId == PENUMBRA -> {
            if (learnedPenumbra.isNullOrBlank()) {
                throw FriendlyDeviceException("Open Penumbra Plus on the TV once, then long-press its shortcut to teach Nook.")
            }
            "market://launch?id=$learnedPenumbra"
        }
        "://" in appId -> appId
        else -> "market://launch?id=$appId"
    }
}
