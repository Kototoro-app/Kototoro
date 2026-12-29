package org.skepsun.kototoro.reader.ui

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.reader.domain.ChaptersLoader
import org.skepsun.kototoro.reader.domain.ReaderModeSession
import org.skepsun.kototoro.reader.domain.ReaderModeSession.Redetection
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModelModeTest {

    private val dispatcher = StandardTestDispatcher()
    private val source = mockk<ContentSource>(relaxed = true) { every { name } returns "TEST" }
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
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { isReaderSplitPagesEnabled } returns false
            every { isReaderChapterBreakEnabled } returns false
        }
        viewModel = ReaderViewModel(
            context = mockk(relaxed = true),
            savedStateHandle = SavedStateHandle(mapOf(ReaderIntent.EXTRA_INCOGNITO to true)),
            dataRepository = mockk(relaxed = true),
            historyRepository = mockk(relaxed = true),
            bookmarksRepository = mockk(relaxed = true),
            settings = settings,
            pageLoader = mockk(relaxed = true),
            enhancementController = mockk(relaxed = true),
            chaptersLoader = chaptersLoader,
            appShortcutManager = mockk(relaxed = true),
            detailsLoadUseCase = mockk { every { this@mockk.invoke(any(), any(), any()) } returns emptyFlow() },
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
        viewModel.mangaDetails.value = ContentDetails(manga)
        viewModel.readingState.value = ReaderState(5L, 1, 0)
        viewModel.content.value = ReaderContent(pages, ReaderState(5L, 0, 0))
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
