package org.skepsun.kototoro.alternatives.domain

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import org.skepsun.kototoro.sourcescore.testChapter
import org.skepsun.kototoro.sourcescore.testContent

class AutoFixRankingTest {

    private val now = 2_000L * SourceScoring.MILLIS_PER_DAY
    private val day = SourceScoring.dayOf(now)
    private val origins = mutableListOf<ProbeOrigin?>()

    private fun source(name: String) = object : ContentSource {
        override val name = name
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }

    private fun probe(source: String, ok: Int, fail: Int = 0) =
        SourceProbeEntity(day, source, "manga", "details", false, ok, fail, 0, 0, List(12) { if (it == 0) 10 else 0 }.joinToString(","))

    private fun content(source: ContentSource, id: Long, chapters: Int): Content =
        testContent(source, id).copy(
            id = id,
            chapters = List(chapters) { testChapter(source, id = 100L + it) },
        )

    private fun sourceRepo(source: ContentSource, healthy: Boolean, recordOrigin: Boolean = true): ContentRepository =
        mockk<ContentRepository>(relaxed = true) {
            coEvery { getDetails(any()) } coAnswers {
                if (recordOrigin) origins += currentCoroutineContext()[ProbeOrigin]
                firstArg()
            }
            coEvery { getDetails(any(), any()) } coAnswers {
                if (recordOrigin) origins += currentCoroutineContext()[ProbeOrigin]
                firstArg()
            }
            coEvery { getPages(any(), any()) } coAnswers {
                if (recordOrigin) origins += currentCoroutineContext()[ProbeOrigin]
                listOf(ContentPage(1L, "/page/1", null, source))
            }
            coEvery { getPageUrl(any()) } returns if (healthy) "https://example.test/page/1.jpg" else "not-a-url"
        }

