package org.skepsun.kototoro.explore.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.discover.ui.model.DiscoverCarouselRow
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory

class BrowseDiscoverItemsTest {
    @Test
    fun `popular keeps provider order beyond the preview and ignores unrelated rows`() {
        val ranking = (20L downTo 1L).toList()
        val result = prepareBrowseDiscoverItems(
            listOf(
                row("al_manga_trending", 42),
                row("al_manga_score", 81, 82),
                row("al_manga_popular", *ranking.toLongArray()),
                row("al_manga_favourites", 90),
            ),
        )
        assertEquals(listOf(42L), result.heroItems.map { it.id })
        assertEquals(listOf(2, 12, 1), result.showcaseRows.map { it.items.size })
        assertEquals(ranking, result.popularRankings.single().items.map { it.id })
    }

    @Test
    fun `MAL animation and manga with the same numeric IDs retain their own ranks and row keys`() {
        val result = prepareBrowseDiscoverItems(
            listOf(
                row("anime_bypopularity", 5, 4, 5),
                row("manga_bypopularity", 4, 3, 4),
                row("anime_bypopularity", 4, 2),
            ),
        )
        val (anime, manga) = result.popularRankings
        assertEquals("anime_bypopularity", anime.category.id)
        assertEquals("manga_bypopularity", manga.category.id)
        assertEquals(listOf(5L, 4L, 2L), anime.items.map { it.id })
        assertEquals(listOf(4L, 3L), manga.items.map { it.id })
        assertNotEquals(anime.itemKey(anime.items[1]), manga.itemKey(manga.items[0]))
        assertEquals(listOf(5L, 4L, 5L), result.heroItems.map { it.id })
    }

    @Test
    fun `TMDB movie and TV rankings stay separate`() {
        val result = prepareBrowseDiscoverItems(
            listOf(row("tmdb_popular_movies", 50, 10), row("tmdb_popular_tv", 21, 99)),
        )
        assertEquals(listOf("tmdb_popular_movies", "tmdb_popular_tv"), result.popularRankings.map { it.category.id })
        assertEquals(listOf(listOf(50L, 10L), listOf(21L, 99L)), result.popularRankings.map { ranking ->
            ranking.items.map { it.id }
        })
    }

    @Test
    fun `missing rankings do not turn other lists into popular titles`() {
        val trending = row("anime_airing", 1)
        val score = row("anime_score", 2)
        val trendingKitsu = row("trending_anime", 8)
        val emptyRanking = row("anime_bypopularity")
        assertTrue(prepareBrowseDiscoverItems(listOf(trending, score, trendingKitsu, emptyRanking)).popularRankings.isEmpty())
        val result = prepareBrowseDiscoverItems(listOf(trending, score, row("anime_bypopularity", 3)))
        assertEquals(listOf(3L), result.popularRankings.single().items.map { it.id })
    }

    private fun row(id: String, vararg ids: Long) = DiscoverCarouselRow(
        category = TrackingSiteCategory(id, nameResId = 0),
        items = ids.map(::gridItem),
    )

    private fun gridItem(id: Long) = ContentGridModel(
        manga = Content(
            id = id,
            title = "Title $id",
            altTitles = emptySet(),
            url = "/$id",
            publicUrl = "https://example.test/$id",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = TestSource,
        ),
        override = null,
        counter = 0,
        progress = null,
        isFavorite = false,
        isSaved = false,
    )

    private object TestSource : ContentSource {
        override val name: String = "TEST"
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }
}
