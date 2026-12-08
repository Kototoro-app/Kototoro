package org.skepsun.kototoro.tracking.discovery.data

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.common.domain.ScrobblerRepositoryMap
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuRepository
import org.skepsun.kototoro.scrobbling.mal.data.MALRepository
import org.skepsun.kototoro.scrobbling.mangaupdates.data.MangaUpdatesRepository
import org.skepsun.kototoro.scrobbling.shikimori.data.ShikimoriRepository
import org.skepsun.kototoro.scrobbling.simkl.data.SimklRepository
import org.skepsun.kototoro.scrobbling.tmdb.data.TmdbRepository
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog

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

    private val service = DefaultTrackingSiteDiscoveryService(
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
    fun `anilist search routes manga, novel, video, and interleaved all queries accurately`() = runBlocking {
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", listOf("MANGA", "ONE_SHOT"), any()) } returns
            listOf(item(1L, "Frieren Manga"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", listOf("NOVEL"), any()) } returns
            listOf(item(2L, "Frieren Novel"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "ANIME", null, any()) } returns
            listOf(item(10L, "Anime 1"), item(11L, "Anime 2"))
        coEvery { aniListRepository.searchMedia("frieren", 0, "MANGA", null, any()) } returns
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
    fun `mangaupdates keyword pagination advances by 100 per page and MAL entity page 1 terminates`() = runBlocking {
        coEvery { mangaUpdatesRepository.findContent("berserk", 0) } returns listOf(item(1L, "Page 1"))
        coEvery { mangaUpdatesRepository.findContent("berserk", 100) } returns listOf(item(2L, "Page 2"))
        coEvery { malRepository.searchEntities(EntityType.CHARACTER, "guts") } returns listOf(item(10L, "Guts"))

        val muPage0 = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "berserk", ContentType.MANGA, page = 0))
        val muPage1 = service.search(TrackingSiteCatalog(ScrobblerService.MANGAUPDATES, "berserk", ContentType.MANGA, page = 1))
        val malCharsPage0 = service.searchEntities(ScrobblerService.MAL, EntityType.CHARACTER, "guts", page = 0)
        val malCharsPage1 = service.searchEntities(ScrobblerService.MAL, EntityType.CHARACTER, "guts", page = 1)

        assertEquals(listOf(1L), muPage0.map { it.remoteId })
        assertEquals(listOf(2L), muPage1.map { it.remoteId })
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
        coEvery { malRepository.searchManga("test", 0, limit = 20, nsfw = false) } returns listOf(item(2L, "Clean MAL"))
        coEvery { shikimoriRepository.searchManga("test", 0, any(), censored = true) } returns listOf(item(3L, "Clean Shiki"))

        val al = service.getTrending(TrackingSiteCatalog(ScrobblerService.ANILIST, category = "al_manga_trending"))
        val mal = service.search(TrackingSiteCatalog(ScrobblerService.MAL, "test", ContentType.MANGA))
        val shiki = service.search(TrackingSiteCatalog(ScrobblerService.SHIKIMORI, "test", ContentType.MANGA))

        assertTrue(al.map { it.remoteId } == listOf(1L))
        assertTrue(mal.map { it.remoteId } == listOf(2L))
        assertTrue(shiki.map { it.remoteId } == listOf(3L))
    }
}
