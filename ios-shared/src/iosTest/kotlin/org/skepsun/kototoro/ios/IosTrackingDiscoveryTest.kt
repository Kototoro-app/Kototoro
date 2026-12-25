@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import kotlinx.coroutines.runBlocking
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.TrackingPage
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.*

class IosTrackingDiscoveryTest {
    @Test
    fun sectionsProjectTheSharedCatalogWithLocalizedTextAndOptions() {
        val sections = IosTrackingDiscovery.sections(5, "NOVEL")
        assertEquals(listOf("new_releases", "recent_heat", "rating", "tag"), sections.map { it.id })
        val tag = sections.last()
        assertEquals("GENRE", tag.parameter)
        assertEquals("CATALOG", tag.timeliness)
        assertFalse(tag.loadsByDefault)
        assertTrue(tag.options.isNotEmpty())
        assertTrue(sections.first { it.id == "rating" }.isAllTime)
        assertNotNull(sections.first { it.id == "rating" }.note)
        assertTrue(IosTrackingDiscovery.sections(7, "MANGA").isEmpty())
        assertEquals("movies", IosTrackingDiscovery.section(7, "VIDEO", "calendar_movies")?.simklType)

        assertEquals(listOf("trending", "popular", "rating"), IosTrackingDiscovery.sections(8, "MANGA").map { it.id })
        assertEquals(listOf("trending", "popular", "rating"), IosTrackingDiscovery.sections(8, "NOVEL").map { it.id })
        assertTrue(IosTrackingDiscovery.sections(8, "VIDEO").isEmpty())

        assertEquals(listOf("weekly", "popular"), IosTrackingDiscovery.sections(11, "MANGA").map { it.id })
        assertTrue(IosTrackingDiscovery.sections(11, "VIDEO").isEmpty())
        assertTrue(IosTrackingDiscovery.sections(11, "NOVEL").isEmpty())

        val tmdbVideo = IosTrackingDiscovery.sections(9, "VIDEO")
        assertEquals(
            listOf(
                "trending", "trending_movies", "trending_tv", "airing", "now_playing", "upcoming",
                "popular", "rating", "airing_anime", "anime_tv", "anime_movies", "anime_rating", "genre",
            ),
            tmdbVideo.map { it.id },
        )
        assertTrue(tmdbVideo.first().canLeadHero)
        assertTrue(IosTrackingDiscovery.sections(9, "MANGA").isEmpty())
        assertTrue(IosTrackingDiscovery.sections(9, "NOVEL").isEmpty())

        assertEquals(
            listOf("now_playing", "weekly", "trending", "global_tv", "rating", "genre"),
            IosTrackingDiscovery.sections(10, "VIDEO").map { it.id },
        )
        assertEquals(
            listOf("new_releases", "trending", "light_novels", "popular", "rating", "genre"),
            IosTrackingDiscovery.sections(10, "NOVEL").map { it.id },
        )
        assertEquals(
            listOf("new_releases", "popular", "rating", "genre"),
            IosTrackingDiscovery.sections(10, "MANGA").map { it.id },
        )
    }

