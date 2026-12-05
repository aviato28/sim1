package app.nook.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class AesGcmCipherTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmCipher { key }

    @Test
    fun roundTrips() {
        assertEquals("pässword ✓", cipher.decrypt(cipher.encrypt("pässword ✓")))
    }

    @Test
    fun usesFreshIvEachTime() {
        assertNotEquals(cipher.encrypt("same"), cipher.encrypt("same"))
    }

    @Test
    fun detectsTampering() {
        val raw = Base64.getDecoder().decode(cipher.encrypt("secret"))
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) {
            cipher.decrypt(Base64.getEncoder().encodeToString(raw))
        }
    }
}
