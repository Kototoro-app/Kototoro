package org.skepsun.kototoro.details.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.details.ui.pager.PageStart
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PageStartTest {
    private val start = PageStart()

    @Test
    fun `nothing begins before the start, and everything after it in order`() = runTest {
        val dispatcher = start.behind(StandardTestDispatcher(testScheduler))
        val ran = mutableListOf<Int>()
        repeat(3) { launch(dispatcher) { ran += it } }
        runCurrent()
        assertEquals(emptyList<Int>(), ran)
        start.open()
        runCurrent()
        assertEquals(listOf(0, 1, 2), ran)
        launch(dispatcher) { ran += 3 }
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3), ran)
        start.open()
    }

    @Test
    fun `work that is cancelled while it is held back still completes`() = runTest {
        val dispatcher = start.behind(StandardTestDispatcher(testScheduler))
        val job = launch(dispatcher) { error("must not run") }
        job.cancel()
        start.open()
        job.cancelAndJoin()
        assertTrue(job.isCompleted)
    }

    @Test
    fun `a limited view keeps its limit behind the start and loses nothing`() = runTest {
        val dispatcher: CoroutineDispatcher = start.behind(Dispatchers.Default).limitedParallelism(3)
        val running = AtomicInteger()
        val most = AtomicInteger()
        val all = List(200) {
            async(dispatcher) {
                most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                Thread.sleep(1)
                running.decrementAndGet()
                delay(1)
                it
            }
        }
        start.open()
        assertEquals((0 until 200).toList(), all.awaitAll())
        assertTrue(most.get() <= 3, "ran $most at once")
    }
}
