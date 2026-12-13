package org.skepsun.kototoro.core.library

import java.net.Socket
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.net.ssl.KeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer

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

    @Synchronized
    fun forget(peerFingerprint: String): Boolean {
        require(isFingerprint(peerFingerprint))
        val current = read()
        if (peerFingerprint !in current) return false
        write(current - peerFingerprint)
        return true
    }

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
