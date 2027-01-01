package org.skepsun.kototoro.scrobbling.common.domain

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.parsers.model.Content
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ReadingProgressReporterTest {

    private val reported = Channel<Long>(Channel.UNLIMITED)

    private fun scrobbler(report: suspend (chapterId: Long) -> Unit) = mockk<Scrobbler> {
        coEvery { scrobble(any(), any()) } coAnswers { report(secondArg()) }
    }

    @Test
    fun `a tracker that never answers holds back neither the caller nor the other trackers`() = runBlocking {
        val reporter = ReadingProgressReporter(
            linkedSetOf(scrobbler { awaitCancellation() }, scrobbler { reported.send(it) }),
        )

        reporter.report(manga(1L), 10L)
        reporter.report(manga(1L), 11L)

        assertEquals(listOf(10L, 11L), received(2))
    }

    @Test
    fun `reports arrive in order and page turns in one chapter are told once`() = runBlocking {
        val isFirstAnswered = CompletableDeferred<Unit>()
        val reporter = ReadingProgressReporter(
            setOf(
                scrobbler {
                    reported.send(it)
                    if (it == 10L) isFirstAnswered.await()
                },
            ),
        )

        reporter.report(manga(1L), 10L)
        assertEquals(listOf(10L), received(1))
        for (chapterId in listOf(11L, 11L, 12L, 11L, 12L)) reporter.report(manga(1L), chapterId)
        reporter.report(manga(2L), 20L)
        isFirstAnswered.complete(Unit)

        assertEquals(listOf(11L, 12L, 20L), received(3))
        delay(100)
        assertEquals(true, reported.tryReceive().isFailure)
    }

    @Test
    fun `a failure or a timeout does not stop later reports`() = runBlocking {
        val reporter = ReadingProgressReporter(
            setOf(
                scrobbler {
                    reported.send(it)
                    if (it == 10L) withTimeout(1.milliseconds) { awaitCancellation() }
                    if (it == 11L) error("The site is down")
                },
            ),
        )

        for (chapterId in 10L..12L) {
            reporter.report(manga(1L), chapterId)
            assertEquals(listOf(chapterId), received(1))
        }
    }

    private suspend fun received(count: Int) = withTimeout(30.seconds) { List(count) { reported.receive() } }

    private fun manga(id: Long) = Content(
        id = id,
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
        source = TestContentSource,
    )
}
