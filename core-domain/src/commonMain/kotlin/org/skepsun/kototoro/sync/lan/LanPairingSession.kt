package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Public transcript selector. A real PAKE must bind the version, invite ID and method. */
private fun validDiscoveryId(value: String): Boolean =
    value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }

class LanPairingContext(val discoveryId: String, val method: LanPairingMethod) {
    init { require(validDiscoveryId(discoveryId)) }
    val protocolLabel: String get() = "kototoro-lan/pair/v1:$discoveryId:${method.name}"
}

/** Never log or advertise this value. Hand it directly to the reviewed PAKE backend. */
class LanPairingCredential private constructor(val context: LanPairingContext, private val secret: String) {
    fun <T> useSecret(block: (String) -> T): T = block(secret)
    override fun toString(): String = "LanPairingCredential(redacted)"

    companion object {
        fun fromCode(discoveryId: String, code: String): LanPairingCredential? =
            if (validDiscoveryId(discoveryId) && isLanPairingCode(code)) {
                LanPairingCredential(LanPairingContext(discoveryId, LanPairingMethod.CODE), code)
            } else null

        fun fromQr(qr: LanPairingQr): LanPairingCredential = qr.usePassword {
            LanPairingCredential(LanPairingContext(qr.discoveryId, LanPairingMethod.QR), it)
        }

        internal fun forResponder(context: LanPairingContext, attempt: LanPairingWindow.Attempt) =
            LanPairingCredential(context, attempt.password)
    }
}

interface LanPairingBootstrap : AuthenticatedLanPairingChannel {
    /** Idempotent; abort pending network operations. */
    fun close()
}

/**
 * A platform must supply a reviewed, confidential, key-confirmed PAKE. Null indicates an
 * unauthenticated or rejected handshake. No caller may substitute pre-pairing plaintext,
 * an ordinary TLS socket, or compare/hash the short code on the wire.
 */
fun interface LanPairingAuthenticator {
    suspend fun authenticate(credential: LanPairingCredential, initiator: Boolean): LanPairingBootstrap?
}

object LanPairingSession {
    private const val HANDSHAKE_MS = 12_000L

    suspend fun initiate(
        credential: LanPairingCredential,
        authenticator: LanPairingAuthenticator,
        local: LanPairIdentity,
        approve: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = run(credential, authenticator, true, local, approve)

    suspend fun respond(
        context: LanPairingContext,
        window: LanPairingWindow,
        authenticator: LanPairingAuthenticator,
        local: LanPairIdentity,
        approve: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? {
        val attempt = window.begin(context.method, context.discoveryId) ?: return null
        var committed = false
        try {
            val approved = run(LanPairingCredential.forResponder(context, attempt), authenticator, false, local) {
                window.isActive(attempt) && approve(it) && window.isActive(attempt)
            }
            committed = window.finish(attempt, approved != null)
            return approved?.takeIf { committed }
        } finally {
            if (!committed) withContext(NonCancellable) { window.finish(attempt, false) }
        }
    }

    private suspend fun run(
        credential: LanPairingCredential,
        authenticator: LanPairingAuthenticator,
        initiator: Boolean,
        local: LanPairIdentity,
        approve: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? {
        // Capture ownership before leaving withTimeoutOrNull, which can lose a result on cancellation.
        var channel: LanPairingBootstrap? = null
        try {
            if (withTimeoutOrNull(HANDSHAKE_MS) {
                    channel = authenticator.authenticate(credential, initiator)
                    channel != null
                } != true) return null
            return LanPairingConsent.exchange(requireNotNull(channel), initiator, local, approve)
        } finally {
            channel?.close()
        }
    }
}
