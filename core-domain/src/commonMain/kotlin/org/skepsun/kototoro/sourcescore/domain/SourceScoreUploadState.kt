package org.skepsun.kototoro.sourcescore.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What voluntary upload and withdrawal remember on this device. Device-local, like the key and the tables: it names
 * days, never content, and is never part of a backup or settings sync.
 */
@Serializable
data class SourceScoreUploadState(
    /** Completed UTC days (days since the epoch) sent successfully; the last seven may be withdrawn. */
    @SerialName("uploaded_days") val uploadedDays: Set<Long> = emptySet(),
    /** Days refused permanently; kept so one bad batch is never retried forever. */
    @SerialName("discarded_days") val discardedDays: Set<Long> = emptySet(),
    /**
     * Days whose upload POST was persisted as sent before the response arrived, so it may have been accepted even
     * though this device never got the answer. Withdrawn conservatively together with [uploadedDays].
     */
    @SerialName("attempted_days") val attemptedDays: Set<Long> = emptySet(),
    /** Days still to withdraw with the current key; empty while upload is on. */
    @SerialName("withdraw_days") val withdrawDays: Set<Long> = emptySet(),
    /** Milliseconds of the last upload that was accepted; 0 before the first success. */
    @SerialName("last_upload_at") val lastUploadAt: Long = 0,
    /**
     * Requests included in the last accepted upload, computed from the final filtered and truncated batch.
     * Null means unknown: older local states did not record it (and no accepted upload was recorded yet).
     */
    @SerialName("last_upload_requests") val lastUploadRequests: Long? = null,
    /** Milliseconds of the last upload attempt, successful or not; 0 before the first attempt. */
    @SerialName("last_attempt_at") val lastAttemptAt: Long = 0,
    /** Milliseconds of the last request actually sent (upload or withdrawal), for pseudonym spacing. */
    @SerialName("last_submitted_at") val lastSubmittedAt: Long = 0,
    /** UTC day number of the last request actually sent, 0 before the first. */
    @SerialName("last_submitted_day") val lastSubmittedDay: Long = 0,
    /** Milliseconds before which nothing is sent (Retry-After, exponential backoff or withdrawal spacing). */
    @SerialName("next_attempt_at") val nextAttemptAt: Long = 0,
    @SerialName("failures") val failures: Int = 0,
    @SerialName("last_error") val lastError: String? = null,
) {

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The decoded state, or null when [text] is present but unreadable. */
        fun decodeOrNull(text: String?): SourceScoreUploadState? = try {
            text?.let { json.decodeFromString(serializer(), it) }
        } catch (_: IllegalArgumentException) {
            null
        }

        /** An unreadable state is a fresh one: the worst it costs is one batch uploaded again. */
        fun decode(text: String?): SourceScoreUploadState = decodeOrNull(text) ?: SourceScoreUploadState()
    }
}
