package org.skepsun.kototoro.sourcescore

import org.skepsun.kototoro.explore.data.manualSourceOrder
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertFalse
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import io.mockk.coEvery
import io.mockk.mockk
import java.util.Locale
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoreKey
import org.skepsun.kototoro.sourcescore.domain.SourceScoring

class SourceScoreRankerTest {

    private val ranker = SourceScoreRanker(mockk<SourceScoreService>(relaxed = true))
    private val previousLocale = Locale.getDefault()

    @AfterEach
    fun restoreLocale() {
        Locale.setDefault(previousLocale)
    }

    private fun source(name: String, locale: String = "en-US", type: ContentType = ContentType.MANGA): ContentSource =
        object : ContentSource {
            override val name = name
            override val locale = locale
            override val contentType = type
        }

    private fun info(source: ContentSource, pinned: Boolean = false) =
        ContentSourceInfo(source, isEnabled = true, isPinned = pinned)

    private fun board(now: Long, probes: List<SourceProbeEntity> = emptyList(), community: CommunitySourceScores? = null) =
        SourceScoreBoard(probes, community, now)

    private fun probe(source: String, ok: Int, fail: Int = 0, empty: Int = 0, day: Long): SourceProbeEntity =
        SourceProbeEntity(day, source, "manga", "details", false, ok, fail, empty, 0, "0,0,0,0,0,0,0,0,0,0,0,0")

    @Test
    fun `recommended keeps pinned order first and ranks the rest by local score`() {
        val now = 2_000L * SourceScoring.MILLIS_PER_DAY
        val day = SourceScoring.dayOf(now)
        val pinnedA = source("PIN_A")
        val pinnedB = source("PIN_B")
        val good = source("GOOD")
        val bad = source("BAD")
        val items = listOf(info(pinnedA, true), info(pinnedB, true), info(bad), info(good))
        val probeRows = listOf(
            probe("GOOD", ok = 30, day = day),
            probe("BAD", ok = 0, fail = 30, day = day),
        )
        val result = ranker.recommended(items, board(now, probeRows)).map { it.name }
        assertEquals(listOf("PIN_A", "PIN_B", "GOOD", "BAD"), result)
    }

    @Test
    fun `when the board is missing the list is untouched`() {
        val items = listOf(info(source("B")), info(source("A"), true))
        assertEquals(items, ranker.recommended(items, null))
    }

    private val now = 2_000L * SourceScoring.MILLIS_PER_DAY
    private val day = SourceScoring.dayOf(now)

    /** 30 tried sources from best to worst and one nobody has tried, listed last. */
    private val tried = (0 until 30).map { "S%02d".format(it) }
    private val withNewSource = (tried + "NEW").map { info(source(it)) }
    private val triedBoard = board(now, tried.mapIndexed { index, name -> probe(name, ok = 60 - index, fail = index, day = day) })

    @Test
    fun `only the Explore page gives an untried source a place`() {
        val ranked = ranker.recommended(withNewSource, triedBoard)
        assertEquals(tried.first(), ranked.first().name)
        assertNotEquals("NEW", ranked[7].name)
        val explored = ranker.exploreRecommended(ranked, triedBoard)
        assertEquals("NEW", explored[7].name)
        assertEquals(ranked - explored[7], explored - explored[7], "the others keep their order")
        assertEquals(explored, ranker.exploreRecommended(ranked, triedBoard), "the same visit does not move")

        val searched = ranker.searchOrder(withNewSource.map { it.mangaSource }, emptySet(), triedBoard).map { it.name }
        assertEquals(ranked.map { it.name }, searched, "a search asks the best source first")
    }

    @Test
    fun `a pinned source neither moves nor takes an exploration place`() {
        val items = listOf(info(source("PIN_B"), true), info(source("PIN_A"), true)) + withNewSource
        val explored = ranker.exploreRecommended(ranker.recommended(items, triedBoard), triedBoard)
        assertEquals(listOf("PIN_B", "PIN_A"), explored.take(2).map { it.name })
        assertEquals("NEW", explored[2 + 7].name)
    }

    @Test
    fun `cold start keeps the reader's order on every page`() {
        // Native, extension and JSON sources arrive as separate lists; their saved positions interleave.
        val arrived = listOf("NATIVE_1", "NATIVE_2", "MIHON_1", "JSON_LEGADO_1", "JSON_TVBOX_2", "JSON_UNPLACED") + tried
        val positions = mapOf("JSON_TVBOX_2" to 0, "NATIVE_2" to 1, "MIHON_1" to 2, "JSON_LEGADO_1" to 3, "NATIVE_1" to 4) +
            tried.mapIndexed { index, name -> name to 10 + index }
        val pinned = setOf("JSON_LEGADO_1", "NATIVE_2", "NATIVE_1")
        val manual = manualSourceOrder(arrived, positions, { it }) { it in pinned }
        assertEquals(listOf("NATIVE_2", "JSON_LEGADO_1", "NATIVE_1", "JSON_TVBOX_2", "MIHON_1") + tried + "JSON_UNPLACED", manual)

        val empty = board(now)
        val items = manual.map { info(source(it), it in pinned) }
        assertEquals(items, ranker.recommended(items, empty))
        assertEquals(items, ranker.exploreRecommended(items, empty))
        assertEquals(manual, ranker.searchOrder(items.map { it.mangaSource }, pinned, empty).map { it.name })
        // With scores the pinned ones still stand as they were arranged.
        assertEquals(manual.take(3), ranker.recommended(items, triedBoard).take(3).map { it.name })
    }

