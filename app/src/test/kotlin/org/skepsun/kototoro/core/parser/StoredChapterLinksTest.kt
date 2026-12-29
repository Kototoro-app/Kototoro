package org.skepsun.kototoro.core.parser

import androidx.room.withTransaction
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.tracker.domain.ChapterSnapshotResult
import org.skepsun.kototoro.tracker.domain.storeChapterSnapshot

/** The reader saves its progress with the downloads merged into the chapter list. */
class StoredChapterLinksTest {

    private var stored = emptyList<ChapterEntity>()
    private val database = mockk<MangaDatabase>(relaxed = true) {
        coEvery { getChaptersDao().findAll(ID) } answers { stored }
    }
    private val identityResolver = mockk<StoredContentIdentityResolver> {
        coEvery { preserveStoredRemoteIdentity(any()) } answers { firstArg() }
        coEvery { resolveStoredContent(any()) } answers { firstArg() }
    }
    private val repository = ContentDataRepository(
        db = database,
        resolverProvider = mockk(),
        appShortcutManagerProvider = mockk(),
        downloadSchedulerProvider = mockk(),
        storedContentIdentityResolver = identityResolver,
        settings = mockk(relaxed = true),
        videoDownloadIndex = mockk(relaxed = true),
    )

    @BeforeEach
    fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt", "org.skepsun.kototoro.tracker.domain.ChapterSnapshotKt")
        coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
            secondArg<suspend () -> Any?>().invoke()
        }
        coEvery {
            database.storeChapterSnapshot(ID, any(), any(), any(), any(), any(), any())
        } answers {
            stored = arg(3)
            ChapterSnapshotResult.Stored
        }
    }

    @AfterEach
    fun tearDown() = unmockkStatic(
        "androidx.room.RoomDatabaseKt",
        "org.skepsun.kototoro.tracker.domain.ChapterSnapshotKt",
    )

    @Test
    fun `reading a download keeps the link of the source`() = runTest {
        save(chapter(1), chapter(2))
        val fromSource = stored

        save(chapter(1, "file:///books/1.cbz", LocalMangaSource), chapter(2))

        assertEquals(fromSource, stored)
    }

    @Test
    fun `a kept chapter moves with the list and new links of the source are stored`() = runTest {
        save(chapter(1), chapter(2))

        save(chapter(3), chapter(1, "file:///books/1.cbz", LocalMangaSource), chapter(2, "/new/2"))

        assertEquals(listOf(3L to "/3", 1L to "/1", 2L to "/new/2"), stored.map { it.chapterId to it.url })
        assertEquals(listOf(0, 1, 2), stored.map { it.index })
    }

    @Test
    fun `chapters that only exist on the device are stored as they are`() = runTest {
        val book = "file:///books/1.epub#chapter/"
        save(chapter(1))
        save(chapter(10, "${book}0", LocalNovelSource), chapter(11, "${book}1", LocalNovelSource))
        save(chapter(10, "file:///moved/1.epub#chapter/0", LocalNovelSource), chapter(11, "${book}1", LocalNovelSource))

        assertEquals(listOf("file:///moved/1.epub#chapter/0", "${book}1"), stored.map { it.url })
    }

    private suspend fun save(vararg chapters: ContentChapter) {
        repository.storeContentAndReturn(manga.copy(chapters = chapters.toList()), replaceExisting = true)
    }

    private fun chapter(id: Long, url: String = "/$id", source: ContentSource = TestContentSource) =
        ContentChapter(id, "Chapter $id", id.toFloat(), 0, url, null, 0L, null, source)

    private val manga = Content(
        id = ID,
        title = "Work",
        altTitles = emptySet(),
        url = "/work",
        publicUrl = "https://example.org/work",
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = TestContentSource,
    )

    private companion object {
        const val ID = 42L
    }
}
