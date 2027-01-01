package org.skepsun.kototoro.history.data

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.tracker.domain.SourceTrackerEventBus

class HistoryRepositoryRecoveryTest {

    private val dao = mockk<HistoryDao>(relaxed = true) {
        coEvery { find(42L) } returns HistoryEntity(
            mangaId = 42L,
            createdAt = 1L,
            updatedAt = 1L,
            chapterId = 112L,
            page = 3,
            scroll = 0f,
            percent = 0.1f,
            deletedAt = 0L,
            chaptersCount = 2,
        )
    }
    private val repository = HistoryRepository(
        db = mockk<MangaDatabase> { coEvery { getHistoryDao() } returns dao },
        settings = mockk(relaxed = true),
        progressReporter = mockk(relaxed = true),
        mangaRepository = mockk(relaxed = true),
        localObserver = mockk(relaxed = true),
        newChaptersUseCaseProvider = mockk(relaxed = true),
        spaceContentPolicy = mockk(relaxed = true),
        sourceTrackerEvents = SourceTrackerEventBus,
    )

    /** The source lists chapter 112; here its old download stands in its place. */
    private val manga = Content(
        id = 42L,
        title = "Work",
        altTitles = emptySet(),
        url = "/work",
        publicUrl = "https://example.org/work",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        chapters = listOf(1L, 111L).map { ContentChapter(it, null, 0f, 0, "$it", null, 0L, null, TestContentSource) },
        source = TestContentSource,
    )

    @Test
    fun `a position in a chapter that a download stands in for is not guessed anew`() = runTest {
        assertEquals(112L, repository.getOne(manga, listedChapterIds = setOf(1L, 112L))?.chapterId)
        coVerify(exactly = 0) { dao.update(any()) }
    }

    @Test
    fun `a position whose chapter is gone is guessed from the progress`() = runTest {
        assertEquals(1L, repository.getOne(manga)?.chapterId)
    }
}
