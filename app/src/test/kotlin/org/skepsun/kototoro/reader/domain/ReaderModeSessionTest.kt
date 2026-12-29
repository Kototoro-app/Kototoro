package org.skepsun.kototoro.reader.domain

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderModeOrigin
import org.skepsun.kototoro.core.prefs.ReaderModeSelection
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.reader.domain.DetectReaderModeUseCase.Verdict
import org.skepsun.kototoro.reader.domain.ReaderModeSession.Redetection
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReaderModeSessionTest {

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
        source = mockk(),
    )
    private val pages = listOf(mockk<ContentPage>())
    private var stored: ReaderModeSelection? = null
    private var defaultMode = ReaderMode.REVERSED
    private var detectionEnabled = true
    private val detect = mockk<DetectReaderModeUseCase>()
    private val repository = mockk<ContentDataRepository> {
        coEvery { getReaderMode(7L) } answers { stored }
        coEvery { saveReaderMode(manga, any(), any()) } answers {
            stored = ReaderModeSelection(secondArg(), thirdArg())
        }
        coEvery { clearReaderMode(7L) } answers { stored = null }
    }
    private val settings = mockk<AppSettings> {
        every { defaultReaderMode } answers { defaultMode }
        every { isReaderModeDetectionEnabled } answers { detectionEnabled }
    }

    private fun session() = ReaderModeSession(detect, repository, settings)

    private fun detected(verdict: Verdict) {
        coEvery { detect(manga, any(), any()) } returns verdict
    }

    private fun ReaderModeSession.assertShows(mode: ReaderMode, automatic: Boolean) {
        assertEquals(mode, this.mode.value)
        assertEquals(automatic, isAutomatic.value)
    }

    @Test
    fun `a detected mode is stored as automatic and still is after reopening`() = runTest(timeout = 30.seconds) {
        for ((verdict, mode) in listOf(Verdict.WEBTOON to ReaderMode.WEBTOON, Verdict.PAGED to ReaderMode.REVERSED)) {
            stored = null
            detected(verdict)
            session().apply { open(manga, pages) }.assertShows(mode, automatic = true)
            assertEquals(ReaderModeSelection(mode, ReaderModeOrigin.AUTO), stored)
            session().apply { open(manga, pages) }.assertShows(mode, automatic = true)
        }
        coVerify(exactly = 2) { detect(manga, any(), any()) }
    }

    @Test
    fun `an unknown result shows the default, stores nothing and is tried again next time`() = runTest(timeout = 30.seconds) {
        detected(Verdict.UNKNOWN)
        session().apply { open(manga, pages) }.assertShows(ReaderMode.REVERSED, automatic = true)
        assertNull(stored)

        detected(Verdict.WEBTOON)
        session().apply { open(manga, pages) }.assertShows(ReaderMode.WEBTOON, automatic = true)
    }

    @Test
    fun `without loaded pages nothing is detected and the source is not asked`() = runTest(timeout = 30.seconds) {
        detected(Verdict.WEBTOON)
        val session = session().apply { open(manga) }
        session.assertShows(ReaderMode.REVERSED, automatic = true)
        assertNull(stored)
        coVerify(exactly = 0) { detect(manga, any(), any()) }

        session.open(manga, pages)
        session.assertShows(ReaderMode.WEBTOON, automatic = true)
        coVerify(exactly = 1) { detect(manga, any(), pages) }

        stored = ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL)
        session().apply { open(manga) }.assertShows(ReaderMode.STANDARD, automatic = false)
    }

    @Test
    fun `a manual choice is shown as such after reopening`() = runTest(timeout = 30.seconds) {
        detected(Verdict.WEBTOON)
        session().apply {
            open(manga, pages)
            select(manga, ReaderMode.STANDARD)
            assertShows(ReaderMode.STANDARD, automatic = false)
        }
        session().apply { open(manga, pages) }.assertShows(ReaderMode.STANDARD, automatic = false)
    }

    @Test
    fun `a record from before origins keeps its mode until detection is asked for`() = runTest(timeout = 30.seconds) {
        val legacy = ReaderModeSelection(ReaderMode.STANDARD, origin = null)
        stored = legacy
        detected(Verdict.WEBTOON)
        val session = session().apply { open(manga, pages) }
        session.assertShows(ReaderMode.STANDARD, automatic = false)
        assertEquals(legacy, stored)
        coVerify(exactly = 0) { detect(manga, any(), any()) }

        assertEquals(Redetection.CHANGED, session.redetect(manga, 1L, emptyList()))
        session.assertShows(ReaderMode.WEBTOON, automatic = true)
        assertEquals(ReaderModeSelection(ReaderMode.WEBTOON, ReaderModeOrigin.AUTO), stored)
    }

    @Test
    fun `detecting again can leave a webtoon mode chosen by hand`() = runTest(timeout = 30.seconds) {
        stored = ReaderModeSelection(ReaderMode.WEBTOON, ReaderModeOrigin.MANUAL)
        detected(Verdict.PAGED)
        val session = session().apply { open(manga, pages) }
        assertEquals(Redetection.CHANGED, session.redetect(manga, 1L, emptyList()))
        session.assertShows(ReaderMode.REVERSED, automatic = true)
        assertEquals(Redetection.UNCHANGED, session.redetect(manga, 1L, emptyList()))
    }

    @Test
    fun `a failed detection keeps the mode and the record`() = runTest(timeout = 30.seconds) {
        val manual = ReaderModeSelection(ReaderMode.WEBTOON, ReaderModeOrigin.MANUAL)
        stored = manual
        detected(Verdict.UNKNOWN)
        val session = session().apply { open(manga, pages) }
        assertEquals(Redetection.FAILED, session.redetect(manga, 1L, emptyList()))
        session.assertShows(ReaderMode.WEBTOON, automatic = false)
        assertEquals(manual, stored)
    }

    @Test
    fun `a manual choice during detection wins over the late result`() = runTest(timeout = 30.seconds) {
        stored = ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL)
        val verdict = CompletableDeferred<Verdict>()
        coEvery { detect(manga, any(), any()) } coAnswers { verdict.await() }
        val session = session().apply { open(manga, pages) }
        val redetection = async { session.redetect(manga, 1L, emptyList()) }
        runCurrent()
        session.assertShows(ReaderMode.STANDARD, automatic = false)

        session.select(manga, ReaderMode.REVERSED)
        verdict.complete(Verdict.WEBTOON)
        assertEquals(Redetection.SUPERSEDED, redetection.await())
        session.assertShows(ReaderMode.REVERSED, automatic = false)
        assertEquals(ReaderModeSelection(ReaderMode.REVERSED, ReaderModeOrigin.MANUAL), stored)
    }

    @Test
    fun `a manual choice while the detected mode is being written still ends up stored`() = runTest(timeout = 30.seconds) {
        stored = ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL)
        detected(Verdict.WEBTOON)
        val session = session().apply { open(manga, pages) }
        val writing = CompletableDeferred<Unit>()
        coEvery { repository.saveReaderMode(manga, any(), ReaderModeOrigin.AUTO) } coAnswers {
            writing.await()
            stored = ReaderModeSelection(secondArg(), thirdArg())
        }
        val shown = mutableListOf<ReaderMode?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { session.mode.collect(shown::add) }
        val redetection = async { session.redetect(manga, 1L, emptyList()) }
        runCurrent()
        val selection = launch { session.select(manga, ReaderMode.REVERSED) }
        runCurrent()
        writing.complete(Unit)
        assertEquals(Redetection.SUPERSEDED, redetection.await())
        selection.join()
        assertEquals(listOf(ReaderMode.STANDARD, ReaderMode.REVERSED), shown.toList())
        session.assertShows(ReaderMode.REVERSED, automatic = false)
        assertEquals(ReaderModeSelection(ReaderMode.REVERSED, ReaderModeOrigin.MANUAL), stored)
    }

    @Test
    fun `a manual choice still being written wins over the detection on opening`() = runTest(timeout = 30.seconds) {
        detected(Verdict.WEBTOON)
        val session = session().apply { open(manga) }
        val writing = CompletableDeferred<Unit>()
        coEvery { repository.saveReaderMode(manga, any(), ReaderModeOrigin.MANUAL) } coAnswers {
            writing.await()
            stored = ReaderModeSelection(secondArg(), thirdArg())
        }
        val selection = launch { session.select(manga, ReaderMode.STANDARD) }
        runCurrent()
        val opening = launch { session.open(manga, pages) }
        runCurrent()
        writing.complete(Unit)
        selection.join()
        opening.join()
        session.assertShows(ReaderMode.STANDARD, automatic = false)
        assertEquals(ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL), stored)
    }

    @Test
    fun `a manual choice also wins over the detection on opening`() = runTest(timeout = 30.seconds) {
        val verdict = CompletableDeferred<Verdict>()
        coEvery { detect(manga, any(), any()) } coAnswers { verdict.await() }
        val session = session()
        val opening = launch { session.open(manga, pages) }
        runCurrent()
        assertNull(session.mode.value)
        session.select(manga, ReaderMode.STANDARD)
        verdict.complete(Verdict.WEBTOON)
        opening.join()
        session.assertShows(ReaderMode.STANDARD, automatic = false)
        assertEquals(ReaderModeSelection(ReaderMode.STANDARD, ReaderModeOrigin.MANUAL), stored)
    }

    @Test
    fun `opening shows a mode even when a newer detection is still running`() = runTest(timeout = 30.seconds) {
        val verdicts = List(2) { CompletableDeferred<Verdict>() }
        var calls = 0
        coEvery { detect(manga, any(), any()) } coAnswers { verdicts[calls++].await() }
        val session = session()
        val opening = launch { session.open(manga, pages) }
        runCurrent()
        val redetection = async { session.redetect(manga, 1L, emptyList()) }
        runCurrent()
        verdicts[0].complete(Verdict.PAGED)
        opening.join()
        session.assertShows(ReaderMode.REVERSED, automatic = true)
        assertNull(stored)
        verdicts[1].complete(Verdict.WEBTOON)
        assertEquals(Redetection.CHANGED, redetection.await())
        session.assertShows(ReaderMode.WEBTOON, automatic = true)
    }

    @Test
    fun `cancelled detection stores and shows nothing`() = runTest(timeout = 30.seconds) {
        coEvery { detect(manga, any(), any()) } coAnswers { kotlinx.coroutines.awaitCancellation() }
        val session = session()
        val opening = launch { session.open(manga, pages) }
        runCurrent()
        opening.cancelAndJoin()
        assertTrue(opening.isCancelled)
        assertNull(session.mode.value)
        assertNull(stored)
    }

    @Test
    fun `a webtoon default is used without looking at a page`() = runTest(timeout = 30.seconds) {
        defaultMode = ReaderMode.WEBTOON
        val session = session().apply { open(manga, pages) }
        session.assertShows(ReaderMode.WEBTOON, automatic = true)
        assertNull(stored)

        session.select(manga, ReaderMode.STANDARD)
        assertEquals(Redetection.CHANGED, session.redetect(manga, 1L, emptyList()))
        session.assertShows(ReaderMode.WEBTOON, automatic = true)
        assertNull(stored)
        coVerify(exactly = 0) { detect(manga, any(), any()) }
    }

    @Test
    fun `automatic under a webtoon default detects once the default is paged again`() = runTest(timeout = 30.seconds) {
        for (origin in ReaderModeOrigin.entries) {
            stored = ReaderModeSelection(ReaderMode.STANDARD, origin)
            defaultMode = ReaderMode.WEBTOON
            session().apply { open(manga, pages) }.redetect(manga, 1L, emptyList())

            defaultMode = ReaderMode.REVERSED
            detected(Verdict.PAGED)
            session().apply { open(manga, pages) }.assertShows(ReaderMode.REVERSED, automatic = true)
            assertEquals(ReaderModeSelection(ReaderMode.REVERSED, ReaderModeOrigin.AUTO), stored)
        }
    }

    @Test
    fun `a webtoon default leaves recorded modes alone`() = runTest(timeout = 30.seconds) {
        defaultMode = ReaderMode.WEBTOON
        for (origin in ReaderModeOrigin.entries) {
            val recorded = ReaderModeSelection(ReaderMode.STANDARD, origin)
            stored = recorded
            session().apply { open(manga, pages) }
                .assertShows(ReaderMode.STANDARD, automatic = origin == ReaderModeOrigin.AUTO)
            assertEquals(recorded, stored)
        }
    }

    @Test
    fun `with detection turned off opening uses the default and stores nothing`() = runTest(timeout = 30.seconds) {
        detectionEnabled = false
        session().apply { open(manga, pages) }.assertShows(ReaderMode.REVERSED, automatic = true)
        assertNull(stored)
        coVerify(exactly = 0) { detect(manga, any(), any()) }
    }

    @Test
    fun `an unreadable record is not replaced by a detected one`() = runTest(timeout = 30.seconds) {
        coEvery { repository.getReaderMode(7L) } throws IllegalStateException()
        val session = session().apply { open(manga, pages) }
        assertEquals(ReaderMode.REVERSED, session.mode.value)
        assertFalse(stored != null)
        coVerify(exactly = 0) { detect(manga, any(), any()) }
    }
}
