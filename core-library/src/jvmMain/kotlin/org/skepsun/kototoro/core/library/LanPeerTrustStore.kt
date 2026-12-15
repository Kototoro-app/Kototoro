package org.skepsun.kototoro.core.library

import java.net.Socket
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.net.ssl.KeyManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer
import org.skepsun.kototoro.sync.lan.LanProgressExchange

/**
 * Atomic, device-local grants for one certificate. Supply an app-private, non-backed-up directory
 * and use one instance per directory. Files contain only public fingerprints, not keys or names.
 * A rotated local identity has no grants until it pairs again.
 */
internal class LanPeerTrustStore(
    private val directory: Path,
    private val localFingerprint: String,
) {
    init {
        require(isFingerprint(localFingerprint))
    }

    private val file = directory.resolve("peers-$localFingerprint.v1")
    private class Transfer(val socket: Socket, val job: Job)
    private val transfers = mutableMapOf<String, Transfer>()

    @Synchronized
    fun grant(peer: ApprovedLanPeer) {
        require(peer.localCertificateSha256 == localFingerprint)
        val pin = peer.identity.certificateSha256
        require(isFingerprint(pin) && pin != localFingerprint)
        val current = read()
        if (pin in current) return
        check(current.size < MAX_PEERS) { "LAN peer limit reached" }
        write(current + pin)
    }

    fun forget(peerFingerprint: String): Boolean {
        require(isFingerprint(peerFingerprint))
        val transfer = synchronized(this) {
            val current = read()
            if (peerFingerprint !in current) return false
            write(current - peerFingerprint)
            transfers.remove(peerFingerprint)
        }
        // Never hold the monitor across network shutdown or a coroutine callback.
        transfer?.let {
            it.job.cancel()
            runCatching { it.socket.close() }
        }
        return true
    }

    @Synchronized
    fun pairedPins(): List<String> = read().sorted()

    @Synchronized
    fun trustedFingerprint(peerFingerprint: String): ByteArray? {
        require(isFingerprint(peerFingerprint))
        if (peerFingerprint !in read()) return null
        return ByteArray(32) { index -> peerFingerprint.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }

    /** Discovery may suggest a pin, but must never create a grant. */
    suspend fun authenticate(
        tcp: Socket,
        localIdentity: Array<out KeyManager>,
        peerFingerprint: String,
        initiator: Boolean,
    ): TlsLanProgressChannel {
        var secure: TlsLanProgressChannel? = null
        try {
            return withContext(Dispatchers.IO) {
                val pin = trustedFingerprint(peerFingerprint) ?: error("No existing grant for this peer")
                val channel = LanTlsPeerTransport(localIdentity, pin).authenticate(tcp, initiator)
                secure = channel
                check(trustedFingerprint(peerFingerprint) != null) { "Peer was forgotten during authentication" }
                channel
            }
        } catch (error: Throwable) {
            runCatching { (secure ?: tcp).close() }
            throw error
        }
    }

    /**
     * Own a connected socket for one foreground exchange. This one store instance must also
     * handle grants/revocation; no discovery record or certificate can create trust here.
     */
    suspend fun exchangeProgress(
        tcp: Socket,
        localIdentity: Array<out KeyManager>,
        peerFingerprint: String,
        initiator: Boolean,
        library: LibraryLanProgressSync,
        enabledOnlineSources: suspend () -> Set<String>,
    ): LanProgressImportResult = tcp.use {
        withContext(Dispatchers.IO) {
            val transfer = Transfer(tcp, requireNotNull(currentCoroutineContext()[Job]))
            synchronized(this@LanPeerTrustStore) {
                check(trustedFingerprint(peerFingerprint) != null) { "No existing LAN grant" }
                check(peerFingerprint !in transfers) { "A progress exchange is already active for this peer" }
                transfers[peerFingerprint] = transfer
            }
            // A classic SSLSocket receive might not unblock from a thread interrupt alone.
            val closeOnCancel = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    runCatching { tcp.close() }
                }
            }
            try {
                authenticate(tcp, localIdentity, peerFingerprint, initiator).use { channel ->
                    val sources = enabledOnlineSources().toSet()
                    var report = LanProgressImportResult(changed = 0)
                    LanProgressExchange.exchange(channel, initiator, export = {
                        requireGrant(peerFingerprint, transfer)
                        library.exportBatches(sources.intersect(enabledOnlineSources()))
                    }, apply = { packets ->
                        val permitted = sources.intersect(enabledOnlineSources())
                        requireGrant(peerFingerprint, transfer)
                        report = library.importBatches(packets, permitted)
                    })
                    report
                }
            } finally {
                closeOnCancel.cancel()
                synchronized(this@LanPeerTrustStore) {
                    if (transfers[peerFingerprint] === transfer) transfers.remove(peerFingerprint)
                }
            }
        }
    }

    private suspend fun requireGrant(pin: String, transfer: Transfer) {
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            check(transfers[pin] === transfer && trustedFingerprint(pin) != null) {
                "LAN peer grant is no longer available"
            }
        }
    }

    private fun read(): Set<String> {
        val bytes = try {
            Files.newInputStream(file).use { input ->
                val buffer = ByteArray(MAX_RECORD_BYTES + 1)
                var size = 0
                while (size < buffer.size) {
                    val count = input.read(buffer, size, buffer.size - size)
                    if (count == -1) break
                    size += count
                }
                check(size <= MAX_RECORD_BYTES) { "Oversized LAN trust store" }
                buffer.copyOf(size)
            }
        } catch (_: NoSuchFileException) {
            return emptySet()
        }
        if (bytes.isEmpty()) return emptySet()
        val data = bytes.decodeToString(throwOnInvalidSequence = true)
        check(data.endsWith("\n"))
        val pins = data.dropLast(1).split('\n')
        check(pins.all { isFingerprint(it) && it != localFingerprint } &&
            pins.size == pins.distinct().size) { "Invalid LAN trust store" }
        return pins.toSet()
    }

    private fun write(pins: Set<String>) {
        Files.createDirectories(directory)
        val staging = Files.createTempFile(directory, ".peers-", ".tmp")
        try {
            val text = pins.sorted().joinToString(separator = "") { "$it\n" }
            Files.write(staging, text.encodeToByteArray())
            Files.move(staging, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private companion object {
        const val MAX_PEERS = 32
        const val MAX_RECORD_BYTES = MAX_PEERS * 65
        val sha256Hex = Regex("[a-f0-9]{64}")
        fun isFingerprint(value: String): Boolean = sha256Hex.matches(value)
    }
}