    @Test
    fun homeSectionsKeepTimelyRailsAndOnlyStatedPeriodsLead() {
        val anilist = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(2, "MANGA"), preferSeries = false)
        assertEquals(listOf("trending", "recent_start", "popular", "rating"), anilist.map { it.id })
        assertEquals("trending", IosBrowseHome.heroSection(anilist)?.id)
        val simkl = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(7, "VIDEO"), preferSeries = true)
        assertEquals(listOf("calendar_tv", "trending_tv", "premieres_tv", "airing_tv", "best_tv"), simkl.map { it.id })
        val kitsu = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(4, "VIDEO"), preferSeries = false)
        assertEquals("trending", IosBrowseHome.heroSection(kitsu)?.id)
        assertEquals(8, IosBrowseHome.homeSectionLimit)

        val tmdb = IosTrackingDiscovery.sections(9, "VIDEO")
        assertEquals("trending", IosBrowseHome.heroSection(tmdb)?.id)
        assertEquals("airing_anime", IosBrowseHome.heroSection(tmdb, preferSeries = false, preferAnime = true)?.id)
        assertEquals(
            listOf("airing", "now_playing", "upcoming", "trending_movies", "trending_tv", "popular", "rating"),
            IosBrowseHome.homeSections(tmdb, false, excluding = "trending").map { it.id },
        )

        for (kind in listOf("MANGA", "NOVEL")) {
            val mangaBaka = IosTrackingDiscovery.sections(8, kind)
            assertEquals("trending", IosBrowseHome.heroSection(mangaBaka)?.id)
            assertEquals(listOf("popular", "rating"),
                IosBrowseHome.homeSections(mangaBaka, false, excluding = "trending").map { it.id })
        }

        val comicK = IosTrackingDiscovery.sections(11, "MANGA")
        assertEquals("weekly", IosBrowseHome.heroSection(comicK)?.id)
        assertEquals(listOf("popular"), IosBrowseHome.homeSections(comicK, false, excluding = "weekly").map { it.id })

        val doubanVideo = IosTrackingDiscovery.sections(10, "VIDEO")
        assertEquals("now_playing", IosBrowseHome.heroSection(doubanVideo)?.id)
        assertEquals(
            listOf("weekly", "trending", "global_tv", "rating"),
            IosBrowseHome.homeSections(doubanVideo, false, excluding = "now_playing").map { it.id },
        )

        val doubanManga = IosTrackingDiscovery.sections(10, "MANGA")
        assertEquals("new_releases", IosBrowseHome.heroSection(doubanManga)?.id)
        assertEquals("new_releases", IosBrowseHome.heroSection(IosTrackingDiscovery.sections(10, "NOVEL"))?.id)
    }

    @Test
    fun tmdbAndDoubanRoundTripThroughCodecAndGuardAccountOperations(): Unit = runBlocking {
        val tmdbTv = IosTrackingItem(
            TrackingMetadata(
                service = 9,
                remoteId = 201L,
                title = "TMDB 剧集",
                url = "https://www.themoviedb.org/tv/100",
                mediaKind = "VIDEO",
                remoteType = "tv",
            ),
        )
        val doubanBook = IosTrackingItem(
            TrackingMetadata(
                service = 10,
                remoteId = 37348589L,
                title = "豆瓣漫画",
                url = "https://book.douban.com/subject/37348589/",
                mediaKind = "MANGA",
                remoteType = "book",
            ),
        )
        val decodedItems = IosTrackingDiscovery.decodeItems(IosTrackingDiscovery.encodeItems(listOf(tmdbTv, doubanBook)))
        assertNotNull(decodedItems)
        assertEquals(listOf("tv", "book"), decodedItems.map { it.remoteType })
        assertEquals(listOf("TMDB", "豆瓣"), decodedItems.map { it.siteTitle })

        val decodedPage = IosTrackingDiscovery.decodePage(
            IosTrackingDiscovery.encodePage(IosTrackingPage(TrackingPage(listOf(tmdbTv.value), hasMore = true))),
        )
        assertNotNull(decodedPage)
        assertTrue(decodedPage.hasMore)
        assertEquals("tv", decodedPage.items.single().remoteType)

        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        try {
            val sitesById = library.tracking.sites.associateBy { it.id }
            for (site in sitesById.values) for (kind in listOf("MANGA", "NOVEL", "VIDEO")) {
                assertEquals(site.supportsDiscovery(kind),
                    IosTrackingDiscovery.sections(site.id, kind).isNotEmpty(), "${site.title} $kind")
            }
            assertTrue(sitesById.getValue(9).supportsAccount)
            assertFalse(sitesById.getValue(9).supportsProgress)
            assertFalse(sitesById.getValue(9).supportsNotes)
            assertFalse(sitesById.getValue(10).supportsAccount)
            assertFalse(sitesById.getValue(10).supportsProgress)
            assertTrue(sitesById.getValue(11).supportsDiscovery("MANGA"))
            assertTrue(sitesById.getValue(11).supports("VIDEO"))
            assertFalse(sitesById.getValue(11).supportsDiscovery("VIDEO"))
            assertFalse(sitesById.getValue(11).supportsDiscovery("NOVEL"))
            assertEquals(listOf("popular"), library.tracking.recommendationSections(11, "MANGA").map { it.id })
            assertTrue(library.tracking.recommendationSections(11, "VIDEO").isEmpty())
            assertTrue(sitesById.getValue(8).supportsCharts)
            assertTrue(sitesById.getValue(8).supports(mediaKind = "NOVEL"))
            assertFalse(sitesById.getValue(8).supports(mediaKind = "VIDEO"))
            assertTrue(sitesById.getValue(5).supportsAccount)
            assertTrue(sitesById.getValue(5).supportsProgress)
            val accounts = library.tracking.accounts
            assertTrue(accounts.supportsRecommendations(9, "VIDEO"))
            assertFalse(accounts.supportsRecommendations(9, "MANGA"))
            assertTrue(accounts.supportsRecommendations(2, "NOVEL"))
            assertTrue(accounts.supportsRecommendations(3, "VIDEO"))
            assertFalse(accounts.supportsRecommendations(3, "MANGA"))
            assertFalse(accounts.supportsRecommendations(5, "VIDEO"))
            assertFalse(accounts.supportsRecommendations(10, "VIDEO"))
            val content = IosSourceContent(
                SourceContent(1L, "测试", emptySet(), "/1", "https://example.invalid/1", 0f, null, null, emptySet(), null, emptySet(),
                    SourceRef("SRC", "zh", "VIDEO")),
            )
            assertNull(library.tracking.accounts.serialized(9))
            assertNull(library.tracking.accounts.serialized(10))
            assertTrue(library.tracking.accounts.collection(10, "VIDEO", "PLANNED", 1).isEmpty())
            assertFalse(library.tracking.accounts.isTracked(content, tmdbTv))
            assertFalse(library.tracking.accounts.link(content, tmdbTv))
            assertFalse(library.tracking.accounts.rate(content, 10, 8f))
            assertFalse(library.tracking.accounts.syncProgress(content, 9))
            // TMDB is an account site now, so without a connected account these ask the reader to connect it.
            assertFailsWith<IllegalStateException> { library.tracking.accounts.progress(content, tmdbTv) }
            assertFailsWith<IllegalStateException> { library.tracking.accounts.recommendations(9, "VIDEO", 1) }
            assertFailsWith<IllegalArgumentException> { library.tracking.accounts.recommendations(5, "VIDEO", 1) }
            assertFailsWith<IllegalArgumentException> {
                library.tracking.accounts.authorizationUrl(10, "s", "v")
            }
        } finally {
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun railsBelowTheLeadMoveUpPastItsSection() {
        val bangumiNovel = IosTrackingDiscovery.sections(5, "NOVEL")
        val novelLead = IosBrowseHome.heroSection(bangumiNovel, preferSeries = false)
        assertEquals("new_releases", novelLead?.id)
        assertEquals(listOf("recent_heat", "rating"),
            IosBrowseHome.homeSections(bangumiNovel, preferSeries = false, excluding = novelLead?.id).map { it.id })
        val anilistNovel = IosTrackingDiscovery.sections(2, "NOVEL")
        assertEquals(listOf("recent_start", "popular", "rating"),
            IosBrowseHome.homeSections(anilistNovel, preferSeries = false, excluding = "trending").map { it.id })
        val bangumiVideo = IosTrackingDiscovery.sections(5, "VIDEO")
        assertEquals("calendar", IosBrowseHome.heroSection(bangumiVideo, preferSeries = false)?.id)
        assertEquals(listOf("recent_heat", "rating"),
            IosBrowseHome.homeSections(bangumiVideo, preferSeries = false, excluding = "calendar").map { it.id })
        // Without works in the lead the rails keep their section.
        assertEquals(listOf("calendar", "recent_heat", "rating"),
            IosBrowseHome.homeSections(bangumiVideo, preferSeries = false, excluding = null).map { it.id })
        assertEquals("calendar_tv", IosBrowseHome.heroSection(IosTrackingDiscovery.sections(7, "VIDEO"), true)?.id)
        assertEquals(20, IosBrowseHome.heroLimit)
    }

    @Test
    fun queriesAndSeasonsConvertForTheNetworkLayer() {
        val query = IosTrackingQuery("season", 2, "2026-12-05", 0, 0, 0, "2027-winter", " ", null, null).toQuery()
        assertEquals(TrackingSectionIds.SEASON, query.sectionId)
        assertEquals(2027, query.season?.year)
        assertNull(query.genre)
        assertNull(query.day)
        val calendar = IosTrackingQuery("calendar", 1, null, 100, 200, 3, null, null, null, null).toQuery()
        assertEquals(100L, calendar.day?.start)
        assertFailsWith<IllegalArgumentException> {
            IosTrackingQuery("season", 1, null, 0, 0, 0, "2026-monsoon", null, null, null).toQuery()
        }
        assertEquals("2026-fall", IosTrackingDiscovery.season("2026-12-05"))
        assertEquals("2027-winter", IosTrackingDiscovery.nextSeason("2026-fall"))
        assertEquals("2026-summer", IosTrackingDiscovery.previousSeason("2026-fall"))
        assertEquals(2026, IosTrackingDiscovery.seasonYear("2026-fall"))
        assertEquals("FALL", IosTrackingDiscovery.seasonName("2026-fall"))
        assertEquals("2026 秋季", IosTrackingDiscovery.seasonTitle("2026-fall"))
    }
}
