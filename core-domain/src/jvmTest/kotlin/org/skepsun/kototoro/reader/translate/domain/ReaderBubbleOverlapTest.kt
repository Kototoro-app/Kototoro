package org.skepsun.kototoro.reader.translate.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderBubbleOverlapTest {
    private fun rect(left: Int, top: Int, right: Int, bottom: Int) =
        TextRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private fun kept(vararg boxes: ReaderBubbleOverlapBox) =
        ReaderBubbleOverlap.suppressSparseOverlaps(boxes.toList()).keptIndices

    private val sparse = ReaderBubbleOverlapBox(7, rect(0, 0, 300, 300), rect(100, 130, 200, 170))
    private val full = ReaderBubbleOverlapBox(3, rect(90, 100, 210, 200), rect(95, 105, 205, 195))

    @Test
    fun `mostly empty box over a fuller one goes whichever comes first`() {
        assertEquals(listOf(3), kept(sparse, full))
        assertEquals(listOf(3), kept(full, sparse))
        val removed = ReaderBubbleOverlap.suppressSparseOverlaps(listOf(full, sparse)).removed.single()
        assertEquals(7, removed.index)
        assertEquals(sparse.background, removed.background)
    }

    @Test
    fun `text filling its large box keeps both`() {
        assertEquals(listOf(7, 3), kept(sparse.copy(content = rect(10, 10, 290, 290)), full))
    }

    @Test
    fun `touching and slightly overlapping neighbours stay`() {
        val left = ReaderBubbleOverlapBox(0, rect(0, 0, 22, 201), rect(2, 90, 20, 110))
        val touching = ReaderBubbleOverlapBox(1, rect(22, 0, 44, 201), rect(23, 5, 43, 196))
        val slight = ReaderBubbleOverlapBox(2, rect(40, 0, 62, 201), rect(41, 5, 61, 196))
        assertEquals(listOf(0, 1, 2), kept(left, touching, slight))
    }

    @Test
    fun `original indices survive gaps`() {
        val apart = ReaderBubbleOverlapBox(12, rect(500, 500, 600, 600), rect(505, 505, 595, 595))
        assertEquals(listOf(3, 12), kept(full, sparse, apart))
        assertEquals(listOf(7), kept(sparse))
        assertEquals(emptyList<Int>(), kept())
    }
}
