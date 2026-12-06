package app.nook.devices.tapo

import app.nook.devices.BEDROOM
import app.nook.devices.driver.Brand
import app.nook.devices.driver.DriverEnv
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.log.DebugLog
import app.nook.net.LocalNetwork
import app.nook.store.BrandSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** A plug found on the network and confirmed with a full login. */
data class FoundPlug(
    val ip: String,
    val mac: String,
    val deviceId: String,
    val model: String,
    val nickname: String,
)

/**
 * Everything about Tapo accounts and finding plugs, shared by the driver and the setup screen:
 * credentials in [BrandSecrets], a bounded /24 scan, and the registry.
 */
class TapoService(
    val registry: DeviceRegistry,
    private val secrets: BrandSecrets,
    private val setupStatus: SetupStatus,
    val log: DebugLog,
    val linkFactory: TapoLinkFactory,
    /** IPs to scan (the phone's /24 without itself); empty when not on Wi-Fi. */
    private val hosts: () -> List<String>,
    /** True when [ip] answers a KLAP handshake1 with 48 bytes. */
    private val probe: suspend (String) -> Boolean,
    private val concurrency: Int = SCAN_CONCURRENCY,
) {
    suspend fun credentials(): TapoCredentials? {
        val user = secrets.get(Brand.TAPO, KEY_USER)?.takeIf { it.isNotBlank() } ?: return null
        val pass = secrets.get(Brand.TAPO, KEY_PASS) ?: return null
        return TapoCredentials(user, pass)
    }

    suspend fun saveCredentials(username: String, password: String) {
        secrets.put(Brand.TAPO, KEY_USER, username.trim())
        secrets.put(Brand.TAPO, KEY_PASS, password)
    }

    /** Forgets the login and the plugs that depended on it. */
    suspend fun signOut() {
        secrets.clearAll(Brand.TAPO)
        registry.all().filter { it.brand == Brand.TAPO }.forEach { registry.remove(it.id) }
        setupStatus.set(Brand.TAPO, SetupStatus.NOT_SET_UP)
    }

    /** Re-reads secrets and registry and publishes the one-line status for Settings. */
    suspend fun updateStatus() {
        val count = registry.all().count { it.brand == Brand.TAPO }
        setupStatus.set(Brand.TAPO, statusText(credentials() != null, count))
    }

    /**
     * Scans the /24 for plugs. Throws [TapoAuthException] when KLAP devices answered but none
     * accepted the login; returns an empty list when nothing plug-like was found.
     */
    suspend fun discover(creds: TapoCredentials): List<FoundPlug> {
        val candidates = hosts()
        if (candidates.isEmpty()) throw FriendlyDeviceException("Connect to your home Wi-Fi first.")
        val gate = Semaphore(concurrency)
        val outcomes = coroutineScope {
            candidates.map { ip ->
                async {
                    gate.withPermit {
                        if (!probe(ip)) return@withPermit Outcome.Silent
                        identify(ip, creds)
                    }
                }
            }.awaitAll()
        }
        val plugs = outcomes.filterIsInstance<Outcome.Plug>().map { it.found }
        val authFailed = outcomes.count { it is Outcome.AuthFailed }
        log.log(TAG, "Scan: ${candidates.size} hosts, ${plugs.size} plugs, $authFailed login failures")
        if (plugs.isEmpty() && authFailed > 0) throw TapoAuthException(KlapLink.AUTH_MESSAGE)
        return plugs
    }

    private suspend fun identify(ip: String, creds: TapoCredentials): Outcome {
        val link = linkFactory.create(ip, creds)
        return try {
            val info = TapoApi(link).info()
            if (info.mac.isBlank() || !TapoMath.isSupportedPlug(info.model)) Outcome.Other
            else Outcome.Plug(FoundPlug(ip, TapoMath.prettyMac(info.mac), info.deviceId, info.model, info.nickname))
        } catch (e: TapoAuthException) {
            Outcome.AuthFailed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.Other
        } finally {
            link.close()
        }
    }

    private sealed interface Outcome {
        data object Silent : Outcome
        data object Other : Outcome
        data object AuthFailed : Outcome
        data class Plug(val found: FoundPlug) : Outcome
    }

    /** Adds [found] to the registry (or refreshes its address if known) and returns the entry. */
    suspend fun add(found: FoundPlug, name: String): ConfiguredDevice {
        val existing = registry.findByHardwareId(found.mac, Brand.TAPO)
        val device = (existing ?: ConfiguredDevice(
            id = deviceIdFor(found.mac),
            brand = Brand.TAPO,
            name = name.trim().ifEmpty { DEFAULT_NAME },
            roomId = BEDROOM,
            hardwareId = found.mac,
        )).copy(
            name = name.trim().ifEmpty { existing?.name ?: DEFAULT_NAME },
            lastKnownIp = found.ip,
            extra = (existing?.extra ?: emptyMap()) + mapOf("model" to found.model),
        )
        registry.upsert(device)
        log.log(TAG, "Added plug ${TapoMath.tail(found.mac)} as \"${device.name}\"")
        updateStatus()
        return device
    }

    companion object {
        const val TAG = "Tapo"
        const val KEY_USER = "username" // stored as tapo.username
        const val KEY_PASS = "password" // stored as tapo.password
        const val DEFAULT_NAME = "Geyser"
        const val SCAN_CONCURRENCY = 32

        fun deviceIdFor(mac: String) = "tapo-" + TapoMath.normalizeMac(mac).lowercase()

        fun statusText(signedIn: Boolean, plugCount: Int): String = when {
            plugCount == 1 -> "1 plug"
            plugCount > 1 -> "$plugCount plugs"
            signedIn -> "Signed in, no plugs yet"
            else -> SetupStatus.NOT_SET_UP
        }

        /** Hosts of the /24 containing [ownAddress] ("a.b.c.d"), excluding the phone itself. */
        fun subnetHosts(ownAddress: String): List<String> {
            val parts = ownAddress.split('.')
            if (parts.size != 4) return emptyList()
            val prefix = parts.take(3).joinToString(".")
            return (1..254).map { "$prefix.$it" }.filter { it != ownAddress }
        }

        fun create(
            registry: DeviceRegistry,
            secrets: BrandSecrets,
            setupStatus: SetupStatus,
            log: DebugLog,
            http: OkHttpClient,
            network: LocalNetwork,
        ): TapoService = TapoService(
            registry, secrets, setupStatus, log, KlapLinkFactory(http),
            hosts = { network.currentWifi()?.let { subnetHosts(it.address.hostAddress.orEmpty()) }.orEmpty() },
            probe = KlapProbe(http)::isKlap,
        )

        fun create(env: DriverEnv) = create(env.registry, env.secrets, env.setupStatus, env.log, env.http, env.network)
    }
}

/** Cheap "is this a KLAP plug?" check: handshake1 with a random seed answers 48 bytes. */
class KlapProbe(http: OkHttpClient) {
    private val client = http.newBuilder()
        .connectTimeout(700, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(2500, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .build()
    private val random = SecureRandom()

    suspend fun isKlap(ip: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = HttpUrl.Builder().scheme("http").host(ip).port(80).addPathSegments("app/handshake1").build()
            val body = ByteArray(16).also(random::nextBytes).toRequestBody("application/octet-stream".toMediaType())
            client.newCall(Request.Builder().url(url).post(body).build()).execute().use { resp ->
                resp.code == 200 && resp.body.bytes().size == 48
            }
        } catch (e: Exception) {
            false
        }
    }
}
