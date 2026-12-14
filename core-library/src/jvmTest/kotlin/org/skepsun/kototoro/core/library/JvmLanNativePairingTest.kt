package org.skepsun.kototoro.core.library

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingContext
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingMethod
import org.skepsun.kototoro.sync.lan.LanPairingPrelude
import org.skepsun.kototoro.sync.lan.LanPairingSession
import org.skepsun.kototoro.sync.lan.LanPairingWindow
import org.skepsun.kototoro.sync.lan.LanPairingQr

class JvmLanNativePairingTest {
    private val desktop = LanPairIdentity("Desktop", "1".repeat(64))
    private val tv = LanPairIdentity("TV", "2".repeat(64))

    @Test
    fun actualJniEndpointAuthenticatesQrAndCodeAndRejectsWrongCode() = runBlocking {
        loadFixtureLibrary()
        val address = InetAddress.getLoopbackAddress()
        for ((method, wrong) in listOf(
            LanPairingMethod.CODE to false, LanPairingMethod.QR to false, LanPairingMethod.CODE to true,
        )) {
            ServerSocket(0, 4, address).use { listener ->
                listener.soTimeout = 5_000
                coroutineScope {
                    val window = LanPairingWindow.create()
                    val invite = window.show()
                    val credential = when (method) {
                        LanPairingMethod.CODE -> requireNotNull(LanPairingCredential.fromCode(invite.discoveryId,
                            if (wrong) (if (invite.displayedCode == "123456") "123457" else "123456") else invite.displayedCode))
                        LanPairingMethod.QR -> LanPairingCredential.fromQr(LanPairingQr.fromInvitation(invite))
                    }
                    val received = async(Dispatchers.IO) {
                        listener.accept().use {
                            JvmLanPairingConnection.respond(it, window, tv) { peer ->
                                assertEquals(desktop, peer)
                                true
                            }
                        }
                    }
                    val granted = Socket(address, listener.localPort).use {
                        JvmLanPairingConnection.initiate(it, credential, desktop) { peer ->
                            assertEquals(tv, peer)
                            true
                        }
                    }
                    if (wrong) {
                        assertNull(granted)
                        assertNull(received.await())
                    } else {
                        assertEquals(tv, granted?.identity)
                        assertEquals(desktop, received.await()?.identity)
                    }
                }
            }
        }
    }

    @Test
    fun stalePrefaceClosesWithoutLoadingPakeOrPrompting() = runBlocking {
        val address = InetAddress.getLoopbackAddress()
        val window = LanPairingWindow({ 0L }) { n -> ByteArray(n) { 1 } }
        window.show()
        ServerSocket(0, 2, address).use { listener ->
            listener.soTimeout = 5_000
            val received = async(Dispatchers.IO) {
                JvmLanPairingConnection.respond(listener.accept(), window, tv) { error("Unexpected prompt") }
            }
            Socket(address, listener.localPort).use {
                val context = LanPairingContext("0".repeat(32), LanPairingMethod.QR)
                it.getOutputStream().apply { write(LanPairingPrelude.encode(context)); flush() }
                it.soTimeout = 3_000
                assertEquals(-1, it.getInputStream().read())
            }
            assertNull(received.await())
        }
    }

    @Test
    fun cancelDuringNativeReadClosesSocketWithoutWaitingForPeerTimeout() = runBlocking {
        loadFixtureLibrary()
        val address = InetAddress.getLoopbackAddress()
        ServerSocket(0, 4, address).use { listener ->
            listener.soTimeout = 5_000
            val receivedHello = CompletableDeferred<Unit>()
            val observedClose = async(Dispatchers.IO) {
                listener.accept().use {
                    it.soTimeout = 3_000
                    val stream = it.getInputStream()
                    assertTrue(stream.read() >= 0)
                    receivedHello.complete(Unit)
                    while (stream.read() >= 0) { /* consume the ClientHello; never reply */ }
                }
            }
            val paired = async(Dispatchers.IO) {
                Socket(address, listener.localPort).use {
                    val credential = requireNotNull(LanPairingCredential.fromCode("1".repeat(32), "000123"))
                    LanPairingSession.initiate(credential, JvmLanPakeAuthenticator(it), desktop) { error("Unexpected prompt") }
                }
            }
            withTimeout(2_000) {
                receivedHello.await()
                paired.cancelAndJoin()
                observedClose.await()
            }
        }
    }

    private fun loadFixtureLibrary() {
        val path = System.getenv("KOTOTORO_LAN_JNI_FIXTURE")
        assumeTrue(!path.isNullOrBlank(), "Set KOTOTORO_LAN_JNI_FIXTURE to run actual JNI tests")
        System.load(requireNotNull(path))
    }
}
