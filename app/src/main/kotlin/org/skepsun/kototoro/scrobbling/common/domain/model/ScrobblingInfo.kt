package org.skepsun.kototoro.scrobbling.common.domain.model

import org.skepsun.kototoro.list.ui.ListModelDiffCallback
import org.skepsun.kototoro.list.ui.model.ListModel

data class ScrobblingInfo(
    val scrobbler: ScrobblerService,
    val preferredLocalMangaId: Long? = null,
    val mangaId: Long,
    val targetId: Long,
    val status: ScrobblingStatus?,
    val chapter: Int,
    val comment: String?,
    val rating: Float,
    val title: String,
    val coverUrl: String,
    val description: CharSequence?,
    val externalUrl: String,
    val mediaType: String? = null,
    val titleVariants: Map<String, String> = emptyMap(),
    val rawProgress: String? = null,
    val rawVolume: String? = null,
) : ListModel {

    fun displayTitle(): String = org.skepsun.kototoro.tracking.discovery.domain.AndroidTrackerTitles.display(title, titleVariants)

    override fun areItemsTheSame(other: ListModel): Boolean {
        return other is ScrobblingInfo && other.identityKey() == identityKey()
    }

    /**
     * Stable identity used for list diffing and for Compose LazyColumn item keys.
     * It must be unique for every distinct [ScrobblingInfo] in a list: the same
     * `scrobblings` table row can be duplicated in the database (rows differ only
     * in the PK columns `id`), so the key intentionally covers every
     * field that distinguishes one scrobbling entry from another. Failing to keep
     * this unique crashes LazyColumn with "Key was already used".
     */
    fun identityKey(): String = buildString {
        append("info:")
        append(scrobbler.id)
        append(':')
        append(preferredLocalMangaId)
        append(':')
        append(targetId)
        append(':')
        append(mangaId)
        append(':')
        append(mediaType)
    }

    override fun getChangePayload(previousState: ListModel): Any? = when {
        previousState !is ScrobblingInfo -> null
        previousState.status != status || previousState.rating != rating -> ListModelDiffCallback.PAYLOAD_ANYTHING_CHANGED
        else -> super.getChangePayload(previousState)
    }
}
