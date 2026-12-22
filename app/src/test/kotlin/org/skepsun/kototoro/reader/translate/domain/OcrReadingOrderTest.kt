package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ReaderOcrQuality

class OcrReadingOrderTest {
    private data class Box(val x: Int, val y: Int)

    private fun order(language: String, vararg boxes: Box) =
        orderOcrRows(boxes.toList(), language, Box::x, Box::y) { 20 }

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
    fun `small text enlargement stays bounded and fast mode preserves narrow strips`() {
        assertEquals(2.0, ReaderOcrQuality.DETAILED.pageScale(600, 900))
        assertEquals(1.0, ReaderOcrQuality.DETAILED.pageScale(1200, 16000))
        assertEquals(1.0, ReaderOcrQuality.BALANCED.pageScale(600, 900))
        assertEquals(0.5, ReaderOcrQuality.FAST.pageScale(3000, 2000))
        assertEquals(1.0, ReaderOcrQuality.FAST.pageScale(32, 100000))
        assertEquals(1.0, ReaderOcrQuality.FAST.pageScale(-1, -1))
    }
}
