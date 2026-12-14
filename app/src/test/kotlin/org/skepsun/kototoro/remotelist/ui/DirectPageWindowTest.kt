package org.skepsun.kototoro.remotelist.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun emptyOrRepeatedPagesAndIntegerBoundaryStopContinuation() {
        val window = DirectPageWindow()
        assertFalse(window.canContinue(52, hasNewItems = false))
        assertFalse(window.canContinue(Int.MAX_VALUE, hasNewItems = true))
        assertTrue(window.canContinue(Int.MAX_VALUE - 1, hasNewItems = true))
    }
}