    private suspend fun runner(
        candidates: List<Content>,
        board: SourceScoreBoard,
        warmRanker: Boolean = true,
        onBoardRead: () -> Unit = {},
        alternativesFlow: (List<Content>) -> kotlinx.coroutines.flow.Flow<Content> = { flowOf(*it.toTypedArray()) },
    ): AutoFixUseCase {
        val seedSource = source("SEED")
        val seed = content(seedSource, 1L, chapters = 1)
        val repos = mutableMapOf(seedSource.name to sourceRepo(seedSource, healthy = false))
        for (candidate in candidates) {
            val name = candidate.source.name
            repos.getOrPut(name) { sourceRepo(candidate.source, healthy = !name.startsWith("BAD")) }
        }
        val factory = mockk<ContentRepository.Factory> {
            every { create(any()) } answers { repos.getValue(firstArg<ContentSource>().name) }
        }
        val data = mockk<ContentDataRepository>(relaxed = true) {
            coEvery { findPreferredLocalContentById(1L, true) } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                seed
            }
        }
        val alternatives = mockk<AlternativesUseCase>()
        coEvery { alternatives.invoke(any(), any(), any()) } answers {
            if (secondArg<Boolean>()) emptyFlow() else alternativesFlow(candidates)
        }
        val migrate = mockk<MigrateUseCase>()
        coEvery { migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            origins += currentCoroutineContext()[ProbeOrigin]
            secondArg<Content>()
        }
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                onBoardRead()
                origins += currentCoroutineContext()[ProbeOrigin]
                board
            }
        }
        val ranker = SourceScoreRanker(service)
        if (warmRanker) ranker.refresh()
        return AutoFixUseCase(
            mangaRepositoryFactory = factory,
            alternativesUseCase = alternatives,
            migrateUseCase = migrate,
            mangaDataRepository = data,
            sourceScoreRanker = ranker,
        )
    }

    @Test
    fun `equal chapter counts are decided by the non-exploratory source rank`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "Pure never ranks by scores")
        val high = source("HIGH")
        val low = source("LOW")
        val board = SourceScoreBoard(
            probes = listOf(probe("HIGH", ok = 30), probe("LOW", ok = 0, fail = 30)),
            community = null,
            nowMillis = now,
        )
        val outcome = runner(listOf(content(low, 2L, chapters = 4), content(high, 3L, chapters = 4)), board)(1L)
        assertEquals("HIGH", outcome.replacement?.source?.name)
        assertTrue(origins.isNotEmpty())
        assertTrue(origins.all { it == null }, "auto-fix must not look like a user probe")
    }

    @Test
    fun `more chapters still beat a better ranked source`() = runBlocking {
        val high = source("HIGH")
        val more = source("MORE")
        val board = SourceScoreBoard(
            probes = listOf(probe("HIGH", ok = 40), probe("MORE", ok = 0, fail = 40)),
            community = null,
            nowMillis = now,
        )
        val outcome = runner(listOf(content(high, 2L, chapters = 2), content(more, 4L, chapters = 5)), board)(1L)
        assertEquals("MORE", outcome.replacement?.source?.name)
    }

    @Test
    fun `four healthy candidates are narrowed by chapter count and rank while unhealthy ones are filtered out`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "Pure never ranks by scores")
        val bad = source("BAD_SOURCE")
        val first = source("FIRST")
        val second = source("SECOND")
        val third = source("THIRD")
        val fourth = source("FOURTH")
        val fifth = source("FIFTH")
        val board = SourceScoreBoard(
            probes = listOf(
                probe("FOURTH", ok = 50),
                probe("THIRD", ok = 30),
                probe("SECOND", ok = 20),
                probe("FIRST", ok = 10),
                probe("FIFTH", ok = 99),
                probe("BAD_SOURCE", ok = 99),
            ),
            community = null,
            nowMillis = now,
        )
        val candidates = listOf(
            // Unhealthy but has the most chapters: must be filtered before ranking.
            content(bad, 2L, chapters = 10),
            content(first, 3L, chapters = 4),
            content(second, 4L, chapters = 4),
            content(third, 5L, chapters = 4),
            content(fourth, 6L, chapters = 4),
            content(fifth, 7L, chapters = 99),
        )
        val outcome = runner(candidates, board)(1L)
        assertEquals("FOURTH", outcome.replacement?.source?.name, "the fourth healthy candidate participates and wins")
        assertTrue(outcome.replacement?.source?.name != "FIFTH", "the fifth healthy candidate stops the selection")
        assertTrue(origins.isNotEmpty())
        assertTrue(origins.all { it == null })
    }

    @Test
    fun `pure never reads the score board when choosing an auto-fix candidate`() = runBlocking {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            org.skepsun.kototoro.core.edition.EditionProfile.isPure,
            "this assertion is for the Pure test variant",
        )
        val first = source("FIRST")
        val second = source("SECOND")
        val board = SourceScoreBoard(
            probes = listOf(probe("SECOND", ok = 50), probe("FIRST", ok = 0, fail = 50)),
            community = null,
            nowMillis = now,
        )
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val outcome = runner(
            listOf(content(first, 2L, chapters = 4), content(second, 3L, chapters = 4)),
            board,
            warmRanker = false,
            onBoardRead = { reads.incrementAndGet() },
        )(1L)
        assertEquals("FIRST", outcome.replacement?.source?.name)
        kotlinx.coroutines.delay(100)
        assertEquals(0, reads.get(), "Pure must never read scores while selecting a replacement")
    }

    @Test
    fun `the selection has a 40 second deadline and flushes the best candidate seen so far`() = runBlocking {
        val high = source("HIGH")
        val blocked = source("BLOCKED")
        val board = SourceScoreBoard(
            probes = listOf(probe("HIGH", ok = 30), probe("BLOCKED", ok = 5)),
            community = null,
            nowMillis = now,
        )
        val useCase = runner(listOf(content(high, 2L, chapters = 4)), board) { emitted ->
            flow {
                emit(emitted.first())
                awaitCancellation()
            }
        }
        assertEquals(40_000L, useCase.candidateTimeoutMillis)
        useCase.candidateTimeoutMillis = 300L
        val started = System.nanoTime()
        val outcome = useCase(1L)
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000L
        assertEquals("HIGH", outcome.replacement?.source?.name)
        assertTrue(elapsedMillis in 200L..5_000L, "elapsed=$elapsedMillis")
        assertTrue(origins.all { it == null })
    }

    @Test
    fun `equal chapter candidates with no samples keep the stable first choice`() = runBlocking {
        val first = source("FIRST")
        val second = source("SECOND")
        val board = SourceScoreBoard(probes = emptyList(), community = null, nowMillis = now)
        val outcome = runner(listOf(content(first, 2L, chapters = 4), content(second, 3L, chapters = 4)), board)(1L)
        assertEquals("FIRST", outcome.replacement?.source?.name)
    }
}
