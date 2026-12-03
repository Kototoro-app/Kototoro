package org.skepsun.kototoro.tracker.ui.feed

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracker.ui.feed.model.FeedItem
import org.skepsun.kototoro.tracker.ui.feed.model.selectedFeedLogIds
import java.time.Instant

class FeedSelectionTest {

    @Test
    fun `selection acts on captured rows including grouped updates`() {
        val loaded = (1L..200L).map { row(it, listOf(it, it + 1)) } + row(-1L, listOf(-1L))
        val hidden = row(400L, listOf(400L))

        assertEquals((1L..201L).toSet(), loaded.selectedFeedLogIds())
        assertEquals(setOf(400L), listOf(hidden).selectedFeedLogIds())
    }

    private fun row(id: Long, logIds: List<Long>) = FeedItem(
        id = id,
        entityId = null,
        preferredLocalMangaId = null,
        override = null,
        manga = mockk(),
        createdAt = Instant.EPOCH,
        count = logIds.size,
        isNew = true,
        logIds = logIds,
    )
}
