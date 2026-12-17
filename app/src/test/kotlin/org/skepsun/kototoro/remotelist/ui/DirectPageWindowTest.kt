package org.skepsun.kototoro.remotelist.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DirectPageWindowTest {

    @Test
    fun successfulJumpReplacesTheWindowAndAppendsTheNextPage() {
        val window = DirectPageWindow()
        assertEquals(1, window.requestedPage(append = false, jumpPage = null))
        assertEquals(52, window.requestedPage(append = false, jumpPage = 52))
        window.accept(52, append = false)
        assertEquals(53, window.requestedPage(append = true, jumpPage = null))
        window.accept(53, append = true)
        assertEquals(52, window.requestedPage(append = false, jumpPage = null))
    }

    @Test
    fun failedJumpDoesNotChangeRefreshOrContinuationAndNewFilterResetsBoth() {
        val window = DirectPageWindow()
        window.accept(7, append = false)
        window.accept(8, append = true)
        assertEquals(300, window.requestedPage(append = false, jumpPage = 300))
        assertEquals(7, window.requestedPage(append = false, jumpPage = null))
        assertEquals(9, window.requestedPage(append = true, jumpPage = null))
        window.reset()
        assertEquals(1, window.requestedPage(append = false, jumpPage = null))
    }

    @Test
    fun prependingPreservesCurrentWorkOriginsAndForwardContinuation() {
        val window = DirectPageWindow()
        window.accept(3, append = false, contentIds = listOf(30L, 31L))
        window.accept(4, append = true, contentIds = listOf(40L))
        assertEquals(2, window.previousPage)
        window.acceptPrevious(2, listOf(20L))

        assertEquals(2, window.requestedPage(append = false, jumpPage = null))
        assertEquals(5, window.requestedPage(append = true, jumpPage = null))
        assertEquals(mapOf(20L to 2, 30L to 3, 31L to 3, 40L to 4), window.position().pageByContentId)
        assertEquals(1, window.previousPage)

        window.acceptPrevious(1, listOf(10L))
        assertNull(window.previousPage)
        assertEquals(5, window.requestedPage(append = true, jumpPage = null))
    }

    @Test
    fun previousPagePreservesExistingCardAndOnlyPrependsNewIdsInSourceOrder() {
        val current = listOf(30L to "Current cover", 31L to "Next cover")
        val incoming = listOf(21L to "First new", 30L to "Duplicate", 20L to "Second new", 21L to "Repeated")
        val added = newDirectPageItems(current, incoming) { it.first }
        assertEquals(listOf(incoming[0], incoming[2]) + current, added + current)
        assertEquals(emptyList<Pair<Long, String>>(), newDirectPageItems(current, listOf(incoming[1])) { it.first })
    }

    @Test
    fun emptyOrDuplicateOnlyPreviousPageDoesNotDisturbExistingWindow() {
        val window = DirectPageWindow()
        window.accept(5, append = false, contentIds = listOf(50L))
        window.acceptPrevious(4, emptyList())

        assertNull(window.previousPage)
        assertEquals(5, window.position().firstPage)
        assertEquals(mapOf(50L to 5), window.position().pageByContentId)
        assertEquals(6, window.requestedPage(append = true, jumpPage = null))

        window.accept(5, append = false, contentIds = listOf(51L))
        assertEquals(4, window.previousPage)
        assertEquals(mapOf(51L to 5), window.position().pageByContentId)
        window.reset()
        assertEquals(DirectPagePosition(), window.position())
    }

    @Test
    fun emptyOrRepeatedPagesAndIntegerBoundaryStopContinuation() {
        val window = DirectPageWindow()
        assertFalse(window.canContinue(52, hasNewItems = false))
        assertFalse(window.canContinue(Int.MAX_VALUE, hasNewItems = true))
        assertTrue(window.canContinue(Int.MAX_VALUE - 1, hasNewItems = true))
    }
}
