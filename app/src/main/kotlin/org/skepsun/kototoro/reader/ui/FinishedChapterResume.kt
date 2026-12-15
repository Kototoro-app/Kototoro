package org.skepsun.kototoro.reader.ui

import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.parsers.model.ContentChapter

/**
 * The saved percentage describes the entire work and can be rescaled after a tracker refresh.
 * Use the actual final page of the saved chapter, and stay in its release branch.
 */
internal fun nextChapterAfterFinishedPage(
    chapters: List<ContentChapter>,
    saved: ReaderState,
    pageCount: Int,
): ContentChapter? {
    if (pageCount <= 0 || saved.page != pageCount - 1) return null
    val current = chapters.firstOrNull { it.id == saved.chapterId } ?: return null
    if (!current.number.isFinite()) return null
    val sameRelease = chapters.filter { it.branch == current.branch }
    // A loose multi-chapter CBZ can assign zero to every chapter. Its archive
    // order is authoritative; equal numbers from a remote catalog may be repeats.
    if (current.isUnnumberedLocalChapter() && sameRelease.all { it.isUnnumberedLocalChapter() }) {
        val currentIndex = sameRelease.indexOfFirst { it.id == current.id }
        return sameRelease.asSequence().drop(currentIndex + 1).firstOrNull { it.id != current.id }
    }
    val order = compareBy(ContentChapter::volume, ContentChapter::number)
    return sameRelease.asSequence()
        .filter { it.number.isFinite() && order.compare(it, current) > 0 }
        .minWithOrNull(order)
}

private fun ContentChapter.isUnnumberedLocalChapter(): Boolean =
    source.isLocal && volume == 0 && number == 0f

/** Confirm the successor is readable before discarding the saved state. */
internal suspend fun resumeAfterFinishedChapter(
    chapters: List<ContentChapter>,
    saved: ReaderState,
    pageCount: Int,
    tryOpen: suspend (chapterId: Long) -> Boolean,
): ReaderState {
    val next = nextChapterAfterFinishedPage(chapters, saved, pageCount) ?: return saved
    if (!tryOpen(next.id)) return saved
    return ReaderState(chapterId = next.id, page = 0, scroll = 0)
}
