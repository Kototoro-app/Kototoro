package org.skepsun.kototoro.tracking.discovery.data

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.skepsun.kototoro.tracking.discovery.domain.nextTrendingPage
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.anilist.data.aniListReleasedDateFilter
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.common.domain.ScrobblerRepositoryMap
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuRepository
import org.skepsun.kototoro.scrobbling.mal.data.MALRepository
import org.skepsun.kototoro.scrobbling.mangaupdates.data.MangaUpdatesRepository
import org.skepsun.kototoro.scrobbling.mangaupdates.data.parseMangaUpdatesJson
import org.skepsun.kototoro.scrobbling.shikimori.data.ShikimoriRepository
import org.skepsun.kototoro.scrobbling.simkl.data.SimklRepository
import org.skepsun.kototoro.scrobbling.tmdb.data.TmdbRepository
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.MetadataAdultVisibility
import org.skepsun.kototoro.tracking.discovery.domain.MetadataMediaFormat
import org.skepsun.kototoro.tracking.discovery.domain.MetadataPublishingStatus
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSearchFilter
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSeason
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSortOption
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.bangumiBrowserCategory
import org.skepsun.kototoro.tracking.discovery.domain.trackingCategorySourceName

class DefaultTrackingSiteDiscoveryServiceSearchTest {

    private val repositoryMap = mockk<ScrobblerRepositoryMap>(relaxed = true)
    private val aniListRepository = mockk<AniListRepository>()
    private val bangumiRepository = mockk<BangumiRepository>()
    private val kitsuRepository = mockk<KitsuRepository>()
    private val malRepository = mockk<MALRepository>()
    private val mangaUpdatesRepository = mockk<MangaUpdatesRepository>()
    private val shikimoriRepository = mockk<ShikimoriRepository>()
    private val simklRepository = mockk<SimklRepository>()
    private val tmdbRepository = mockk<TmdbRepository>()
    private val cacheRepository = mockk<TrackingSiteCacheRepository>(relaxed = true)
    private val appSettings = mockk<AppSettings>(relaxed = true)
    private var nsfwDisabled: Boolean = false

    @BeforeEach
    fun setUp() {
        nsfwDisabled = false
        every { appSettings.isNsfwContentDisabled } answers { nsfwDisabled }
    }

    private val service = discoveryService(OkHttpClient())

    private fun discoveryService(client: OkHttpClient) = DefaultTrackingSiteDiscoveryService(
        baseClient = client,
        repositoryMap = repositoryMap,
        aniListRepository = aniListRepository,
        bangumiRepository = bangumiRepository,
        kitsuRepository = kitsuRepository,
        malRepository = malRepository,
        mangaUpdatesRepository = mangaUpdatesRepository,
        shikimoriRepository = shikimoriRepository,
        simklRepository = simklRepository,
        tmdbRepository = tmdbRepository,
        cacheRepository = cacheRepository,
        comickRepository = mockk(relaxed = true),
        appSettings = appSettings,
    )

    private fun item(id: Long, name: String) = ScrobblerContent(
        id = id,
        name = name,
        altName = null,
        cover = null,
        url = "https://example.test/$id",
    )

