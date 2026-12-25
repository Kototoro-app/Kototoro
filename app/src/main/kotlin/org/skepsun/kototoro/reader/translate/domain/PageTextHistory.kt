package org.skepsun.kototoro.reader.translate.domain

import javax.inject.Inject
import javax.inject.Singleton

/** Remembers the recognized text of recent pages, so that a page can be translated knowing what was said before it. */
@Singleton
class PageTextHistory @Inject constructor() {
    private val previousPages = recentMap<Long>(MAX_ORDERED_PAGES)
    private val texts = recentMap<List<String>>(MAX_PAGES_WITH_TEXT)

    /** The pages of one chapter in reading order. */
    @Synchronized
    fun setChapterPages(pageIds: List<Long>) {
        pageIds.firstOrNull()?.let(previousPages::remove)
        pageIds.zipWithNext { previous, page -> previousPages[page] = previous }
    }

    @Synchronized
    fun record(pageId: Long, pageTexts: List<String>) {
        texts[pageId] = pageTexts
    }

    /** Lines from the few pages before this one in reading order, as far as they are known. */
    @Synchronized
    fun before(pageId: Long): List<String> {
        val pages = generateSequence(previousPages[pageId]) { previousPages[it] }.take(MAX_PAGES_BACK).toList()
        return pages.asReversed().flatMap { texts[it].orEmpty() }
    }

    /** The lines of [pageIds] as far as they are known. */
    @Synchronized
    fun textsOf(pageIds: List<Long>): List<String> = pageIds.flatMap { texts[it].orEmpty() }

    private fun <V> recentMap(limit: Int) = object : LinkedHashMap<Long, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, V>?) = size > limit
    }

    private companion object {
        const val MAX_PAGES_BACK = 3
        const val MAX_ORDERED_PAGES = 2000
        const val MAX_PAGES_WITH_TEXT = 64
    }
}
