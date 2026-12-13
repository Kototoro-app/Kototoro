package org.skepsun.kototoro.list.ui.model

import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.ListModelDiffCallback.Companion.PAYLOAD_ANYTHING_CHANGED
import org.skepsun.kototoro.list.ui.ListModelDiffCallback.Companion.PAYLOAD_PROGRESS_CHANGED
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

data class ContentGridModel(
    override val manga: Content,
    override val override: ContentOverride?,
    val subtitle: String? = null,
    override val counter: Int,
    override val id: Long = manga.id,
    val progress: ReadingProgress?,
    val isFavorite: Boolean,
    val isSaved: Boolean,
    override val isPinned: Boolean = false,
    override val metadataTrackingService: ScrobblerService? = null,
    override val scoreText: String? = null,
    override val readingStatus: ScrobblingStatus? = null,
    val recommendationReason: String? = null,
    override val folderSize: Int = 0,
    override val folderCoverItems: List<Content> = emptyList(),
    val useEpisodeCount: Boolean = false,
) : ContentListModel() {

    override fun getChangePayload(previousState: ListModel): Any? = when {
        previousState !is ContentGridModel || previousState.manga != manga -> null

        previousState.progress != progress -> PAYLOAD_PROGRESS_CHANGED
        previousState.subtitle != subtitle || previousState.recommendationReason != recommendationReason ||
            previousState.isFavorite != isFavorite ||
            previousState.isSaved != isSaved ||
            previousState.metadataTrackingService != metadataTrackingService ||
            previousState.scoreText != scoreText ||
            previousState.useEpisodeCount != useEpisodeCount ||
            previousState.readingStatus != readingStatus -> PAYLOAD_ANYTHING_CHANGED

        else -> super.getChangePayload(previousState)
    }
}
