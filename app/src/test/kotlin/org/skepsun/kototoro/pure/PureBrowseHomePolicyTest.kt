package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.explore.domain.PureBrowseHomeMode
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem

class PureBrowseHomePolicyTest {

    @Test
    fun `multi-tracker list contains only manga-capable sites and excludes TMDB and SIMKL`() {
        val resolved = PureBrowseHomePolicy.resolveMangaTrackingServices(ScrobblerService.entries)

        assertEquals(
            listOf(
                ScrobblerService.BANGUMI,
                ScrobblerService.ANILIST,
                ScrobblerService.MAL,
                ScrobblerService.KITSU,
                ScrobblerService.SHIKIMORI,
                ScrobblerService.MANGAUPDATES,
                ScrobblerService.MANGABAKA,
                ScrobblerService.COMICK,
            ),
            resolved,
        )
        assertFalse(ScrobblerService.TMDB in resolved)
        assertFalse(ScrobblerService.SIMKL in resolved)
        assertTrue(resolved.all { it.publicSite.supports("MANGA") })
    }

    @Test
    fun `default browse mode follows iOS local-choice rule and respects explicit selection`() {
        assertEquals(
            PureBrowseHomeMode.TRACKING,
            PureBrowseHomePolicy.resolveEffectiveMode(
                storedChoice = PureBrowseHomePolicy.CHOICE_AUTO,
                hasReadingHistory = false,
            ),
        )
        assertEquals(
            PureBrowseHomeMode.LOCAL,
            PureBrowseHomePolicy.resolveEffectiveMode(
                storedChoice = PureBrowseHomePolicy.CHOICE_AUTO,
                hasReadingHistory = true,
            ),
        )
        assertEquals(
            PureBrowseHomeMode.LOCAL,
            PureBrowseHomePolicy.resolveEffectiveMode(
                storedChoice = PureBrowseHomePolicy.CHOICE_LOCAL,
                hasReadingHistory = false,
            ),
        )
        assertEquals(
            PureBrowseHomeMode.TRACKING,
            PureBrowseHomePolicy.resolveEffectiveMode(
                storedChoice = PureBrowseHomePolicy.CHOICE_SITE,
                hasReadingHistory = true,
            ),
        )
    }

