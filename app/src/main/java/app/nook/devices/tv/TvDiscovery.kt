package app.nook.devices.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import app.nook.net.LocalNetwork
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** A TV seen on the network. [stableId] survives IP changes (Bluetooth address from the TXT record, else the service name). */
data class TvService(val name: String, val host: String, val port: Int, val stableId: String)

interface TvDiscovery {
    /** Emits the TVs currently advertised, updated until the collector stops. Holds a multicast lock meanwhile. */
    fun scan(): Flow<List<TvService>>

    /** The TV with [stableId], or null if it isn't found within [timeoutMs]. */
    suspend fun find(stableId: String, timeoutMs: Long = 5_000): TvService? =
        withTimeoutOrNull(timeoutMs) { scan().firstOrNull { list -> list.any { it.stableId.equals(stableId, true) } } }
            ?.firstOrNull { it.stableId.equals(stableId, true) }
}

/** mDNS discovery of `_androidtvremote2._tcp` through [NsdManager]. */
class NsdTvDiscovery(context: Context, private val network: LocalNetwork) : TvDiscovery {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    @Suppress("DEPRECATION")
    override fun scan(): Flow<List<TvService>> = callbackFlow {
        val found = LinkedHashMap<String, TvService>()
        val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { close() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceFound(info: NsdServiceInfo) { toResolve.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(found) { found.remove(info.serviceName) }
                trySend(synchronized(found) { found.values.toList() })
            }
        }

        // NsdManager resolves one service at a time, so resolve them in a queue.
        val resolver = launch {
            for (info in toResolve) {
                val resolved = suspendCancellableCoroutine { cont ->
                    nsd.resolveService(
                        info,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = cont.resume(null)
                            override fun onServiceResolved(serviceInfo: NsdServiceInfo) = cont.resume(serviceInfo)
                        },
                    )
                }
                val service = resolved?.toTvService() ?: continue
                synchronized(found) { found[service.name] = service }
                trySend(synchronized(found) { found.values.toList() })
            }
        }

        network.withMulticastLock("nook-tv") {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            try {
                awaitClose()
            } finally {
                resolver.cancel()
                toResolve.close()
                runCatching { nsd.stopServiceDiscovery(listener) }
            }
        }
    }

    private fun NsdServiceInfo.toTvService(): TvService? {
        val address = host?.hostAddress ?: return null
        val bt = attributes["bt"]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
        return TvService(name = serviceName, host = address, port = port, stableId = bt ?: serviceName)
    }

    private companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp"
    }
}
