package org.skepsun.kototoro.core.ui.chapters

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MissingChapterCountsTest {

    private fun gaps(vararg numbers: Float, volumes: IntArray = IntArray(numbers.size)) =
        missingChapterCounts(numbers.indices.toList(), { numbers[it] }, { volumes[it] })

    @Test
    fun `five then ten misses four`() {
        assertEquals(mapOf(5 to 4), gaps(1f, 2f, 3f, 4f, 5f, 10f))
    }

    @Test
    fun `descending lists report the same gap`() {
        assertEquals(mapOf(2 to 3), gaps(10f, 9f, 5f, 4f, 3f, 2f, 1f))
    }

    @Test
    fun `decimal chapters and consecutive numbers are not gaps`() {
        assertEquals(emptyMap<Int, Int>(), gaps(1f, 5f, 5.5f, 6f, 7f).filterKeys { it != 1 })
    }

    @Test
    fun `numbering that restarts per volume is skipped`() {
        assertEquals(emptyMap<Int, Int>(), gaps(1f, 9f, 1f, 2f, volumes = intArrayOf(1, 1, 2, 2)).filterKeys { it == 2 })
    }

    @Test
    fun `unnumbered chapters never report a gap`() {
        assertEquals(emptyMap<Int, Int>(), gaps(0f, 5f, 0f, 10f))
    }

    @Test
    fun `chapters below the first listed one are reported`() {
        assertEquals(mapOf(0 to 2), gaps(3f, 4f, 5f))
        assertEquals(mapOf(3 to 2), gaps(5f, 4f, 3f))
        assertEquals(emptyMap<Int, Int>(), gaps(1f, 2f, 3f))
    }
}
