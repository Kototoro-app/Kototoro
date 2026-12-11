package org.skepsun.kototoro.download.ui.dialog

import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.video.player.MeasuredVideoSize

internal data class VideoBatchLibrary(
    val work: Content,
    val episodes: List<ContentChapter>,
    val preferredLine: String?,
    val resumeEpisodeId: Long?,
) {
    val lines: List<String?> = episodes.map { it.branch }.distinct()
}

internal enum class VideoBatchRange { ALL, FIRST, FROM_PROGRESS }

internal data class VideoBatchPlan(val library: VideoBatchLibrary, val episodes: List<ContentChapter>) {
    val lines: List<String?> = episodes.map { it.branch }.distinct()
}

internal data class VideoBatchSubtitle(val key: String, val label: String)

internal data class VideoBatchProbe(
    val subtitles: List<VideoBatchSubtitle> = emptyList(),
    val sizes: List<MeasuredVideoSize> = emptyList(),
    val sampleWithoutMatch: Int = 0,
)

internal fun <T> representativeDownloadEpisodes(episodes: List<T>): List<T> =
    if (episodes.size <= 3) episodes else listOf(episodes.first(), episodes[episodes.size / 2], episodes.last())

internal fun VideoBatchLibrary.plan(
    selectedIds: Set<Long>?,
    allLines: Boolean,
    line: String?,
    range: VideoBatchRange,
    count: Int,
): VideoBatchPlan {
    val ordered = episodes.distinctBy { it.id }
    val result = if (selectedIds != null) {
        ordered.filter { it.id in selectedIds }
    } else {
        val scoped = if (allLines) ordered else ordered.filter { it.branch == line }
        when (range) {
            VideoBatchRange.ALL -> scoped
            VideoBatchRange.FIRST -> scoped.take(count.coerceAtLeast(0))
            VideoBatchRange.FROM_PROGRESS -> {
                val resume = scoped.indexOfFirst { it.id == resumeEpisodeId }
                scoped.drop(resume.coerceAtLeast(0))
            }
        }
    }
    return VideoBatchPlan(this, result)
}
