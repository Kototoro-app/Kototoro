package org.skepsun.kototoro.history.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HistoryChapterLabelTest {

    private fun label(title: String?, number: Float, volume: Int = 0) =
        historyChapterLabel(title, number, volume) { vol, num -> if (vol != null) "Vol $vol Ch $num" else "Ch $num" }

    @Test
    fun `number and name are joined`() {
        assertEquals("Ch 12 · The Gate", label("The Gate", 12f))
        assertEquals("Vol 2 Ch 3.5 · Extra", label("Extra", 3.5f, volume = 2))
    }

    @Test
    fun `a name that already says the number is not prefixed`() {
        assertEquals("Chapter 12: The Gate", label("Chapter 12: The Gate", 12f))
        assertEquals("第012话", label("第012话", 12f))
        // Other numbers containing the same digits do not count.
        assertEquals("Ch 1 · Year 2112", label("Year 2112", 1f))
        assertEquals("Ch 1 · Part 1.5", label("Part 1.5", 1f))
    }

    @Test
    fun `missing parts degrade without placeholders`() {
        assertEquals("Prologue", label(" Prologue ", 0f))
        assertEquals("Ch 7", label("  ", 7f))
        assertNull(label(null, -1f))
        assertNull(label("", Float.NaN))
    }
}
