package app.nook.devices.tapo

import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Expected values were computed with python-kasa's KlapTransportV2 / KlapEncryptionSession. */
class KlapCryptoTest {
    private val local = ByteArray(16) { it.toByte() }
    private val remote = ByteArray(16) { (it + 16).toByte() }
    private val auth = Klap.authHash("user@example.com", "hunter2-Pass")

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun authHashMatchesPythonKasa() {
        assertEquals("2bc86e120de7a38388d517c69a632d3940cfca0dcfbd3686af1b74f4557bba8d", hex(auth))
    }

    @Test fun handshakeHashes() {
        assertEquals("668f1d77320c60c8111027e6a7c3e05ed314adc5e13899289e6270af07e341d9", hex(Klap.handshake1Hash(local, remote, auth)))
        assertEquals("73e15fe37bf099d6291de2a4a60cf5994e04e51650729f8d7dfd7f82c8b9ad13", hex(Klap.handshake2Hash(local, remote, auth)))
    }

    @Test fun fallbackHashesMatchKasaDefaults() {
        assertEquals("49fc4839a2733ffbf464337648f65dc411778d4c03ec82c5e4cccc682163fa64", hex(Klap.authHash("kasa@tp-link.net", "kasaSetup")))
        assertEquals("7d5ae9ac18f5bb37843a4577867dd4348d8dff26c4b261ebff1b74d88adc063b", hex(Klap.authHash("test@tp-link.net", "test")))
        assertEquals("b8628ab91c74f531603f6d5b45e730e54c123a7247b8978272c03f1e13560cea", hex(Klap.authHash("", "")))
    }

    @Test fun matchAuthHashPicksUsersThenFallbacks() {
        val candidates = Klap.candidateAuthHashes("user@example.com", "hunter2-Pass")
        assertArrayEquals(auth, candidates.first())
        val server = Klap.handshake1Hash(local, remote, Klap.authHash("", ""))
        assertArrayEquals(Klap.authHash("", ""), Klap.matchAuthHash(candidates, local, remote, server))
        assertNull(Klap.matchAuthHash(Klap.candidateAuthHashes("a@b.c", "wrong").take(1), local, remote, Klap.handshake1Hash(local, remote, auth)))
    }

    @Test fun mixedCaseEmailAlsoTriesLowercase() {
        val candidates = Klap.candidateAuthHashes("  User@Example.com", "pw")
        assertEquals(true, candidates.any { it.contentEquals(Klap.authHash("user@example.com", "pw")) })
    }

    @Test fun sessionDerivation() {
        val s = KlapSession(local, remote, auth)
        val (key, iv, sig) = s.derived()
        assertEquals("b454ca9d89038d2d5f35b18436c55913", hex(key))
        assertEquals("5b05eaca115b02a9aa7bb726", hex(iv))
        assertEquals("bcb2a37bca39f61650de3a575ffd62dc796122e434ad6793f9354767", hex(sig))
        assertEquals(-1082331360, s.seq)
    }

    @Test fun encryptMatchesPythonAndIncrementsSeq() {
        val s = KlapSession(local, remote, auth)
        val (p1, seq1) = s.encrypt("""{"method":"get_device_info"}""".toByteArray())
        assertEquals(-1082331359, seq1)
        assertEquals(
            "49ef0b941523f1597bbf256f1f8e26425748b17cd7e8b9d698ea8c757ad67f194d5fccdee40943e36db3ee71f390bccd97b547301ff948f25198856011f08a99",
            hex(p1),
        )
        val (p2, seq2) = s.encrypt("""{"method":"set_device_info","params":{"device_on":true}}""".toByteArray())
        assertEquals(-1082331358, seq2)
        assertEquals(
            "c530d318c15425db984e53cb8d6d938334d580a0a7d6cfdbe3b804294922d012dee8ee4f472bc11491fbcbe67fda699c27b028c3e24a28880ef567feb33f579adca65969e80ca5381f706148f87b49afc978262cbeb72d82cd900131b1538736",
            hex(p2),
        )
    }

    @Test fun decryptRoundTripAndSignatureCheck() {
        val s = KlapSession(local, remote, auth)
        val (msg, seq) = s.encrypt("""{"error_code":0}""".toByteArray())
        assertEquals("""{"error_code":0}""", s.decrypt(msg, seq))
        val tampered = msg.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        assertThrows(KlapException::class.java) { s.decrypt(tampered, seq) }
        assertThrows(KlapException::class.java) { s.decrypt(msg, seq + 1) }
        assertThrows(KlapException::class.java) { s.decrypt(ByteArray(10), seq) }
    }

    @Test fun requestJsonShape() {
        val json = buildTapoRequest("get_device_info", null, 1700000000000L, "dXVpZA==")
        assertEquals("""{"method":"get_device_info","request_time_milis":1700000000000,"terminal_uuid":"dXVpZA=="}""", json)
        val withParams = buildTapoRequest("set_device_info", kotlinx.serialization.json.buildJsonObject { put("device_on", true) }, 1L, "x")
        assertEquals("""{"method":"set_device_info","request_time_milis":1,"terminal_uuid":"x","params":{"device_on":true}}""", withParams)
    }

    @Test fun cookieParsing() {
        val headers = listOf("TP_SESSIONID=ABC123;TIMEOUT=86400", "other=1")
        assertEquals("ABC123", KlapLink.parseCookie(headers, "TP_SESSIONID"))
        assertEquals("86400", KlapLink.parseCookie(headers, "TIMEOUT"))
        assertNull(KlapLink.parseCookie(headers, "missing"))
    }
}
