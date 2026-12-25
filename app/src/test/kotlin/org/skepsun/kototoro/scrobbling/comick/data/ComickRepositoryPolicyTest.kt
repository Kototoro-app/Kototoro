package org.skepsun.kototoro.scrobbling.comick.data

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity

class ComickRepositoryPolicyTest {
    @Test fun `local row key is not a truncated remote id`() {
        val first = 1L shl 45
        val second = first + (1L shl 32)
        val existing = listOf(row(first, 1))
        assertEquals(1, allocateComickRowId(existing, first))
        assertEquals(2, allocateComickRowId(existing, second))
        assertEquals(3, allocateComickRowId(existing + row(second, 2), first + 1))
    }

    @Test fun `a corrupted reused local id is not reused for another identity`() {
        assertEquals(2, allocateComickRowId(listOf(row(1, 1), row(2, 1)), 1))
    }

    @Test fun `explicit progress preserves fractional string and rejects invalid numbers`() {
        assertTrue(isComickExplicitProgress("12.50"))
        assertTrue(isComickExplicitProgress("0"))
        assertTrue(isComickExplicitProgress("0.5"))
        listOf("", "-1", "1e4", "1.2.3", "NaN", "1,5", "1/2", "1".repeat(33)).forEach {
            assertFalse(isComickExplicitProgress(it), it)
        }
    }

    private fun row(target: Long, id: Int) = ScrobblingEntity(
        scrobbler = 11, id = id, mangaId = 0, targetId = target, status = "READING",
        chapter = 0, comment = null, rating = 0f, mediaType = "manga",
    )
}
