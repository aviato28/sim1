package app.nook.devices.tv

import app.nook.devices.driver.Brand
import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.driver.SetupStatus
import app.nook.devices.registry.ConfiguredDevice
import app.nook.devices.registry.DeviceRegistry
import app.nook.devices.tv.proto.Configuration
import app.nook.devices.tv.proto.Options
import app.nook.devices.tv.proto.OuterMessage
import app.nook.devices.tv.proto.PairingRequest
import app.nook.devices.tv.proto.Secret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/**
 * One run of the pairing protocol over [channel] (blocking I/O; call from an IO dispatcher).
 * [start] makes the TV show its code; [finish] proves we know it.
 */
class PairingSession(
    private val channel: FrameChannel,
    private val clientCert: X509Certificate,
    private val serverCert: X509Certificate,
    private val clientName: String = "Nook",
) {
    fun start() {
        send(OuterMessage.newBuilder().setPairingRequest(PairingRequest.newBuilder().setServiceName("atvremote").setClientName(clientName)))
        while (true) {
            val msg = receive()
            when {
                msg.hasPairingRequestAck() -> send(
                    OuterMessage.newBuilder().setOptions(
                        Options.newBuilder()
                            .setPreferredRole(Options.RoleType.ROLE_TYPE_INPUT)
                            .addInputEncodings(hexEncoding()),
                    ),
                )
                msg.hasOptions() -> send(
                    OuterMessage.newBuilder().setConfiguration(
                        Configuration.newBuilder().setClientRole(Options.RoleType.ROLE_TYPE_INPUT).setEncoding(hexEncoding()),
                    ),
                )
                msg.hasConfigurationAck() -> return
                else -> throw IOException("Unexpected pairing message")
            }
        }
    }

    /** @throws FriendlyDeviceException if the code is wrong. */
    fun finish(code: String) {
        val client = clientCert.publicKey as RSAPublicKey
        val server = serverCert.publicKey as RSAPublicKey
        val secret = PairingSecret.compute(client.modulus, client.publicExponent, server.modulus, server.publicExponent, code)
        send(OuterMessage.newBuilder().setSecret(Secret.newBuilder().setSecret(com.google.protobuf.ByteString.copyFrom(secret))))
        val reply = receive()
        if (!reply.hasSecretAck()) throw FriendlyDeviceException("Pairing didn't complete. Try again.")
    }

    private fun hexEncoding() = Options.Encoding.newBuilder()
        .setType(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL)
        .setSymbolLength(6)

    private fun send(builder: OuterMessage.Builder) {
        builder.protocolVersion = 2
        builder.status = OuterMessage.Status.STATUS_OK
        channel.send(builder.build().toByteArray())
    }

    private fun receive(): OuterMessage {
        val msg = OuterMessage.parseFrom(channel.receive())
        if (msg.status != OuterMessage.Status.STATUS_OK) {
            throw FriendlyDeviceException(
                if (msg.status == OuterMessage.Status.STATUS_BAD_SECRET) "That code was wrong. Check the TV and try again." else "The TV refused to pair.",
            )
        }
        return msg
    }
}

/** A pairing in progress: the TV is showing a code. */
class PendingPairing internal constructor(
    private val socket: SSLSocket,
    private val session: PairingSession,
    val host: String,
    val serverCert: X509Certificate,
) {
    /** Completes pairing with the code from the TV; returns the fingerprint to pin. */
    suspend fun finish(code: String): String = withContext(Dispatchers.IO) {
        try {
            socket.soTimeout = 10_000
            session.finish(code)
        } catch (e: IOException) {
            throw FriendlyDeviceException("Lost the connection to the TV while pairing.")
        } finally {
            runCatching { socket.close() }
        }
        fingerprint(serverCert)
    }

    fun cancel() {
        runCatching { socket.close() }
    }
}

/** Setup-screen logic: find TVs, pair, remember or forget the TV. */
class TvSetup(
    private val identityStore: TvIdentityStore,
    private val registry: DeviceRegistry,
    private val setupStatus: SetupStatus,
    val discovery: TvDiscovery,
) {
    suspend fun configured(): ConfiguredDevice? = registry.all().firstOrNull { it.brand == Brand.GOOGLE_TV }

    /** Connects to the TV's pairing port; the TV then shows a 6-character code. */
    suspend fun begin(service: TvService): PendingPairing = withContext(Dispatchers.IO) {
        val identity = identityStore.get()
        var serverCert: X509Certificate? = null
        val socket = try {
            TvTls.connect(service.host, TvTls.PAIRING_PORT, identity) { serverCert = it }
        } catch (e: IOException) {
            throw FriendlyDeviceException("Couldn't reach the TV to pair. Check it is on and on the same Wi-Fi.")
        }
        val cert = serverCert ?: run { socket.close(); throw FriendlyDeviceException("The TV didn't identify itself.") }
        val channel = StreamFrameChannel(socket.inputStream, socket.outputStream) { runCatching { socket.close() } }
        val session = PairingSession(channel, identity.certificate, cert)
        try {
            socket.soTimeout = 10_000
            session.start()
            socket.soTimeout = 0
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw FriendlyDeviceException("The TV didn't start pairing. Try again.")
        } catch (e: FriendlyDeviceException) {
            runCatching { socket.close() }
            throw e
        }
        PendingPairing(socket, session, service.host, cert)
    }

    /** Finishes [pending] with [code] and remembers the TV. */
    suspend fun finish(pending: PendingPairing, service: TvService, code: String) {
        val pin = pending.finish(code)
        val extra = registry.all().firstOrNull { it.id == TV_ID }?.extra.orEmpty() + (TvDriver.EXTRA_PIN to pin)
        registry.upsert(
            ConfiguredDevice(
                id = TV_ID,
                brand = Brand.GOOGLE_TV,
                name = DEFAULT_NAME,
                hardwareId = service.stableId,
                lastKnownIp = service.host,
                extra = extra,
            ),
        )
        setupStatus.set(Brand.GOOGLE_TV, PAIRED)
    }

    /** Forgets the TV and its certificate pin. */
    suspend fun forget() {
        registry.remove(TV_ID)
        setupStatus.set(Brand.GOOGLE_TV, SetupStatus.NOT_SET_UP)
    }

    companion object {
        const val TV_ID = "tv"
        const val DEFAULT_NAME = "TV"
        const val PAIRED = "Paired"
    }
}
