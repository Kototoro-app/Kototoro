package org.skepsun.kototoro.core.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingQr

@RunWith(AndroidJUnit4::class)
class AndroidLanForegroundPairingTest {
    @Test
    fun codeAndQrThroughNativeApprovalPersistOnlyMutualGrants() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("lanNativeFixture") == "true")
        System.loadLibrary("kototoro_lan_pairing")
        val storage = instrumentation.targetContext
        val senderAlias = "dot-lan-sender-" + UUID.randomUUID()
        val receiverAlias = "dot-lan-receiver-" + UUID.randomUUID()
        val sender = AndroidLanTrust(storage, senderAlias)
        val receiver = AndroidLanTrust(storage, receiverAlias)
        val a = sender.localIdentity("Synthetic phone")
        val b = receiver.localIdentity("Synthetic TV")
        try {
            withTimeout(45_000) {
                for (method in listOf("wrong", "decline", "cancel", "code", "qr")) {
                    val client = JvmLanForegroundPairing(a, sender::grant)
                    val server = JvmLanForegroundPairing(b, receiver::grant)
                    val listening = CompletableDeferred<JvmLanForegroundPairing.InvitationDisplay>()
                    val loopback = InetAddress.getLoopbackAddress()
                    val socket = ServerSocket(0, 1, loopback)
                    val hosted = async { server.invite(socket, InetAddress::isLoopbackAddress, { listening.complete(it) }) {
                        assertEquals(a, it)
                        true
                    } }
                    try {
                        val invite = listening.await()
                        val credential = if (method == "qr") {
                            LanPairingCredential.fromQr(requireNotNull(LanPairingQr.parse(invite.qrText)))
                        } else {
                            val code = if (method == "wrong") invite.code.dropLast(1) +
                                (if (invite.code.last() == '0') '1' else '0') else invite.code
                            requireNotNull(LanPairingCredential.fromCode(invite.id, code))
                        }
                        val waiting = CompletableDeferred<Unit>()
                        val outgoing = async {
                            client.connect(credential, { Socket(loopback, invite.port) }) { remote ->
                                assertEquals(b, remote)
                                if (method == "cancel") {
                                    waiting.complete(Unit)
                                    CompletableDeferred<Boolean>().await()
                                } else method != "decline"
                            }
                        }
                        if (method == "cancel") {
                            waiting.await()
                            outgoing.cancelAndJoin()
                        } else {
                            val grant = outgoing.await()
                            if (method in setOf("code", "qr")) {
                                assertEquals(b, grant?.identity)
                                assertEquals(a, hosted.await()?.identity)
                                assertTrue(AndroidLanTrust(storage, senderAlias).isPaired(b.certificateSha256))
                                assertTrue(AndroidLanTrust(storage, receiverAlias).isPaired(a.certificateSha256))
                                assertTrue(sender.forget(b.certificateSha256))
                                assertTrue(receiver.forget(a.certificateSha256))
                            } else assertNull(grant)
                        }
                    } finally {
                        hosted.cancelAndJoin()
                    }
                    assertTrue(socket.isClosed)
                    assertFalse(sender.isPaired(b.certificateSha256))
                    assertFalse(receiver.isPaired(a.certificateSha256))
                }
            }
        } finally {
            sender.forget(b.certificateSha256)
            receiver.forget(a.certificateSha256)
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.deleteEntry(senderAlias)
            store.deleteEntry(receiverAlias)
        }
    }
}
