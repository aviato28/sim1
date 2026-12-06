package app.nook.devices.tv

import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.TvKey
import java.io.IOException
import java.math.BigInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TvWireTest {
    @Test fun frameRoundTripSmallAndLarge() {
        for (size in listOf(0, 1, 127, 128, 300, 20_000)) {
            val payload = ByteArray(size) { (it * 7).toByte() }
            val frames = FrameDecoder().feed(Framing.encode(payload))
            assertEquals(1, frames.size)
            assertArrayEquals(payload, frames[0])
        }
    }

    @Test fun varintPrefixBytes() {
        assertArrayEquals(byteArrayOf(2, 9, 8), Framing.encode(byteArrayOf(9, 8)))
        val prefix = Framing.encode(ByteArray(300)).copyOfRange(0, 2)
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), prefix)
    }

    @Test fun decoderHandlesSplitAndCoalescedChunks() {
        val a = ByteArray(200) { 1 }
        val b = byteArrayOf(5, 6, 7)
        val wire = Framing.encode(a) + Framing.encode(b)
        val decoder = FrameDecoder()
        val frames = mutableListOf<ByteArray>()
        // One byte at a time: splits inside the two-byte varint as well.
        for (byte in wire) frames += decoder.feed(byteArrayOf(byte))
        assertEquals(2, frames.size)
        assertArrayEquals(a, frames[0])
        assertArrayEquals(b, frames[1])
        assertEquals(2, FrameDecoder().feed(wire).size)
    }

    @Test fun decoderRejectsCorruptLength() {
        assertThrows(IOException::class.java) { FrameDecoder().feed(ByteArray(6) { 0xFF.toByte() }) }
    }

    // Public test keys only; the expected hash was computed with the androidtvremote2 reference code.
    private val clientN = BigInteger("b27d9c9791ef83de2bddc0315e4c117a5330951b86264c6c5a8a46118a8726b691f79057e2d694a8e95779aa8dbf78df5ff153860f727db69f1ed5df662737d006470cb766a5b80ca1cb2c59b6d1b5bd987695933312709790ac3538926613cb43dfc30a9c11fc76e3ce1dc3dfd52eb437d83da4e0732a22c721e7c71f42a85e6ed36c42ac573076b66b380c8ae6e9e78f8ab8916643374fcfd647295e73041c50739ec6670ab93624c098c4a9fa781e341a7a292a68d47a8ba96b1768a6ad6dda9680a1f611859ce2157fb40b95c65c63e49c41ebf95e6a1e8d966535204bf89da98d8382d688fb37e67fde5abf31243c426ee1ca380b820c9a0293a6e7fe03", 16)
    private val serverN = BigInteger("b470acc45d3d6056ce4f4858545e4a498b1fdcacfd7ee8ba96f77e7c5a04f8268ef3f1e987984723bd32bf9ab242e3f0d6dfa5d4084b8ee02cce53670783562b0e711e9959d2bdf88aeba95f3a0eb44e3936984c2fc11dff2dafd873126b432b3924a0b5b2735ee1230da7815c44344b4cfb212c0253bf19c4cb205c7703bbb583c912cd9c091ec32b91d7beebaacaeba5e7079db979e83f4cdcf1bc30aa445470639d25a70058ef449d4f3c8d5bd9a53ee3332911767e3fd54fd4b17a46dcaf079fc80dc5f23a15942d8715b7d25c1dcdc3dc103dbce6b3737f8f08f4a97db13fa1f555f08204924af6617f5af47160f33cd399929499c7b62c69505f4090dd", 16)
    private val e = BigInteger.valueOf(65537)

    @Test fun secretMatchesReference() {
        val secret = PairingSecret.compute(clientN, e, serverN, e, "73A1B2")
        assertEquals("736136526f1044d9687d5363db89134fdc20c7ff03dc4ade1c0820d99f48bc09", secret.joinToString("") { "%02x".format(it) })
        // Lower case code is the same code.
        assertArrayEquals(secret, PairingSecret.compute(clientN, e, serverN, e, " 73a1b2 "))
    }

    @Test fun wrongCodeIsRejected() {
        assertThrows(FriendlyDeviceException::class.java) { PairingSecret.compute(clientN, e, serverN, e, "00A1B2") }
        assertThrows(FriendlyDeviceException::class.java) { PairingSecret.compute(clientN, e, serverN, e, "73A1B") }
        assertThrows(FriendlyDeviceException::class.java) { PairingSecret.compute(clientN, e, serverN, e, "73A1BZ") }
    }

    @Test fun unsignedBytesDropsSignByte() {
        assertEquals(256, PairingSecret.unsignedBytes(BigInteger.ONE.shiftLeft(2047)).size)
        assertArrayEquals(byteArrayOf(0x01, 0x00, 0x01), PairingSecret.unsignedBytes(BigInteger.valueOf(65537)))
    }

    @Test fun everyKeyHasAnAndroidKeycode() {
        val expected = mapOf(
            TvKey.POWER to 26, TvKey.UP to 19, TvKey.DOWN to 20, TvKey.LEFT to 21, TvKey.RIGHT to 22,
            TvKey.OK to 23, TvKey.BACK to 4, TvKey.HOME to 3, TvKey.MENU to 82, TvKey.PLAY_PAUSE to 85,
            TvKey.VOLUME_UP to 24, TvKey.VOLUME_DOWN to 25, TvKey.MUTE to 164,
        )
        assertEquals(TvKey.entries.toSet(), expected.keys)
        expected.forEach { (key, code) -> assertEquals(key.name, code, TvKeyCodes.of(key)) }
    }

    @Test fun appNames() {
        assertEquals("YouTube", TvApps.appName("com.google.android.youtube.tv"))
        assertEquals("Spotify", TvApps.appName("com.spotify.tv.android"))
        assertEquals("Netflix", TvApps.appName("com.netflix.ninja"))
        assertEquals("Prime Video", TvApps.appName("com.amazon.amazonvideo.livingroom"))
        assertEquals("Penumbra Plus", TvApps.appName("com.example.mystery", learnedPenumbra = "com.example.mystery"))
        assertEquals("Mystery", TvApps.appName("com.example.mystery"))
        assertEquals("Some Player", TvApps.appName("com.vendor.some_player.tv"))
        assertEquals("Fancy App", TvApps.appName("com.vendor.fancyApp"))
        assertNull(TvApps.appName(null))
        assertNull(TvApps.appName(""))
    }

    @Test fun launchLinks() {
        assertEquals("https://www.youtube.com", TvApps.launchLink(TvApps.YOUTUBE, null))
        assertEquals("spotify://", TvApps.launchLink(TvApps.SPOTIFY, null))
        assertEquals("market://launch?id=com.x.y", TvApps.launchLink("com.x.y", null))
        assertEquals("market://launch?id=com.pp", TvApps.launchLink(TvApps.PENUMBRA, "com.pp"))
        assertThrows(FriendlyDeviceException::class.java) { TvApps.launchLink(TvApps.PENUMBRA, null) }
        assertTrue(TvApps.PENUMBRA_NAME.isNotEmpty())
    }
}
