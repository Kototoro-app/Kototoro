package org.skepsun.kototoro.alternatives.domain

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.sourcescore.ProbeTable
import org.skepsun.kototoro.sourcescore.ScriptedRepository
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.parsers.InternalParsersApi
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.search.domain.SearchV2Helper
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import org.skepsun.kototoro.sourcescore.testContent

class AlternativesRankingTest {

    private val previousLocale = Locale.getDefault()
    private val now = 2_000L * SourceScoring.MILLIS_PER_DAY
    private val day = SourceScoring.dayOf(now)

    @AfterEach
    fun restoreLocale() = Locale.setDefault(previousLocale)

    private fun source(name: String, locale: String = "en", type: ContentType = ContentType.MANGA) =
        object : ContentSource {
            override val name = name
            override val locale = locale
            override val contentType = type
        }

    private fun probe(source: String, ok: Int, fail: Int = 0) =
        SourceProbeEntity(day, source, "manga", "details", false, ok, fail, 0, 0, histogram())

    private fun histogram() = List(12) { if (it == 0) 10 else 0 }.joinToString(",")

    private suspend fun useCase(
        sources: List<ContentSource>,
        board: SourceScoreBoard,
        origins: MutableList<ProbeOrigin?>,
    ): Pair<AlternativesUseCase, SourceScoreRanker> {
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                sources
            }
            coEvery { getDisabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                emptySet()
            }
        }
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                board
            }
        }
        val ranker = SourceScoreRanker(service)
        // Warm the read-only cache as the page refresh would; getSources itself uses boardIfReady().
        ranker.refresh()
        return AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = mockk<SearchV2Helper.Factory>(relaxed = true),
            mangaRepositoryFactory = mockk<ContentRepository.Factory>(relaxed = true),
            sourceScoreRanker = ranker,
        ) to ranker
    }

    @Test
    fun `priority comes first and equal priority breaks ties by rank without recording user probes`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "Pure never ranks by scores")
        Locale.setDefault(Locale.US)
        val ref = source("REF")
        val high = source("HIGH")
        val low = source("LOW")
        val otherLanguage = source("OTHER_LANG", locale = "de")
        val board = SourceScoreBoard(
            probes = listOf(
                probe("HIGH", ok = 30),
                probe("LOW", ok = 0, fail = 30),
                probe("OTHER_LANG", ok = 60),
            ),
            community = null,
            nowMillis = now,
        )
        val origins = mutableListOf<ProbeOrigin?>()
        val available = useCase(listOf(otherLanguage, low, high), board, origins).first
            .getSources(ref, disabled = false)
        assertEquals(listOf("HIGH", "LOW", "OTHER_LANG"), available.map { it.name })
        assertTrue(origins.isNotEmpty())
        assertTrue(origins.all { it == null }, "alternatives ranking must not look like a user-triggered probe")
    }

    @Test
    fun `alternatives keep the non-exploratory order so untried sources never take a slot`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "Pure never ranks by scores")
        Locale.setDefault(Locale.US)
        val ref = source("REF")
        val tried = (0 until 30).map { "S%02d".format(it) }
        val sources = listOf(source("NEW")) + tried.reversed().map { source(it) }
        val board = SourceScoreBoard(
            probes = tried.mapIndexed { index, name -> probe(name, ok = 60 - index, fail = index) },
            community = null,
            nowMillis = now,
        )
        val origins = mutableListOf<ProbeOrigin?>()
        val (useCase, ranker) = useCase(sources, board, origins)
        val expected = ranker.recommendedSources(sources, emptySet(), board).map { it.name }
        val result = useCase.getSources(ref, disabled = false).map { it.name }
        assertEquals(expected, result)
        assertNotEquals("NEW", result[7], "only the Explore page gives an untried source that place")
        assertTrue(origins.all { it == null })
    }

    @Test
    fun `equal priority candidates without any local or community samples keep their stable order`() = runBlocking {
        Locale.setDefault(Locale.US)
        val ref = source("REF", type = ContentType.MANGA)
        val novel = source("NOVEL", type = ContentType.NOVEL)
        val video = source("VIDEO", type = ContentType.VIDEO)
        // Both candidates have priority 4 (same language, different type); neither has an effective sample.
        val community = org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores(
            generatedAt = now / 1000,
            priors = mapOf(
                org.skepsun.kototoro.sourcescore.domain.SourceMedium.MANGA to 0.5,
                org.skepsun.kototoro.sourcescore.domain.SourceMedium.NOVEL to 0.9,
                org.skepsun.kototoro.sourcescore.domain.SourceMedium.VIDEO to 0.1,
            ),
            sources = mapOf(
                org.skepsun.kototoro.sourcescore.domain.SourceScoreKey(
                    "OTHER",
                    org.skepsun.kototoro.sourcescore.domain.SourceMedium.MANGA,
                ) to org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore(0.5, 0.5, 100.0),
            ),
        )
        val board = SourceScoreBoard(probes = emptyList(), community = community, nowMillis = now)
        val origins = mutableListOf<ProbeOrigin?>()
        val result = useCase(listOf(video, novel), board, origins).first
            .getSources(ref, disabled = false)
            .map { it.name }
        assertEquals(listOf("VIDEO", "NOVEL"), result, "prior-only ranks must not reorder equal-priority candidates")
    }

    @OptIn(InternalParsersApi::class)
    @Test
    fun `collecting the full flow resolves candidates without marking user probes or recording probes`() = runBlocking {
        Locale.setDefault(Locale.US)
        val ref = source("REF")
        val first = source("FIRST")
        val second = source("SECOND")
        val board = SourceScoreBoard(
            probes = listOf(probe("FIRST", ok = 30), probe("SECOND", ok = 0, fail = 30)),
            community = null,
            nowMillis = now,
        )
        val origins = mutableListOf<ProbeOrigin?>()
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                listOf(second, first)
            }
            coEvery { getDisabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                emptySet()
            }
        }
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                board
            }
        }
        val ranker = SourceScoreRanker(service)
        ranker.refresh()
        val settings = mockk<AppSettings>(relaxed = true) {
            every { globalTagBlacklist } returns emptySet()
        }
        val executionOrigins = mutableListOf<ProbeOrigin?>()
        val probeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val table = ProbeTable(probeScope) { now }
        fun realRepositoryFor(repoSource: ContentSource): ContentRepository =
            object : ScriptedRepository(
                source = repoSource,
                tracker = table.tracker,
                scope = probeScope,
                details = { content ->
                    executionOrigins += currentCoroutineContext()[ProbeOrigin]
                    content
                },
            ) {
                override val filterCapabilities = ContentListFilterCapabilities(isSearchSupported = true)
                override suspend fun getList(
                    offset: Int,
                    order: SortOrder?,
                    filter: ContentListFilter?,
                ): List<Content> {
                    executionOrigins += currentCoroutineContext()[ProbeOrigin]
                    return listOf(testContent(repoSource, id = 2L + repoSource.name.length))
                }
            }
        val realRepos = mapOf(
            first.name to realRepositoryFor(first),
            second.name to realRepositoryFor(second),
        )
        val realFactory = mockk<ContentRepository.Factory> {
            every { create(any()) } answers { realRepos.getValue(firstArg<ContentSource>().name) }
        }
        val realHelperFactory = mockk<SearchV2Helper.Factory> {
            every { create(any()) } answers {
                SearchV2Helper(
                    source = firstArg(),
                    mangaRepositoryFactory = realFactory,
                    dataRepository = mockk<ContentDataRepository>(relaxed = true),
                    settings = settings,
                )
            }
        }
        val realUseCase = AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = realHelperFactory,
            mangaRepositoryFactory = realFactory,
            sourceScoreRanker = ranker,
        )
        val seed = testContent(ref, id = 1L)
        val results = realUseCase(seed, throughDisabledSources = false).toList()
        assertEquals(setOf("FIRST", "SECOND"), results.map { it.source.name }.toSet())
        assertTrue(origins.isNotEmpty())
        assertTrue(origins.all { it == null }, "alternatives ranking must not look like a user-triggered probe")
        assertTrue(executionOrigins.isNotEmpty(), "the real search/details execution points must have run")
        assertTrue(executionOrigins.all { it == null }, "search/details execution must not carry a user probe origin")
        assertTrue(table.rows().isEmpty(), "no probe rows may be recorded by alternatives")
        probeScope.cancel()
    }

    @Test
    fun `cold cache still applies language and content type priority before any score is available`() = runBlocking {
        Locale.setDefault(Locale.US)
        val ref = source("REF", locale = "en", type = ContentType.MANGA)
        val sameType = source("SAME_TYPE", locale = "en", type = ContentType.MANGA)
        val sameLanguage = source("SAME_LANG", locale = "en", type = ContentType.NOVEL)
        val otherSameType = source("OTHER_TYPE", locale = "de", type = ContentType.MANGA)
        val other = source("OTHER", locale = "de", type = ContentType.VIDEO)
        val gate = kotlinx.coroutines.CompletableDeferred<SourceScoreBoard>()
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers { gate.await() }
        }
        val ranker = SourceScoreRanker(service)
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } returns listOf(other, sameType, otherSameType, sameLanguage)
        }
        val useCase = AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = mockk<SearchV2Helper.Factory>(relaxed = true),
            mangaRepositoryFactory = mockk<ContentRepository.Factory>(relaxed = true),
            sourceScoreRanker = ranker,
        )
        assertEquals("SAME_TYPE", useCase.getSources(ref, disabled = false).first().name)
        val order = useCase.getSources(ref, disabled = false).map { it.name }
        assertTrue(order.indexOf("SAME_TYPE") < order.indexOf("SAME_LANG"))
        assertTrue(order.indexOf("SAME_LANG") < order.indexOf("OTHER_TYPE"))
        assertTrue(order.indexOf("OTHER_TYPE") < order.indexOf("OTHER"))
        gate.complete(SourceScoreBoard(emptyList(), null, now))
    }

    @Test
    fun `pure does not read the score board while ranking alternatives`() = runBlocking {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            org.skepsun.kototoro.core.edition.EditionProfile.isPure,
            "this assertion is for the Pure test variant",
        )
        Locale.setDefault(Locale.US)
        val ref = source("REF", locale = "en", type = ContentType.MANGA)
        val sameType = source("SAME_TYPE", locale = "en", type = ContentType.MANGA)
        val sameLanguage = source("SAME_LANG", locale = "en", type = ContentType.NOVEL)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val service = mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                reads.incrementAndGet()
                SourceScoreBoard(emptyList(), null, now)
            }
        }
        val ranker = SourceScoreRanker(service)
        val repository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } returns listOf(sameType, sameLanguage)
        }
        val useCase = AlternativesUseCase(
            sourcesRepository = repository,
            searchHelperFactory = mockk<SearchV2Helper.Factory>(relaxed = true),
            mangaRepositoryFactory = mockk<ContentRepository.Factory>(relaxed = true),
            sourceScoreRanker = ranker,
        )
        assertEquals(listOf("SAME_TYPE", "SAME_LANG"), useCase.getSources(ref, disabled = false).map { it.name })
        kotlinx.coroutines.delay(100)
        assertEquals(0, reads.get(), "Pure must not trigger the ranker's background score read")
    }
}
