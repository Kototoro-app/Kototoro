package org.skepsun.kototoro.remotelist.ui

/** Immutable snapshot used to label the first visible work without trusting its grid index. */
internal data class DirectPagePosition(
    val firstPage: Int = 1,
    val previousPage: Int? = null,
    val pageByContentId: Map<Long, Int> = emptyMap(),
)

/** Tracks the visible window of a catalogue with independent, one-based pages. */
internal class DirectPageWindow {

    private var firstPage = 1
    private var lastPage = 1
    private var previousExhausted = false
    private var pageByContentId: Map<Long, Int> = emptyMap()

    val previousPage: Int?
        get() = (firstPage - 1).takeIf { it >= 1 && !previousExhausted }

    fun position() = DirectPagePosition(firstPage, previousPage, pageByContentId)

    fun requestedPage(append: Boolean, jumpPage: Int?): Int = when {
        jumpPage != null -> jumpPage
        append && lastPage < Int.MAX_VALUE -> lastPage + 1
        append -> lastPage
        else -> firstPage
    }

    // For extensions, contentIds contains only IDs introduced by this page.
    fun accept(page: Int, append: Boolean, contentIds: List<Long> = emptyList()) {
        if (!append) {
            firstPage = page
            previousExhausted = false
            pageByContentId = emptyMap()
        }
        lastPage = page
        recordContentPages(page, contentIds)
    }

    fun acceptPrevious(page: Int, contentIds: List<Long>) {
        check(page == previousPage)
        if (contentIds.isEmpty()) {
            // A source can return the same page for unsupported indexes. Stop here instead of
            // offering the exact same empty/overlapping request again; a fresh query can retry.
            previousExhausted = true
        } else {
            firstPage = page
            recordContentPages(page, contentIds)
        }
    }

    private fun recordContentPages(page: Int, contentIds: List<Long>) {
        if (contentIds.isNotEmpty()) {
            pageByContentId = pageByContentId + contentIds.associateWith { page }
        }
    }

    fun reset() {
        firstPage = 1
        lastPage = 1
        previousExhausted = false
        pageByContentId = emptyMap()
    }

    fun canContinue(page: Int, hasNewItems: Boolean): Boolean = page < Int.MAX_VALUE && hasNewItems
}

/** Keep already displayed entries in place and prefer the first copy within the incoming page. */
internal fun <T> newDirectPageItems(
    current: List<T>,
    incoming: List<T>,
    idOf: (T) -> Long,
): List<T> {
    val seen = current.mapTo(HashSet(), idOf)
    return incoming.filter { seen.add(idOf(it)) }
}
