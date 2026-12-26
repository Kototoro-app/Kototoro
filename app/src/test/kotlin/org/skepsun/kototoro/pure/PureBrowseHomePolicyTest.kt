package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.explore.domain.PureBrowseHomeMode
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.explore.domain.PureBrowseRailStyle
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
    fun `bangumi pure manga discovery exposes multiple distinct manga rails ordered recent then hot`() {
        val bangumiRails = PureBrowseHomePolicy.bangumiPureMangaCategories
        assertTrue(bangumiRails.size >= 4, "Expected at least 4 Bangumi manga rails, got $bangumiRails")
        assertEquals(bangumiRails.size, bangumiRails.distinct().size)
        assertEquals(
            listOf(
                PureBrowseHomePolicy.BANGUMI_MANGA_RECENT,
                PureBrowseHomePolicy.BANGUMI_MANGA_HEAT,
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
    fun `all 8 manga tracking sites place recent-hot at top or directly below recent-releases`() {
        val orderedBangumi = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.BANGUMI,
            listOf("bangumi_manga_rank", "bangumi_manga_heat", "bangumi_manga_completed", "bangumi_manga_recent"),
        ) { it }
        assertEquals(
            listOf("bangumi_manga_recent", "bangumi_manga_heat", "bangumi_manga_rank", "bangumi_manga_completed"),
            orderedBangumi,
        )

        val orderedAniList = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.ANILIST,
            listOf("al_manga_popular", "al_manga_trending", "al_manga_score", "al_manga_recent"),
        ) { it }
        assertEquals(
            listOf("al_manga_recent", "al_manga_trending", "al_manga_popular", "al_manga_score"),
            orderedAniList,
        )

        val orderedMal = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.MAL,
            listOf("manga_all", "manga_manga", "manga_bypopularity", "manga_favorite"),
        ) { it }
        assertEquals("manga_bypopularity", orderedMal.first())

        val orderedKitsu = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.KITSU,
            listOf("kitsu_manga_popular", "trending_manga", "kitsu_manga_rating"),
        ) { it }
        assertEquals("trending_manga", orderedKitsu.first())

        val orderedShiki = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.SHIKIMORI,
            listOf("shiki_manga_ranked", "shiki_manga_popular", PureBrowseHomePolicy.SHIKIMORI_MANGA_TRENDING),
        ) { it }
        assertEquals(PureBrowseHomePolicy.SHIKIMORI_MANGA_TRENDING, orderedShiki.first())

        val orderedMu = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.MANGAUPDATES,
            listOf("mu_score", PureBrowseHomePolicy.MU_MANGA_WEEKLY, "mu_updated", "mu_year"),
        ) { it }
        assertEquals(listOf("mu_updated", PureBrowseHomePolicy.MU_MANGA_WEEKLY), orderedMu.take(2))

        val orderedMb = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.MANGABAKA,
            listOf("mb_manga_popular", "mb_manga_trending", "mb_manga_rating"),
        ) { it }
        assertEquals("mb_manga_trending", orderedMb.first())

        val orderedComick = PureBrowseHomePolicy.orderPureTrackingCategories(
            ScrobblerService.COMICK,
            listOf("comick_manga_popular", "comick_manga_weekly"),
        ) { it }
        assertEquals("comick_manga_weekly", orderedComick.first())
    }

    @Test
    fun `round-robin hero builder interleaves and deduplicates up to 20 items across all rails`() {
        val rail1 = (1..10).map { "A$it" }
        val rail2 = listOf("A1", "B1", "B2", "B3", "B4", "B5", "B6", "B7", "B8")
        val rail3 = (1..10).map { "C$it" }

        val hero = PureBrowseHomePolicy.buildRoundRobinHeroItems(
            lists = listOf(rail1, rail2, rail3),
            limit = PureBrowseHomePolicy.HERO_CAROUSEL_LIMIT,
            keySelector = { it },
        )

        assertEquals(20, hero.size)
        assertEquals(hero.size, hero.distinct().size)
        // First round picks rail1[0]=A1, rail2[0]=A1 (skipped dup), rail3[0]=C1; second round A2, B1, C2
        assertEquals(listOf("A1", "C1", "A2", "B1", "C2"), hero.take(5))
    }

    @Test
    fun `rail style resolver guarantees zero duplicate styles across first 5 rails and stark variety across all 8 sites`() {
        // 4-rail Bangumi: 4/4 distinct styles
        val bangumiStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            PureBrowseHomePolicy.bangumiPureMangaCategories,
        )
        assertEquals(
            listOf(
                PureBrowseRailStyle.FEATURED_MIX,
                PureBrowseRailStyle.EDITORIAL_WIDE,
                PureBrowseRailStyle.RANKED_CHART,
                PureBrowseRailStyle.COMPACT_COVER_WALL,
            ),
            bangumiStyles,
        )
        assertEquals(4, bangumiStyles.distinct().size)

        // 4-rail MangaUpdates: 4/4 distinct styles
        val muStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("mu_updated", PureBrowseHomePolicy.MU_MANGA_WEEKLY, "mu_score", "mu_year"),
        )
        assertEquals(4, muStyles.size)
        assertEquals(4, muStyles.distinct().size)

        // 3-rail sites (Kitsu, Shikimori, MangaBaka): 3/3 distinct silhouettes (mosaic -> wide -> ranked)
        val kitsuStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("trending_manga", "kitsu_manga_popular", "kitsu_manga_rating"),
        )
        assertEquals(
            listOf(
                PureBrowseRailStyle.FEATURED_MIX,
                PureBrowseRailStyle.EDITORIAL_WIDE,
                PureBrowseRailStyle.RANKED_CHART,
            ),
            kitsuStyles,
        )

        val shikiStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf(PureBrowseHomePolicy.SHIKIMORI_MANGA_TRENDING, "shiki_manga_popular", "shiki_manga_ranked"),
        )
        assertEquals(kitsuStyles, shikiStyles)

        val mangaBakaStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("mb_manga_trending", "mb_manga_popular", "mb_manga_rating"),
        )
        assertEquals(kitsuStyles, mangaBakaStyles)

        // 2-rail ComicK: mosaic -> wide landscape (never two vertical poster rows)
        val comickStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("comick_manga_weekly", "comick_manga_popular"),
        )
        assertEquals(
            listOf(PureBrowseRailStyle.FEATURED_MIX, PureBrowseRailStyle.EDITORIAL_WIDE),
            comickStyles,
        )

        // 5-rail tracking home (including adversarial same-token categories): 5/5 distinct styles
        val fiveRailStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("al_manga_recent", "al_manga_trending", "al_manga_popular", "al_manga_score", "al_manga_favourites"),
        )
        assertEquals(5, fiveRailStyles.size)
        assertEquals(5, fiveRailStyles.distinct().size)

        val adversarialFive = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf("rank_1", "rank_2", "rank_3", "rank_4", "rank_5"),
        )
        assertEquals(5, adversarialFive.size)
        assertEquals(5, adversarialFive.distinct().size)

        // 6-rail AniList: 5/5 distinct in first 5 rails, zero adjacent repeats across all 6
        val anilistStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf(
                "al_manga_recent",
                "al_manga_trending",
                "al_manga_popular",
                "al_manga_score",
                "al_manga_favourites",
                "al_manga_manhwa",
            ),
        )
        assertEquals(6, anilistStyles.size)
        assertEquals(5, anilistStyles.take(5).distinct().size)
        assertEquals(PureBrowseRailStyle.FEATURED_MIX, anilistStyles.first())
        for (i in 1 until anilistStyles.size) {
            assertFalse(
                anilistStyles[i] == anilistStyles[i - 1],
                "Adjacent rails $i and ${i - 1} must not repeat style: $anilistStyles",
            )
        }

        // 8-rail MAL: 5/5 distinct in first 5 rails, zero adjacent repeats across all 8
        val malStyles = PureBrowseHomePolicy.resolveTrackingRailStyles(
            listOf(
                "manga_bypopularity",
                "manga_all",
                "manga_manga",
                "manga_manhwa",
                "manga_manhua",
                "manga_oneshots",
                "manga_doujin",
                "manga_favorite",
            ),
        )
        assertEquals(8, malStyles.size)
        assertEquals(5, malStyles.take(5).distinct().size)
        assertEquals(PureBrowseRailStyle.FEATURED_MIX, malStyles.first())
        for (i in 1 until malStyles.size) {
            assertFalse(
                malStyles[i] == malStyles[i - 1],
                "Adjacent MAL rails $i and ${i - 1} must not repeat style: $malStyles",
            )
        }
    }

    @Test
    fun `tracking category list returns real manga-only categories and excludes video-only sites`() {
        val sitesWithCategories = listOf(
            ScrobblerService.BANGUMI,
            ScrobblerService.ANILIST,
            ScrobblerService.MAL,
            ScrobblerService.KITSU,
            ScrobblerService.SHIKIMORI,
            ScrobblerService.MANGAUPDATES,
        )
        for (service in sitesWithCategories) {
            val entries = PureBrowseHomePolicy.resolveMangaCategoryList(service)
            assertTrue(entries.isNotEmpty(), "Expected manga categories for $service")
            assertEquals(entries.size, entries.map { it.categoryId }.distinct().size)
            for (entry in entries) {
                assertTrue(
                    PureBrowseHomePolicy.isAllowedTrackingCategory(service, entry.categoryId),
                    "Category ${entry.categoryId} (${entry.title}) for $service must be allowed",
                )
                assertFalse(
                    entry.categoryId.contains("anime", ignoreCase = true) ||
                        entry.categoryId.contains("novel", ignoreCase = true) ||
                        entry.categoryId.contains("movie", ignoreCase = true),
                    "Category ${entry.categoryId} must never be anime/novel/movie",
                )
            }
        }
        assertTrue(PureBrowseHomePolicy.resolveMangaCategoryList(ScrobblerService.TMDB).isEmpty())
        assertTrue(PureBrowseHomePolicy.resolveMangaCategoryList(ScrobblerService.SIMKL).isEmpty())
        assertTrue(
            PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.BANGUMI, "bangumi_manga_tag:恋爱"),
        )
        assertTrue(
            PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.ANILIST, "al_manga_genre:Music"),
        )
        assertTrue(
            PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.KITSU, "kitsu_manga_genre:action"),
        )
        assertTrue(
            PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.SHIKIMORI, "shiki_manga_genre:56"),
        )
        assertTrue(
            PureBrowseHomePolicy.isAllowedTrackingCategory(ScrobblerService.MANGAUPDATES, "mu_manga_genre:Fantasy"),
        )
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
