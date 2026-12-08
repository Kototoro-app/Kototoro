package org.skepsun.kototoro.history.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.list.ui.compose.contentListItemKey
import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.parsers.model.Content

class HistoryListSectionsTest {

    private fun card(id: Long) = ContentCompactListModel(
        manga = Content(
            id = id,
            title = "Work $id",
            altTitles = emptySet(),
            url = "",
            publicUrl = "",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            largeCoverUrl = null,
            description = null,
            chapters = null,
            source = ContentSource("TEST"),
            sourceData = null,
        ),
        override = null,
        subtitle = null,
        counter = 0,
    )

    private fun header(id: String, isCollapsible: Boolean = true) =
        CollapsibleListHeader(text = id, isCollapsible = isCollapsible, groupId = id)

    private fun listing(isCollapsible: Boolean = true) = HistoryListing(
        leading = emptyList(),
        sections = listOf(
            HistorySection(header("recent", isCollapsible), listOf(card(1), card(2))),
            HistorySection(header("year:2025", isCollapsible), listOf(card(3))),
        ),
    )

    private fun List<ListModel>.describe() = map {
        when (it) {
            is CollapsibleListHeader -> "${it.groupId}:${if (it.isExpanded) "open" else "closed"}"
            is ContentCompactListModel -> it.id.toString()
            else -> it.toString()
        }
    }

    @Test
    fun `folding hides a group's cards but keeps them in the result`() {
        val listing = listing()

        val folded = listing.toListModels(setOf("recent"))

        assertEquals(listOf("recent:closed", "year:2025:open", "3"), folded.describe())
        assertEquals(listOf(1L, 2L, 3L), listing.cards.map { it.id })
        assertEquals(listOf("recent:open", "1", "2", "year:2025:open", "3"), listing.toListModels(emptySet()).describe())
    }

    @Test
    fun `non collapsible headers ignore the stored state`() {
        val shown = listing(isCollapsible = false).toListModels(setOf("recent", "year:2025"))

        assertEquals(listOf("recent:open", "1", "2", "year:2025:open", "3"), shown.describe())
    }

    @Test
    fun `header keys survive folding and moving`() {
        val open = header("recent")

        assertEquals(contentListItemKey(open, 0), contentListItemKey(open.copy(isExpanded = false), 5))
    }
}
