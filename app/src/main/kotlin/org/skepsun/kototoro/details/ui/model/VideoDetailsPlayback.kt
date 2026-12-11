package org.skepsun.kototoro.details.ui.model

import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.reader.ui.ReaderState

internal data class VideoDetailsPlayback(
    val chapter: ContentChapter,
    val episodeCount: Int,
    val history: ContentHistory?,
) {
    val state: ReaderState
        get() = history?.let(::ReaderState) ?: ReaderState(chapter.id, 0, 0)

    val progress: Float?
        get() = history?.scroll?.takeIf { it in 1..10_000 }?.div(10_000f)
}

/** Same selection for the cinema card and the details player launch, independent of chapter-list UI order. */
internal fun resolveVideoDetailsPlayback(
    chapters: List<ContentChapter>,
    branch: String?,
    history: ContentHistory?,
): VideoDetailsPlayback? {
    val resumedChapter = history?.let { saved ->
        chapters.firstOrNull { it.id == saved.chapterId && it.branch == branch }
    }
    val target = resumedChapter ?: chapters.firstOrNull { it.branch == branch }
        ?: chapters.firstOrNull() ?: return null
    val count = chapters.count { it.branch == target.branch && it.volume == target.volume }
    return VideoDetailsPlayback(target, count, history.takeIf { resumedChapter != null })
}