    @Test
    fun `the region of a language does not matter, its script does`() {
        fun same(a: String, b: String) = isSameLanguage(Locale.forLanguageTag(a), Locale.forLanguageTag(b))
        assertTrue(same("en", "en-US"))
        assertTrue(same("pt-BR", "pt-PT"))
        assertTrue(same("zh", "zh-TW"))
        assertTrue(same("zh-HK", "zh-Hant-TW"))
        assertFalse(same("zh-CN", "zh-TW"))
        assertFalse(same("en", "de"))
        assertFalse(isSameLanguage(null, Locale.ENGLISH))
        assertTrue(isSameLanguage(null, null))
        Locale.setDefault(Locale.US)
        val sources = listOf(source("FR", "fr"), source("ANY", ""), source("EN", "en"))
        assertEquals(listOf("EN", "FR", "ANY"), ranker.searchOrder(sources, emptySet(), board(now)).map { it.name })
    }

    @Test
    fun `dropping the public scores works at once and a read in progress does not bring them back`() = runBlocking {
        val withScores = board(now, community = CommunitySourceScores(
            now / 1000, emptyMap(), mapOf(SourceScoreKey("A", SourceMedium.MANGA) to CommunitySourceScore(0.1, 0.0, 100.0)),
        ))
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                when (reads++) {
                    0 -> withScores
                    1 -> {
                        started.complete(Unit)
                        release.await()
                        withScores
                    }
                    else -> board(now)
                }
            }
        }
        val ranker = SourceScoreRanker(service)
        assertTrue(ranker.board().hasCommunity)
        val refresh = async(Dispatchers.Default) { ranker.refresh() }
        started.await()
        val revision = ranker.revision.value
        ranker.dropCommunity()
        assertFalse(ranker.board().hasCommunity)
        assertTrue(ranker.revision.value > revision, "pages are told")
        release.complete(Unit)
        assertFalse(refresh.await().hasCommunity)
        assertFalse(ranker.board().hasCommunity)
        assertEquals(3, reads)
    }

    @Test
    fun `search orders pinned first then system language then rank and is stable`() {
        Locale.setDefault(Locale.US)
        val now = 2_000L * SourceScoring.MILLIS_PER_DAY
        val day = SourceScoring.dayOf(now)
        val pinnedForeign = source("PIN", "fr-FR")
        val localBad = source("LOCAL_BAD", "en-US")
        val localGood = source("LOCAL_GOOD", "en-US")
        val foreignGood = source("FOREIGN_GOOD", "ja-JP")
        val probes = listOf(
            probe("LOCAL_BAD", ok = 0, fail = 30, day = day),
            probe("LOCAL_GOOD", ok = 30, day = day),
            probe("FOREIGN_GOOD", ok = 30, day = day),
        )
        val sources = listOf(foreignGood, localBad, pinnedForeign, localGood)
        val ordered = ranker.searchOrder(sources, setOf("PIN"), board(now, probes)).map { it.name }
        assertEquals(listOf("PIN", "LOCAL_GOOD", "LOCAL_BAD", "FOREIGN_GOOD"), ordered)
    }

    @Test
    fun `community scores are used only when the snapshot is fresh and allowed`() {
        val now = 2_000L * SourceScoring.MILLIS_PER_DAY
        val community = CommunitySourceScores(
            generatedAt = now / 1000,
            priors = mapOf(SourceMedium.MANGA to 0.7),
            sources = mapOf(
                SourceScoreKey("GOOD", SourceMedium.MANGA) to CommunitySourceScore(0.95, 0.9, 100.0),
                SourceScoreKey("ADULT", SourceMedium.MANGA) to CommunitySourceScore(0.95, 0.9, 100.0),
            ),
            includeAdult = false,
        )
        val good = source("GOOD")
        val adult = source("ADULT", type = ContentType.HENTAI_MANGA)
        val goodRank = ranker.rankOf(good, board(now, community = community)).rank
        val adultRank = ranker.rankOf(adult, board(now, community = community)).rank
        assertTrue(goodRank > SourceScoring.DEFAULT_PRIOR)
        assertTrue(adultRank < goodRank, "adult entry must be ignored when the snapshot disallows adult")
    }
}
