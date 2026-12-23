package org.skepsun.kototoro.reader.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderRetranslationSchedulerTest {

    @Test
    fun `single page retry does not cancel an active chapter retranslation`() = runTest {
        val page1Gate = CompletableDeferred<Unit>()
        val started = mutableListOf<Long>()
        val completed = mutableListOf<Long>()
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { page ->
                started += page.id
                if (page.id == 1L) page1Gate.await()
                completed += page.id
            },
        )

        val chapterJob = requireNotNull(scheduler.scheduleBatch(listOf(page(1), page(2), page(3))))
        testScheduler.runCurrent()
        assertEquals(listOf(1L), started)

        val retryJob = scheduler.schedulePage(page(2))
        testScheduler.runCurrent()
        assertTrue(chapterJob.isActive)
        assertTrue(retryJob.isCompleted)
        assertEquals(listOf(2L), completed)

        page1Gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(chapterJob.isCompleted)
        assertFalse(chapterJob.isCancelled)
        assertEquals(listOf(2L, 1L, 2L, 3L), completed)
    }

    @Test
    fun `retries for different pages run independently while same page retry replaces the earlier one`() = runTest {
        val gates = mapOf(
            1L to CompletableDeferred<Unit>(),
            2L to CompletableDeferred<Unit>(),
        )
        val completed = mutableListOf<String>()
        var page1Attempt = 0
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { page ->
                if (page.id == 1L) {
                    val attempt = ++page1Attempt
                    if (attempt == 1) awaitCancellation()
                    completed += "1#$attempt"
                } else {
                    gates.getValue(page.id).await()
                    completed += "${page.id}"
                }
            },
        )

        val firstPage1 = scheduler.schedulePage(page(1))
        val page2 = scheduler.schedulePage(page(2))
        testScheduler.runCurrent()

        val secondPage1 = scheduler.schedulePage(page(1))
        testScheduler.runCurrent()
        assertTrue(firstPage1.isCancelled)
        assertTrue(page2.isActive)
        assertTrue(secondPage1.isCompleted)

        gates.getValue(2L).complete(Unit)
        advanceUntilIdle()
        assertTrue(page2.isCompleted)
        assertEquals(listOf("1#2", "2"), completed)
    }

    @Test
    fun `cancelAll before a replacement coroutine starts still cancels every old batch and page job`() = runTest {
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { awaitCancellation() },
        )

        // Start initial batch and page jobs so they are actively running.
        val firstBatch = requireNotNull(scheduler.scheduleBatch(listOf(page(1), page(2))))
        val firstPage = scheduler.schedulePage(page(3))
        testScheduler.runCurrent()
        assertTrue(firstBatch.isActive)
        assertTrue(firstPage.isActive)

        // Replace without running the scheduler; the replacement coroutine has not executed yet.
        val replacementBatch = requireNotNull(scheduler.scheduleBatch(listOf(page(4))))
        assertTrue(firstBatch.isCancelled)
        assertTrue(firstPage.isCancelled)

        // Cancel immediately before the replacement coroutine starts.
        scheduler.cancelAll()
        assertTrue(replacementBatch.isCancelled)
        advanceUntilIdle()
        assertTrue(firstBatch.isCancelled)
        assertTrue(firstPage.isCancelled)
        assertTrue(replacementBatch.isCancelled)
    }

    @Test
    fun `three consecutive replacements cancel all superseded jobs for both batch and single page`() = runTest {
        val completedBatches = mutableListOf<Long>()
        val completedPages = mutableListOf<Long>()
        val startedByPage = HashMap<Long, Int>()
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { p ->
                val count = (startedByPage[p.id] ?: 0) + 1
                startedByPage[p.id] = count
                when {
                    p.id in 10L..12L -> {
                        if (p.id != 12L) awaitCancellation()
                        completedBatches += p.id
                    }
                    p.id == 20L -> {
                        completedPages += p.id
                    }
                    else -> awaitCancellation()
                }
            },
        )

        // Three consecutive batch replacements before dispatching the next one.
        val b1 = requireNotNull(scheduler.scheduleBatch(listOf(page(10))))
        val b2 = requireNotNull(scheduler.scheduleBatch(listOf(page(11))))
        val b3 = requireNotNull(scheduler.scheduleBatch(listOf(page(12))))
        assertTrue(b1.isCancelled)
        assertTrue(b2.isCancelled)
        assertFalse(b3.isCancelled)

        // Three consecutive single-page replacements on the same page without cancelling b3.
        val p1 = scheduler.schedulePage(page(20))
        val p2 = scheduler.schedulePage(page(20))
        val p3 = scheduler.schedulePage(page(20))
        assertTrue(p1.isCancelled)
        assertTrue(p2.isCancelled)
        assertFalse(p3.isCancelled)
        assertFalse(b3.isCancelled)

        advanceUntilIdle()
        assertTrue(b3.isCompleted && !b3.isCancelled)
        assertTrue(p3.isCompleted && !p3.isCancelled)
        assertEquals(listOf(12L), completedBatches)
        assertEquals(listOf(20L), completedPages)
        assertEquals(1, startedByPage[20L])

        // Also verify synchronous cancellation when the replacement job is launched lazily and never started.
        val unstartedJobs = mutableListOf<Job>()
        val manualScheduler = ReaderRetranslationScheduler(
            launch = { _: CoroutineStart, block: suspend CoroutineScope.() -> Unit ->
                launch(start = CoroutineStart.LAZY) { block() }.also(unstartedJobs::add)
            },
            canContinue = { true },
            retranslatePage = { awaitCancellation() },
        )
        val m1 = requireNotNull(manualScheduler.scheduleBatch(listOf(page(30))))
        val m2 = requireNotNull(manualScheduler.scheduleBatch(listOf(page(31))))
        val m3 = requireNotNull(manualScheduler.scheduleBatch(listOf(page(32))))
        assertTrue(m1.isCancelled)
        assertTrue(m2.isCancelled)
        assertFalse(m3.isCancelled)
        manualScheduler.cancelAll()
        assertTrue(m3.isCancelled)
        assertEquals(3, unstartedJobs.size)
        assertTrue(unstartedJobs.all(Job::isCancelled))
    }

    @Test
    fun `starting a new batch and cancelAll cancel active jobs`() = runTest {
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { awaitCancellation() },
        )

        val firstBatch = requireNotNull(scheduler.scheduleBatch(listOf(page(1), page(2))))
        val pageRetry = scheduler.schedulePage(page(3))
        testScheduler.runCurrent()

        val secondBatch = requireNotNull(scheduler.scheduleBatch(listOf(page(4))))
        testScheduler.runCurrent()
        assertTrue(firstBatch.isCancelled)
        assertTrue(pageRetry.isCancelled)
        assertTrue(secondBatch.isActive)

        scheduler.cancelAll()
        testScheduler.runCurrent()
        assertTrue(secondBatch.isCancelled)
    }

    @Test
    fun `guard prevents starting when translation is disabled or not allowed`() = runTest {
        var startedToast = false
        var called = false
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { false },
            retranslatePage = { called = true },
        )

        scheduler.scheduleBatch(listOf(page(1))) { startedToast = true }
        scheduler.schedulePage(page(2)) { startedToast = true }
        advanceUntilIdle()

        assertFalse(startedToast)
        assertFalse(called)
    }

    @Test
    fun `replacing a batch while it is joining a cancelled prior job cancels both and lets only the third run`() = runTest {
        val b1CancelledGate = CompletableDeferred<Unit>()
        val b1Started = CompletableDeferred<Unit>()
        val completed = mutableListOf<Long>()
        val onStartCalls = mutableListOf<Long>()
        val scheduler = ReaderRetranslationScheduler(
            launch = { start, block -> launch(start = start) { block() } },
            canContinue = { true },
            retranslatePage = { p ->
                if (p.id == 1L) {
                    b1Started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            b1CancelledGate.await()
                        }
                    }
                } else {
                    completed += p.id
                }
            },
        )

        try {
            val b1 = requireNotNull(scheduler.scheduleBatch(listOf(page(1))) { onStartCalls += 1L })
            b1Started.await()

            // b2 cancels b1 and suspends inside b1.join() because b1's finally waits on b1CancelledGate.
            val b2 = requireNotNull(scheduler.scheduleBatch(listOf(page(2))) { onStartCalls += 2L })
            testScheduler.runCurrent()
            assertTrue(b1.isCancelled)
            assertTrue(b2.isActive)

            // b3 replaces b2 while b2 is still joining b1.
            val b3 = requireNotNull(scheduler.scheduleBatch(listOf(page(3))) { onStartCalls += 3L })
            testScheduler.runCurrent()
            assertTrue(b2.isCancelled)
            assertTrue(b3.isActive)

            // Release b1's cleanup gate: b2 must never execute work; only b3 completes.
            b1CancelledGate.complete(Unit)
            advanceUntilIdle()
            assertTrue(b1.isCancelled)
            assertTrue(b2.isCancelled)
            assertTrue(b3.isCompleted && !b3.isCancelled)
            assertEquals(listOf(1L, 3L), onStartCalls)
            assertEquals(listOf(3L), completed)
        } finally {
            // Always release the NonCancellable cleanup gate so assertion failures never hang runTest.
            b1CancelledGate.complete(Unit)
        }
    }

    private fun page(id: Long) = ContentPage(
        id = id,
        url = "page-$id.jpg",
        preview = null,
        source = TestSource,
    )

    private data object TestSource : ContentSource {
        override val name: String = "TEST"
        override val locale: String = "en"
        override val contentType: ContentType = ContentType.MANGA
    }
}
