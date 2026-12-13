package org.skepsun.kototoro.core.library

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingQr
import org.skepsun.kototoro.sync.lan.LanPairingWindow

/** One foreground caller owns its coroutine and all sockets. No discovery result grants trust. */
internal class JvmLanForegroundPairing(
    private val localIdentity: LanPairIdentity,
    private val saveGrant: (ApprovedLanPeer) -> Unit,
) {
    private val active = Mutex()

    /** UI-only one-time credentials: advertise the id, never the code or QR text. */
    class InvitationDisplay internal constructor(
        val id: String,
        val code: String,
        val qrText: String,
        val address: InetAddress,
        val port: Int,
    ) {
        override fun toString() = "InvitationDisplay(redacted)"
    }

    suspend fun connect(
        credential: LanPairingCredential,
        open: () -> Socket,
        confirm: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = once {
        // The caller validates the network and the invitation ID before opening the socket.
        withLanResource(open) { socket ->
            requireNotNull(socket)
            persist(JvmLanPairingConnection.initiate(socket, credential, localIdentity, confirm))
        }
    }

    /** Invoke publish and return promptly; the returned invite is valid only in this coroutine. */
    suspend fun invite(
        listener: ServerSocket,
        allowPeer: (InetAddress) -> Boolean,
        publish: suspend (InvitationDisplay) -> Unit,
        confirm: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = listener.use {
        once {
            val window = LanPairingWindow.create()
            try {
                withTimeoutOrNull(LanPairingWindow.INVITATION_MILLIS) {
                    val invitation = window.show()
                    listener.soTimeout = 500
                    publish(InvitationDisplay(invitation.discoveryId, invitation.displayedCode,
                        LanPairingQr.fromInvitation(invitation).toScannableText(), listener.inetAddress, listener.localPort))
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val grant = withLanResource({
                            try { listener.accept() } catch (_: SocketTimeoutException) { null }
                        }) { socket ->
                            if (socket == null || !allowPeer(socket.inetAddress)) return@withLanResource null
                            // Invalid selector, disconnect or wrong credential does not replace the invite.
                            try { JvmLanPairingConnection.respond(socket, window, localIdentity, confirm) }
                            catch (_: IOException) { null }
                            catch (_: IllegalArgumentException) { null }
                        }
                        if (grant != null) return@withTimeoutOrNull persist(grant)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    null
                }
            } finally {
                withContext(NonCancellable) { window.cancel() }
            }
        }
    }

    private suspend fun persist(grant: ApprovedLanPeer?): ApprovedLanPeer? {
        if (grant == null) return null
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            saveGrant(grant)
            grant
        }
    }

    private suspend fun <T> once(action: suspend () -> T): T {
        check(active.tryLock()) { "Another foreground pairing operation is active" }
        try { return action() } finally { active.unlock() }
    }
}

/** Own a blocking factory's result even if dispatch back to the caller is cancelled. */
internal suspend fun <R : Closeable, T> withLanResource(open: () -> R?, use: suspend (R?) -> T): T {
    val acquired = AtomicReference<R?>()
    try {
        val resource = runInterruptible(Dispatchers.IO) { open().also(acquired::set) }
        return use(resource)
    } finally {
        runCatching { acquired.getAndSet(null)?.close() }
    }
}
