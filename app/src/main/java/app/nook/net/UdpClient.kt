package app.nook.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class UdpReply(val address: InetAddress, val port: Int, val data: ByteArray) {
    fun text(): String = data.toString(Charsets.UTF_8)
}

/** Small request/response UDP helper: send one datagram, collect replies until a timeout. */
class UdpClient(private val broadcastAddress: () -> InetAddress? = { null }) {

    /**
     * Sends [payload] to [target]:[port] and returns replies received within [timeoutMillis]
     * (stops early after [maxReplies]). Returns an empty list when nothing answered.
     */
    suspend fun request(
        payload: ByteArray,
        target: InetAddress,
        port: Int,
        timeoutMillis: Long = 1_000,
        maxReplies: Int = 1,
        broadcast: Boolean = false,
        localPort: Int = 0,
    ): List<UdpReply> = withContext(Dispatchers.IO) {
        DatagramSocket(localPort).use { socket ->
            socket.broadcast = broadcast
            socket.send(DatagramPacket(payload, payload.size, target, port))
            collect(socket, timeoutMillis, maxReplies)
        }
    }

    /** Like [request] but to the Wi-Fi broadcast address (falls back to 255.255.255.255). */
    suspend fun broadcast(
        payload: ByteArray,
        port: Int,
        timeoutMillis: Long = 1_500,
        maxReplies: Int = Int.MAX_VALUE,
        localPort: Int = 0,
    ): List<UdpReply> = request(
        payload,
        broadcastAddress() ?: InetAddress.getByName("255.255.255.255"),
        port,
        timeoutMillis,
        maxReplies,
        broadcast = true,
        localPort = localPort,
    )

    private fun collect(socket: DatagramSocket, timeoutMillis: Long, maxReplies: Int): List<UdpReply> {
        val replies = mutableListOf<UdpReply>()
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        val buffer = ByteArray(8 * 1024)
        while (replies.size < maxReplies) {
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMillis <= 0) break
            socket.soTimeout = remainingMillis.toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                break
            }
            replies += UdpReply(packet.address, packet.port, packet.data.copyOfRange(packet.offset, packet.offset + packet.length))
        }
        return replies
    }
}
