package org.skepsun.kototoro.core.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import javax.net.ssl.X509ExtendedKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.sync.lan.AuthenticatedLanPairingChannel
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingConsent
import org.skepsun.kototoro.sync.lan.LanProgressFrame

@RunWith(AndroidJUnit4::class)
class AndroidLanTrustTest {
    @Test
    fun deviceKeysAuthenticateAndForgottenPeerCannotReconnect() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val dir = Files.createTempDirectory(context.noBackupFilesDir.toPath(), "lan-test-")
        val aAlias = "kototoro.lan-test.a"
        val bAlias = "kototoro.lan-test.b"
        try {
            val aKeys = AndroidLanDeviceIdentity.loadOrCreate(aAlias)
            val bKeys = AndroidLanDeviceIdentity.loadOrCreate(bAlias)
            val a = identity(aKeys, "A")
            val b = identity(bKeys, "B")
            assertNotEquals(a.certificateSha256, b.certificateSha256)
            assertEquals(a, identity(AndroidLanDeviceIdentity.loadOrCreate(aAlias), "A"))
            assertNull(requireNotNull(aKeys.getPrivateKey(aAlias)).encoded)

            val aToB = Channel<Any>()
            val bToA = Channel<Any>()
            val inbound = async { LanPairingConsent.exchange(PairChannel(bToA, aToB), false, b) { true } }
            val aStore = LanPeerTrustStore(dir, a.certificateSha256)
            val bStore = LanPeerTrustStore(dir, b.certificateSha256)
            aStore.grant(requireNotNull(LanPairingConsent.exchange(PairChannel(aToB, bToA), true, a) { true }))
            bStore.grant(requireNotNull(inbound.await()))

            val reopened = LanPeerTrustStore(dir, a.certificateSha256)
            val address = InetAddress.getLoopbackAddress()
            for (forgotten in listOf(false, true)) {
                if (forgotten) assertTrue(reopened.forget(b.certificateSha256))
                ServerSocket(0, 2, address).use { server ->
                    server.soTimeout = 5000
                    val response = async(Dispatchers.IO) {
                        runCatching {
                            bStore.authenticate(server.accept(), arrayOf(bKeys), a.certificateSha256, false).use {
                                it.send(LanProgressFrame.End)
                            }
                        }
                    }
                    val request = runCatching {
                        reopened.authenticate(Socket(address, server.localPort), arrayOf(aKeys), b.certificateSha256, true).use {
                            assertEquals(LanProgressFrame.End, it.receive(1))
                        }
                    }
                    val serverResult = response.await()
                    if (!forgotten) {
                        request.getOrThrow()
                        serverResult.getOrThrow()
                    } else {
                        assertTrue(request.isFailure)
                        assertTrue(serverResult.isFailure)
                    }
                }
            }
        } finally {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.deleteEntry(aAlias)
            store.deleteEntry(bAlias)
            Files.newDirectoryStream(dir).use { paths -> paths.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    private fun identity(manager: X509ExtendedKeyManager, name: String): LanPairIdentity {
        val alias = requireNotNull(manager.getServerAliases("EC", null)).single()
        val leaf = requireNotNull(manager.getCertificateChain(alias)).single()
        return LanPairIdentity(name, LanTlsPeerTransport.fingerprint(leaf).toHexString())
    }

    private class PairChannel(private val out: Channel<Any>, private val input: Channel<Any>) :
        AuthenticatedLanPairingChannel {
        override suspend fun sendIdentity(payload: ByteArray) = out.send(payload)
        override suspend fun receiveIdentity(maxBytes: Int) = input.receive() as ByteArray
        override suspend fun sendDecision(approved: Boolean) = out.send(approved)
        override suspend fun receiveDecision() = input.receive() as Boolean
    }
}
