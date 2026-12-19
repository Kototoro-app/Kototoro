package org.skepsun.kototoro.reader.ui

import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.reader.ui.pager.ReaderPage

/** One gesture, even when intermediate pages have already updated the reader's current state. */
internal class ReaderProgressSeek(val origin: ReaderState, pages: List<ReaderPage>) {
    var target = origin.page

    // A cached online image can still cause the pager to request uncached neighbours.
    private val offline = pages.all {
        it.chapterId != origin.chapterId || it.isChapterBreak || it.url.isLocalChapterUrl()
    }

    fun seek(
        index: Int,
        commit: Boolean,
        pages: List<ReaderPage>,
        recordJump: (ReaderState, ReaderState) -> Unit,
        switchPage: (Int) -> Unit,
    ) {
        if (!commit && !offline) return
        // Resolve against the latest window. It can gain adjacent chapters and break cards mid-drag.
        val position = pages.indexOfFirst {
            it.chapterId == origin.chapterId && it.index == index && !it.isChapterBreak
        }
        if (position < 0) return
        if (!commit && !pages[position].url.isLocalChapterUrl()) return
        if (commit && origin.page != index) {
            recordJump(origin, ReaderState(origin.chapterId, index, 0))
        }
        switchPage(position)
    }
}
