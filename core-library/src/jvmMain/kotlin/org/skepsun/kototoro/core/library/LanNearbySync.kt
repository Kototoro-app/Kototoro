package org.skepsun.kototoro.core.library

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * A short-lived DNS-SD routing hint, NOT authentication. Pins are public certificate hashes.
 * A party knowing both can also create a hint. Never grant trust from DNS-SD or skip pinned TLS.
 * No peer names, stable identifiers, credentials or progress are advertised.
 */
object LanNearbySync {
    const val SERVICE_TYPE = "_kototoro-sync._tcp"
    private val random = SecureRandom()
    private val hexId = Regex("[0-9a-f]{32}")

    internal fun advertise(listener: String, client: String, now: Long = System.currentTimeMillis()): String {
        val nonce = ByteArray(8).also(random::nextBytes).toHexString()
        return nonce + tag(listener, client, nonce, now / 120_000)
    }

    internal fun matches(id: String, listener: String, client: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!hexId.matches(id)) return false
        val bucket = now / 120_000
        // Listener is open at most 90 s. Allow one adjacent bucket for boundaries/clock skew.
        return (bucket - 1..bucket + 1).any { tag(listener, client, id.take(16), it) == id.takeLast(16) }
    }

    /** Resolve at most one endpoint for an already selected pair. A hint never sets the transfer mode. */
    internal fun <T> select(endpoints: List<T>, listener: String, client: String, hint: (T) -> String): T? {
        val now = System.currentTimeMillis()
        return endpoints.singleOrNull { matches(hint(it), listener, client, now) }
    }

    private fun tag(listener: String, client: String, nonce: String, bucket: Long) =
        MessageDigest.getInstance("SHA-256")
            .digest("Kototoro:sync:1:$listener:$client:$nonce:$bucket".encodeToByteArray())
            .toHexString(0, 8)
}