    @Test
    fun `bangumi pure manga discovery exposes multiple distinct manga rails`() {
        val bangumiRails = PureBrowseHomePolicy.bangumiPureMangaCategories
        assertTrue(bangumiRails.size >= 4, "Expected at least 4 Bangumi manga rails, got $bangumiRails")
        assertEquals(bangumiRails.size, bangumiRails.distinct().size)
        assertEquals(
            listOf(
                PureBrowseHomePolicy.BANGUMI_MANGA_HEAT,
                PureBrowseHomePolicy.BANGUMI_MANGA_RECENT,
                PureBrowseHomePolicy.BANGUMI_MANGA_COMPLETED,
                PureBrowseHomePolicy.BANGUMI_MANGA_RANK,
            ),
            bangumiRails,
        )
        for (categoryId in bangumiRails) {
            assertTrue(
                PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.BANGUMI, categoryId),
                "Expected Bangumi Pure rail $categoryId to be allowed",
            )
        }
    }

    @Test
    fun `tracking categories strictly exclude anime schedules, TV, movies, and novels`() {
        val allowed = listOf(
            ScrobblerService.BANGUMI to "bangumi_manga_heat",
            ScrobblerService.BANGUMI to "bangumi_manga_rank",
            ScrobblerService.BANGUMI to "bangumi_manga_recent",
            ScrobblerService.BANGUMI to "bangumi_manga_completed",
            ScrobblerService.ANILIST to "al_manga_trending",
            ScrobblerService.ANILIST to "al_manga_popular",
            ScrobblerService.ANILIST to "al_manga_score",
            ScrobblerService.MAL to "manga_manga",
            ScrobblerService.MAL to "manga_bypopularity",
            ScrobblerService.MAL to "manga_manhwa",
            ScrobblerService.KITSU to "trending_manga",
            ScrobblerService.KITSU to "kitsu_manga_popular",
            ScrobblerService.KITSU to "kitsu_manga_rating",
            ScrobblerService.SHIKIMORI to "shiki_manga_ranked",
            ScrobblerService.SHIKIMORI to "shiki_manga_popular",
            ScrobblerService.MANGAUPDATES to "mu_score",
            ScrobblerService.MANGAUPDATES to "mu_updated",
            ScrobblerService.MANGABAKA to "mb_manga_trending",
            ScrobblerService.MANGABAKA to "mb_manga_popular",
            ScrobblerService.COMICK to "comick_manga_weekly",
            ScrobblerService.COMICK to "comick_manga_popular",
        )
        for ((service, categoryId) in allowed) {
            assertTrue(
                PureBrowseHomePolicy.isAllowedTrackingCategory(service, categoryId),
                "Expected $service/$categoryId to be allowed in Pure",
            )
        }

        val rejected = listOf(
            ScrobblerService.BANGUMI to "calendar",
            ScrobblerService.BANGUMI to "anime",
            ScrobblerService.BANGUMI to "music",
            ScrobblerService.BANGUMI to "game",
            ScrobblerService.BANGUMI to "real",
            ScrobblerService.ANILIST to "al_anime_airing",
            ScrobblerService.ANILIST to "al_anime_trending",
            ScrobblerService.ANILIST to "al_manga_novels",
            ScrobblerService.MAL to "seasonal",
            ScrobblerService.MAL to "anime_all",
            ScrobblerService.MAL to "manga_novels",
            ScrobblerService.KITSU to "calendar",
            ScrobblerService.KITSU to "trending_anime",
            ScrobblerService.KITSU to "action",
            ScrobblerService.SHIKIMORI to "shiki_seasonal",
            ScrobblerService.SHIKIMORI to "shiki_anime_ranked",
            ScrobblerService.MANGAUPDATES to "calendar",
            ScrobblerService.TMDB to "tmdb_trending_movies",
            ScrobblerService.TMDB to "tmdb_anime_tv",
            ScrobblerService.SIMKL to "simkl_anime_trending",
        )
        for ((service, categoryId) in rejected) {
            assertFalse(
                PureBrowseHomePolicy.isAllowedTrackingCategory(service, categoryId),
                "Expected $service/$categoryId to be rejected in Pure",
            )
        }
    }

    @Test
    fun `tracking items filter out anime, TV, movie, novel, light novel, and artbook entries`() {
        val kept = listOf(
            TrackingSiteItem(ScrobblerService.BANGUMI, 1L, "链锯人", mediaType = "manga"),
            TrackingSiteItem(ScrobblerService.ANILIST, 2L, "Vagabond", mediaType = "MANGA"),
            TrackingSiteItem(ScrobblerService.ANILIST, 3L, "Look Back", mediaType = "ONE SHOT"),
            TrackingSiteItem(ScrobblerService.MAL, 4L, "Solo Leveling", mediaType = "manhwa"),
            TrackingSiteItem(ScrobblerService.MANGABAKA, 5L, "Kingdom", mediaType = "manga"),
            TrackingSiteItem(ScrobblerService.COMICK, 6L, "Berserk", mediaType = "manga"),
        )
        for (item in kept) {
            assertTrue(
                PureBrowseHomePolicy.isAllowedTrackingItem(item),
                "Expected ${item.title} (${item.mediaType}) to be kept",
            )
        }

        val dropped = listOf(
            TrackingSiteItem(ScrobblerService.ANILIST, 10L, "Re:Zero LN", mediaType = "NOVEL"),
            TrackingSiteItem(ScrobblerService.MAL, 11L, "Mushoku Tensei", mediaType = "light_novel"),
            TrackingSiteItem(ScrobblerService.KITSU, 12L, "Monogatari", mediaType = "Novel"),
            TrackingSiteItem(ScrobblerService.SHIKIMORI, 13L, "Overlord", url = "https://shikimori.one/ranobe/13"),
            TrackingSiteItem(ScrobblerService.BANGUMI, 14L, "轻小说作品", mediaType = "轻小说"),
            TrackingSiteItem(ScrobblerService.BANGUMI, 15L, "画集作品", mediaType = "画集"),
            TrackingSiteItem(ScrobblerService.BANGUMI, 16L, "葬送的芙莉莲", mediaType = "TV"),
            TrackingSiteItem(ScrobblerService.MAL, 17L, "Spirited Away", mediaType = "movie"),
            TrackingSiteItem(ScrobblerService.ANILIST, 18L, "Anime Work", url = "https://anilist.co/anime/18"),
            TrackingSiteItem(ScrobblerService.TMDB, 19L, "Dune", mediaType = "movie"),
            TrackingSiteItem(ScrobblerService.SIMKL, 20L, "Show", mediaType = "anime"),
        )
        for (item in dropped) {
            assertFalse(
                PureBrowseHomePolicy.isAllowedTrackingItem(item),
                "Expected ${item.title} (${item.mediaType}) to be filtered out",
            )
        }
    }

    @Test
    fun `local manga filter rejects novel, video, and non-manga local archive files`() {
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.MANGA))
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.MANHWA))
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.MANHUA))
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.COMICS))
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.ONE_SHOT))
        assertTrue(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.DOUJINSHI))

        assertFalse(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.NOVEL))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.HENTAI_NOVEL))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.VIDEO))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.HENTAI_VIDEO))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalContentType(ContentType.OTHER))

        assertTrue(PureBrowseHomePolicy.isAllowedLocalManga(sampleContent(1L, ContentType.MANGA, "file:///manga/a.cbz")))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalManga(sampleContent(2L, ContentType.NOVEL, "https://ex/novel/2")))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalManga(sampleContent(3L, ContentType.VIDEO, "https://ex/video/3")))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalManga(sampleContent(4L, ContentType.MANGA, "file:///storage/ep1.mp4")))
        assertFalse(PureBrowseHomePolicy.isAllowedLocalManga(sampleContent(5L, ContentType.MANGA, "file:///storage/book.epub")))
    }

    @Test
    fun `local library picks rank manga by shared reading tags and exclude non-manga`() {
        val actionTag = ContentTag("Action", "action", ContentSource("TEST", ContentType.MANGA))
        val sciFiTag = ContentTag("Sci-Fi", "scifi", ContentSource("TEST", ContentType.MANGA))
        val sliceTag = ContentTag("Slice of Life", "sol", ContentSource("TEST", ContentType.MANGA))

        val recent = listOf(
            sampleContent(100L, ContentType.MANGA, tags = setOf(actionTag, sciFiTag)),
        )
        val unrelated = sampleContent(1L, ContentType.MANGA, tags = setOf(sliceTag))
        val matching = sampleContent(2L, ContentType.MANGA, tags = setOf(actionTag, sciFiTag))
        val partialMatch = sampleContent(3L, ContentType.MANHWA, tags = setOf(actionTag))
        val novelItem = sampleContent(4L, ContentType.NOVEL, tags = setOf(actionTag, sciFiTag))
        val videoItem = sampleContent(5L, ContentType.VIDEO, tags = setOf(actionTag, sciFiTag))

        val ranked = PureBrowseHomePolicy.rankLocalLibraryPicks(
            favourites = listOf(unrelated, novelItem, partialMatch, videoItem, matching),
            recentHistory = recent,
            limit = 10,
        )

        assertEquals(listOf(2L, 3L, 1L), ranked.map { it.id })
    }

    private fun sampleContent(
        id: Long,
        contentType: ContentType,
        url: String = "https://example.com/work/$id",
        tags: Set<ContentTag> = emptySet(),
    ): Content {
        val source = ContentSource("TEST_${contentType.name}", contentType)
        return Content(
            id = id,
            title = "Work $id",
            altTitles = emptySet(),
            url = url,
            publicUrl = url,
            rating = 0.8f,
            contentRating = null,
            coverUrl = null,
            tags = tags,
            state = null,
            authors = emptySet(),
            source = source,
        )
    }
}
