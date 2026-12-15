package org.skepsun.kototoro.core.library

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import org.skepsun.kototoro.sync.lan.AuthenticatedLanProgressChannel
import org.skepsun.kototoro.sync.lan.LanProgressCodec
import org.skepsun.kototoro.sync.lan.LanProgressFrame

/**
 * Mutually authenticated TLS for two already-paired peers. The caller must supply the remote
 * leaf fingerprint from authenticated pairing or protected device storage, never discovery.
 * The pairing bootstrap and listener lifecycle live outside this transport.
 */
class LanTlsPeerTransport(
    localIdentity: Array<out KeyManager>,
    peerFingerprint: ByteArray,
) {
    private val expected = peerFingerprint.copyOf().also { require(it.size == 32) }
    private val context = SSLContext.getInstance("TLS").apply {
        require(localIdentity.isNotEmpty())
        init(localIdentity, arrayOf(object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = checkLeaf(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = checkLeaf(chain)
        }), SecureRandom())
    }

    /**
     * Consume a fresh, already-connected TCP socket to the chosen local-network peer.
     * Authentication is mandatory before bytes are exposed, and owns the socket on failure.
     */
    suspend fun authenticate(tcp: Socket, initiator: Boolean): TlsLanProgressChannel {
        var tls: SSLSocket? = null
        try {
            return runInterruptible(Dispatchers.IO) {
                check(tcp.isConnected && !tcp.isClosed)
                require(isAllowedAddress(tcp.inetAddress)) { "Progress transport requires a local peer address" }
                val socket = context.socketFactory.createSocket(tcp, tcp.inetAddress.hostAddress, tcp.port, true) as SSLSocket
                tls = socket
                socket.useClientMode = initiator
                if (!initiator) socket.needClientAuth = true
                socket.soTimeout = 12_000
                socket.enabledProtocols = socket.supportedProtocols.filter { it in PROTOCOLS }.toTypedArray()
                val suites = socket.supportedCipherSuites.filter { it in CIPHERS }.toTypedArray()
                check(socket.enabledProtocols.isNotEmpty() && suites.isNotEmpty())
                socket.enabledCipherSuites = suites
                socket.startHandshake()
                checkLeaf(socket.session.peerCertificates.map { it as X509Certificate }.toTypedArray())
                check(socket.session.localCertificates?.isNotEmpty() == true) { "Missing local TLS identity" }
                TlsLanProgressChannel(socket)
            }
        } catch (error: Throwable) {
            runCatching { (tls ?: tcp).close() }
            currentCoroutineContext().ensureActive()
            if (!initiator && (error is IOException || error is CertificateException)) {
                throw IncomingHandshakeRejected(error)
            }
            throw error
        }
    }

    private fun checkLeaf(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("Missing peer identity")
        leaf.checkValidity()
        if (!MessageDigest.isEqual(expected, fingerprint(leaf))) throw CertificateException("Unexpected peer identity")
    }

    companion object {
        fun fingerprint(certificate: X509Certificate): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)

        internal fun isAllowedAddress(address: InetAddress): Boolean =
            address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
                (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc)

        private val PROTOCOLS = setOf("TLSv1.3", "TLSv1.2")
        private val CIPHERS = setOf(
            "TLS_AES_128_GCM_SHA256", "TLS_AES_256_GCM_SHA384", "TLS_CHACHA20_POLY1305_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
            "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
        )
    }
}

private class IncomingHandshakeRejected(cause: Throwable) : IOException("Incoming LAN handshake rejected", cause)

/** Only a connection that failed before authentication may be discarded. Never retry a transfer. */
internal suspend fun <T : Any> acceptAuthenticatedOrNull(accept: suspend () -> T): T? = try {
    accept()
} catch (_: IncomingHandshakeRejected) {
    currentCoroutineContext().ensureActive()
    null
}

/** Unsigned big-endian lengths; zero is an authenticated terminator, not a socket EOF. */
class TlsLanProgressChannel internal constructor(private val socket: SSLSocket) :
    AuthenticatedLanProgressChannel, Closeable {
    private val input = DataInputStream(socket.inputStream)
    private val output = DataOutputStream(socket.outputStream)

    override suspend fun send(frame: LanProgressFrame): Unit = runInterruptible(Dispatchers.IO) {
        when (frame) {
            LanProgressFrame.End -> output.writeInt(0)
            is LanProgressFrame.Batch -> {
                require(frame.payload.size in 1..LanProgressCodec.MAX_BYTES)
                output.writeInt(frame.payload.size)
                output.write(frame.payload)
            }
        }
        output.flush()
    }

    override suspend fun receive(maxPayloadBytes: Int): LanProgressFrame = runInterruptible(Dispatchers.IO) {
        require(maxPayloadBytes in 0..LanProgressCodec.MAX_BYTES)
        val size = input.readInt()
        if (size == 0) return@runInterruptible LanProgressFrame.End
        require(size in 1..maxPayloadBytes) { "Invalid authenticated LAN frame length" }
        LanProgressFrame.Batch(ByteArray(size).also(input::readFully))
    }

    override fun close() = socket.close()
}
