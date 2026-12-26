package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OcrReadingOrderTest {
    private data class Box(val x: Int, val y: Int, val height: Int = 20)

    private fun order(language: String, vararg boxes: Box) =
        orderOcrRows(boxes.toList(), language, Box::x, Box::y, Box::height)

    @Test
    fun `row order follows source even with uneven baselines`() {
        val left = Box(20, 26)
        val right = Box(80, 22)
        val next = Box(95, 60)
        assertEquals(listOf(left, right, next), order("en", next, right, left))
        assertEquals(listOf(right, left, next), order("ar-SA", left, next, right))
        assertEquals(listOf(right, left, next), order("ja", next, left, right))
    }

    @Test
    fun `offsets cannot chain across rows`() {
        val a = Box(30, 10)
        val b = Box(40, 17)
        val c = Box(10, 23)
        assertEquals(listOf(a, b, c), order("en", c, b, a))
    }

    @Test
    fun `manga columns side by side read right to left even when the left one starts higher`() {
        // Two tall bubbles of vertical text at about the same height, the left one a little higher, and a caption
        // further down: the right bubble comes first.
        val left = Box(x = 220, y = 255, height = 300)
        val right = Box(x = 850, y = 265, height = 260)
        val caption = Box(x = 900, y = 1000, height = 280)
        assertEquals(listOf(right, left, caption), order("ja", left, caption, right))
    }
}
