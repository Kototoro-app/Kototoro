package org.skepsun.kototoro.sourcescore.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class SourceScoreSyncError { NETWORK, HTTP, MALFORMED, UNSUPPORTED_SCHEMA, STORAGE }

/** What the score download remembers beside the `source_score` table. Device-local, like the table. */
@Serializable
data class SourceScoreSyncState(
    /** The region of the stored snapshot, and its ETag. */
    @SerialName("region") val region: String? = null,
    @SerialName("etag") val etag: String? = null,
    /** Unix seconds; 0 before the first snapshot. */
    @SerialName("generated_at") val generatedAt: Long = 0,
    @SerialName("priors") val priors: Map<String, Double> = emptyMap(),
    @SerialName("rows") val rows: Int = 0,
    /** Region effective samples by [regionSamplesKey], kept only to explain a failing source to the reader. */
    @SerialName("region_samples") val regionSamples: Map<String, Int> = emptyMap(),
    /** Milliseconds of the last answer, a 304 included. */
    @SerialName("checked_at") val checkedAt: Long = 0,
    @SerialName("next_attempt_at") val nextAttemptAt: Long = 0,
    @SerialName("failures") val failures: Int = 0,
    @SerialName("last_error") val lastError: SourceScoreSyncError? = null,
    /** The reader turned scores off and the table is not known to be empty yet. */
    @SerialName("cleanup_pending") val isCleanupPending: Boolean = false,
) {

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** One source may be scored in several media, so its id alone does not name an entry. */
        fun regionSamplesKey(source: String, medium: String): String = "$medium:$source"

        /** An unreadable state is a fresh one: the worst it costs is one full download. */
        fun decode(text: String?): SourceScoreSyncState = try {
            text?.let { json.decodeFromString(serializer(), it) }
        } catch (_: IllegalArgumentException) {
            null
        } ?: SourceScoreSyncState()
    }
}
