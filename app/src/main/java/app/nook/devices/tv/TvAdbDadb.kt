package app.nook.devices.tv

import android.content.Context
import app.nook.devices.driver.Brand
import app.nook.store.BrandSecrets
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Nook's own ADB RSA key, kept as text in [BrandSecrets] (tv.adbkey / tv.adbpub, encrypted at rest). */
class AdbKeyStore(private val secrets: BrandSecrets, private val workDir: File) {
    /**
     * The key pair, created on first use. dadb only reads keys from files, so they are written to [workDir]
     * (app-private, not backed up) just long enough to be read, then deleted.
     */
    suspend fun keyPair(): AdbKeyPair = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        val priv = File(workDir, "k")
        val pub = File(workDir, "k.pub")
        try {
            var privText = secrets.get(Brand.GOOGLE_TV, PRIVATE)
            var pubText = secrets.get(Brand.GOOGLE_TV, PUBLIC)
            if (privText.isNullOrBlank() || pubText.isNullOrBlank()) {
                priv.delete()
                pub.delete()
                AdbKeyPair.generate(priv, pub)
                privText = priv.readText()
                pubText = pub.readText()
                secrets.put(Brand.GOOGLE_TV, PRIVATE, privText)
                secrets.put(Brand.GOOGLE_TV, PUBLIC, pubText)
            } else {
                priv.writeText(privText)
                pub.writeText(pubText)
            }
            AdbKeyPair.read(priv, pub)
        } finally {
            priv.delete()
            pub.delete()
        }
    }

    companion object {
        const val PRIVATE = "adbkey"
        const val PUBLIC = "adbpub"
    }
}

/** adb over Wi-Fi to the TV's port 5555 with dadb. */
class DadbConnector(private val keys: AdbKeyStore) : AdbConnector {
    override suspend fun connect(host: String): AdbSession = withContext(Dispatchers.IO) {
        if (!listening(host)) throw AdbException(AdbException.Kind.NotListening, "Nothing listens on the TV's debugging port")
        val keyPair = keys.keyPair()
        // The socket timeout also covers the wait while the TV shows "Allow USB debugging?".
        val dadb = try {
            Dadb.create(host, PORT, keyPair, CONNECT_TIMEOUT_MS, ALLOW_WAIT_MS)
        } catch (e: Exception) {
            throw AdbException(AdbException.Kind.NotAllowed, e.message ?: "The TV didn't allow Nook")
        }
        object : AdbSession {
            private var authenticated = false

            override suspend fun shell(command: String): String = withContext(Dispatchers.IO) {
                try {
                    dadb.shell(command).allOutput.also { authenticated = true }
                } catch (e: Exception) {
                    // The first command is where the TV asks "Allow USB debugging?"; failing there means not allowed.
                    val kind = if (authenticated) AdbException.Kind.Failed else AdbException.Kind.NotAllowed
                    throw AdbException(kind, e.message ?: "The TV didn't answer")
                }
            }

            override fun close() {
                runCatching { dadb.close() }
            }
        }
    }

    private fun listening(host: String): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, PORT), CONNECT_TIMEOUT_MS) }
        true
    } catch (_: Exception) {
        false
    }

    companion object {
        const val PORT = 5555
        const val CONNECT_TIMEOUT_MS = 5_000
        const val ALLOW_WAIT_MS = 30_000

        fun create(context: Context, secrets: BrandSecrets) =
            DadbConnector(AdbKeyStore(secrets, File(context.applicationContext.noBackupFilesDir, "adb")))
    }
}
