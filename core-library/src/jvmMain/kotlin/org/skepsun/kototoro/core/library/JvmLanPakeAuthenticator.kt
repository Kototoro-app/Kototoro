package org.skepsun.kototoro.core.library

import java.io.IOException
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import org.skepsun.kototoro.sync.lan.LanPairingAuthenticator
import org.skepsun.kototoro.sync.lan.LanPairingBootstrap
import org.skepsun.kototoro.sync.lan.LanPairingConsent
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingMethod

/** Resolves only after the platform has loaded the reviewed native library. */
internal object LanPakeNative {
    external fun create(
        initiator: Boolean, method: Int, id: String, secret: ByteArray, socket: LanPakeSocketIo,
    ): Long
    external fun handshake(handle: Long): Boolean
    external fun write(handle: Long, type: Int, payload: ByteArray): Boolean
    external fun read(handle: Long, type: Int, maxLength: Int): ByteArray?
    external fun destroy(handle: Long)
}

/** Called by C on the worker that owns the session. Keep these callback names when shrinking. */
internal class LanPakeSocketIo(socket: Socket) {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()

    fun sendBytes(bytes: ByteArray): Int {
        output.write(bytes)
        return bytes.size
    }

    fun receiveBytes(bytes: ByteArray): Int = input.read(bytes).coerceAtLeast(0)
}

/** Consumes a fresh local socket. First pairing never uses the saved-peer progress channel. */
internal class JvmLanPakeAuthenticator(private val tcp: Socket) : LanPairingAuthenticator {
    private val started = AtomicBoolean()

    override suspend fun authenticate(credential: LanPairingCredential, initiator: Boolean): LanPairingBootstrap? {
        check(started.compareAndSet(false, true))
        var pipe: NativePairingPipe? = null
        var succeeded = false
        try {
            require(tcp.isConnected && !tcp.isClosed && LanTlsPeerTransport.isAllowedAddress(tcp.inetAddress))
            tcp.soTimeout = 12_000
            val channel = NativePairingPipe(tcp)
            pipe = channel
            succeeded = channel.open(credential, initiator)
            return channel.takeIf { succeeded }
        } finally {
            if (!succeeded) {
                if (pipe != null) pipe.close() else runCatching { tcp.close() }
            }
        }
    }

    private class NativePairingPipe(private val tcp: Socket) : LanPairingBootstrap {
        private val io = LanPakeSocketIo(tcp)
        private val closed = AtomicBoolean()
        private val nativeLock = Any()
        private var handle = 0L

        suspend fun open(credential: LanPairingCredential, initiator: Boolean): Boolean = onWorker {
            val method = when (credential.context.method) {
                LanPairingMethod.CODE -> 1
                LanPairingMethod.QR -> 2
            }
            val secret = credential.useSecret { it.encodeToByteArray() }
            try {
                handle = LanPakeNative.create(initiator, method, credential.context.discoveryId, secret, io)
            } finally {
                secret.fill(0)
            }
            handle != 0L && LanPakeNative.handshake(handle)
        }

        override suspend fun sendIdentity(payload: ByteArray) = write(1, payload)
        override suspend fun receiveIdentity(maxBytes: Int) = read(1, maxBytes)
        override suspend fun sendDecision(approved: Boolean) = write(2, byteArrayOf(if (approved) 1 else 0))
        override suspend fun receiveDecision() = read(2, 1).single() == 1.toByte()

        private suspend fun write(type: Int, bytes: ByteArray): Unit = onWorker {
            if (handle == 0L || !LanPakeNative.write(handle, type, bytes)) throw IOException("Pairing connection closed")
        }

        private suspend fun read(type: Int, maxBytes: Int): ByteArray = onWorker {
            require(maxBytes in 1..LanPairingConsent.MAX_IDENTITY_BYTES)
            if (handle == 0L) throw IOException("Pairing connection closed")
            LanPakeNative.read(handle, type, maxBytes) ?: throw IOException("Pairing connection closed")
        }

        private suspend fun <T> onWorker(action: () -> T): T = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { close() }
            Dispatchers.IO.dispatch(continuation.context, Runnable {
                continuation.resumeWith(runCatching {
                    synchronized(nativeLock) {
                        if (closed.get()) throw IOException("Pairing connection closed")
                        action()
                    }
                })
            })
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            // Closing TCP first unblocks C; only the serial owner may release the native context.
            runCatching { tcp.close() }
            Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
                synchronized(nativeLock) {
                    if (handle != 0L) {
                        LanPakeNative.destroy(handle)
                        handle = 0
                    }
                }
            })
        }
    }
}
