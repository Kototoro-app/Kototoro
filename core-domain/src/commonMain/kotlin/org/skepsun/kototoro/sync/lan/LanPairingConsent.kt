package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LanPairIdentity(val name: String, val certificateSha256: String)

/** Capability issued only after both peers approve over an authenticated pairing channel. */
class ApprovedLanPeer internal constructor(
    val localCertificateSha256: String,
    val identity: LanPairIdentity,
)

/** Confidential, integrity-checked channel after a successful QR/code PAKE, before trust exists. */
interface AuthenticatedLanPairingChannel {
    suspend fun sendIdentity(payload: ByteArray)
    suspend fun receiveIdentity(maxBytes: Int): ByteArray
    suspend fun sendDecision(approved: Boolean)
    suspend fun receiveDecision(): Boolean
}

/**
 * Adds mutual user consent to the authenticated bootstrap. Only the returned identity may be
 * persisted by the host. No history or settings are sent over the pairing channel.
 */
object LanPairingConsent {
    const val MAX_IDENTITY_BYTES = 1024
    private const val CONFIRMATION_TIMEOUT_MS = 60_000L
    private val fingerprint = Regex("[a-f0-9]{64}")

    suspend fun exchange(
        channel: AuthenticatedLanPairingChannel,
        initiator: Boolean,
        local: LanPairIdentity,
        confirm: suspend (LanPairIdentity) -> Boolean,
    ): ApprovedLanPeer? = withTimeout(CONFIRMATION_TIMEOUT_MS) {
        val localData = encode(local)
        val remote = if (initiator) {
            channel.sendIdentity(localData)
            receive(channel)
        } else {
            val remote = receive(channel)
            channel.sendIdentity(localData)
            remote
        }
        require(remote.certificateSha256 != local.certificateSha256) { "Cannot pair this device with itself" }
        if (initiator) {
            val approved = confirm(remote)
            channel.sendDecision(approved)
            val remoteApproved = channel.receiveDecision()
            if (approved && remoteApproved) ApprovedLanPeer(local.certificateSha256, remote) else null
        } else {
            val remoteApproved = channel.receiveDecision()
            val approved = remoteApproved && confirm(remote)
            channel.sendDecision(approved)
            if (approved && remoteApproved) ApprovedLanPeer(local.certificateSha256, remote) else null
        }
    }

    private fun encode(identity: LanPairIdentity): ByteArray {
        validate(identity)
        return Json.encodeToString(LanPairIdentity.serializer(), identity).encodeToByteArray()
            .also { require(it.size <= MAX_IDENTITY_BYTES) }
    }

    private suspend fun receive(channel: AuthenticatedLanPairingChannel): LanPairIdentity {
        val payload = channel.receiveIdentity(MAX_IDENTITY_BYTES)
        require(payload.size in 1..MAX_IDENTITY_BYTES)
        return Json.decodeFromString(
            LanPairIdentity.serializer(),
            payload.decodeToString(throwOnInvalidSequence = true),
        ).also(::validate)
    }

    private fun validate(identity: LanPairIdentity) {
        require(identity.name.isNotBlank() && identity.name.length <= 64 &&
            identity.name.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
        require(fingerprint.matches(identity.certificateSha256))
    }
}
