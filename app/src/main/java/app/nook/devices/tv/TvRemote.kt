package app.nook.devices.tv

import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.tv.proto.RemoteAppLinkLaunchRequest
import app.nook.devices.tv.proto.RemoteConfigure
import app.nook.devices.tv.proto.RemoteDeviceInfo
import app.nook.devices.tv.proto.RemoteDirection
import app.nook.devices.tv.proto.RemoteEditInfo
import app.nook.devices.tv.proto.RemoteImeBatchEdit
import app.nook.devices.tv.proto.RemoteImeObject
import app.nook.devices.tv.proto.RemoteKeyInject
import app.nook.devices.tv.proto.RemoteMessage
import app.nook.devices.tv.proto.RemotePingResponse
import app.nook.devices.tv.proto.RemoteSetActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.cert.X509Certificate
import javax.net.ssl.SSLException

/** What the TV last told us. [on] is null until the TV has said (RemoteStart). */
data class TvLiveState(
    val connected: Boolean = false,
    val on: Boolean? = null,
    val appPackage: String? = null,
    val volume: Int? = null,
    val maxVolume: Int? = null,
    val muted: Boolean? = null,
)

/** The TV can't be reached (off, asleep, other network); the message is not for the user. */
class TvUnreachableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The protocol brain of the remote socket, independent of any I/O: feed it every message from the
 * TV with [handle], send whatever it returns, and read the resulting [state].
 */
class RemoteProtocolHandler {
    private val _state = MutableStateFlow(TvLiveState(connected = true))
    val state: StateFlow<TvLiveState> = _state.asStateFlow()

    private var features = FEATURES
    private var imeCounter = 0
    private var imeFieldCounter = 0
    private var hasImeCounter = false
    private var hasImeFieldCounter = false

    /** @return the message to send back, or null. */
    fun handle(msg: RemoteMessage): RemoteMessage? {
        when {
            msg.hasRemoteConfigure() -> {
                features = FEATURES and msg.remoteConfigure.code1
                return RemoteMessage.newBuilder().setRemoteConfigure(
                    RemoteConfigure.newBuilder().setCode1(features).setDeviceInfo(
                        RemoteDeviceInfo.newBuilder().setUnknown1(1).setUnknown2("1")
                            .setPackageName("atvremote").setAppVersion("1.0.0"),
                    ),
                ).build()
            }
            msg.hasRemoteSetActive() ->
                return RemoteMessage.newBuilder().setRemoteSetActive(RemoteSetActive.newBuilder().setActive(features)).build()
            msg.hasRemotePingRequest() ->
                return RemoteMessage.newBuilder()
                    .setRemotePingResponse(RemotePingResponse.newBuilder().setVal1(msg.remotePingRequest.val1)).build()
            msg.hasRemoteImeKeyInject() -> {
                val inject = msg.remoteImeKeyInject
                val pkg = inject.appInfo.appPackage
                _state.value = _state.value.copy(appPackage = pkg.ifBlank { null })
                imeCounter = inject.appInfo.counter
                imeFieldCounter = inject.textFieldStatus.counterField
                hasImeCounter = imeCounter != 0
                hasImeFieldCounter = imeFieldCounter != 0
            }
            msg.hasRemoteImeShowRequest() -> {
                if (msg.remoteImeShowRequest.hasRemoteTextFieldStatus()) {
                    imeFieldCounter = msg.remoteImeShowRequest.remoteTextFieldStatus.counterField
                    hasImeFieldCounter = true
                }
            }
            msg.hasRemoteImeBatchEdit() -> {
                if (!hasImeCounter) imeCounter = msg.remoteImeBatchEdit.imeCounter
                if (!hasImeFieldCounter) imeFieldCounter = msg.remoteImeBatchEdit.fieldCounter
            }
            msg.hasRemoteSetVolumeLevel() -> {
                val v = msg.remoteSetVolumeLevel
                _state.value = _state.value.copy(volume = v.volumeLevel, maxVolume = v.volumeMax, muted = v.volumeMuted)
            }
            msg.hasRemoteStart() -> _state.value = _state.value.copy(on = msg.remoteStart.started)
        }
        return null
    }

    fun connectionLost() {
        _state.value = _state.value.copy(connected = false)
    }

    fun key(code: Int): RemoteMessage = RemoteMessage.newBuilder().setRemoteKeyInject(
        RemoteKeyInject.newBuilder().setKeyCode(code).setDirection(RemoteDirection.SHORT),
    ).build()

    fun launch(link: String): RemoteMessage = RemoteMessage.newBuilder().setRemoteAppLinkLaunchRequest(
        RemoteAppLinkLaunchRequest.newBuilder().setAppLink(link),
    ).build()

    /** Inserts [text] at the cursor of the focused text field on the TV. */
    fun text(text: String): RemoteMessage {
        val value = RemoteImeObject.newBuilder().setStart(text.length).setEnd(text.length).setValue(text)
        return RemoteMessage.newBuilder().setRemoteImeBatchEdit(
            RemoteImeBatchEdit.newBuilder().setImeCounter(imeCounter).setFieldCounter(imeFieldCounter)
                .addEditInfo(RemoteEditInfo.newBuilder().setInsert(1).setTextFieldStatus(value)),
        ).build()
    }

