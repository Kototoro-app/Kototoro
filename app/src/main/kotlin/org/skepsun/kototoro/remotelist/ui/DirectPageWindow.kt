package org.skepsun.kototoro.remotelist.ui

/** Tracks the visible window of a catalogue with independent, one-based pages. */
internal class DirectPageWindow {

    private var firstPage = 1
    private var lastPage = 1

    fun requestedPage(append: Boolean, jumpPage: Int?): Int = when {
        jumpPage != null -> jumpPage
        append -> lastPage + 1
        else -> firstPage
    }

    // Called only after a current, non-empty result is accepted.
    fun accept(page: Int, append: Boolean) {
        if (!append) firstPage = page
        lastPage = page
    }

    fun reset() {
        firstPage = 1
        lastPage = 1
    }

    fun canContinue(page: Int, hasNewItems: Boolean): Boolean = page < Int.MAX_VALUE && hasNewItems
}
