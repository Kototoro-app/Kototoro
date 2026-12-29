package org.skepsun.kototoro.core.library.sourcescore

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.kotlincrypto.hash.sha2.SHA256
import org.skepsun.kototoro.sourcescore.SourceScoreApi

/**
 * The cryptography of voluntary source-score upload (design 1.4 and 2.3): a daily pseudonym from the device's secret
 * and the proof of work that binds a batch to its day, pseudonym and bytes.
 *
 * HMAC-SHA256 is RFC 2104 over the SHA-256 already in this module; no new crypto dependency is introduced.
 */
object SourceScoreCrypto {

    const val SECRET_BYTES = 32
    const val MAX_POW_BITS = SourceScoreApi.MAX_POW_BITS

    private const val HMAC_BLOCK_BYTES = 64
    private const val RID_PREFIX = "kototoro-source-score/v1|"

    /** RFC 2104 HMAC-SHA256. */
    fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val block = ByteArray(HMAC_BLOCK_BYTES)
        if (key.size > HMAC_BLOCK_BYTES) {
            SHA256().digest(key).copyInto(block, 0, 0, 32)
        } else {
            key.copyInto(block)
        }
        val inner = ByteArray(HMAC_BLOCK_BYTES + message.size)
        val outer = ByteArray(HMAC_BLOCK_BYTES + 32)
        for (i in 0 until HMAC_BLOCK_BYTES) {
            inner[i] = (block[i].toInt() xor 0x36).toByte()
            outer[i] = (block[i].toInt() xor 0x5c).toByte()
        }
        message.copyInto(inner, HMAC_BLOCK_BYTES)
        SHA256().digest(inner).copyInto(outer, HMAC_BLOCK_BYTES)
        return SHA256().digest(outer)
    }

    /**
     * The day's pseudonym: `hex(HMAC-SHA256(secret, "kototoro-source-score/v1|" + day)[0..16])`. Nothing links two
     * days without the device's key, which never leaves it.
     */
    fun rid(secret: ByteArray, day: String): String {
        require(secret.size == SECRET_BYTES) { "source score secret must be $SECRET_BYTES bytes" }
        val mac = hmacSha256(secret, (RID_PREFIX + day).encodeToByteArray())
        return hex(mac.copyOfRange(0, 16))
    }

    /** Stable identifier of a stored key, so a preview or request can tell when the key was replaced. */
    fun keyFingerprint(secret: ByteArray): String = hex(SHA256().digest(secret))

    /**
     * Finds the smallest decimal nonce whose
     * `SHA-256("kss1|" + day + "|" + rid + "|" + hex(SHA-256(body)) + "|" + nonce)` starts with [bits] zero bits.
     *
     * Checks for cancellation every 4,096 hashes. Difficulties above [MAX_POW_BITS] are refused: the service promises
     * at most that much, and a low-end phone must not be asked for more.
     */
    suspend fun pow(
        day: String,
        rid: String,
        body: ByteArray,
        bits: Int,
        onIteration: ((Long) -> Unit)? = null,
    ): String {
        require(bits in 0..MAX_POW_BITS) { "proof-of-work difficulty out of range: $bits" }
        if (bits <= 0) return "0"
        val bodyHash = hex(SHA256().digest(body))
        val prefix = SHA256().apply { update("kss1|$day|$rid|$bodyHash|".encodeToByteArray()) }
        var nonce = 0L
        while (true) {
            if (nonce and 0xFFF == 0L) {
                currentCoroutineContext().ensureActive()
                onIteration?.invoke(nonce)
            }
            val digest = prefix.copy().apply { update(nonce.toString().encodeToByteArray()) }.digest()
            if (leadingZeroBits(digest) >= bits) return nonce.toString()
            nonce++
        }
    }

    /** Server-side check in client form, for tests and self-checks. */
    fun verify(day: String, rid: String, body: ByteArray, nonce: String, bits: Int): Boolean {
        require(bits in 0..MAX_POW_BITS) { "proof-of-work difficulty out of range: $bits" }
        if (bits <= 0) return true
        if (nonce.length !in 1..20 || !nonce.all { it in '0'..'9' }) return false
        val bodyHash = hex(SHA256().digest(body))
        val digest = SHA256().digest("kss1|$day|$rid|$bodyHash|$nonce".encodeToByteArray())
        return leadingZeroBits(digest) >= bits
    }

    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            append(HEX[value ushr 4])
            append(HEX[value and 0x0F])
        }
    }

    private fun leadingZeroBits(hash: ByteArray): Int {
        var count = 0
        for (byte in hash) {
            val value = byte.toInt() and 0xFF
            if (value == 0) {
                count += 8
            } else {
                return count + value.countLeadingZeroBits() - (Int.SIZE_BITS - 8)
            }
        }
        return count
    }

    private const val HEX = "0123456789abcdef"
}
