package org.skepsun.kototoro.migration.ui.config

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.migration.data.LibraryRow
import org.skepsun.kototoro.migration.data.MigrationDao
import org.skepsun.kototoro.migration.domain.MatchMode
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationSettings
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import org.skepsun.kototoro.sourcescore.testContent

@OptIn(ExperimentalCoroutinesApi::class)
class MigrationConfigRankingTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val now = 2_000L * SourceScoring.MILLIS_PER_DAY
    private val day = SourceScoring.dayOf(now)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun source(name: String, type: ContentType = ContentType.MANGA) = object : ContentSource {
        override val name = name
        override val locale = "en"
        override val contentType = type
    }

    private fun probe(name: String, ok: Int, fail: Int = 0) =
        SourceProbeEntity(day, name, "manga", "details", false, ok, fail, 0, 0, List(12) { if (it == 0) 10 else 0 }.joinToString(","))

    private fun row(id: Long, source: String) = LibraryRow(
        id = id,
        title = "Work $id",
        altTitles = null,
        source = source,
        contentType = null,
        coverUrl = "",
        chaptersCount = 0,
        trackResult = null,
        trackCheckTime = null,
        trackError = null,
        historyPercent = null,
        historyChapterNumber = null,
    )

    @Test
    fun `pinned then usage then non-exploratory rank decide the source order`() = runBlocking {
        assumeTrue(SourceScoreFeature.isAvailable, "the standard unit test edition ranks sources")
        val low = source("LOW")
        val high = source("HIGH")
        val used = source("USED")
        val pinned = source("PIN")
        val novel = source("NOVEL", ContentType.NOVEL)
        val origin = source("ORIGIN")
        val enabled = listOf(low, used, pinned, novel, high, origin)
        val origins = mutableListOf<ProbeOrigin?>()
        val sourcesRepository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                enabled
            }
            coEvery { getPinnedSources() } returns setOf(pinned)
            every { resolveSource(any()) } answers {
                enabled.firstOrNull { it.name == firstArg<String>() } ?: origin
            }
        }
        val migrationDao = mockk<MigrationDao>(relaxed = true) {
            coEvery { findLibraryRows() } returns listOf(row(1, "USED"), row(2, "USED"))
            coEvery { findStoredContentType(any()) } returns null
        }
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getMigrationDao() } returns migrationDao
        }
        val dataRepository = mockk<ContentDataRepository>(relaxed = true) {
            coEvery { findContentById(10L, false) } returns testContent(origin, 10L)
        }
        val settings = mockk<MigrationSettings>(relaxed = true) {
            every { getTargetSourceNames(any()) } returns null
            every { dataFlags } returns MigrationDataFlag.ALL
            every { matchMode } returns MatchMode.FIRST_HIT
            every { extraQuery } returns ""
            every { isDeepSearch } returns false
            every { hideUnmatched } returns false
            every { hideWithoutUpdates } returns false
            every { isDuplicateCheckEnabled } returns true
        }
        val board = SourceScoreBoard(
            probes = listOf(probe("HIGH", ok = 30), probe("LOW", ok = 0, fail = 30)),
            community = null,
            nowMillis = now,
        )
        val ranker = SourceScoreRanker(mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                board
            }
        })
        // Warm the cache as the page refresh would; the config page itself only reads boardIfReady().
        ranker.refresh()
        val viewModel = MigrationConfigViewModel(
            contentDataRepository = dataRepository,
            database = database,
            sourcesRepository = sourcesRepository,
            settings = settings,
            sourceScoreRanker = ranker,
        )
        viewModel.load(longArrayOf(10L))
        val state = withTimeout(5_000) { viewModel.state.first { !it.isLoading } }
        val family = state.families.single { it.family == ContentTypeFamily.MANGA }
        assertEquals(listOf("PIN", "USED", "HIGH", "LOW"), family.available.map { it.name })
        assertEquals(listOf("PIN", "USED", "HIGH", "LOW"), family.selected)
        assertTrue(origins.isNotEmpty())
        assertTrue(origins.all { it == null }, "migration must rank without user probe origins")
    }

    @Test
    fun `pure edition never reads source scores and preserves pinned usage and original order`() = runBlocking {
        assumeTrue(!SourceScoreFeature.isAvailable, "this regression targets the Pure edition")
        val low = source("LOW")
        val high = source("HIGH")
        val used = source("USED")
        val pinned = source("PIN")
        val origin = source("ORIGIN")
        val enabled = listOf(low, used, pinned, high, origin)
        val origins = mutableListOf<ProbeOrigin?>()
        var boardReads = 0
        val sourcesRepository = mockk<ContentSourcesRepository>(relaxed = true) {
            coEvery { getEnabledSources() } coAnswers {
                origins += currentCoroutineContext()[ProbeOrigin]
                enabled
            }
            coEvery { getPinnedSources() } returns setOf(pinned)
            every { resolveSource(any()) } answers {
                enabled.firstOrNull { it.name == firstArg<String>() } ?: origin
            }
        }
        val migrationDao = mockk<MigrationDao>(relaxed = true) {
            coEvery { findLibraryRows() } returns listOf(row(1, "USED"))
            coEvery { findStoredContentType(any()) } returns null
        }
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getMigrationDao() } returns migrationDao
        }
        val dataRepository = mockk<ContentDataRepository>(relaxed = true) {
            coEvery { findContentById(10L, false) } returns testContent(origin, 10L)
        }
        val settings = mockk<MigrationSettings>(relaxed = true) {
            every { getTargetSourceNames(any()) } returns null
            every { dataFlags } returns MigrationDataFlag.ALL
            every { matchMode } returns MatchMode.FIRST_HIT
            every { extraQuery } returns ""
            every { isDeepSearch } returns false
            every { hideUnmatched } returns false
            every { hideWithoutUpdates } returns false
            every { isDuplicateCheckEnabled } returns true
        }
        val ranker = SourceScoreRanker(mockk<SourceScoreService> {
            coEvery { board() } coAnswers {
                boardReads++
                error("source scores must not be read in Pure")
            }
        })
        val viewModel = MigrationConfigViewModel(
            contentDataRepository = dataRepository,
            database = database,
            sourcesRepository = sourcesRepository,
            settings = settings,
            sourceScoreRanker = ranker,
        )
        viewModel.load(longArrayOf(10L))
        val state = withTimeout(5_000) { viewModel.state.first { !it.isLoading } }
        val family = state.families.single { it.family == ContentTypeFamily.MANGA }
        assertEquals(listOf("PIN", "USED", "LOW", "HIGH"), family.available.map { it.name })
        assertEquals(0, boardReads)
        assertTrue(origins.all { it == null })
    }
}
