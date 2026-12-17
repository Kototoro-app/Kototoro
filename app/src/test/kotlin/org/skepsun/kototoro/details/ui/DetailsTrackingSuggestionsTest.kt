package org.skepsun.kototoro.details.ui

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.dao.TrackingSiteDao
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService.ANILIST
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService.BANGUMI
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService.MANGAUPDATES
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService.TMDB
import org.skepsun.kototoro.tracking.discovery.data.DefaultTrackingSiteMatcher
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult

class DetailsTrackingSuggestionsTest {
    private suspend fun findDetailsSuggestion(
        services: List<ScrobblerService>,
        ignored: Pair<Int, Long>?,
        search: suspend (ScrobblerService) -> List<TrackingSiteMatchResult>,
    ) = searchDetailsSuggestions(services, ignored, search).best

    @Test
    fun `automatic opt outs survive toggling global and only affect the exact source`() {
        val muted = setOf("mihon:pkg:16:en:MANGA")
        val other = "mihon:pkg:16:fr:MANGA"
        assertEquals(false, allowDetailsSuggestions(false, muted, other, ContentType.MANGA, false))
        assertEquals(false, allowDetailsSuggestions(true, muted, muted.single(), ContentType.MANGA, false))
        assertEquals(true, allowDetailsSuggestions(true, muted, other, ContentType.MANGA, false))
        assertEquals(true, allowDetailsSuggestions(true, emptySet(), muted.single(), ContentType.MANGA, false))
    }

    @Test
    fun `image collections require opt in without overriding global or source exclusions`() {
        val source = "example"
        val imageTypes = setOf(ContentType.IMAGE_SET, ContentType.ARTIST_CG, ContentType.GAME_CG)
        for (type in ContentType.entries) {
            assertEquals(type !in imageTypes, allowDetailsSuggestions(true, emptySet(), source, type, false))
            assertEquals(true, allowDetailsSuggestions(true, emptySet(), source, type, true))
            assertEquals(false, allowDetailsSuggestions(false, emptySet(), source, type, true))
            assertEquals(false, allowDetailsSuggestions(true, setOf(source), source, type, true))
        }
    }

    @Test
    fun `all results preserve covers distinct site ids and alternatives outside the banner cutoff`() = runTest {
        val results = searchDetailsSuggestions(listOf(ANILIST, BANGUMI), null) { site ->
            (1L..7L).map { id ->
                val item = TrackingSiteItem(site, id, "Monster", coverUrl = "https://example.org/$id.png")
                match(site, id, if (id == 1L) 1f else .4f).copy(catalogItem = item)
            }
        }
        assertEquals(ANILIST, results.best?.service)
        assertEquals("https://example.org/1.png", results.best?.asCatalogItem()?.coverUrl)
        assertEquals(listOf(7, 7), results.sections.map { it.items.size })
        assertEquals("https://example.org/7.png", results.sections.last().items.last().coverUrl)
    }

    @Test
    fun `ambiguous results do not force a recommendation`() = runTest {
        val results = searchDetailsSuggestions(listOf(ANILIST), null) { listOf(match(it), match(it, 43L)) }
        assertNull(results.best)
        assertEquals(2, results.sections.single().items.size)
    }

    private fun match(site: ScrobblerService, id: Long = 42L, score: Float = 1f) =
        TrackingSiteMatchResult(site, id, title = "Monster", confidence = score)

    @Test
    fun `query up to three sites supporting the actual work media`() {
        val all = ScrobblerService.entries
        assertEquals(listOf(BANGUMI, ANILIST, MANGAUPDATES), suggestionServices(TMDB, ContentType.NOVEL, all))
        assertEquals(listOf(ANILIST, BANGUMI, TMDB), suggestionServices(ANILIST, ContentType.VIDEO, all))
        assertEquals(listOf(ANILIST), suggestionServices(TMDB, ContentType.MANGA, listOf(TMDB, ANILIST)))
    }

    @Test
    fun `equal matches on different sites prefer the first even if slower`() = runTest {
        val chosen = findDetailsSuggestion(listOf(ANILIST, BANGUMI), null) {
            if (it == ANILIST) delay(250)
            listOf(match(it))
        }
        assertEquals(match(ANILIST), chosen)
        assertEquals(match(BANGUMI), findDetailsSuggestion(listOf(ANILIST, BANGUMI), ANILIST.id to 42L) {
            listOf(match(it))
        })
    }

    @Test
    fun `ambiguous editions low confidence no result and already linked stay hidden`() = runTest {
        val sites = listOf(ANILIST)
        assertNull(findDetailsSuggestion(sites, null) { listOf(match(it), match(it, 43L, .99f)) })
        assertNull(findDetailsSuggestion(sites, null) { listOf(match(it, score = .89f)) })
        assertNull(findDetailsSuggestion(sites, null) { emptyList() })
        assertNull(findDetailsSuggestion(sites + BANGUMI, null) { listOf(match(it).copy(isLinked = it == BANGUMI)) })
        assertEquals(match(ANILIST), findDetailsSuggestion(sites, null) { listOf(match(it), match(it)) })
    }

    @Test
    fun `one error and one timeout do not discard the remaining site`() = runTest {
        val chosen = findDetailsSuggestion(listOf(ANILIST, BANGUMI, TMDB), null) {
            when (it) {
                ANILIST -> error("unavailable")
                BANGUMI -> awaitCancellation()
                else -> listOf(match(it))
            }
        }
        assertEquals(match(TMDB), chosen)
    }

    @Test
    fun `leaving a work cancels the search rather than publishing a partial match`() = runTest {
        val started = CompletableDeferred<Unit>()
        val request = async {
            findDetailsSuggestion(listOf(ANILIST, BANGUMI), null) {
                if (it == BANGUMI) {
                    started.complete(Unit)
                    awaitCancellation()
                }
                listOf(match(it))
            }
        }
        started.await()
        request.cancelAndJoin()
        assertTrue(request.isCancelled)
    }

    @Test
    fun `suggestions pass novel scope skip manga adaptations and never save`() = runTest {
        val db = mockk<MangaDatabase>()
        val dao = mockk<TrackingSiteDao>()
        val discovery = mockk<TrackingSiteDiscoveryService>()
        val content = Content(
            id = 23L, title = "Monster", altTitles = emptySet(), url = "/23", publicUrl = "https://example.org/23",
            rating = 0f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
            authors = emptySet(), source = mockk(),
        )
        every { db.getTrackingSiteDao() } returns dao
        coEvery { dao.findLinksByManga(ANILIST.id, 23L) } returns emptyList()
        every { discovery.getCapabilities(ANILIST).supportsSearch } returns true
        val catalog = TrackingSiteCatalog(ANILIST, "Monster", ContentType.NOVEL)
        coEvery { discovery.search(catalog) } returns listOf(
            TrackingSiteItem(ANILIST, 90L, "Monster", mediaType = "MANGA"),
            TrackingSiteItem(ANILIST, 91L, "Monster", mediaType = "NOVEL", coverUrl = "https://example.org/a.png"),
        )
        val matcher = DefaultTrackingSiteMatcher(db, discovery, mockk())
        val matches = matcher.matchLocalContent(ANILIST, content, persistAutoMatch = false, contentType = ContentType.NOVEL)
        assertEquals(listOf(91L), matches.map { it.remoteId })
        assertEquals("https://example.org/a.png", matches.single().catalogItem?.coverUrl)
        coVerify(exactly = 1) { discovery.search(catalog) }
        coVerify(exactly = 0) { dao.upsertLink(any()) }
    }
}
