package org.skepsun.kototoro.history.data

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.scrobbling.common.domain.ReadingProgressReporter
import org.skepsun.kototoro.space.domain.SpaceContentPolicy
import org.skepsun.kototoro.tracker.domain.CheckNewChaptersUseCase
import org.skepsun.kototoro.tracker.domain.SourceTrackerEventBus
import javax.inject.Provider

class HistoryRepositoryUpdateIdentityTest {

    @Test
    fun `last page completion uses the same canonical work as the history row`() = runTest {
        val db = mockk<MangaDatabase>()
        val history = mockk<HistoryDao>(relaxed = true)
        val contentRepository = mockk<ContentDataRepository>(relaxed = true)
        val update = mockk<CheckNewChaptersUseCase>(relaxed = true)
        val reporter = mockk<ReadingProgressReporter>(relaxed = true)
        val chapter = ContentChapter(342, "Chapter 342", 342f, 0, "/342", null, 0, null, UnknownContentSource)
        val readerWork = Content(
            id = 12,
            title = "Fixture",
            altTitles = emptySet(),
            url = "/fixture",
            publicUrl = "https://fixture.invalid/fixture",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            chapters = listOf(chapter),
            source = UnknownContentSource,
        )
        val canonical = readerWork.copy(id = 34)
        val repository = HistoryRepository(
            db, mockk<AppSettings>(relaxed = true), reporter, contentRepository,
            mockk<HistoryLocalObserver>(relaxed = true), Provider { update },
            mockk<SpaceContentPolicy>(relaxed = true), SourceTrackerEventBus,
        )

        every { db.getHistoryDao() } returns history
        coEvery { history.findIncludingDeleted(canonical.id) } returns null
        coEvery { contentRepository.storeContentAndReturn(readerWork, replaceExisting = true) } returns canonical
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            coEvery { db.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                secondArg<suspend () -> Any?>().invoke()
            }
            repository.addOrUpdate(
                readerWork, chapterId = 342, page = 15, scroll = 0, percent = 1f,
                force = true, finishedChapterIds = setOf(342L),
            )

            coVerify { history.upsert(match<HistoryEntity> { it.mangaId == canonical.id && it.chapterId == 342L && it.page == 15 }) }
            coVerify(exactly = 1) { update(canonical, 342, 1f, setOf(342L)) }
            coVerify(exactly = 0) { update(readerWork, any(), any(), any()) }
            // Trackers find their link by the ID the history row is stored under.
            verify(exactly = 1) { reporter.report(canonical, 342) }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }
}
