package org.skepsun.kototoro.core.library.sourcescore

/** What the platform key store could say about the stored upload secret. */
sealed interface SourceScoreUploadKeyState {
    /** The secret is present and could be opened. */
    class Present(val key: ByteArray) : SourceScoreUploadKeyState

    /** No secret is stored (yet). */
    data object NotFound : SourceScoreUploadKeyState

    /** The platform key store failed temporarily; the secret and withdrawal queue must be kept for a retry. */
    data object TransientUnavailable : SourceScoreUploadKeyState

    /** The stored secret cannot be opened any more (for example a restored file without its device key). */
    data object Corrupted : SourceScoreUploadKeyState
}

/**
 * Where the platform keeps the 32-byte upload secret. The Android implementation seals it with an Android Keystore
 * key; when that store is unavailable [isAvailable] is false and enabling upload must be refused rather than falling
 * back to plaintext.
 */
interface SourceScoreUploadKeyStore {
    fun isAvailable(): Boolean

    /** The stored key with the reason it cannot be read; distinguishes a missing key from temporary or permanent failures. */
    fun read(): SourceScoreUploadKeyState =
        readOrNull()?.let { SourceScoreUploadKeyState.Present(it) } ?: SourceScoreUploadKeyState.NotFound

    /** The key, or null when none is stored or it can no longer be unsealed. */
    fun readOrNull(): ByteArray? = (read() as? SourceScoreUploadKeyState.Present)?.key?.copyOf()

    /** The existing key or a freshly generated 32-byte key sealed by the platform store; null on failure. */
    fun getOrCreate(): ByteArray?

    /** Destroys the sealed key and its wrapping key. */
    fun delete()
}

/** Stands in for hosts without cryptographic storage (and for M2 tests that never upload). */
object UnavailableSourceScoreUploadKeyStore : SourceScoreUploadKeyStore {
    override fun isAvailable(): Boolean = false
    override fun read(): SourceScoreUploadKeyState = SourceScoreUploadKeyState.NotFound
    override fun readOrNull(): ByteArray? = null
    override fun getOrCreate(): ByteArray? = null
    override fun delete() = Unit
}

enum class SourceScoreUploadResult {
    /** Upload is turned off, so nothing was uploaded. */
    NOT_ENABLED,

    /** Nothing to do now: nothing pending, still backing off, or inside the six-hour spacing window. */
    NOT_DUE,

    /** Upload is on but no completed eligible day is waiting. */
    NO_DATA,

    /** 202: the day was accepted and recorded as uploaded. */
    UPLOADED,

    /** 400/413/415/422 or a second 403: the day will never be accepted; dropped without retrying. */
    DISCARDED,

    /** 429: wait for the server's Retry-After before trying again. */
    RATE_LIMITED,

    /** Authorization, adult/privacy conditions or the body changed before the POST; nothing was sent. */
    CANCELLED,

    /** 503, a network failure or a stale/unreadable `/v1/meta`: backed off and retried later. */
    FAILED,

    /**
     * The local upload/withdrawal bookkeeping could not be persisted. Distinct from a protocol failure: no new
     * request was sent (or the response could not be recorded), so the worker retries through WorkManager backoff
     * instead of scheduling another zero-delay run.
     */
    PERSIST_FAILED,

    /** One withdrawal day was accepted. The key is deleted when no day is left. */
    WITHDRAWN,

    /** A withdrawal day was refused permanently and removed from the queue. */
    WITHDRAW_DROPPED,

    /** A withdrawal day was refused; it stays queued with its failure state until it is withdrawn or expires. */
    WITHDRAW_REJECTED,

    /** The platform key store could not provide the secret; nothing was sent. */
    KEY_UNAVAILABLE,
}

/** The answer of a preview request: nothing pending, a temporary failure, or the exact body that would be sent. */
sealed interface SourceScoreUploadPreview {
    /** No completed eligible day is waiting right now. */
    data object Empty : SourceScoreUploadPreview

    /** Metadata, the platform key store or the authorization could not be read this time; try again later. */
    data class TransientError(val error: String? = null) : SourceScoreUploadPreview

    /** The UTF-8 JSON body the next upload would send. */
    data class Ready(val body: String) : SourceScoreUploadPreview
}
