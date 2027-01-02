package org.skepsun.kototoro.history.data

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.scrobbling.common.data.ProgressBinding
import org.skepsun.kototoro.scrobbling.common.data.ReaderProgress
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.progressTarget
import org.skepsun.kototoro.scrobbling.common.domain.ReadingProgressReporter
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.trackerStorage
import org.skepsun.kototoro.space.domain.SpaceContentPolicy
import org.skepsun.kototoro.tracker.domain.CheckNewChaptersUseCase
import org.skepsun.kototoro.tracker.domain.SourceTrackerEventBus
import javax.inject.Provider

class HistoryRepositoryUpdateIdentityTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `last page completion uses the same canonical work as the history row`() = runTest {
        val db = mockk<MangaDatabase>()
        val history = mockk<HistoryDao>(relaxed = true)
        val contentRepository = mockk<ContentDataRepository>(relaxed = true)
        val update = mockk<CheckNewChaptersUseCase>(relaxed = true)
        val dao = mockk<ScrobblingDao>()
        every { db.getScrobblingDao() } returns dao
        val service = ScrobblerService.BANGUMI
        val entry = ScrobblingEntity(service.id, 10, 34, 70, "do", 1, null, 0f)
        val binding = ProgressBinding(entry.progressTarget(), Job())
        coEvery { dao.progressBindings(34) } returns listOf(binding)
        coEvery { dao.findByLocalManga(service.id, 34) } returns entry
        val started = CompletableDeferred<Pair<Long, Int>>()
        val tracker = ReaderProgress(db, trackerStorage(service), service) { request ->
            started.complete(request.entry.mangaId to request.chapter)
            awaitCancellation()
        }
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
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
                val saved = secondArg<suspend () -> Any?>().invoke()
                runCurrent()
                assertFalse(started.isCompleted, "The transaction has not committed yet")
                saved
            }
            repository.addOrUpdate(
                readerWork, chapterId = 342, page = 15, scroll = 0, percent = 1f,
                force = true, finishedChapterIds = setOf(342L),
            )

            coVerify { history.upsert(match<HistoryEntity> { it.mangaId == canonical.id && it.chapterId == 342L && it.page == 15 }) }
            coVerify(exactly = 1) { update(canonical, 342, 1f, setOf(342L)) }
            coVerify(exactly = 0) { update(readerWork, any(), any(), any()) }
            // Trackers find their link by the ID the history row is stored under.
            runCurrent()
            assertEquals(canonical.id to 342, started.await())
            coVerify(exactly = 1) { dao.progressBindings(canonical.id) }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }
}
