package org.skepsun.kototoro.sync.lan

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

enum class LanPairingMethod { CODE, QR }

/**
 * A local invitation. Credentials are for the screen and an audited PAKE only, not for a
 * discovery record, a network request parameter, telemetry, or persistent storage.
 *
 * [clockMillis] is monotonic. A platform must supply system CSPRNG bytes through [randomBytes].
 * This class controls invitation lifetime, attempt limits and consent; it does not authenticate a peer.
 */
class LanPairingWindow(
    private val clockMillis: () -> Long,
    private val randomBytes: (Int) -> ByteArray,
) {
    private val lock = Mutex()
    private var invitation: Invitation? = null
    private var activeAttempt: Attempt? = null
    private var remaining = 0

    class Invitation internal constructor(
        val discoveryId: String,
        val displayedCode: String,
        val qrSecret: String,
        internal val expiresAt: Long,
    ) {
        override fun toString(): String = "LanPairingInvitation(redacted)"
    }

    class Attempt internal constructor(internal val password: String) {
        override fun toString(): String = "LanPairingAttempt(redacted)"
    }

    /** Creates or re-displays the current invitation. Reopening the same window is not a retry reset. */
    suspend fun show(): Invitation = lock.withLock {
        currentInvitation()?.let { return@withLock it }
        val random = randomBytes(16).also { require(it.size == 16) }
        val discoveryId = randomBytes(16).also { require(it.size == 16) }.toHexString()
        Invitation(discoveryId, createDisplayCode(), random.toHexString(), clockMillis() + INVITATION_MILLIS).also {
            invitation = it
            activeAttempt = null
            remaining = MAX_ATTEMPTS
        }
    }

    /**
     * Acquires the single handshake slot. [usePassword] runs the PAKE adapter; failed, timed-out
     * or cancelled handshakes must [finish] with false before another attempt can begin.
     * The handshakes and their timeouts are a responsibility of the transport adapter.
     */
    suspend fun begin(method: LanPairingMethod, discoveryId: String): Attempt? = lock.withLock {
        val current = currentInvitation() ?: return@withLock null
        if (current.discoveryId != discoveryId || remaining == 0 || activeAttempt != null) return@withLock null
        remaining--
        Attempt(when (method) {
            LanPairingMethod.CODE -> current.displayedCode
            LanPairingMethod.QR -> current.qrSecret
        }).also { activeAttempt = it }
    }

    fun <T> usePassword(attempt: Attempt, block: (String) -> T): T = block(attempt.password)

    internal suspend fun isActive(attempt: Attempt): Boolean = lock.withLock {
        currentInvitation() != null && activeAttempt === attempt
    }

    /** True only after successful authentication AND explicit confirmation by the receiver. */
    suspend fun finish(attempt: Attempt, authenticatedAndConfirmed: Boolean): Boolean = lock.withLock {
        if (currentInvitation() == null || activeAttempt !== attempt) return@withLock false
        activeAttempt = null
        if (!authenticatedAndConfirmed) return@withLock false
        invitation = null
        remaining = 0
        true
    }

    suspend fun cancel() = lock.withLock {
        invitation = null
        activeAttempt = null
        remaining = 0
    }

    private fun currentInvitation(): Invitation? = invitation?.takeIf { clockMillis() < it.expiresAt }

    private fun createDisplayCode(): String {
        // Rejection sampling prevents modulo bias. 16,000,000 is the largest multiple of 10^6
        // representable below 2^24. Use only an OS CSPRNG; never fall back to Kotlin Random.
        repeat(16) {
            val sample = randomBytes(3).also { require(it.size == 3) }
            val number = sample.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xff) }
            if (number < 16_000_000) return (number % 1_000_000).toString().padStart(6, '0')
        }
        error("Unable to sample a LAN pairing code")
    }

    companion object {
        fun create(): LanPairingWindow {
            val origin = TimeSource.Monotonic.markNow()
            return LanPairingWindow({ origin.elapsedNow().inWholeMilliseconds }, ::platformLanRandomBytes)
        }

        const val MAX_ATTEMPTS = 5
        const val INVITATION_MILLIS = 5 * 60 * 1000L
    }
}

internal expect fun platformLanRandomBytes(count: Int): ByteArray
