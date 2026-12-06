package app.nook.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.net.Inet4Address
import java.net.InetAddress

/** The phone's Wi-Fi IPv4 settings. */
data class WifiInfo(val address: Inet4Address, val prefixLength: Int, val broadcast: InetAddress)

/** Wi-Fi awareness for local-device drivers: where am I, am I on Wi-Fi, multicast access. */
class LocalNetwork(context: Context) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    /** Current Wi-Fi IPv4 address, prefix length and broadcast address, or null when not on Wi-Fi. */
    fun currentWifi(): WifiInfo? =
        connectivity.allNetworks.asSequence()
            .filter { isWifi(connectivity.getNetworkCapabilities(it)) }
            .mapNotNull { connectivity.getLinkProperties(it)?.toWifiInfo() }
            .firstOrNull()

    fun isOnWifiNow(): Boolean = connectivity.allNetworks.any { isWifi(connectivity.getNetworkCapabilities(it)) }

    /**
     * True while any Wi-Fi network is connected. "Home" Wi-Fi is not distinguished yet; any Wi-Fi
     * counts (a later step can match the SSID/gateway).
     */
    val isOnHomeWifi: Flow<Boolean> = callbackFlow {
        val wifiNetworks = mutableSetOf<Network>()
        fun publish() { trySend(synchronized(wifiNetworks) { wifiNetworks.isNotEmpty() }) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(wifiNetworks) { wifiNetworks += network }
                publish()
            }

            override fun onLost(network: Network) {
                synchronized(wifiNetworks) { wifiNetworks -= network }
                publish()
            }
        }
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, callback)
        publish()
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    /** Holds a Wi-Fi multicast lock (needed to receive mDNS/SSDP replies) while [block] runs. */
    suspend fun <T> withMulticastLock(tag: String = "nook", block: suspend () -> T): T {
        val lock = wifi.createMulticastLock(tag).apply { setReferenceCounted(false) }
        lock.acquire()
        try {
            return block()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    /** UDP helper bound to the current Wi-Fi broadcast address. */
    val udp: UdpClient = UdpClient(broadcastAddress = { currentWifi()?.broadcast })

    private fun isWifi(caps: NetworkCapabilities?) = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

    private fun LinkProperties.toWifiInfo(): WifiInfo? {
        val link = linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val ip = link.address as Inet4Address
        return WifiInfo(ip, link.prefixLength, broadcastOf(ip, link.prefixLength))
    }

    companion object {
        /** Broadcast address of the subnet containing [ip]/[prefixLength]. */
        fun broadcastOf(ip: Inet4Address, prefixLength: Int): InetAddress {
            val bytes = ip.address
            val mask = if (prefixLength <= 0) 0 else (-1 shl (32 - prefixLength.coerceAtMost(32)))
            val addr = bytes.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
            val bcast = addr or mask.inv()
            return InetAddress.getByAddress(ByteArray(4) { i -> (bcast ushr (24 - 8 * i)).toByte() })
        }
    }
}