    @Test
    fun `recently updated uses public releases and skips novel and duplicate pages`() = runBlocking {
        MockWebServer().use { server ->
            val base = server.url("/")
            val client = OkHttpClient.Builder().readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request = chain.request()
                    check(request.url.host == "api.mangaupdates.com")
                    chain.proceed(request.newBuilder().url(base.resolve(request.url.encodedPath)!!).build())
                }.build()
            val discovery = discoveryService(client)
            val site = ScrobblerService.MANGAUPDATES
            val category = discovery.getCapabilities(site).discoveryCategories.single { it.id == "mu_score" }
                .sortOptions.single { it.id == "mu_updated" }.targetCategoryId
            val catalog = TrackingSiteCatalog(site, contentType = ContentType.MANGA, category = category)

            fun enqueuePage(id: Long, type: String, date: String) {
                val row = """{"record":{"release_date":"$date"},"metadata":{"series":{"series_id":$id}}}"""
                server.enqueue(MockResponse().setBody("""{"per_page":2,"total_hits":8,"results":[$row,$row]}"""))
                server.enqueue(MockResponse().setBody("""
                    {"series_id":$id,"title":"S$id","type":"$type","year":"2025","bayesian_rating":8.5,
                     "url":"https://example.test/$id","image":{"url":{"original":"https://example.test/$id.jpg"}}}
                """.trimIndent()))
            }
            enqueuePage(1, "Novel", "2026-12-05")
            enqueuePage(2, "Manhwa", "2026-12-04")
            enqueuePage(2, "Manhwa", "2026-12-03")
            enqueuePage(3, "OEL", "2026-12-02")

            val preview = discovery.getTrending(catalog).single()
            assertEquals(site, preview.service)
            assertEquals(2L, preview.remoteId)
            assertEquals("S2", preview.title)
            assertEquals("Manhwa", preview.mediaType)
            assertEquals("2026-12-04", preview.updatedAtText)
            assertEquals("https://example.test/2.jpg", preview.coverUrl)
            assertEquals("https://example.test/2", preview.url)
            assertEquals(2025, preview.startYear)
            assertEquals(8.5f, preview.score)

            val next = discovery.nextTrendingPage(catalog.copy(page = 2), existing = listOf(preview))
            assertEquals(3, next.page)
            assertEquals("OEL", next.items.single().mediaType)
            assertFalse(next.hasMore)
            assertEquals(8, server.requestCount)
            listOf(1, 2, 2, 3).forEachIndexed { index, id ->
                val search = server.takeRequest()
                assertEquals("POST", search.method)
                assertEquals("/v1/releases/search", search.path)
                assertEquals(null, search.getHeader("Authorization"))
                val body = Json.parseToJsonElement(search.body.readUtf8()).jsonObject
                assertEquals((index + 1).toString(), body["page"]!!.jsonPrimitive.content)
                assertEquals("date", body["orderby"]!!.jsonPrimitive.content)
                assertEquals("desc", body["asc"]!!.jsonPrimitive.content)
                assertEquals("true", body["include_metadata"]!!.jsonPrimitive.content)
                val end = LocalDate.parse(body["end_date"]!!.jsonPrimitive.content)
                assertEquals(end.minusDays(6).toString(), body["start_date"]!!.jsonPrimitive.content)
                val details = server.takeRequest()
                assertEquals("GET", details.method)
                assertEquals("/v1/series/$id", details.path)
                assertEquals(null, details.getHeader("Authorization"))
            }

            enqueuePage(4, "Novel", "2026-12-05")
            val novel = discovery.getTrending(catalog.copy(contentType = ContentType.NOVEL)).single()
            assertEquals("Novel", novel.mediaType)

            server.enqueue(MockResponse().setBody("""{"results":[{"metadata":{"series":{"series_id":5}}}]}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            val failure = runCatching { discovery.getTrending(catalog) }.exceptionOrNull()
            assertEquals("HTTP 503", failure?.message)
        }
    }

    @Test
    fun `mangaupdates default and sibling rankings still use series search`() = runBlocking {
        val catalog = TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, page = 1)
        val orders = listOf(
            null to "score",
            "mu_score" to "score",
            "mu_year" to "year",
            "mu_title" to "title",
            "mu_weekly" to "week_pos",
        )
        for ((category, order) in orders) {
            coEvery { mangaUpdatesRepository.getRankings(order, 2) } returns listOf(item(42, order))
            assertEquals(order, service.getTrending(catalog.copy(category = category)).single().title)
        }
    }

    @Test
    fun `unrelated rankings and schedules never fetch Bangumi tags or offer a second sort`() = runBlocking {
        val sources = listOf(
            ScrobblerService.ANILIST to "al_anime_trending",
            ScrobblerService.MAL to "anime_all",
            ScrobblerService.KITSU to "trending_anime",
            ScrobblerService.SHIKIMORI to "anime",
            ScrobblerService.BANGUMI to "calendar_2",
            ScrobblerService.BANGUMI to "unknown",
        )
        for ((provider, category) in sources) {
            val key = trackingCategorySourceName(provider, category)
            assertEquals("TRACKING_${provider.name}_$category", key)
            assertEquals(null, bangumiBrowserCategory(key))
            val source = mockk<ContentSource> { every { name } returns key }
            val repository = TrackingContentRepository(source, bangumiRepository)
            assertTrue(repository.sortOrders.isEmpty())
            assertTrue(repository.getFilterOptions().effectiveTagGroups.isEmpty())
        }
        coVerify(exactly = 0) { bangumiRepository.getBrowserFilterOptions(any(), any()) }
    }

    @Test
    fun `Bangumi rankings keep their tags and toolbar date order`() = runBlocking {
        val provider = ScrobblerService.BANGUMI
        val rankings = service.getCapabilities(provider).discoveryCategories.filterNot { it.id == "calendar" }
        for (ranking in rankings) {
            assertEquals(ranking.id, bangumiBrowserCategory(trackingCategorySourceName(provider, ranking.id)))
        }
        val source = mockk<ContentSource> { every { name } returns trackingCategorySourceName(provider, "book") }
        val tag = ContentTag("Example", "bgm|0|example", source)
        val repository = TrackingContentRepository(source, bangumiRepository)
        coEvery { bangumiRepository.getBrowserFilterOptions("book", source) } returns
            ContentListFilterOptions(availableTags = setOf(tag))
        assertTrue(repository.sortOrders.isEmpty())
        val filter = ContentListFilter(tags = repository.getFilterOptions().availableTags)
        assertEquals(setOf(tag), filter.tags)
        val date = rankings.single { it.id == "book" }.sortOptions.single { it.id == "bangumi_date" }
        coEvery { bangumiRepository.getRankings("book", 1, SortOrder.NEWEST, filter) } returns emptyList()
        service.getTrending(
            TrackingSiteCatalog(provider, category = "book", listFilter = filter, trackingSortKey = date.trackingSortKey),
        )
        coVerify(exactly = 1) { bangumiRepository.getRankings("book", 1, SortOrder.NEWEST, filter) }
    }

    @Test
    fun `AniList anime trending toolbar switches to the recent releases request`() = runBlocking {
        val provider = ScrobblerService.ANILIST
        val trending = service.getCapabilities(provider).discoveryCategories.single { it.id == "al_anime_trending" }
        val recent = trending.sortOptions.single { it.id == "al_anime_recent" }
        coEvery {
            aniListRepository.getTrending("ANIME", "TRENDING_DESC", 1, any(), null, null, true, false)
        } returns listOf(item(1L, "Trending"))
        coEvery {
            aniListRepository.getTrending("ANIME", "START_DATE_DESC", 1, any(), null, null, true, true)
        } returns listOf(item(2L, "Recent"))
        val initial = TrackingSiteCatalog(provider, category = trending.id)
        assertEquals(1L, service.getTrending(initial).single().remoteId)
        assertEquals(2L, service.getTrending(initial.copy(category = recent.targetCategoryId)).single().remoteId)
    }

    @Test
    fun `anilist recent releases expose sibling entry and request paged manga`() = runBlocking {
        val categories = service.getCapabilities(ScrobblerService.ANILIST).discoveryCategories
        val recent = categories.single { it.id == "al_manga_recent" }
        assertEquals("al_manga_recent", recent.defaultSortOptionId)
        assertTrue(categories.single { it.id == "al_manga_trending" }.sortOptions.any { it.id == "al_manga_recent" })
        coEvery {
            aniListRepository.getTrending("MANGA", "START_DATE_DESC", 2, any(), null, null, true, true)
        } returns listOf(item(1L, "Recent"))
        assertEquals(listOf(1L), service.getTrending(TrackingSiteCatalog(ScrobblerService.ANILIST, category = "al_manga_recent", page = 1)).map { it.remoteId })
        assertEquals(", startDate_greater: 1, startDate_lesser: 20270101, status_not: NOT_YET_RELEASED", aniListReleasedDateFilter(LocalDate.of(2026, 12, 31)))
    }

    @Test
    fun `anilist recently released anime excludes future titles and keeps pagination and adult setting`() = runBlocking {
        every { appSettings.isNsfwContentDisabled } returns true
        val categories = service.getCapabilities(ScrobblerService.ANILIST).discoveryCategories
        val recent = categories.single { it.id == "al_anime_recent" }
        assertEquals("al_anime_recent", recent.defaultSortOptionId)
        assertTrue(categories.single { it.id == "al_anime_trending" }.sortOptions.any { it.id == "al_anime_recent" })
        coEvery {
            aniListRepository.getTrending("ANIME", "START_DATE_DESC", 2, any(), null, null, false, true)
        } returns listOf(item(2L, "Recent anime"))
        assertEquals(
            listOf(2L),
            service.getTrending(
                TrackingSiteCatalog(ScrobblerService.ANILIST, category = "al_anime_recent", page = 1),
            ).map { it.remoteId },
        )
    }

    @Test
    fun `anilist search routes manga, novel, video, and interleaved all queries accurately`() = runBlocking {
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", listOf("MANGA", "ONE_SHOT"), any(), null, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(1L, "Frieren Manga"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", listOf("NOVEL"), any(), null, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(2L, "Frieren Novel"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "ANIME", null, any(), null, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(10L, "Anime 1"), item(11L, "Anime 2"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", null, any(), null, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(20L, "Manga 1"), item(21L, "Manga 2"))

        val manga = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "frieren", ContentType.MANGA))
        val novel = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "frieren", ContentType.NOVEL))
        val video = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "frieren", ContentType.VIDEO))
        val all = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "frieren", null))

        assertEquals(listOf(1L), manga.map { it.remoteId })
        assertEquals(listOf(2L), novel.map { it.remoteId })
        assertEquals(listOf(10L, 11L), video.map { it.remoteId })
        assertEquals(listOf(10L, 20L, 11L, 21L), all.map { it.remoteId })
    }

    @Test
    fun `shikimori and kitsu filter novel vs manga kinds`() = runBlocking {
        coEvery { shikimoriRepository.searchManga("rezero", 0, "novel,light_novel", false) } returns listOf(item(5L, "LN"))
        coEvery { kitsuRepository.searchManga("rezero", 0, "manga,manhwa,manhua,oneshot,oel,doujin") } returns listOf(item(6L, "Manga"))

        val shikiNovels = service.search(TrackingSiteCatalog(ScrobblerService.SHIKIMORI, "rezero", ContentType.NOVEL))
        val kitsuManga = service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "rezero", ContentType.MANGA))

        assertEquals(listOf(5L), shikiNovels.map { it.remoteId })
        assertEquals(listOf(6L), kitsuManga.map { it.remoteId })
        coVerify(exactly = 0) { shikimoriRepository.findAnime(any(), any(), any()) }
        coVerify(exactly = 0) { kitsuRepository.findAnime(any(), any()) }
    }

    @Test
    fun `mangaupdates keyword search respects reading types across manga, novel, and all plus pagination`() = runBlocking {
        val mangaTypes = listOf("Manga", "Manhwa", "Manhua", "Doujinshi", "OEL")
        coEvery { mangaUpdatesRepository.searchSeries("berserk", 0, mangaTypes) } returns listOf(item(1L, "Page 1"))
        coEvery { mangaUpdatesRepository.searchSeries("berserk", 100, mangaTypes) } returns listOf(item(2L, "Page 2"))
        coEvery { mangaUpdatesRepository.searchSeries("spice", 0, listOf("Novel")) } returns listOf(item(3L, "Novel Page 1"))
        coEvery { mangaUpdatesRepository.searchSeries("spice", 0, null) } returns listOf(item(4L, "All Page 1"))
        coEvery { malRepository.searchEntities(EntityType.CHARACTER, "guts") } returns listOf(item(10L, "Guts"))

        val muPage0 = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "berserk", ContentType.MANGA, page = 0))
        val muPage1 = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "berserk", ContentType.MANGA, page = 1))
        val muNovel = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "spice", ContentType.NOVEL, page = 0))
        val muAll = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "spice", null, page = 0))
        val malCharsPage0 = service.searchEntities(ScrobblerService.MAL, EntityType.CHARACTER, "guts", page = 0)
        val malCharsPage1 = service.searchEntities(ScrobblerService.MAL, EntityType.CHARACTER, "guts", page = 1)

        assertEquals(listOf(1L), muPage0.map { it.remoteId })
        assertEquals(listOf(2L), muPage1.map { it.remoteId })
        assertEquals(listOf(3L), muNovel.map { it.remoteId })
        assertEquals(listOf(4L), muAll.map { it.remoteId })
        assertEquals(listOf(10L), malCharsPage0.map { it.remoteId })
        assertEquals(emptyList<Long>(), malCharsPage1.map { it.remoteId })
        coVerify(exactly = 1) { malRepository.searchEntities(EntityType.CHARACTER, "guts") }
    }

    @Test
    fun `kitsu, mal, shikimori, and bangumi propagate errors when all launched search branches fail`() = runBlocking {
        coEvery { kitsuRepository.searchManga("offline", 0, any()) } throws IOException("kitsu down")
        coEvery { malRepository.searchAnime("offline", 0, 20, true) } throws IOException("mal down")
        coEvery { shikimoriRepository.findAnime("offline", 0, false) } throws IOException("shiki anime down")
        coEvery { shikimoriRepository.searchManga("offline", 0, null, false) } returns listOf(item(42L, "Partial Survival"))

        assertThrows(IOException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "offline", ContentType.MANGA)) }
        }
        assertThrows(IOException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.MAL, "offline", ContentType.VIDEO)) }
        }
        // Partial failure still returns the surviving branch when searching All.
        val partial = service.search(TrackingSiteCatalog(ScrobblerService.SHIKIMORI, "offline", null))
        assertEquals(listOf(42L), partial.map { it.remoteId })
    }

    @Test
    fun `global NSFW restriction hides Kitsu ecchi category and propagates to AniList, MAL, and Shikimori`() = runBlocking {
        nsfwDisabled = true
        val kitsuCaps = service.getCapabilities(ScrobblerService.KITSU)
        assertFalse(kitsuCaps.discoveryCategories.any { it.id == "ecchi" })

        coEvery {
            aniListRepository.getTrending(
                mediaType = "MANGA",
                sort = "TRENDING_DESC",
                page = 1,
                perPage = any(),
                format = null,
                countryOfOrigin = null,
                allowAdult = false,
            )
        } returns listOf(item(1L, "Clean Manga"))
        coEvery {
            aniListRepository.searchMedia("test", 0, "MANGA", any(), any(), null, MetadataAdultVisibility.HIDE)
        } returns listOf(item(4L, "Clean AniList"))
        coEvery { malRepository.searchManga("test", 0, limit = 20, nsfw = false) } returns listOf(item(2L, "Clean MAL"))
        coEvery { shikimoriRepository.searchManga("test", 0, any(), censored = true) } returns listOf(item(3L, "Clean Shiki"))

        val al = service.getTrending(TrackingSiteCatalog(ScrobblerService.ANILIST, category = "al_manga_trending"))
        val mal = service.search(TrackingSiteCatalog(ScrobblerService.MAL, "test", ContentType.MANGA))
        val shiki = service.search(TrackingSiteCatalog(ScrobblerService.SHIKIMORI, "test", ContentType.MANGA))

        assertTrue(al.map { it.remoteId } == listOf(1L))
        val alSearch = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "test", ContentType.MANGA))
        assertTrue(alSearch.map { it.remoteId } == listOf(4L))
        assertTrue(mal.map { it.remoteId } == listOf(2L))
        assertTrue(shiki.map { it.remoteId } == listOf(3L))
    }

    @Test
    fun `All media searches run concurrently within the provider request budget`() = runTest {
        coEvery { kitsuRepository.findAnime("both", 0) } coAnswers {
            delay(7_000)
            listOf(item(1L, "Anime"))
        }
        coEvery { kitsuRepository.searchManga("both", 0, null) } coAnswers {
            delay(7_000)
            listOf(item(2L, "Manga"))
        }

        val items = service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "both", null))

        assertEquals(listOf(1L, 2L), items.map { it.remoteId })
        assertEquals(7_000L, testScheduler.currentTime)
    }

    @Test
    fun `a timed out media request preserves a sibling match and fails when that sibling is empty`() = runTest {
        coEvery { kitsuRepository.findAnime("partial", 0) } returns listOf(item(1L, "Anime"))
        coEvery { kitsuRepository.searchManga("partial", 0, null) } coAnswers { awaitCancellation() }
        coEvery { kitsuRepository.findAnime("empty", 0) } returns emptyList()
        coEvery { kitsuRepository.searchManga("empty", 0, null) } coAnswers { awaitCancellation() }

        val items = service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "partial", null))
        assertEquals(listOf(1L), items.map { it.remoteId })
        assertEquals(12_000L, testScheduler.currentTime)

        val failure = runCatching { service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "empty", null)) }
        assertTrue(failure.exceptionOrNull() is SocketTimeoutException)
        assertEquals(24_000L, testScheduler.currentTime)
    }

    @Test
    fun `merged All-media search throws on empty plus failure, keeps partial matches, and propagates cancellation`() = runBlocking {
        // Kitsu (searchMergedDual): failure + empty -> throws (both directions)
        coEvery { kitsuRepository.findAnime("mixed1", 0) } throws IOException("anime failed")
        coEvery { kitsuRepository.searchManga("mixed1", 0, null) } returns emptyList()
        assertThrows(IOException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "mixed1", null)) }
        }

        coEvery { kitsuRepository.findAnime("mixed2", 0) } returns emptyList()
        coEvery { kitsuRepository.searchManga("mixed2", 0, null) } throws IOException("manga failed")
        assertThrows(IOException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "mixed2", null)) }
        }

        // Empty + empty -> successful empty search
        coEvery { kitsuRepository.findAnime("none", 0) } returns emptyList()
        coEvery { kitsuRepository.searchManga("none", 0, null) } returns emptyList()
        assertEquals(emptyList<Long>(), service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "none", null)).map { it.remoteId })

        // Cancellation propagates instead of becoming an empty or IO failure
        coEvery { kitsuRepository.findAnime("cancel", 0) } throws CancellationException("cancelled")
        coEvery { kitsuRepository.searchManga("cancel", 0, null) } returns listOf(item(99L, "Ignored"))
        assertThrows(CancellationException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.KITSU, "cancel", null)) }
        }

        // AniList All shares the same rule: failure + empty -> throws, failure + match -> returns match
        coEvery { aniListRepository.searchMedia("al_mixed", 0, "ANIME", null, any(), any(), any()) } throws IOException("al anime fail")
        coEvery { aniListRepository.searchMedia("al_mixed", 0, "MANGA", null, any(), any(), any()) } returns emptyList()
        assertThrows(IOException::class.java) {
            runBlocking { service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "al_mixed", null)) }
        }

        coEvery { aniListRepository.searchMedia("al_partial", 0, "ANIME", null, any(), any(), any()) } throws IOException("al anime fail")
        coEvery { aniListRepository.searchMedia("al_partial", 0, "MANGA", null, any(), any(), any()) } returns listOf(item(7L, "Manga Match"))
        assertEquals(
            listOf(7L),
            service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, "al_partial", null)).map { it.remoteId },
        )
    }

    @Test
    fun `parseMangaUpdatesJson rejects HTTP 400 validation envelopes and accepts 200 empty results`() {
        val req = Request.Builder().url("https://api.mangaupdates.com/v1/series/search").build()
        val errorResponse = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(400)
            .message("Bad Request")
            .body("""{"status":"exception","reason":"Field Validation Error"}""".toResponseBody("application/json".toMediaType()))
            .build()
        assertThrows(IOException::class.java) {
            parseMangaUpdatesJson(errorResponse)
        }

        val okEmptyResponse = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("""{"total_hits":0,"results":[]}""".toResponseBody("application/json".toMediaType()))
            .build()
        val parsed = parseMangaUpdatesJson(okEmptyResponse)
        assertEquals(0, parsed.optJSONArray("results")?.length())
    }

    @Test
    fun `anilist All media uses single combined query for global sort and narrows when reading-only counts apply`() = runBlocking {
        val scoreFilter = MetadataSearchFilter(sort = MetadataSortOption.SCORE)
        val chapterFilter = MetadataSearchFilter(chaptersMin = 50)
        val tvFilter = MetadataSearchFilter(formats = setOf(MetadataMediaFormat.TV))

        coEvery { aniListRepository.searchMedia(null, 0, null, null, 20, scoreFilter, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(1L, "Global Top"))
        coEvery { aniListRepository.searchMedia(null, 0, "MANGA", null, 20, chapterFilter, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(2L, "Long Manga"))
        coEvery { aniListRepository.searchMedia(null, 0, "ANIME", null, 20, tvFilter, MetadataAdultVisibility.INCLUDE_ALL) } returns
            listOf(item(3L, "TV Show"))

        val globalSorted = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, null, null, metadataFilter = scoreFilter))
        val readingOnly = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, null, null, metadataFilter = chapterFilter))
        val videoOnly = service.search(TrackingSiteCatalog(ScrobblerService.ANILIST, null, null, metadataFilter = tvFilter))

        assertEquals(listOf(1L), globalSorted.map { it.remoteId })
        assertEquals(listOf(2L), readingOnly.map { it.remoteId })
        assertEquals(listOf(3L), videoOnly.map { it.remoteId })
    }

    @Test
    fun `global NSFW disable hides adult controls and forces HIDE on AniList even if ADULT_ONLY is passed`() = runBlocking {
        nsfwDisabled = true
        every { aniListRepository.isAuthorized } returns false
        val adultFilter = MetadataSearchFilter(adultVisibility = MetadataAdultVisibility.ADULT_ONLY)
        coEvery {
            aniListRepository.searchMedia("test", 0, "MANGA", listOf("MANGA", "ONE_SHOT"), 10, adultFilter, MetadataAdultVisibility.HIDE)
        } returns listOf(item(9L, "Safe Result"))

        val caps = service.getFilterCapabilities(ScrobblerService.ANILIST, ContentType.MANGA, hasQuery = true)
        assertFalse(caps.supportsAdultVisibility)
        assertFalse(caps.supportsAdultOnlyMode)

        val result = service.search(
            TrackingSiteCatalog(ScrobblerService.ANILIST, "test", ContentType.MANGA, metadataFilter = adultFilter),
        )
        assertEquals(listOf(9L), result.map { it.remoteId })
    }

    @Test
    fun `non-AniList capabilities honestly reflect keyword vs blank modes and wire supported filters`() = runBlocking {
        // Shikimori supports keyword + blank filters for specific media types, not All.
        assertFalse(service.getFilterCapabilities(ScrobblerService.SHIKIMORI, null, hasQuery = false).hasAnyFilters)
        assertTrue(service.getFilterCapabilities(ScrobblerService.SHIKIMORI, ContentType.MANGA, hasQuery = true).hasAnyFilters)
        // Kitsu, Bangumi, MAL hide filters during keyword search because those endpoints ignore them.
        assertFalse(service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.MANGA, hasQuery = true).hasAnyFilters)
        assertTrue(service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.NOVEL, hasQuery = false).hasAnyFilters)
        assertFalse(service.getFilterCapabilities(ScrobblerService.BANGUMI, ContentType.MANGA, hasQuery = true).hasAnyFilters)
        assertFalse(service.getFilterCapabilities(ScrobblerService.MAL, ContentType.VIDEO, hasQuery = true).hasAnyFilters)
        assertTrue(service.getFilterCapabilities(ScrobblerService.MAL, ContentType.VIDEO, hasQuery = false).hasAnyFilters)
        // MangaUpdates supports sort in both blank and keyword search.
        assertTrue(service.getFilterCapabilities(ScrobblerService.MANGAUPDATES, ContentType.MANGA, hasQuery = true).hasAnyFilters)

        val shikiFilter = MetadataSearchFilter(
            sort = MetadataSortOption.SCORE,
            statuses = linkedSetOf(MetadataPublishingStatus.RELEASING, MetadataPublishingStatus.FINISHED),
            year = 2024,
        )
        coEvery {
            shikimoriRepository.getMangaList(
                order = "ranked",
                status = "ongoing,released",
                season = "2024",
                kind = "manga,manhwa,manhua,one_shot,doujin",
                search = "frieren",
                page = 1,
                limit = 20,
                censored = false,
            )
        } returns listOf(item(50L, "Shiki Filtered"))

        val shikiResult = service.search(
            TrackingSiteCatalog(ScrobblerService.SHIKIMORI, "frieren", ContentType.MANGA, metadataFilter = shikiFilter),
        )
        assertEquals(listOf(50L), shikiResult.map { it.remoteId })

        // Kitsu blank Novel ranking forwards novel subtype.
        val kitsuFilter = MetadataSearchFilter(sort = MetadataSortOption.SCORE)
        coEvery { kitsuRepository.getRankings("manga", null, 1, "-averageRating", subtypes = "novel") } returns
            listOf(item(60L, "Kitsu Novel"))
        val kitsuResult = service.search(
            TrackingSiteCatalog(ScrobblerService.KITSU, null, ContentType.NOVEL, metadataFilter = kitsuFilter),
        )
        assertEquals(listOf(60L), kitsuResult.map { it.remoteId })

        // MangaUpdates keyword sort forwards search + orderby + reading types.
        val muFilter = MetadataSearchFilter(sort = MetadataSortOption.NEWEST)
        val mangaTypes = listOf("Manga", "Manhwa", "Manhua", "Doujinshi", "OEL")
        coEvery { mangaUpdatesRepository.getRankings("year", 1, search = "berserk", types = mangaTypes) } returns
            listOf(item(70L, "MU Sorted Manga"))
        coEvery { mangaUpdatesRepository.getRankings("year", 1, search = "overlord", types = listOf("Novel")) } returns
            listOf(item(71L, "MU Sorted Novel"))
        coEvery { mangaUpdatesRepository.getRankings("year", 1, search = "any", types = null) } returns
            listOf(item(72L, "MU Sorted All"))

        val muManga = service.search(
            TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "berserk", ContentType.MANGA, metadataFilter = muFilter),
        )
        val muNovel = service.search(
            TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "overlord", ContentType.NOVEL, metadataFilter = muFilter),
        )
        val muAll = service.search(
            TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "any", null, metadataFilter = muFilter),
        )
        assertEquals(listOf(70L), muManga.map { it.remoteId })
        assertEquals(listOf(71L), muNovel.map { it.remoteId })
        assertEquals(listOf(72L), muAll.map { it.remoteId })
    }

    @Test
    fun `anilist format capabilities isolate Manga and Novel, Shikimori omits unsupported anime statuses and default keyword order, and MAL seasonal respects NSFW`() = runBlocking {
        every { aniListRepository.isAuthorized } returns false
        val alMangaCaps = service.getFilterCapabilities(ScrobblerService.ANILIST, ContentType.MANGA, hasQuery = false)
        val alNovelCaps = service.getFilterCapabilities(ScrobblerService.ANILIST, ContentType.NOVEL, hasQuery = false)
        assertEquals(listOf(MetadataMediaFormat.MANGA, MetadataMediaFormat.ONE_SHOT), alMangaCaps.supportedFormats)
        assertTrue(alNovelCaps.supportedFormats.isEmpty())

        val shikiVideoCaps = service.getFilterCapabilities(ScrobblerService.SHIKIMORI, ContentType.VIDEO, hasQuery = true)
        val shikiMangaCaps = service.getFilterCapabilities(ScrobblerService.SHIKIMORI, ContentType.MANGA, hasQuery = true)
        assertFalse(MetadataPublishingStatus.HIATUS in shikiVideoCaps.supportedStatuses)
        assertFalse(MetadataPublishingStatus.CANCELLED in shikiVideoCaps.supportedStatuses)
        assertTrue(MetadataPublishingStatus.HIATUS in shikiMangaCaps.supportedStatuses)

        nsfwDisabled = true
        val expectedSeason = "spring_${LocalDate.now().year}"
        coEvery {
            shikimoriRepository.getAnimeList(
                order = null,
                status = "ongoing",
                season = expectedSeason,
                search = "frieren",
                page = 1,
                limit = 20,
                censored = true,
            )
        } returns listOf(item(80L, "Shiki Season Keyword"))

        val shikiAnime = service.search(
            TrackingSiteCatalog(
                service = ScrobblerService.SHIKIMORI,
                query = "frieren",
                contentType = ContentType.VIDEO,
                metadataFilter = MetadataSearchFilter(
                    sort = MetadataSortOption.DEFAULT,
                    statuses = linkedSetOf(MetadataPublishingStatus.RELEASING, MetadataPublishingStatus.HIATUS),
                    season = MetadataSeason.SPRING,
                ),
            ),
        )
        assertEquals(listOf(80L), shikiAnime.map { it.remoteId })

        coEvery {
            malRepository.getSeasonalAnime(
                year = 2025,
                season = "fall",
                sort = "anime_num_list_users",
                limit = 20,
                offset = 0,
                nsfw = false,
            )
        } returns listOf(item(90L, "MAL Fall 2025 SFW"))

        val malSeasonal = service.search(
            TrackingSiteCatalog(
                service = ScrobblerService.MAL,
                query = null,
                contentType = ContentType.VIDEO,
                metadataFilter = MetadataSearchFilter(year = 2025, season = MetadataSeason.FALL),
            ),
        )
        assertEquals(listOf(90L), malSeasonal.map { it.remoteId })
    }

    @Test
    fun `mangaupdates omits unsupported Updated sort, kitsu gates Title to Video only, and MAL never fabricates a season`() = runBlocking {
        // Finding #5: MangaUpdates must not advertise UPDATED in keyword or blank mode, and coerceFor strips it.
        for (hasQuery in listOf(false, true)) {
            for (ct in listOf(null, ContentType.MANGA, ContentType.NOVEL)) {
                val caps = service.getFilterCapabilities(ScrobblerService.MANGAUPDATES, ct, hasQuery = hasQuery)
                assertFalse(MetadataSortOption.UPDATED in caps.supportedSorts)
                assertTrue(MetadataSortOption.SCORE in caps.supportedSorts)
                assertTrue(MetadataSortOption.NEWEST in caps.supportedSorts)
                assertTrue(MetadataSortOption.TITLE in caps.supportedSorts)
                val coerced = MetadataSearchFilter(sort = MetadataSortOption.UPDATED).coerceFor(caps, ct)
                assertEquals(MetadataSortOption.DEFAULT, coerced.sort)
            }
        }

        // Finding #6: Kitsu exposes TITLE only on blank Video, never on Manga/Novel/All or keyword search.
        val kitsuBlankVideo = service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.VIDEO, hasQuery = false)
        val kitsuBlankManga = service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.MANGA, hasQuery = false)
        val kitsuBlankNovel = service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.NOVEL, hasQuery = false)
        val kitsuBlankAll = service.getFilterCapabilities(ScrobblerService.KITSU, null, hasQuery = false)
        val kitsuKeywordVideo = service.getFilterCapabilities(ScrobblerService.KITSU, ContentType.VIDEO, hasQuery = true)
        assertTrue(MetadataSortOption.TITLE in kitsuBlankVideo.supportedSorts)
        assertFalse(MetadataSortOption.TITLE in kitsuBlankManga.supportedSorts)
        assertFalse(MetadataSortOption.TITLE in kitsuBlankNovel.supportedSorts)
        assertTrue(MetadataSortOption.SCORE in kitsuBlankManga.supportedSorts)
        assertTrue(MetadataSortOption.SCORE in kitsuBlankNovel.supportedSorts)
        assertFalse(kitsuBlankAll.hasAnyFilters)
        assertFalse(kitsuKeywordVideo.hasAnyFilters)
        // Switching Video (TITLE) -> Novel strips TITLE to DEFAULT.
        assertEquals(
            MetadataSortOption.DEFAULT,
            MetadataSearchFilter(sort = MetadataSortOption.TITLE).coerceFor(kitsuBlankNovel, ContentType.NOVEL).sort,
        )

        // Finding #8: MAL capabilities require both year and season; incomplete year-only never calls getSeasonalAnime.
        val malBlankVideo = service.getFilterCapabilities(ScrobblerService.MAL, ContentType.VIDEO, hasQuery = false)
        assertTrue(malBlankVideo.requiresYearForSeason)
        assertTrue(malBlankVideo.requiresSeasonForYear)
        coEvery { malRepository.getAnimeRanking("all", 20, 0, nsfw = true) } returns listOf(item(91L, "Ordinary Browse"))
        val malFallback = service.search(
            TrackingSiteCatalog(
                service = ScrobblerService.MAL,
                query = null,
                contentType = ContentType.VIDEO,
                category = "anime_all",
                metadataFilter = MetadataSearchFilter(year = 2020, season = null),
            ),
        )
        assertEquals(listOf(91L), malFallback.map { it.remoteId })
        coVerify(exactly = 0) { malRepository.getSeasonalAnime(any(), any(), any(), any(), any(), any()) }
    }
}
