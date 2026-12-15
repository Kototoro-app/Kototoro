package org.skepsun.kototoro.core.library

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal
import org.skepsun.kototoro.sync.lan.ApprovedLanPeer
import org.skepsun.kototoro.sync.lan.LanPairIdentity

/** The LAN identity is separate from Drive, extension credentials, and Android backup. */
internal object AndroidLanDeviceIdentity {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "kototoro.lan-peer.v1"

    @Synchronized
    fun loadOrCreate(alias: String = ALIAS): X509ExtendedKeyManager {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        if (!store.containsAlias(alias)) {
            val validUntil = Calendar.getInstance().apply { add(Calendar.YEAR, 10) }.time
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .setCertificateSubject(X500Principal("CN=Kototoro LAN Peer"))
                .setCertificateNotBefore(Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -1) }.time)
                .setCertificateNotAfter(validUntil)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val certificate = store.getCertificate(alias) as X509Certificate
        val key = store.getKey(alias, null) as PrivateKey
        certificate.checkValidity()
        return IdentityManager(alias, key, certificate)
    }

    private class IdentityManager(
        private val identityAlias: String,
        private val key: PrivateKey,
        private val certificate: X509Certificate,
    ) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (supports(keyType)) arrayOf(identityAlias) else null

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            getClientAliases(keyType, issuers)

        override fun chooseClientAlias(
            keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?,
        ): String? = if (keyType?.any(::supports) == true) identityAlias else null

        override fun chooseServerAlias(
            keyType: String?, issuers: Array<out Principal>?, socket: Socket?,
        ): String? = if (supports(keyType)) identityAlias else null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == identityAlias) arrayOf(certificate) else null

        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == identityAlias) key else null

        private fun supports(keyType: String?): Boolean = keyType == "EC" || keyType == "EC_EC"
    }
}

/** Host boundary for pairing and new TLS sessions. Construct once per process, off the main thread. */
internal class AndroidLanTrust(context: Context, alias: String? = null) {
    private val keyManager = if (alias == null) AndroidLanDeviceIdentity.loadOrCreate()
        else AndroidLanDeviceIdentity.loadOrCreate(alias)
    private val certificate = requireNotNull(keyManager.getServerAliases("EC", null))
        .single().let { requireNotNull(keyManager.getCertificateChain(it)).single() }
    private val localPin = LanTlsPeerTransport.fingerprint(certificate).toHexString()
    private val trustDirectory = context.noBackupFilesDir.toPath().resolve("lan-trust")
    private val trust = if (alias == null) synchronized(AndroidLanTrust::class.java) {
        defaultStores.getOrPut(trustDirectory to localPin) { LanPeerTrustStore(trustDirectory, localPin) }
    } else LanPeerTrustStore(trustDirectory, localPin)

    fun localIdentity(name: String) = LanPairIdentity(name, localPin)

    fun syncHint(peer: String) = LanNearbySync.advertise(localPin, peer)
    fun syncEndpoint(endpoints: List<AndroidLanDiscovery.Endpoint>, peer: String) =
        LanNearbySync.select(endpoints, peer, localPin) { it.invitationId }

    fun localPairingLabel(): String = localPin.take(12)

    fun pairedPins(): List<String> = trust.pairedPins()

    fun grant(approved: ApprovedLanPeer) = trust.grant(approved)

    fun forget(peerFingerprint: String) = trust.forget(peerFingerprint)

    fun isPaired(peerFingerprint: String) = trust.trustedFingerprint(peerFingerprint) != null

    suspend fun authenticate(tcp: Socket, peerFingerprint: String, initiator: Boolean): TlsLanProgressChannel =
        trust.authenticate(tcp, arrayOf(keyManager), peerFingerprint, initiator)

    suspend fun exchangeProgress(
        tcp: Socket,
        peerFingerprint: String,
        initiator: Boolean,
        library: LibraryLanProgressSync,
        enabledOnlineSources: suspend () -> Set<String>,
    ) = trust.exchangeProgress(tcp, arrayOf(keyManager), peerFingerprint, initiator, library, enabledOnlineSources)

    private companion object {
        val defaultStores = mutableMapOf<Pair<java.nio.file.Path, String>, LanPeerTrustStore>()
    }
}
