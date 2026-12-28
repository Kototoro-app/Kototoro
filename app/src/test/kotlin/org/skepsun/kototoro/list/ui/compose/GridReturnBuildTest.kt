package org.skepsun.kototoro.list.ui.compose

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GridReturnBuildTest {
    private val clock = BroadcastFrameClock()
    private var nanos = 0L

    // Five rows of three cards with the keys 0 to 14. Card 7, in the third row, was opened.
    private val left = LeftGrid(
        width = 1000,
        opened = 7L.hashCode(),
        items = List(15) { LeftGrid.Item(it.toLong().hashCode(), row = it / 3, height = 400 + it / 3) },
    )

    private fun build(width: Int = 1000, coverMillis: Int = 280) =
        GridReturnBuild(LeftGrid.of(left.toIntArray())).apply { start(width, coverMillis) }

    private fun GridReturnBuild.built() = (0L until 15L).filter { heightToKeep(it) == null }

    private fun TestScope.frame(millis: Long) {
        nanos += millis * 1_000_000L
        clock.sendFrame(nanos)
    }

    @Test
    fun `the first frame has the opened card and keeps the place of the others`() {
        val build = build()
        assertEquals(listOf(7L), build.built())
        assertEquals(400, build.heightToKeep(0L))
        assertEquals(404, build.heightToKeep(14L))
    }

    @Test
    fun `the rows follow from the top with one frame each`() = runTest {
        val build = build()
        backgroundScope.launch(clock) { build.run() }
        runCurrent()
        for (rows in 1..5) {
            frame(8)
            // Before anything else runs: a row that is only set after its frame is drawn one frame late.
            assertEquals((0L until rows * 3L).toSet() + 7L, build.built().toSet())
            runCurrent()
        }
    }

    @Test
    fun `a slow screen gets the last rows together`() = runTest {
        val build = build()
        backgroundScope.launch(clock) { build.run() }
        runCurrent()
        repeat(3) {
            frame(17)
            runCurrent()
        }
        assertEquals(9, build.built().size)
        frame(17)
        assertEquals(15, build.built().size)
    }

    @Test
    fun `a page that leaves twice as fast gives the rows half the time`() = runTest {
        val build = build(coverMillis = 140)
        backgroundScope.launch(clock) { build.run() }
        runCurrent()
        repeat(2) {
            frame(17)
            runCurrent()
        }
        assertEquals(7, build.built().size)
        frame(17)
        assertEquals(15, build.built().size)
    }

    @Test
    fun `cards that were not on screen before are built at once`() {
        assertNull(build().heightToKeep(99L))
    }

    @Test
    fun `a grid that nothing covers comes back in one go`() {
        assertEquals(15, build(coverMillis = 0).built().size)
    }

    @Test
    fun `a grid of another width or without an opened card comes back in one go`() {
        assertEquals(15, build(width = 800).built().size)
        assertEquals(15, GridReturnBuild().apply { start(1000, 280) }.built().size)
    }
}
