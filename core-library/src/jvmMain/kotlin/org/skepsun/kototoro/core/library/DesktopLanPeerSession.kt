package org.skepsun.kototoro.core.library

import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Path
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.sync.lan.LanPairIdentity
import org.skepsun.kototoro.sync.lan.LanPairingCredential
import org.skepsun.kototoro.sync.lan.LanPairingQr

/**
 * JVM desktop integration seam, not a listener/service by default. The caller must supply a
 * provisioned, protected local identity and an app-private grant directory. This code never
 * creates or exports a private key, remembers routing addresses, or accepts an untrusted pin
 * for a progress exchange.
 */
class DesktopLanPeerSession(
    identity: KeyStore,
    password: CharArray,
    trustDirectory: Path,
    deviceLabel: String,
    private val library: LibraryLanProgressSync,
    private val enabledOnlineSources: suspend () -> Set<String>,
) {
    private val alias = identity.aliases().toList().filter(identity::isKeyEntry).single()
    private val leaf = identity.getCertificate(alias) as X509Certificate
    private val manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        leaf.checkValidity()
        init(identity, password)
    }
    private val local = LanPairIdentity(deviceLabel, LanTlsPeerTransport.fingerprint(leaf).toHexString())
    private val trust = LanPeerTrustStore(trustDirectory, local.certificateSha256)
    private val pairing = JvmLanForegroundPairing(local, trust::grant)
    private val active = Mutex()

    class Invite internal constructor(display: JvmLanForegroundPairing.InvitationDisplay) {
        val code = display.code
        val qrText = display.qrText
        val address = display.address.hostAddress
        val port = display.port
        val id = display.id
        override fun toString(): String = "LanInvite(redacted)"
    }

    val localLabel: String get() = local.certificateSha256.take(12)

    suspend fun pairedPins(): List<String> = withContext(Dispatchers.IO) { trust.pairedPins() }
    suspend fun forget(peer: String): Boolean = withContext(Dispatchers.IO) { trust.forget(peer) }

    suspend fun showInvite(
        link: DesktopLanLocalLink,
        publish: suspend (Invite) -> Unit,
        consent: suspend (LanPairIdentity) -> Boolean,
    ): Boolean = once {
        withLanResource(link::bindListener) { server ->
            pairing.invite(requireNotNull(server), link::allowsPeer, { publish(Invite(it)) }, consent) != null
        }
    }

    suspend fun pairWithCode(
        link: DesktopLanLocalLink, host: String, port: Int, invitationId: String, code: String,
        consent: suspend (LanPairIdentity) -> Boolean,
    ): Boolean = pair(link, host, port, LanPairingCredential.fromCode(invitationId, code), consent)

    suspend fun pairWithQr(
        link: DesktopLanLocalLink, host: String, port: Int, qr: String,
        consent: suspend (LanPairIdentity) -> Boolean,
    ): Boolean = pair(link, host, port, LanPairingQr.parse(qr)?.let(LanPairingCredential::fromQr), consent)

    private suspend fun pair(
        link: DesktopLanLocalLink, host: String, port: Int, credential: LanPairingCredential?,
        consent: suspend (LanPairIdentity) -> Boolean,
    ): Boolean {
        if (credential == null) return false
        return once { pairing.connect(credential, { link.connect(host, port) }, consent) != null }
    }

    fun newSyncHint(peer: String): String = LanNearbySync.advertise(local.certificateSha256, peer)
    fun <T> syncEndpoint(endpoints: List<T>, peer: String, hint: (T) -> String): T? =
        LanNearbySync.select(endpoints, peer, local.certificateSha256, hint)

    suspend fun connectSync(
        link: DesktopLanLocalLink, peer: String, host: String, port: Int, includeWorks: Boolean = false,
    ): LanProgressImportResult = once {
        withTimeout(90_000) {
            requirePaired(peer)
            withLanResource({ link.connect(host, port) }) { opened ->
                val tcp = requireNotNull(opened)
                if (!link.allowsPeer(tcp.inetAddress)) throw IOException("The local link changed")
                exchange(tcp, peer, true, includeWorks)
            }
        }
    }

    suspend fun listenSync(
        link: DesktopLanLocalLink, peer: String, includeWorks: Boolean = false, publish: suspend (String, Int) -> Unit,
    ): LanProgressImportResult = once {
        withTimeout(90_000) {
            requirePaired(peer)
            withLanResource(link::bindListener) { opened ->
                val server = requireNotNull(opened)
                server.soTimeout = 500
                publish(link.address, server.localPort)
                var result: LanProgressImportResult? = null
                while (result == null) {
                    requirePaired(peer)
                    result = withLanResource({
                        try { server.accept() } catch (_: SocketTimeoutException) { null }
                    }) { tcp ->
                        if (tcp == null || !link.allowsPeer(tcp.inetAddress)) null
                        else acceptAuthenticatedOrNull { exchange(tcp, peer, false, includeWorks) }
                    }
                }
                result
            }
        }
    }

    private suspend fun requirePaired(peer: String) {
        check(withContext(Dispatchers.IO) { trust.trustedFingerprint(peer) } != null) { "Peer is not paired" }
    }

    private suspend fun exchange(tcp: Socket, peer: String, initiator: Boolean, includeWorks: Boolean): LanProgressImportResult =
        trust.exchangeProgress(tcp, manager.keyManagers, peer, initiator, library.forExchange(includeWorks), enabledOnlineSources)

    private suspend fun <T> once(block: suspend () -> T): T {
        check(active.tryLock()) { "A foreground LAN operation is already pending" }
        try { return block() } finally { active.unlock() }
    }
}
