package org.skepsun.kototoro.core.library

import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingPrelude
import org.skepsun.kototoro.sync.lan.LanPairingSession
import org.skepsun.kototoro.sync.lan.LanPairingWindow

/** The one-shot unauthenticated preface carries no password or identity, only an invite selector. */
internal object JvmLanPairingConnection {
    private const val PREFACE_TIMEOUT_NS = 3_000_000_000L

    suspend fun initiate(
        tcp: Socket, credential: LanPairingCredential, identity: LanPairIdentity,
        approve: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = tcp.use {
        validate(tcp)
        runInterruptible(Dispatchers.IO) {
            tcp.getOutputStream().apply { write(LanPairingPrelude.encode(credential.context)); flush() }
        }
        LanPairingSession.initiate(credential, JvmLanPakeAuthenticator(tcp), identity, approve)
    }

    suspend fun respond(
        tcp: Socket, window: LanPairingWindow, identity: LanPairIdentity,
        approve: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = tcp.use {
        validate(tcp)
        val context = runInterruptible(Dispatchers.IO) {
            try {
                val bytes = ByteArray(LanPairingPrelude.SIZE)
                val stream = tcp.getInputStream()
                val start = System.nanoTime()
                var read = 0
                while (read < bytes.size) {
                    val remaining = PREFACE_TIMEOUT_NS - (System.nanoTime() - start)
                    if (remaining <= 0) return@runInterruptible null
                    tcp.soTimeout = ((remaining + 999_999) / 1_000_000).toInt()
                    val size = stream.read(bytes, read, bytes.size - read)
                    if (size <= 0) return@runInterruptible null
                    read += size
                }
                LanPairingPrelude.parse(bytes)
            } catch (_: SocketTimeoutException) { null }
        } ?: return@use null
        LanPairingSession.respond(context, window, JvmLanPakeAuthenticator(tcp), identity, approve)
    }

    private fun validate(tcp: Socket) {
        require(tcp.isConnected && !tcp.isClosed && LanTlsPeerTransport.isAllowedAddress(tcp.inetAddress))
    }
}
