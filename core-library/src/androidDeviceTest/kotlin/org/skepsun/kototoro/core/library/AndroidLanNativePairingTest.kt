package org.skepsun.kototoro.core.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingContext
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingMethod
import org.skepsun.kototoro.sync.lan.LanPairingQr
import org.skepsun.kototoro.sync.lan.LanPairingSession
import org.skepsun.kototoro.sync.lan.LanPairingWindow

@RunWith(AndroidJUnit4::class)
class AndroidLanNativePairingTest {
    @Test
    fun androidJniAcceptsBothMethodsAndRejectsWrongSecret() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("lanNativeFixture") == "true")
        System.loadLibrary("kototoro_lan_pairing")
        val phone = LanPairIdentity("Phone", "a".repeat(64))
        val tv = LanPairIdentity("TV", "b".repeat(64))
        val address = InetAddress.getLoopbackAddress()
        for ((method, wrong) in listOf(
            LanPairingMethod.CODE to false, LanPairingMethod.QR to false, LanPairingMethod.CODE to true,
        )) {
            ServerSocket(0, 4, address).use { server ->
                server.soTimeout = 5_000
                coroutineScope {
                    val window = LanPairingWindow.create()
                    val invite = window.show()
                    val context = LanPairingContext(invite.discoveryId, method)
                    val credential = if (method == LanPairingMethod.CODE) {
                        val code = invite.displayedCode
                        val supplied = if (wrong) code.dropLast(1) + if (code.last() == '0') '1' else '0' else code
                        requireNotNull(LanPairingCredential.fromCode(invite.discoveryId, supplied))
                    } else LanPairingCredential.fromQr(LanPairingQr.fromInvitation(invite))
                    val receive = async(Dispatchers.IO) {
                        server.accept().use {
                            LanPairingSession.respond(context, window, JvmLanPakeAuthenticator(it), tv) { remote ->
                                assertEquals(phone, remote)
                                true
                            }
                        }
                    }
                    val result = Socket(address, server.localPort).use {
                        LanPairingSession.initiate(credential, JvmLanPakeAuthenticator(it), phone) { remote ->
                            assertEquals(tv, remote)
                            true
                        }
                    }
                    if (wrong) {
                        assertNull(result)
                        assertNull(receive.await())
                    } else {
                        assertEquals(tv, result?.identity)
                        assertEquals(phone, receive.await()?.identity)
                    }
                }
            }
        }
    }
}
