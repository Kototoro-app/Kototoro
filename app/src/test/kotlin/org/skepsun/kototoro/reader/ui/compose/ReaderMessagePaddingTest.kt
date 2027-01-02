package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderMessagePaddingTest {
    private val chapter = ReaderMessage(id = 1L, text = "Chapter 27", durationMillis = null)
    private val withActions = listOf(
        chapter.copy(actionLabel = "Undo"),
        chapter.copy(secondaryActionLabel = "Dismiss"),
        chapter.copy(actionLabel = "Undo", secondaryActionLabel = "Dismiss"),
    )

    @Test
    fun `chapter toast has equal horizontal padding in both directions`() {
        val padding = readerMessagePadding(chapter, isTv = false)
        for (direction in LayoutDirection.entries) {
            assertEquals(10.dp, padding.calculateLeftPadding(direction))
            assertEquals(10.dp, padding.calculateRightPadding(direction))
        }
    }

    @Test
    fun `either action keeps the compact trailing edge`() {
        for (message in withActions) {
            val padding = readerMessagePadding(message, isTv = false)
            assertEquals(10.dp, padding.calculateLeftPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, padding.calculateRightPadding(LayoutDirection.Ltr))
            assertEquals(0.dp, padding.calculateLeftPadding(LayoutDirection.Rtl))
            assertEquals(10.dp, padding.calculateRightPadding(LayoutDirection.Rtl))
        }
    }

    @Test
    fun `TV keeps both margins with and without actions`() {
        for (message in withActions + chapter) {
            val padding = readerMessagePadding(message, isTv = true)
            assertEquals(20.dp, padding.calculateLeftPadding(LayoutDirection.Ltr))
            assertEquals(20.dp, padding.calculateRightPadding(LayoutDirection.Ltr))
        }
    }
}
