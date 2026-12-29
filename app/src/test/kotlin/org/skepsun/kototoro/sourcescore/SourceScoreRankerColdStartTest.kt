package org.skepsun.kototoro.sourcescore

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.alternatives.domain.AlternativesUseCase
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.domain.SearchV2Helper
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoring

class SourceScoreRankerColdStartTest {

    private val previousLocale = Locale.getDefault()
    private val now = 2_000L * SourceScoring.MILLIS_PER_DAY
    private val day = SourceScoring.dayOf(now)

    @AfterEach
    fun restoreLocale() = Locale.setDefault(previousLocale)

    private fun source(name: String) = object : ContentSource {
        override val name = name
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }

    private fun probe(name: String, ok: Int, fail: Int = 0) =
        SourceProbeEntity(day, name, "manga", "details", false, ok, fail, 0, 0, List(12) { if (it == 0) 10 else 0 }.joinToString(","))

    @Test
    fun `cold cache ranks with the stable order and refreshes in the background without blocking`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "Pure never ranks by scores")
        Locale.setDefault(Locale.US)
        val ref = source("REF")
        val low = source("LOW")
        val high = source("HIGH")
        val board = SourceScoreBoard(
            probes = listOf(probe("HIGH", ok = 30), probe("LOW", ok = 0, fail = 30)),
            community = null,
            nowMillis = now,
        )
        val gate = CompletableDeferred<SourceScoreBoard>()
        val boardStarted = CompletableDeferred<Unit>()
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                boardStarted.complete(Unit)
                gate.await()
            }
        }
        val ranker = SourceScoreRanker(service)
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } returns listOf(low, high)
        }
        val useCase = AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = mockk<SearchV2Helper.Factory>(relaxed = true),
            mangaRepositoryFactory = mockk<ContentRepository.Factory>(relaxed = true),
            sourceScoreRanker = ranker,
        )
        assertNull(ranker.boardIfReady(), "cold cache is never waited for")
        val coldOrder = withTimeout(1_000) { useCase.getSources(ref, disabled = false).map { it.name } }
        assertEquals(listOf("LOW", "HIGH"), coldOrder, "stable reader order is kept while the board loads")
        withTimeout(2_000) { boardStarted.await() }
        assertNull(ranker.boardIfReady(), "the background refresh still has not completed")
        val before = ranker.revision.value
        gate.complete(board)
        withTimeout(2_000) { ranker.revision.first { it > before } }
        val warmOrder = useCase.getSources(ref, disabled = false).map { it.name }
        assertEquals(listOf("HIGH", "LOW"), warmOrder)
    }

    @Test
    fun `equal priority cold candidates with a community snapshot keep their original order`() = runBlocking {
        Locale.setDefault(Locale.US)
        val ref = source("REF")
        val one = source("ONE")
        val two = source("TWO")
        val community = org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores(
            generatedAt = now / 1000,
            priors = mapOf(org.skepsun.kototoro.sourcescore.domain.SourceMedium.MANGA to 0.5),
            sources = mapOf(
                org.skepsun.kototoro.sourcescore.domain.SourceScoreKey(
                    "ONE",
                    org.skepsun.kototoro.sourcescore.domain.SourceMedium.MANGA,
                ) to org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore(0.9, 0.9, 0.0),
                org.skepsun.kototoro.sourcescore.domain.SourceScoreKey(
                    "TWO",
                    org.skepsun.kototoro.sourcescore.domain.SourceMedium.MANGA,
                ) to org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore(0.1, 0.1, 0.0),
            ),
        )
        val board = SourceScoreBoard(probes = emptyList(), community = community, nowMillis = now)
        val ranker = SourceScoreRanker(mockk<SourceScoreService> {
            coEvery { board() } returns board
        })
        // Prime the cache directly for this unit-level ordering check.
        ranker.refresh()
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } returns listOf(two, one)
        }
        val useCase = AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = mockk<SearchV2Helper.Factory>(relaxed = true),
            mangaRepositoryFactory = mockk<ContentRepository.Factory>(relaxed = true),
            sourceScoreRanker = ranker,
        )
        val order = useCase.getSources(ref, disabled = false).map { it.name }
        assertEquals(listOf("TWO", "ONE"), order, "prior-only scores must not reorder equal-priority sources")
    }
}
