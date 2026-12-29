package org.skepsun.kototoro.migration

import org.skepsun.kototoro.core.model.SourceNsfwOverrides
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.AfterEach
import io.mockk.coVerify
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.migration.domain.SourceCommunityHint
import org.skepsun.kototoro.migration.domain.SourceHealthStatus
import org.skepsun.kototoro.migration.domain.SourceHealthUseCase
import org.skepsun.kototoro.migration.domain.SourceScoreHealthCommunity
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreKey

class SourceHealthCommunityHintTest {

    private var type = ContentType.MANGA

    private fun source(name: String) = object : ParserContentSource {
        override val name = name
        override val locale = "en"
        override val contentType get() = type
    }

    private fun failingRows(source: String) = listOf(9_000L, 8_000L).mapIndexed { index, age ->
        org.skepsun.kototoro.migration.data.LibraryRow(
            id = index + 1L, title = "t$index", altTitles = null, source = source, contentType = "MANGA", coverUrl = "",
            chaptersCount = 0, trackResult = 3, trackCheckTime = NOW - age, trackError = "HTTP 500",
            historyPercent = null, historyChapterNumber = null,
        )
    }

    private val dao = mockk<org.skepsun.kototoro.migration.data.MigrationDao> {
        coEvery { findLibraryRows() } returns failingRows("MIHON_42")
    }
    private val database = mockk<MangaDatabase> { every { getMigrationDao() } returns dao }
    private val repository = mockk<ContentSourcesRepository> {
        coEvery { getDisabledSources() } returns emptySet()
        every { resolveSource("MIHON_42") } returns source("MIHON_42")
        every { lockState("MIHON_42") } returns true
    }

    @AfterEach
    fun restoreOverrides() = SourceNsfwOverrides.update(emptySet(), emptySet())

    private fun scores(
        stability: Double,
        regionSamples: Int = 30,
        medium: SourceMedium = SourceMedium.MANGA,
        ageDays: Long = 0,
        includeAdult: Boolean = true,
    ) = CommunitySourceScores(
        generatedAt = (NOW - ageDays * DAY) / 1000,
        priors = mapOf(SourceMedium.MANGA to 0.7),
        sources = mapOf(SourceScoreKey("MIHON_42", medium) to CommunitySourceScore(stability, 0.5, 100.0, regionSamples)),
        includeAdult = includeAdult,
    )

    private fun service(scores: CommunitySourceScores?): SourceScoreService =
        mockk<SourceScoreService> { coEvery { community() } returns scores }

    private suspend fun health(scores: CommunitySourceScores?) =
        SourceHealthUseCase(database, repository, SourceScoreHealthCommunity(service(scores)))(now = NOW).single()
            // Whatever other readers see, the verdict stays this device's own.
            .also { assertEquals(SourceHealthStatus.FAILING, it.status) }
            .communityHint

    @Test
    fun `a failing source is compared with what other readers see`() = runTest {
        assertEquals(SourceCommunityHint.OTHERS_FAILING, health(scores(0.1)))
        assertEquals(SourceCommunityHint.OTHERS_HEALTHY, health(scores(0.9)))
        assertNull(health(null))
    }

    @Test
    fun `too few readers of the region, an old snapshot or another medium give no hint`() = runTest {
        assertNull(health(scores(0.1, regionSamples = 29)))
        assertNull(health(scores(0.1, ageDays = 31)))
        assertEquals(SourceCommunityHint.OTHERS_FAILING, health(scores(0.1, ageDays = 29)))
        assertNull(health(scores(0.1, medium = SourceMedium.NOVEL)))
    }

    @Test
    fun `an adult source needs the switch, also when it is marked as safe`() = runTest {
        type = ContentType.HENTAI_MANGA
        assertNull(health(scores(0.1, includeAdult = false)))
        assertEquals(SourceCommunityHint.OTHERS_FAILING, health(scores(0.1)))
        SourceNsfwOverrides.update(nsfw = emptySet(), sfw = setOf("MIHON_42"))
        assertNull(health(scores(0.1, includeAdult = false)))
        type = ContentType.MANGA
        SourceNsfwOverrides.update(nsfw = setOf("MIHON_42"), sfw = emptySet())
        assertNull(health(scores(0.1, includeAdult = false)), "marked as adult by the reader")
    }

    @Test
    fun `one evaluation reads one snapshot however many sources fail`() = runTest {
        coEvery { dao.findLibraryRows() } returns (1..5).flatMap { index -> failingRows("MIHON_$index") }
        every { repository.resolveSource(any()) } answers { source(firstArg()) }
        every { repository.lockState(any()) } returns true
        val service = service(scores(0.1))
        val health = SourceHealthUseCase(database, repository, SourceScoreHealthCommunity(service))(now = NOW)
        assertEquals(5, health.count { it.status == SourceHealthStatus.FAILING })
        coVerify(exactly = 1) { service.community() }
    }

    @Test
    fun `a healthy source has no hint and the snapshot is not even read`() = runTest {
        coEvery { dao.findLibraryRows() } returns failingRows("MIHON_42").map { it.copy(trackResult = 1, trackError = null) }
        val service = service(scores(0.1))
        val health = SourceHealthUseCase(database, repository, SourceScoreHealthCommunity(service))(now = NOW).single()
        assertNotEquals(SourceHealthStatus.FAILING, health.status)
        assertNull(health.communityHint)
        coVerify(exactly = 0) { service.community() }
    }

    @Test
    fun `an unreadable snapshot only costs the hint`() = runTest {
        val service = mockk<SourceScoreService> { coEvery { community() } throws IllegalStateException("db") }
        val health = SourceHealthUseCase(database, repository, SourceScoreHealthCommunity(service))(now = NOW).single()
        assertEquals(SourceHealthStatus.FAILING, health.status)
        assertNull(health.communityHint)
    }

    private companion object {
        const val DAY = 86_400_000L
        const val NOW = 20_000 * DAY
    }
}
