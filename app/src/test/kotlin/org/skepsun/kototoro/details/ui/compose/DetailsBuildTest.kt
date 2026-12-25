package org.skepsun.kototoro.details.ui.compose

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion

@OptIn(ExperimentalCoroutinesApi::class)
class DetailsBuildTest {
    private val clock = BroadcastFrameClock()
    private val build = DetailsBuild()
    private val millis = mutableFloatStateOf(0f)

    private fun TestScope.frame(at: Float = millis.floatValue) {
        millis.floatValue = at
        Snapshot.sendApplyNotifications()
        clock.sendFrame(0L)
        runCurrent()
    }

    private fun parts() = DetailsPart.entries.filter(build::has)

    @Test
    fun `an opening page adds one part per frame`() = runTest {
        val job = backgroundScope.launch(clock) { build.run { millis.floatValue } }
        runCurrent()
        assertEquals(listOf(DetailsPart.Cover), parts())
        for (count in 2..DetailsPart.Description.ordinal + 1) {
            frame()
            assertEquals(DetailsPart.entries.take(count), parts())
        }
        repeat(3) { frame() }
        assertFalse(build.has(DetailsPart.Rating))
        repeat(20) { frame(GlassDetailsMotion.OpenMillis.toFloat()) }
        assertEquals(DetailsPart.entries.toList(), parts())
        assertTrue(job.isCompleted)
    }

    @Test
    fun `every part is there before it starts to show, even with twice the opening speed`() {
        // A frame of a 60 Hz screen at 200 % speed.
        val frame = 2 * 1000f / 60f
        val shows = mapOf(
            DetailsPart.Facts to RevealGroup.Title,
            DetailsPart.Toolbar to RevealGroup.Toolbar,
            DetailsPart.Dock to RevealGroup.Dock,
            DetailsPart.Description to RevealGroup.Description,
        )
        for ((part, group) in shows) {
            assertTrue(part.ordinal * frame <= group.start, "$part")
        }
    }

    @Test
    fun `a lower part in view is built before it fades in, others once the page stands still`() {
        val end = GlassDetailsMotion.OpenMillis.toFloat()
        val shows = RevealGroup.Tags.start.toFloat()
        assertFalse(lowerPartIsDue(0f, top = 100f, screenBottom = 2000f))
        assertTrue(lowerPartIsDue(shows - 1f, top = 1999f, screenBottom = 2000f))
        assertFalse(lowerPartIsDue(end - 1f, top = 2000f, screenBottom = 2000f))
        assertTrue(lowerPartIsDue(end, top = 5000f, screenBottom = 2000f))
    }

    @Test
    fun `each lower part goes by its own place`() = runTest {
        backgroundScope.launch(clock) { build.run { millis.floatValue } }
        runCurrent()
        repeat(DetailsPart.Description.ordinal) { frame() }
        assertTrue(build.awaits(DetailsPart.Rating))
        build.placeNext(top = 2400f, screenBottom = 2000f)
        frame(200f)
        assertFalse(build.has(DetailsPart.Rating))
        // The text above got shorter and the rating moved into view.
        build.placeNext(top = 1500f, screenBottom = 2000f)
        frame(210f)
        assertTrue(build.has(DetailsPart.Rating))
        // The rating's place says nothing about the rows below it, which have not been placed yet.
        frame(220f)
        assertFalse(build.has(DetailsPart.Related))
        build.placeNext(top = 2100f, screenBottom = 2000f)
        frame(230f)
        assertFalse(build.has(DetailsPart.Related))
        repeat(10) { frame(GlassDetailsMotion.OpenMillis.toFloat()) }
        assertTrue(build.has(DetailsPart.Related))
    }

    @Test
    fun `parts below the screen stay out of the frames in which the motion ends`() = runTest {
        val end = GlassDetailsMotion.OpenMillis.toFloat()
        backgroundScope.launch(clock) { build.run { millis.floatValue } }
        runCurrent()
        repeat(DetailsPart.Description.ordinal) { frame() }
        build.placeNext(top = 2400f, screenBottom = 2000f)
        repeat(4) { frame(end) }
        assertFalse(build.has(DetailsPart.Rating))
        var together = 0
        repeat(20) {
            val before = parts().size
            frame(end)
            together = maxOf(together, parts().size - before)
        }
        assertEquals(DetailsPart.entries.toList(), parts())
        assertEquals(1, together)
    }

    @Test
    fun `a part that is scrolled into view does not wait any longer`() = runTest {
        val end = GlassDetailsMotion.OpenMillis.toFloat()
        backgroundScope.launch(clock) { build.run { millis.floatValue } }
        runCurrent()
        repeat(DetailsPart.Description.ordinal) { frame() }
        build.placeNext(top = 2400f, screenBottom = 2000f)
        repeat(2) { frame(end) }
        build.placeNext(top = 1900f, screenBottom = 2000f)
        frame(end)
        assertTrue(build.has(DetailsPart.Rating))
    }

    @Test
    fun `the chapters beside the page join after it, the list first and then its rows`() = runTest {
        val pane = SidePaneBuild()
        backgroundScope.launch(clock) { build.run { millis.floatValue } }
        val job = backgroundScope.launch(clock) { pane.run { build.has(DetailsPart.Description) } }
        runCurrent()
        repeat(DetailsPart.Description.ordinal) {
            assertFalse(pane.hasList)
            frame()
        }
        assertFalse(pane.hasList)
        frame()
        assertTrue(pane.hasList)
        assertEquals(0f, pane.rowsFraction)
        var most = 0f
        while (job.isActive) {
            val before = pane.rowsFraction
            frame()
            most = maxOf(most, pane.rowsFraction - before)
        }
        assertEquals(1f, pane.rowsFraction)
        assertTrue(most <= 0.2f, "$most of the rows in one frame")
    }

    @Test
    fun `the chapters beside the page are there before they are due, even at 60 Hz`() = runTest {
        val pane = SidePaneBuild()
        backgroundScope.launch(clock) { build.run { millis.floatValue } }
        val job = backgroundScope.launch(clock) { pane.run { build.has(DetailsPart.Description) } }
        runCurrent()
        var frames = 0
        while (job.isActive) frame(++frames * 1000f / 60f)
        assertFalse(sidePaneIsArriving(millis.floatValue), "after ${millis.floatValue} ms")
    }

    @Test
    fun `a page whose clock is gone is completed`() = runTest {
        // rememberDetailsBuild passes the end of the opening when there is no reveal any more.
        backgroundScope.launch(clock) { build.run { GlassDetailsMotion.OpenMillis.toFloat() } }
        runCurrent()
        repeat(DetailsPart.Description.ordinal + 20) { frame() }
        assertEquals(DetailsPart.entries.toList(), parts())
    }
}
