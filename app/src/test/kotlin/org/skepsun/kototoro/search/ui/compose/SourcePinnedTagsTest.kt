package org.skepsun.kototoro.search.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentTag

class SourcePinnedTagsTest {
    private fun tag(title: String) = ContentTag(title, title.lowercase(), UnknownContentSource)

    private fun work(vararg titles: String): ContentListModel = ContentGridModel(
        manga = Content(
            id = 1L,
            title = "Work",
            altTitles = emptySet(),
            url = "/work",
            publicUrl = "https://example.test/work",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = titles.mapTo(LinkedHashSet(), ::tag),
            state = null,
            authors = emptySet(),
            source = UnknownContentSource,
        ),
        override = null,
        counter = 0,
        progress = null,
        isFavorite = false,
        isSaved = false,
    )

    private fun pinned(works: List<ContentListModel>, selected: Set<ContentTag>, limit: Int) = buildSourcePinnedTags(
        contentItems = works,
        selectedTags = selected,
        availableTags = listOf("Sports", "Action", "Drama", "Action").map(::tag),
        limit = limit,
    ).map { it.title }

    @Test
    fun `selected tags come first, then the frequent ones, then the rest of the source by title`() {
        val works = listOf(work("Magic", "Romance"), work("Romance", "Action"))
        val selected = setOf(tag("Horror"))
        val all = listOf("Horror", "Romance", "Action", "Magic", "Drama", "Sports")
        assertEquals(all, pinned(works, selected, limit = 16))
        for (limit in 1..5) assertEquals(all.take(limit), pinned(works, selected, limit))
    }
}
