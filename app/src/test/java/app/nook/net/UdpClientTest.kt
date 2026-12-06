package app.nook.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class UdpClientTest {
    @Test fun collectsReplyFromLoopbackEcho() = runBlocking {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                val p = DatagramPacket(ByteArray(64), 64)
                server.receive(p)
                val reply = "pong".toByteArray()
                server.send(DatagramPacket(reply, reply.size, p.address, p.port))
            }
            val replies = UdpClient().request("ping".toByteArray(), InetAddress.getLoopbackAddress(), server.localPort, timeoutMillis = 2_000)
            assertEquals(listOf("pong"), replies.map { it.text() })
        }
    }

    @Test fun returnsEmptyOnTimeout() = runBlocking {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { silent ->
            val replies = UdpClient().request("x".toByteArray(), InetAddress.getLoopbackAddress(), silent.localPort, timeoutMillis = 200)
            assertTrue(replies.isEmpty())
        }
    }

    @Test fun broadcastAddressFromPrefix() {
        val ip = InetAddress.getByName("192.168.1.37") as java.net.Inet4Address
        assertEquals("192.168.1.255", LocalNetwork.broadcastOf(ip, 24).hostAddress)
        assertEquals("192.168.3.255", LocalNetwork.broadcastOf(InetAddress.getByName("192.168.2.9") as java.net.Inet4Address, 23).hostAddress)
    }
}
