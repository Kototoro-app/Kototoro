package org.skepsun.kototoro.reader.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AdjacentChapterLoadTest {

    @Test
    fun `offline remote neighbor is deferred rather than treated as permanently absent`() {
        assertEquals(AdjacentChapterLoad.DEFERRED, adjacentChapterLoadBeforeFetching(false, true) { false })
        assertNull(adjacentChapterLoadBeforeFetching(false, false) { false })
    }

    @Test
    fun `offline downloaded neighbor can still load`() {
        assertNull(adjacentChapterLoadBeforeFetching(false, true) { true })
    }

    @Test
    fun `already loaded neighbor remains available offline`() {
        assertEquals(AdjacentChapterLoad.AVAILABLE, adjacentChapterLoadBeforeFetching(true, true) {
            error("An already loaded chapter does not need a disk lookup")
        })
    }
}
