package org.skepsun.kototoro.reader.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderTopChromePolicyTest {
    @Test
    fun `only opted in large touch windows retain Back`() {
        assertTrue(shouldKeepReaderBack(true, 600, 600f, false))
        assertFalse(shouldKeepReaderBack(false, 800, 800f, false))
        assertFalse(shouldKeepReaderBack(true, 411, 800f, false))
        assertFalse(shouldKeepReaderBack(true, 800, 599f, false))
        assertFalse(shouldKeepReaderBack(true, 800, 800f, true))
    }

    @Test
    fun `eligible reader swaps full chrome for the same Back control`() {
        assertEquals(ReaderTopChrome.Full, resolveReaderTopChrome(true, true, false, false))
        assertEquals(ReaderTopChrome.BackOnly, resolveReaderTopChrome(false, true, false, false))
        assertEquals(ReaderTopChrome.Hidden, resolveReaderTopChrome(false, false, false, false))
    }

    @Test
    fun `panels hide opted in chrome without changing other touch layouts or TV`() {
        assertEquals(ReaderTopChrome.Hidden, resolveReaderTopChrome(false, true, true, false))
        assertEquals(ReaderTopChrome.Hidden, resolveReaderTopChrome(true, true, true, false))
        assertEquals(ReaderTopChrome.Full, resolveReaderTopChrome(true, false, true, false))
        assertEquals(ReaderTopChrome.Hidden, resolveReaderTopChrome(true, false, true, true))
    }
}
