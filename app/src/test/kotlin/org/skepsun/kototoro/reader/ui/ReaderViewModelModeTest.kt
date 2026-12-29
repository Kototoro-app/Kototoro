package org.skepsun.kototoro.reader.ui

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.domain.ChaptersLoader
import org.skepsun.kototoro.reader.domain.ReaderModeSession
import org.skepsun.kototoro.reader.domain.ReaderModeSession.Redetection
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import java.io.File
import java.io.IOException
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModelModeTest {

    private val dispatcher = StandardTestDispatcher()
    private val source = mockk<ContentSource>(relaxed = true) {
        every { name } returns "TEST"
        every { contentType } returns ContentType.MANGA
    }
    private val manga = Content(
        id = 7L,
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
        source = source,
    )
    private val pages = List(4) { ReaderPage(it.toLong(), "https://example.org/$it", null, null, 5L, it, source) }
    private val shownMode = MutableStateFlow<ReaderMode?>(ReaderMode.STANDARD)
    private val redetection = CompletableDeferred<Redetection>()
    private val session = mockk<ReaderModeSession> {
        every { mode } returns shownMode
        every { isAutomatic } returns MutableStateFlow(false)
        coEvery { select(any(), any()) } answers { shownMode.value = secondArg() }
        coEvery { redetect(any(), 5L, any()) } coAnswers {
            redetection.await().also { if (it == Redetection.CHANGED) shownMode.value = ReaderMode.WEBTOON }
        }
    }
    private val chaptersLoader = mockk<ChaptersLoader>(relaxed = true) {
        every { snapshot() } returns pages
        every { snapshotReaderWindow(any(), any()) } returns pages
    }
    private lateinit var viewModel: ReaderViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = createViewModel()
        viewModel.mangaDetails.value = ContentDetails(manga)
        viewModel.readingState.value = ReaderState(5L, 1, 0)
        viewModel.content.value = ReaderContent(pages, ReaderState(5L, 0, 0))
    }

    private fun createViewModel(
        details: Flow<ContentDetails> = emptyFlow(),
        state: ReaderState? = null,
        detailsWithoutDownloads: Flow<ContentDetails> = emptyFlow(),
    ): ReaderViewModel {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { isReaderSplitPagesEnabled } returns false
            every { isReaderChapterBreakEnabled } returns false
        }
        return ReaderViewModel(
            context = mockk(relaxed = true),
            savedStateHandle = SavedStateHandle(
                mapOf(ReaderIntent.EXTRA_INCOGNITO to true, ReaderIntent.EXTRA_STATE to state),
            ),
            dataRepository = mockk(relaxed = true),
            historyRepository = mockk(relaxed = true),
            bookmarksRepository = mockk(relaxed = true),
            settings = settings,
            pageLoader = mockk(relaxed = true),
            enhancementController = mockk(relaxed = true),
            chaptersLoader = chaptersLoader,
            appShortcutManager = mockk(relaxed = true),
            detailsLoadUseCase = mockk {
                every { this@mockk.invoke(any(), any(), preferDownloads = true, request = any()) } returns details
                every {
                    this@mockk.invoke(any(), any(), preferDownloads = false, request = any())
                } returns detailsWithoutDownloads
            },
            historyUpdateUseCase = mockk(relaxed = true),
            readingRecordRepository = mockk(relaxed = true),
            readerModeSession = session,
            statsCollector = mockk(relaxed = true),
            discordRpc = mockk(relaxed = true),
            localStorageChanges = mockk(relaxed = true),
            interactor = mockk(relaxed = true),
            deleteLocalContentUseCase = mockk(relaxed = true),
            downloadScheduler = mockk(relaxed = true),
            mangaRepositoryFactory = mockk(relaxed = true),
            readerSettingsProducerFactory = mockk(relaxed = true),
            chapterTranslationStore = mockk(relaxed = true),
            videoQualitySizeProber = mockk(relaxed = true),
            glossaryAutoFill = mockk(relaxed = true),
            nameFinder = mockk(relaxed = true),
            pageTextHistory = mockk(relaxed = true),
        )
    }

    @AfterEach
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a detected mode is applied at the page being read by then`() = runTest(dispatcher, timeout = 30.seconds) {
        val before = viewModel.content.value
        viewModel.detectModeAgain()
        advanceUntilIdle()
        assertSame(before, viewModel.content.value)

        viewModel.readingState.value = ReaderState(5L, 3, 0)
        redetection.complete(Redetection.CHANGED)
        advanceUntilIdle()
        assertEquals(ReaderMode.WEBTOON, viewModel.readerMode.value)
        assertEquals(ReaderState(5L, 3, 0), viewModel.content.value.state)
        assertEquals(pages, viewModel.content.value.pages)
    }

    @Test
    fun `opening detects the mode from the pages that were loaded for the chapter`() = runBlocking {
        val calls = Collections.synchronizedList(ArrayList<String>())
        val loadedPages = pages.map { it.toContentPage().copy(url = "file:///work/${it.index}.jpg") }
        coEvery { chaptersLoader.loadSingleChapter(5L) } answers { calls.add("load") }
        every { chaptersLoader.getPages(5L) } returns loadedPages
        coEvery { session.open(any(), any()) } answers {
            calls.add("mode from ${secondArg<List<ContentPage>>().map { it.url }}")
        }
        val chapter = ContentChapter(5L, null, 1f, 0, "file:///work", null, 0L, null, source)
        val details = ContentDetails(manga.copy(chapters = listOf(chapter)))

        val opened = createViewModel(flowOf(details), ReaderState(5L, 2, 0))
        try {
            val shown = withTimeout(30.seconds) { opened.content.first { it.pages.isNotEmpty() } }
            assertEquals(ReaderState(5L, 2, 0), shown.state)
            assertEquals(listOf("mode from []", "load", "mode from ${loadedPages.map { it.url }}"), calls.toList())
        } finally {
            opened.viewModelScope.cancel()
        }
    }

    @Test
    fun `a damaged download is read from the source instead`() = runBlocking {
        val remote = ContentChapter(5L, null, 1f, 0, "/work/5", null, 0L, null, source)
        val online = manga.copy(chapters = listOf(remote))
        val downloads = LocalContent(
            manga.copy(chapters = listOf(remote.copy(url = "file:///work/5.cbz"))),
            File("downloads"),
        )
        var listed: ContentDetails? = null
        fun isDownload() = listed?.allChapters?.single()?.url == "file:///work/5.cbz"
        coEvery { chaptersLoader.init(any()) } answers { listed = firstArg() }
        every { chaptersLoader.isChapterLocal(5L) } answers { isDownload() }
        coEvery { chaptersLoader.loadSingleChapter(5L) } answers {
            if (isDownload()) throw IOException("damaged") else true
        }
        every { chaptersLoader.getPages(5L) } returns pages.map { it.toContentPage() }
        coEvery { session.open(any(), any()) } returns Unit

        val merged = ContentDetails(online).withLocalContent(downloads)
        val allDetailsShown = CompletableDeferred<Unit>()
        val opened = createViewModel(
            // The details from the source never arrive, and nothing else follows the first ones.
            details = flow {
                emit(merged)
                awaitCancellation()
            },
            state = ReaderState(5L, 2, 0),
            detailsWithoutDownloads = flow {
                emit(ContentDetails(online))
                emit(merged)
                allDetailsShown.complete(Unit)
            },
        )
        try {
            val shown = withTimeout(30.seconds) { opened.content.first { it.pages.isNotEmpty() } }
            assertEquals(ReaderState(5L, 2, 0), shown.state)
            withTimeout(30.seconds) { allDetailsShown.await() }
            // Once from the download, once from the source, and not from the download again.
            coVerify(exactly = 2) { chaptersLoader.loadSingleChapter(5L) }
        } finally {
            opened.viewModelScope.cancel()
        }
    }

    @Test
    fun `the reader is left alone when detection fails or changes nothing`() = runTest(dispatcher, timeout = 30.seconds) {
        for (result in listOf(Redetection.FAILED, Redetection.UNCHANGED, Redetection.SUPERSEDED)) {
            coEvery { session.redetect(any(), 5L, any()) } returns result
            val before = viewModel.content.value
            viewModel.detectModeAgain()
            advanceUntilIdle()
            assertSame(before, viewModel.content.value)
            assertEquals(ReaderMode.STANDARD, viewModel.readerMode.value)
        }
    }

    @Test
    fun `choosing a mode by hand ends the running detection`() = runTest(dispatcher, timeout = 30.seconds) {
        viewModel.detectModeAgain()
        advanceUntilIdle()
        viewModel.switchMode(ReaderMode.REVERSED)
        advanceUntilIdle()
        redetection.complete(Redetection.CHANGED)
        advanceUntilIdle()
        assertEquals(ReaderMode.REVERSED, viewModel.readerMode.value)
    }
}