    companion object {
        // PING | KEY | IME | POWER | VOLUME | APP_LINK, the features the reference client asks for (no voice).
        const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512
    }
}

/** An open remote connection to the TV. */
interface RemoteConnection : Closeable {
    val state: StateFlow<TvLiveState>
    val isOpen: Boolean
    suspend fun sendKey(code: Int)
    suspend fun launch(link: String)
    suspend fun sendText(text: String)
}

interface RemoteConnector {
    /**
     * Opens the remote socket and waits until the TV is ready.
     * @throws TvUnreachableException if the TV can't be reached.
     * @throws FriendlyDeviceException if the TV doesn't accept Nook (not paired / certificate changed).
     */
    suspend fun connect(host: String, pin: String?): RemoteConnection
}

/** Blocking, framed byte channel to the TV. */
interface FrameChannel : Closeable {
    fun send(payload: ByteArray)

    /** Blocks until the next frame arrives; throws [IOException] when the connection ends. */
    fun receive(): ByteArray
}

class StreamFrameChannel(private val input: InputStream, private val output: OutputStream, private val onClose: () -> Unit = {}) : FrameChannel {
    private val decoder = FrameDecoder()
    private val pending = ArrayDeque<ByteArray>()
    private val chunk = ByteArray(8 * 1024)

    @Synchronized
    override fun send(payload: ByteArray) {
        output.write(Framing.encode(payload))
        output.flush()
    }

    override fun receive(): ByteArray {
        while (pending.isEmpty()) {
            val n = input.read(chunk)
            if (n < 0) throw IOException("Connection closed")
            pending.addAll(decoder.feed(chunk, 0, n))
        }
        return pending.removeFirst()
    }

    override fun close() = onClose()
}

/** [RemoteConnection] over a [FrameChannel]: a reader coroutine feeds [RemoteProtocolHandler]. */
class ChannelRemoteConnection(
    private val channel: FrameChannel,
    scope: CoroutineScope,
    private val handler: RemoteProtocolHandler = RemoteProtocolHandler(),
) : RemoteConnection {
    private val writeLock = Mutex()
    @Volatile private var open = true

    override val state: StateFlow<TvLiveState> get() = handler.state
    override val isOpen: Boolean get() = open

    private val reader = scope.launch(Dispatchers.IO) {
        try {
            while (open) {
                val msg = RemoteMessage.parseFrom(channel.receive())
                handler.handle(msg)?.let { reply -> writeLock.withLock { channel.send(reply.toByteArray()) } }
            }
        } catch (_: Exception) {
            // Closed by us, the TV or the network; all the same to the caller.
        } finally {
            open = false
            handler.connectionLost()
            runCatching { channel.close() }
        }
    }

    /** Waits until the TV said whether it is on (its first RemoteStart). */
    suspend fun awaitReady(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { state.first { it.on != null || !it.connected } }?.connected == true

    private suspend fun write(msg: RemoteMessage) {
        if (!open) throw TvUnreachableException("Connection closed")
        try {
            withContext(Dispatchers.IO) { writeLock.withLock { channel.send(msg.toByteArray()) } }
        } catch (e: IOException) {
            close()
            throw TvUnreachableException("Connection lost", e)
        }
    }

    override suspend fun sendKey(code: Int) = write(handler.key(code))
    override suspend fun launch(link: String) = write(handler.launch(link))
    override suspend fun sendText(text: String) = write(handler.text(text))

    override fun close() {
        open = false
        runCatching { channel.close() }
        reader.cancel()
    }
}

/** Real connector: TLS to port 6466 with Nook's identity, TV certificate checked against the pinned fingerprint. */
class TlsRemoteConnector(
    private val identity: suspend () -> TvIdentity,
    private val scope: CoroutineScope,
    private val readyTimeoutMs: Long = 6_000,
) : RemoteConnector {
    override suspend fun connect(host: String, pin: String?): RemoteConnection {
        val id = identity()
        val socket = withContext(Dispatchers.IO) {
            try {
                TvTls.connect(host, TvTls.REMOTE_PORT, id) { cert -> checkPin(cert, pin) }
            } catch (e: IOException) {
                throw translate(e)
            }
        }
        val channel = StreamFrameChannel(socket.inputStream, socket.outputStream) { runCatching { socket.close() } }
        val connection = ChannelRemoteConnection(channel, scope)
        if (!connection.awaitReady(readyTimeoutMs)) {
            connection.close()
            throw TvUnreachableException("TV did not answer")
        }
        return connection
    }

    companion object {
        fun checkPin(cert: X509Certificate, pin: String?) {
            if (pin != null && !fingerprint(cert).equals(pin, ignoreCase = true)) throw TvPinMismatchException()
        }

        fun translate(e: IOException): Exception {
            val causes = generateSequence<Throwable>(e) { it.cause }
            return when {
                causes.any { it is TvPinMismatchException } ->
                    FriendlyDeviceException("The TV's security certificate changed. Forget the TV in Settings and pair it again.")
                e is SSLException ->
                    FriendlyDeviceException("The TV doesn't recognise Nook. Pair it again in Settings.")
                else -> TvUnreachableException(e.message ?: "unreachable", e)
            }
        }
    }
}
