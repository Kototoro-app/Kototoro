package org.skepsun.kototoro.reader.domain

import android.net.Uri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import java.io.File

class ChaptersLoaderNeighboursTest {

    private val repository = mockk<ContentRepository> {
        coEvery { getPages(any()) } answers {
            val id = firstArg<ContentChapter>().id
            List(2) { ContentPage(id * 10 + it, "https://example.org/$id/$it", null, TestContentSource) }
        }
    }
    private val loader = spyk(
        ChaptersLoader(
            mangaRepositoryFactory = mockk { every { create(any()) } returns repository },
            settings = mockk(relaxed = true) { every { isMergeRepeatedChapters } returns false },
            epubStorageManager = mockk { every { findPageEbookFile(any(), any(), any()) } returns null },
            networkState = mockk { every { isOfflineOrRestricted() } returns false },
            pageTextHistory = mockk(relaxed = true),
        ),
    )

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val value = firstArg<String>()
            mockk(relaxed = true) { every { scheme } returns value.substringBefore(':', "") }
        }
    }

    @AfterEach
    fun tearDown() = unmockkStatic(Uri::class)

    @Test
    fun `only a downloaded chapter that follows by number is added without the source`() = runTest {
        coEvery { loader.loadReaderAdjacentChapter(any(), any(), any()) } returns AdjacentChapterLoad.AVAILABLE
        val list = details(
            chapter(1L, 1f, isDownloaded = true),
            chapter(2L, 2f, isDownloaded = true),
            chapter(5L, 5f, isDownloaded = true),
            chapter(6L, 6f, isDownloaded = false),
        )
        loader.init(list)

        assertTrue(loader.loadDownloadedNeighbour(list, 1L, isNext = true))
        assertTrue(loader.loadDownloadedNeighbour(list, 2L, isNext = false))
        assertFalse(loader.loadDownloadedNeighbour(list, 1L, isNext = false), "nothing comes before the first chapter")
        assertFalse(loader.loadDownloadedNeighbour(list, 2L, isNext = true), "chapters 3 and 4 may exist at the source")
        assertFalse(loader.loadDownloadedNeighbour(list, 5L, isNext = true), "chapter 6 is not downloaded")
    }

    @Test
    fun `a list of downloads only leads forward by number`() = runTest {
        coEvery { loader.loadReaderAdjacentChapter(any(), any(), any()) } returns AdjacentChapterLoad.AVAILABLE
        // Every chapter was the first of a list with the newest chapter on top when it was downloaded.
        val downloads = listOf(chapter(10L, 10f, isDownloaded = true), chapter(11L, 11f, isDownloaded = true))
        val work = details().toContent()
        val list = details().withLocalContent(LocalContent(work.copy(chapters = downloads), File("work")))
        loader.init(list)

        assertTrue(loader.loadDownloadedNeighbour(list, 10L, isNext = true))
        loader.isChaptersReversed = true
        assertFalse(loader.loadDownloadedNeighbour(list, 11L, isNext = true), "chapter 10 does not follow chapter 11")
        assertFalse(loader.loadDownloadedNeighbour(list, 10L, isNext = false), "chapter 11 is not before chapter 10")
    }

    @Test
    fun `chapters of different volumes or without a number do not count as neighbours`() {
        assertTrue(chapter(1L, 10.5f).isNumberedNextTo(chapter(2L, 11f)))
        assertFalse(chapter(1L, 1f).isNumberedNextTo(chapter(2L, 2f).copy(volume = 2)))
        assertFalse(chapter(1L, 0f).isNumberedNextTo(chapter(2L, 1f)))
        assertFalse(chapter(1L, -1f).isNumberedNextTo(chapter(2L, -1f)))
    }

    @Test
    fun `a loaded chapter is dropped once the source lists another one in between`() = runTest {
        val short = details(chapter(1L, 1f), chapter(3L, 3f))
        loader.init(short)
        loader.loadSingleChapter(1L)
        loader.loadReaderAdjacentChapter(short, 1L, isNext = true)
        assertEquals(listOf(1L, 3L), loadedChapters())

        assertFalse(loader.dropDetachedChapters(short, 1L))
        assertEquals(listOf(1L, 3L), loadedChapters())

        val complete = details(chapter(1L, 1f), chapter(2L, 2f), chapter(3L, 3f))
        loader.init(complete)
        assertTrue(loader.dropDetachedChapters(complete, 1L))
        assertEquals(listOf(1L), loadedChapters())
    }

    @Test
    fun `chapters stay loaded when the one being read is not listed any more`() = runTest {
        val before = details(chapter(1L, 1f), chapter(2L, 2f))
        loader.init(before)
        loader.loadSingleChapter(1L)
        loader.loadReaderAdjacentChapter(before, 1L, isNext = true)

        assertFalse(loader.dropDetachedChapters(details(chapter(2L, 2f)), 1L))

        assertEquals(listOf(1L, 2L), loadedChapters())
    }

    @Test
    fun `a chapter that the source lists twice with other details is loaded once`() = runTest {
        val list = details(chapter(1L, 1f), chapter(2L, 2f), chapter(3L, 3f), chapter(2L, 2f).copy(title = "Newest"))
        loader.init(list)
        loader.loadSingleChapter(1L)

        repeat(2) {
            assertEquals(AdjacentChapterLoad.AVAILABLE, loader.loadReaderAdjacentChapter(list, 1L, isNext = true))
        }

        assertEquals(listOf(1L, 2L), loadedChapters())
        coVerify(exactly = 2) { repository.getPages(any()) }
    }

    @Test
    fun `a chapter that is listed twice in a row does not follow itself`() = runTest {
        val list = details(chapter(1L, 1f), chapter(2L, 2f), chapter(2L, 2f).copy(title = "Newest"), chapter(3L, 3f))
        loader.init(list)
        loader.loadSingleChapter(2L)

        assertEquals(AdjacentChapterLoad.AVAILABLE, loader.loadReaderAdjacentChapter(list, 2L, isNext = true))
        assertEquals(AdjacentChapterLoad.AVAILABLE, loader.loadReaderAdjacentChapter(list, 2L, isNext = false))
        assertEquals(listOf(1L, 2L, 3L), loadedChapters())
        assertFalse(loader.dropDetachedChapters(list, 2L))

        val last = details(chapter(1L, 1f), chapter(2L, 2f), chapter(2L, 2f))
        loader.init(last)
        assertEquals(AdjacentChapterLoad.ABSENT, loader.loadReaderAdjacentChapter(last, 2L, isNext = true))
    }

    @Test
    fun `reading goes past a chapter that is listed again further on`() = runTest {
        val list = details(
            chapter(1L, 1f), chapter(2L, 2f), chapter(3L, 3f), chapter(2L, 2f).copy(title = "Newest"), chapter(4L, 4f),
        )
        loader.init(list)
        loader.loadSingleChapter(3L)

        loader.loadReaderAdjacentChapter(list, 3L, isNext = true)
        loader.loadReaderAdjacentChapter(list, 3L, isNext = false)
        loader.loadReaderAdjacentChapter(list, 2L, isNext = false)
        loader.loadReaderAdjacentChapter(list, 4L, isNext = false)

        assertEquals(listOf(1L, 2L, 3L, 4L), loadedChapters())
        assertFalse(loader.dropDetachedChapters(list, 3L))
    }

    @Test
    fun `pages are not added when the list changes while they load`() = runTest {
        val before = details(chapter(1L, 1f), chapter(2L, 2f))
        loader.init(before)
        loader.loadSingleChapter(1L)
        coEvery { repository.getPages(any()) } coAnswers {
            loader.init(details(chapter(1L, 1f), chapter(2L, 2f).copy(url = "https://example.org/moved")))
            emptyList()
        }

        assertEquals(AdjacentChapterLoad.DEFERRED, loader.loadReaderAdjacentChapter(before, 1L, isNext = true))
        assertEquals(listOf(1L), loadedChapters())
    }

    private fun loadedChapters() = loader.snapshot().map { it.chapterId }.distinct()

    private fun chapter(id: Long, number: Float, isDownloaded: Boolean = false) = ContentChapter(
        id = id,
        title = "Chapter $number",
        number = number,
        volume = 0,
        url = if (isDownloaded) "file:///work/$id.cbz" else "https://example.org/$id",
        scanlator = null,
        uploadDate = 0L,
        branch = null,
        source = TestContentSource,
    )

    private fun details(vararg chapters: ContentChapter) = ContentDetails(
        Content(
            id = 7L,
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
            chapters = chapters.toList(),
            source = TestContentSource,
        ),
    )
}
