package org.skepsun.kototoro.reader.ui

import android.net.Uri
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.skepsun.kototoro.core.nav.ReaderIntent
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.reader.domain.LocalChapterPages
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.history.domain.HistoryUpdateUseCase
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
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    private var isSettingOn = false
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
        historyUpdateUseCase: HistoryUpdateUseCase? = null,
        historyRepository: HistoryRepository = mockk(relaxed = true),
        loader: ChaptersLoader = chaptersLoader,
        data: ContentDataRepository = mockk(relaxed = true),
        settingChanges: Flow<String?> = emptyFlow(),
    ): ReaderViewModel {
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns settingChanges
            every { isMergeRepeatedChapters } answers { isSettingOn }
            every { isWebtoonPullGestureEnabled } answers { isSettingOn }
            every { isReaderSplitPagesEnabled } returns false
            every { isReaderChapterBreakEnabled } returns false
        }
        return ReaderViewModel(
            context = mockk(relaxed = true),
            savedStateHandle = SavedStateHandle(
                mapOf(ReaderIntent.EXTRA_INCOGNITO to (historyUpdateUseCase == null), ReaderIntent.EXTRA_STATE to state),
            ),
            dataRepository = data,
            historyRepository = historyRepository,
            bookmarksRepository = mockk(relaxed = true),
            settings = settings,
            pageLoader = mockk(relaxed = true),
            enhancementController = mockk(relaxed = true),
            chaptersLoader = loader,
            appShortcutManager = mockk(relaxed = true),
            detailsLoadUseCase = mockk {
                every { this@mockk.invoke(any(), any(), preferDownloads = true, request = any()) } returns details
                every {
                    this@mockk.invoke(any(), any(), preferDownloads = false, request = any())
                } returns detailsWithoutDownloads
            },
            historyUpdateUseCase = historyUpdateUseCase ?: mockk(relaxed = true),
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

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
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

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `start-up work that gets a thread late leaves the shown pages alone`() = runBlocking {
        for ((mode, key) in listOf(
            ReaderMode.STANDARD to AppSettings.KEY_MERGE_REPEATED_CHAPTERS,
            ReaderMode.WEBTOON to AppSettings.KEY_WEBTOON_PULL_GESTURE,
        )) {
            shownMode.value = mode
            isSettingOn = false
            val settingChanges = MutableSharedFlow<String?>(extraBufferCapacity = 1)
            val shown = ReaderContent(pages, ReaderState(5L, 0, 0))
            val opened = whileBackgroundIsBusy {
                createViewModel(settingChanges = settingChanges).also {
                    it.mangaDetails.value = ContentDetails(manga)
                    it.readingState.value = ReaderState(5L, 1, 0)
                    it.content.value = shown
                }
            }
            try {
                assertSame(shown, opened.content.value, "$mode")

                // Changing the setting still publishes the pages again.
                isSettingOn = true
                settingChanges.emit(key)
                val changed = withTimeout(30.seconds) { opened.content.first { it !== shown } }
                assertEquals(ReaderState(5L, 1, 0), changed.state, "$mode")
            } finally {
                opened.viewModelScope.cancel()
            }
        }
    }

    /** Runs [block] while `Dispatchers.Default` has no free thread. Returns after the work it queued there has run. */
    private fun <T> whileBackgroundIsBusy(block: () -> T): T {
        val release = occupyBackground()
        val result = try {
            block()
        } finally {
            release()
        }
        // The queue is in order, so all threads can only be taken again once the work from [block] let go of them.
        occupyBackground().invoke()
        return result
    }

    private fun occupyBackground(): () -> Unit {
        val threads = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val occupied = CountDownLatch(threads)
        val released = CountDownLatch(1)
        repeat(threads) {
            CoroutineScope(Dispatchers.Default).launch {
                occupied.countDown()
                released.await()
            }
        }
        if (!occupied.await(30, TimeUnit.SECONDS)) {
            released.countDown()
            error("Dispatchers.Default did not become free")
        }
        return released::countDown
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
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

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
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

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `pages do not wait for the position to be saved`() = runBlocking {
        val isSaving = CompletableDeferred<Unit>()
        val history = mockk<HistoryUpdateUseCase> {
            coEvery { this@mockk.invoke(any(), any(), any(), any()) } coAnswers {
                isSaving.complete(Unit)
                awaitCancellation()
            }
        }
        val opened = createViewModel(openedChapter(), ReaderState(5L, 2, 0), historyUpdateUseCase = history)
        try {
            withTimeout(30.seconds) {
                opened.content.first { it.pages.isNotEmpty() }
                isSaving.await()
            }
        } finally {
            opened.viewModelScope.cancel()
        }
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `a downloaded neighbour is shown before the source sends its details`() = runBlocking {
        val next = List(2) { ReaderPage(10L + it, "file:///work/6/$it", null, null, 6L, it, source) }
        coEvery { chaptersLoader.loadDownloadedNeighbour(any(), 5L, isNext = true) } answers {
            every { chaptersLoader.snapshot() } returns pages + next
            true
        }
        val opened = openWebtoon(openedChapter(followedBy = { awaitCancellation() }))
        try {
            opened.onCurrentPageChanged(2, 3)

            withTimeout(30.seconds) { opened.content.first { it.pages.size == 6 } }
            coVerify(exactly = 0) { chaptersLoader.loadReaderAdjacentChapter(any(), any(), any()) }
        } finally {
            opened.viewModelScope.cancel()
        }
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `a neighbour that waited for the details is loaded without turning another page`() = runBlocking {
        val areDetailsSent = CompletableDeferred<Unit>()
        coEvery { chaptersLoader.loadDownloadedNeighbour(any(), any(), any()) } returns false
        val opened = openWebtoon(openedChapter(followedBy = { areDetailsSent.await() }))
        try {
            val firstShown = opened.content.value
            opened.onCurrentPageChanged(2, 3)
            coVerify(timeout = 30_000) { chaptersLoader.loadDownloadedNeighbour(any(), 5L, isNext = true) }
            coVerify(exactly = 0) { chaptersLoader.loadReaderAdjacentChapter(any(), any(), any()) }

            areDetailsSent.complete(Unit)

            coVerify(timeout = 30_000) { chaptersLoader.loadReaderAdjacentChapter(any(), 5L, isNext = true) }
            assertNotSame(firstShown.pages, opened.content.value.pages)
        } finally {
            opened.viewModelScope.cancel()
        }
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `a position in a replaced chapter opens its download`() = runBlocking {
        val two = ContentChapter(112L, "Two", 2f, 0, "https://example.org/112", null, 0L, null, source)
        val saved = two.copy(id = 5L, url = "file:///work/2.cbz")
        val details = ContentDetails(manga.copy(chapters = listOf(two)))
            .withLocalContent(LocalContent(manga.copy(chapters = listOf(saved)), File("work")))
        val history = mockk<HistoryRepository>(relaxed = true) {
            coEvery { getOne(any(), setOf(112L)) } returns
                ContentHistory(Instant.EPOCH, Instant.EPOCH, 112L, page = 2, scroll = 0, percent = 0.1f, chaptersCount = 1)
        }
        openedChapter()
        for (requested in listOf(ReaderState(112L, 2, 0), null)) {
            val opened = createViewModel(flowOf(details), requested, historyRepository = history)
            try {
                withTimeout(30.seconds) { opened.content.first { it.pages.isNotEmpty() } }

                assertEquals(ReaderState(5L, 2, 0), opened.getCurrentState())
                coVerify(exactly = 0) { chaptersLoader.loadSingleChapter(112L) }
            } finally {
                opened.viewModelScope.cancel()
            }
        }
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `details dropping a download invalidate an already captured viewport`() = checkWindowRace(false)

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
    fun `promotion before a details refresh keeps the download being read`() = checkWindowRace(true)

    private fun checkWindowRace(promoteFirst: Boolean) = runBlocking {
        val downloads = listOf(5L, 6L).map {
            ContentChapter(it, null, it.toFloat(), 0, "file:///work/$it", null, 0L, null, source)
        }
        val inserted = downloads.first().copy(id = 55L, number = 5.5f, url = "https://example.org/55")
        val refresh = CompletableDeferred<Unit>()
        val updating = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val published = CompletableDeferred<Unit>()
        val details = flow {
            emit(ContentDetails(manga.copy(chapters = downloads)))
            refresh.await()
            val complete = manga.copy(chapters = listOf(downloads.first(), inserted, downloads.last()))
            emit(ContentDetails(complete).copy(isLoaded = true))
            published.complete(Unit)
        }
        val data = mockk<ContentDataRepository>(relaxed = true) {
            coEvery { isChaptersReversed(7L) } returns false coAndThen {
                updating.complete(Unit)
                resume.await()
                false
            }
        }
        val loader = ChaptersLoader(
            mangaRepositoryFactory = mockk(),
            settings = mockk(relaxed = true),
            epubStorageManager = mockk(relaxed = true),
            networkState = mockk { every { isOfflineOrRestricted() } returns true },
            pageTextHistory = mockk(relaxed = true),
            localPages = mockk<LocalChapterPages> {
                coEvery { load(any()) } answers {
                    val chapter = firstArg<ContentChapter>()
                    List(4) { ContentPage(chapter.id * 10 + it, "${chapter.url}/$it", null, source) }
                }
            },
        )
        shownMode.value = ReaderMode.WEBTOON
        coEvery { session.open(any(), any()) } returns Unit
        mockkStatic(Uri::class)
        try {
            every { Uri.parse(any()) } answers {
                val url = firstArg<String>()
                mockk(relaxed = true) { every { scheme } returns url.substringBefore(':') }
            }
            val opened = createViewModel(details, ReaderState(5L, 0, 0), loader = loader, data = data)
            try {
                withTimeout(30.seconds) {
                    opened.content.first { it.pages.size == 4 }
                    opened.onCurrentPageChanged(2, 3)
                    val next = opened.content.first { it.pages.size == 8 }.pages[4].readerKey
                    if (!promoteFirst) {
                        refresh.complete(Unit)
                        updating.await() // Refresh holds the window lock and still shows both downloads.
                    }
                    opened.onWebtoonPageChanged(next, next, next)
                    if (promoteFirst) {
                        opened.stateChangeJob!!.join()
                        assertEquals(6L, opened.getCurrentState()?.chapterId)
                        refresh.complete(Unit)
                        updating.await()
                    }
                    resume.complete(Unit)
                    published.await()
                    opened.stateChangeJob!!.join()
                    val expected = if (promoteFirst) 6L else 5L
                    assertEquals(expected, opened.getCurrentState()?.chapterId)
                    assertEquals(listOf(expected), loader.snapshot().map { it.chapterId }.distinct())
                    assertEquals(loader.snapshot(), opened.content.value.pages)
                }
            } finally {
                opened.viewModelScope.cancel()
            }
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    /** Chapter 5 is on the device. The source sends its own details once [followedBy] returns. */
    private fun openedChapter(followedBy: (suspend () -> Unit)? = null): Flow<ContentDetails> {
        coEvery { chaptersLoader.loadSingleChapter(5L) } returns true
        every { chaptersLoader.getPages(5L) } returns pages.map { it.toContentPage() }
        coEvery { session.open(any(), any()) } returns Unit
        val chapters = List(2) { ContentChapter(5L + it, null, 1f + it, 0, "file:///work/$it", null, 0L, null, source) }
        val details = ContentDetails(manga.copy(chapters = chapters))
        return flow {
            emit(details)
            if (followedBy != null) {
                followedBy()
                emit(details.copy(isLoaded = true))
            }
        }
    }

    private suspend fun openWebtoon(details: Flow<ContentDetails>): ReaderViewModel {
        shownMode.value = ReaderMode.WEBTOON
        return createViewModel(details, ReaderState(5L, 0, 0)).also { opened ->
            withTimeout(30.seconds) { opened.content.first { it.pages.isNotEmpty() } }
        }
    }

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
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

    @org.junit.jupiter.api.RepeatedTest(value = 500, name = "{displayName} #{currentRepetition}")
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
