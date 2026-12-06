package app.nook.devices.tv

import app.nook.devices.driver.FriendlyDeviceException
import app.nook.devices.tv.proto.OuterMessage
import app.nook.devices.tv.proto.PairingRequestAck
import app.nook.devices.tv.proto.ConfigurationAck
import app.nook.devices.tv.proto.Options
import app.nook.devices.tv.proto.RemoteAppInfo
import app.nook.devices.tv.proto.RemoteConfigure
import app.nook.devices.tv.proto.RemoteImeKeyInject
import app.nook.devices.tv.proto.RemoteMessage
import app.nook.devices.tv.proto.RemotePingRequest
import app.nook.devices.tv.proto.RemoteSetVolumeLevel
import app.nook.devices.tv.proto.RemoteStart
import app.nook.devices.tv.proto.RemoteSetActive
import app.nook.devices.tv.proto.RemoteTextFieldStatus
import app.nook.devices.tv.proto.SecretAck
import java.security.interfaces.RSAPublicKey
import java.util.ArrayDeque
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TvProtocolTest {
    @Test fun generatedIdentityIsAValidSelfSignedCertificate() {
        val id = TvIdentity.generate()
        val cert = id.certificate
        cert.verify(cert.publicKey) // self-signed: signature checks out
        cert.checkValidity()
        assertEquals("CN=nook", cert.subjectX500Principal.name)
        assertEquals(2048, (cert.publicKey as RSAPublicKey).modulus.bitLength())
        assertEquals("RSA", id.privateKey.algorithm)
        // Survives the secret store round trip.
        val again = TvIdentity(id.certDer, id.keyPkcs8)
        assertEquals(fingerprint(cert), fingerprint(again.certificate))
    }

    @Test fun pinCheck() {
        val cert = TvIdentity.generate().certificate
        TlsRemoteConnector.checkPin(cert, null)
        TlsRemoteConnector.checkPin(cert, fingerprint(cert).uppercase())
        assertThrows(TvPinMismatchException::class.java) { TlsRemoteConnector.checkPin(cert, "00") }
    }

    @Test fun handshakeAnswersConfigureAndSetActive() {
        val h = RemoteProtocolHandler()
        val reply = h.handle(RemoteMessage.newBuilder().setRemoteConfigure(RemoteConfigure.newBuilder().setCode1(1 or 2 or 4 or 8 or 32 or 64 or 512)).build())!!
        // Voice (8) is not ours to enable; everything else the TV offers is.
        assertEquals(1 or 2 or 4 or 32 or 64 or 512, reply.remoteConfigure.code1)
        assertEquals("atvremote", reply.remoteConfigure.deviceInfo.packageName)
        val active = h.handle(RemoteMessage.newBuilder().setRemoteSetActive(RemoteSetActive.newBuilder().setActive(615)).build())!!
        assertEquals(1 or 2 or 4 or 32 or 64 or 512, active.remoteSetActive.active)
    }

    @Test fun pingIsAnswered() {
        val reply = RemoteProtocolHandler()
            .handle(RemoteMessage.newBuilder().setRemotePingRequest(RemotePingRequest.newBuilder().setVal1(77)).build())!!
        assertEquals(77, reply.remotePingResponse.val1)
    }

    @Test fun stateFollowsIncomingMessages() {
        val h = RemoteProtocolHandler()
        assertNull(h.state.value.on)
        h.handle(RemoteMessage.newBuilder().setRemoteStart(RemoteStart.newBuilder().setStarted(true)).build())
        h.handle(
            RemoteMessage.newBuilder().setRemoteSetVolumeLevel(
                RemoteSetVolumeLevel.newBuilder().setVolumeLevel(12).setVolumeMax(100).setVolumeMuted(true),
            ).build(),
        )
        h.handle(
            RemoteMessage.newBuilder().setRemoteImeKeyInject(
                RemoteImeKeyInject.newBuilder().setAppInfo(RemoteAppInfo.newBuilder().setAppPackage("com.spotify.tv.android").setCounter(4)),
            ).build(),
        )
        val s = h.state.value
        assertEquals(true, s.on)
        assertEquals(12, s.volume)
        assertEquals(100, s.maxVolume)
        assertEquals(true, s.muted)
        assertEquals("com.spotify.tv.android", s.appPackage)
        h.handle(RemoteMessage.newBuilder().setRemoteStart(RemoteStart.newBuilder().setStarted(false)).build())
        assertEquals(false, h.state.value.on)
        h.connectionLost()
        assertFalse(h.state.value.connected)
    }

    @Test fun textUsesCountersFromTheFocusedField() {
        val h = RemoteProtocolHandler()
        h.handle(
            RemoteMessage.newBuilder().setRemoteImeKeyInject(
                RemoteImeKeyInject.newBuilder()
                    .setAppInfo(RemoteAppInfo.newBuilder().setAppPackage("a.b").setCounter(3))
                    .setTextFieldStatus(RemoteTextFieldStatus.newBuilder().setCounterField(9)),
            ).build(),
        )
        val edit = h.text("hello").remoteImeBatchEdit
        assertEquals(3, edit.imeCounter)
        assertEquals(9, edit.fieldCounter)
        assertEquals("hello", edit.getEditInfo(0).textFieldStatus.value)
        assertEquals(5, edit.getEditInfo(0).textFieldStatus.end)
    }

    @Test fun keyAndLaunchMessages() {
        val h = RemoteProtocolHandler()
        val key = h.key(26).remoteKeyInject
        assertEquals(26, key.keyCode)
        assertEquals(app.nook.devices.tv.proto.RemoteDirection.SHORT, key.direction)
        assertEquals("spotify://", h.launch("spotify://").remoteAppLinkLaunchRequest.appLink)
    }

    @Test fun remoteMessagesSurviveTheWire() {
        val msg = RemoteProtocolHandler().key(23)
        val decoded = FrameDecoder().feed(Framing.encode(msg.toByteArray())).single()
        assertEquals(23, RemoteMessage.parseFrom(decoded).remoteKeyInject.keyCode)
    }

    /** Scripted TV: answers the pairing steps like the reference implementation expects. */
    private class FakeChannel(val inbox: ArrayDeque<ByteArray> = ArrayDeque()) : FrameChannel {
        val sent = mutableListOf<OuterMessage>()
        override fun send(payload: ByteArray) {
            sent += OuterMessage.parseFrom(payload)
        }
        override fun receive(): ByteArray = inbox.poll() ?: throw java.io.IOException("closed")
        override fun close() = Unit
        fun queue(b: OuterMessage.Builder) {
            inbox.add(b.setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_OK).build().toByteArray())
        }
    }

    @Test fun pairingFlowAndSecret() {
        val client = TvIdentity.generate()
        val server = TvIdentity.generate()
        val channel = FakeChannel()
        channel.queue(OuterMessage.newBuilder().setPairingRequestAck(PairingRequestAck.newBuilder().setServerName("TV")))
        channel.queue(OuterMessage.newBuilder().setOptions(Options.newBuilder()))
        channel.queue(OuterMessage.newBuilder().setConfigurationAck(ConfigurationAck.newBuilder()))
        val session = PairingSession(channel, client.certificate, server.certificate)
        session.start()

        assertEquals("Nook", channel.sent[0].pairingRequest.clientName)
        assertEquals(Options.RoleType.ROLE_TYPE_INPUT, channel.sent[1].options.preferredRole)
        assertEquals(6, channel.sent[1].options.getInputEncodings(0).symbolLength)
        assertEquals(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL, channel.sent[2].configuration.encoding.type)

        // Work out the code the TV would show, as the reference does.
        val c = client.certificate.publicKey as RSAPublicKey
        val s = server.certificate.publicKey as RSAPublicKey
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        listOf(c.modulus, c.publicExponent, s.modulus, s.publicExponent).forEach { digest.update(PairingSecret.unsignedBytes(it)) }
        digest.update(byteArrayOf(0x12, 0x34))
        val hash = digest.digest()
        val code = "%02X1234".format(hash[0])

        channel.queue(OuterMessage.newBuilder().setSecretAck(SecretAck.newBuilder()))
        session.finish(code)
        assertArrayEquals(hash, channel.sent.last().secret.secret.toByteArray())
        assertNotNull(channel.sent.last().secret)

    }

    @Test fun badSecretStatusIsFriendly() {
        val id = TvIdentity.generate()
        val channel = FakeChannel()
        val server = TvIdentity.generate()
        val c = id.certificate.publicKey as RSAPublicKey
        val s = server.certificate.publicKey as RSAPublicKey
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        listOf(c.modulus, c.publicExponent, s.modulus, s.publicExponent).forEach { digest.update(PairingSecret.unsignedBytes(it)) }
        digest.update(byteArrayOf(1, 2))
        val code = "%02X0102".format(digest.digest()[0])
        channel.inbox.add(OuterMessage.newBuilder().setStatus(OuterMessage.Status.STATUS_BAD_SECRET).build().toByteArray())
        val e = assertThrows(FriendlyDeviceException::class.java) { PairingSession(channel, id.certificate, server.certificate).finish(code) }
        assertTrue(e.message!!.contains("wrong"))
    }
}
