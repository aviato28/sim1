package app.nook.devices.wiz

import app.nook.devices.driver.FriendlyDeviceException
import app.nook.net.LocalNetwork
import app.nook.net.UdpClient
import kotlinx.coroutines.delay
import java.net.InetAddress

/** One UDP datagram received from a bulb. */
data class WizPacket(val ip: String, val text: String)

/** The only thing the WiZ code needs from the network; fakeable in tests. */
interface WizTransport {
    /** Sends [payload] to [ip] and returns the first reply, or null when nothing answered in time. */
    suspend fun request(ip: String, payload: String, timeoutMillis: Long): String?

    /** Broadcasts [payload] on the Wi-Fi and collects every reply for [timeoutMillis]. */
    suspend fun broadcast(payload: String, timeoutMillis: Long): List<WizPacket>

    /** The phone's Wi-Fi IPv4 address, or null when it isn't on Wi-Fi. */
    fun phoneIp(): String?
}

class UdpWizTransport(private val udp: UdpClient, private val network: LocalNetwork) : WizTransport {
    override suspend fun request(ip: String, payload: String, timeoutMillis: Long): String? =
        udp.request(payload.toByteArray(), InetAddress.getByName(ip), WizProtocol.PORT, timeoutMillis)
            .firstOrNull()?.text()

    override suspend fun broadcast(payload: String, timeoutMillis: Long): List<WizPacket> =
        network.withMulticastLock("nook-wiz") {
            udp.broadcast(payload.toByteArray(), WizProtocol.PORT, timeoutMillis)
                .map { WizPacket(it.address.hostAddress.orEmpty(), it.text()) }
        }

    override fun phoneIp(): String? = network.currentWifi()?.address?.hostAddress
}

class WizTimeoutException : Exception("No reply from bulb")

/** A bulb that answered discovery. */
data class FoundBulb(val mac: String, val ip: String)

/** Request/response with retries (UDP is lossy) and broadcast discovery. */
class WizClient(
    private val transport: WizTransport,
    private val attempts: Int = 3,
    private val attemptTimeoutMillis: Long = 700,
    private val backoffMillis: Long = 100,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    fun onWifi(): Boolean = transport.phoneIp() != null

    /** The last request the bulb refused and its reply, for the debug log. */
    @Volatile var lastRefusal: String? = null

    suspend fun getPilot(ip: String): Result<WizPilot> {
        val text = send(ip, WizProtocol.getPilot()) ?: return Result.failure(WizTimeoutException())
        val pilot = WizProtocol.parsePilot(text)?.takeIf { WizProtocol.parseReply(text)?.ok == true }
        if (pilot == null) {
            lastRefusal = "sent ${WizProtocol.getPilot()} got ${redact(text).take(300)}"
            return Result.failure(FriendlyDeviceException("The bulb sent an unexpected reply"))
        }
        return Result.success(pilot)
    }

    suspend fun setPilot(ip: String, params: Map<String, Any>): Result<Unit> {
        val text = send(ip, WizProtocol.setPilot(params)) ?: return Result.failure(WizTimeoutException())
        val reply = WizProtocol.parseReply(text)
            ?: return Result.failure(FriendlyDeviceException("The bulb sent an unexpected reply"))
        if (reply.ok) return Result.success(Unit)
        // Keep the exact exchange for the debug log (no IPs or MACs in either message).
        lastRefusal = "sent ${WizProtocol.setPilot(params)} got ${redact(text).take(300)}"
        return Result.failure(FriendlyDeviceException("The bulb refused that: ${reply.error}"))
    }

    private suspend fun send(ip: String, payload: String): String? {
        repeat(attempts) { i ->
            transport.request(ip, payload, attemptTimeoutMillis)?.let { return it }
            if (i < attempts - 1) pause(backoffMillis * (i + 1))
        }
        return null
    }

    /**
     * Finds bulbs on the Wi-Fi. Throws [FriendlyDeviceException] when the phone isn't on Wi-Fi.
     * Result is de-duplicated by MAC.
     */
    suspend fun discover(timeoutMillis: Long = 2_000): List<FoundBulb> {
        val phone = transport.phoneIp() ?: throw FriendlyDeviceException("Connect to your home Wi-Fi to find the bulb")
        var found = collect(transport.broadcast(WizProtocol.registration(phone), timeoutMillis))
        if (found.isEmpty()) found = collect(transport.broadcast(WizProtocol.getPilot(), timeoutMillis))
        return found
    }

    companion object {
        /** Hides MACs and IPs in a raw reply before it goes to the debug log. */
        fun redact(text: String): String = text
            .replace(Regex("\"(mac|phoneMac)\"\\s*:\\s*\"[0-9a-fA-F:]*([0-9a-fA-F]{4})\""), "\"$1\":\"…$2\"")
            .replace(Regex("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.(\\d{1,3})\\b"), "x.x.x.$1")

        /** Parses discovery replies into bulbs, one per MAC. */
        fun collect(packets: List<WizPacket>): List<FoundBulb> =
            packets.mapNotNull { p ->
                val mac = WizProtocol.parsePilot(p.text)?.mac ?: return@mapNotNull null
                FoundBulb(mac, p.ip)
            }.distinctBy { it.mac }
    }
}
