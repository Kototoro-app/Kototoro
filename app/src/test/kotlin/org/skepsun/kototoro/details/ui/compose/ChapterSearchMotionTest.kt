package org.skepsun.kototoro.details.ui.compose

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.glass.isLiquidJoined
import kotlin.math.abs

class ChapterSearchMotionTest {
    private val docks = ChapterSearchSize.entries.flatMap { size -> listOf(300f, 395f, 640f).map { it to size } }
    private val pill = ChapterSearchSize.Pill
    private val tick = 1f / 120f

    private fun ChapterSearchFrame.closeJoined() =
        isLiquidJoined(barStart - closeStart, size.height / 2f, closeStretch)

    private fun ChapterSearchFrame.optionsJoined() =
        isLiquidJoined(width - barEnd, size.height / 2f, optionsStretch)

    private fun changes(states: List<Boolean>) = states.zipWithNext().count { (a, b) -> a != b }

    /** Every frame until the bar rests, starting with the one on screen. */
    private fun ChapterSearchBody.play(open: Boolean): List<ChapterSearchFrame> {
        val frames = mutableListOf(frame)
        while (!advance(tick, open)) {
            frames += frame
            assertTrue(frames.size < 240, "The bar must come to rest")
        }
        return frames + frame
    }

    private fun opening(width: Float, size: ChapterSearchSize) = ChapterSearchBody(open = false, width, size).play(open = true)

    private fun closing(width: Float, size: ChapterSearchSize) = ChapterSearchBody(open = true, width, size).play(open = false)

    @Test
    fun `the motion ends at the open bar and at the tools pill`() {
        for ((width, size) in docks) {
            val open = opening(width, size).last()
            assertEquals(openSearchFrame(width, size), open)
            assertFalse(open.closeJoined() || open.optionsJoined())
            assertEquals(SearchDockGap, open.barStart - size.height, .01f)
            assertEquals(1f, open.closeAlpha)
            val closed = closing(width, size).last()
            assertEquals(closedSearchFrame(width, size), closed)
            assertEquals(width - size.toolsWidth, closed.barStart, .01f)
            assertEquals(width, closed.barEnd, .01f)
        }
    }

    @Test
    fun `each strand snaps once on the way out and joins once on the way back`() {
        for ((width, size) in docks) {
            for (frames in listOf(opening(width, size), closing(width, size))) {
                assertEquals(1, changes(frames.map { it.optionsJoined() }))
                assertEquals(1, changes(frames.map { it.closeJoined() }))
            }
        }
    }

    @Test
    fun `the bar hits the start edge and bounces off only once`() {
        for ((width, size) in docks) {
            val starts = opening(width, size).map { it.barStart }
            val hit = starts.indexOf(starts.min())
            // A frame rarely falls on the hit itself.
            assertTrue(starts[hit] < 3.5f)
            assertTrue(starts.take(hit + 1).zipWithNext().all { (a, b) -> b <= a })
            assertTrue(starts.drop(hit).zipWithNext().all { (a, b) -> b >= a - .01f })
        }
    }

    @Test
    fun `the bar comes off the options button before it extends`() {
        for ((width, size) in docks) {
            val frames = opening(width, size)
            val torn = frames.indexOfFirst { !it.optionsJoined() }
            assertTrue(torn * tick > .1f)
            assertTrue(frames[torn].barStart > width - size.toolsWidth - 45f)
            assertTrue(width - frames[torn].barEnd > size.height + 6f)
        }
    }

    @Test
    fun `closing moves the whole bar at once and never holds it up`() {
        for ((width, size) in docks) {
            val frames = closing(width, size)
            val apart = frames.takeWhile { it.detached }
            assertTrue(apart.drop(1).take(20).zipWithNext().all { (a, b) -> b.barStart - a.barStart > .5f } && apart[1].barStart >= apart[0].barStart)
            // The close button closes in on the bar all the way until it has joined it.
            assertTrue(apart.zipWithNext().all { (a, b) -> b.barStart - b.closeStart < a.barStart - a.closeStart })
            // One movement: it speeds up and slows down once.
            val speeds = frames.zipWithNext { a, b -> b.barStart - a.barStart }
            val top = speeds.indexOf(speeds.max())
            assertTrue(speeds.take(top + 1).zipWithNext().all { (a, b) -> b >= a - .1f })
            assertTrue(speeds.drop(top).zipWithNext().all { (a, b) -> b <= a + .1f })
            assertTrue(frames.maxOf { it.barStart } < width - size.toolsWidth + 6f)
        }
    }

    @Test
    fun `both ways have about the same top speed`() {
        for ((width, size) in docks) {
            val (out, back) = listOf(opening(width, size), closing(width, size)).map { frames ->
                frames.zipWithNext { a, b -> abs(b.closeStart - a.closeStart) }.max()
            }
            assertTrue(out / back in .9f..1.2f)
        }
    }

    @Test
    fun `nothing jumps and the bar never gets narrower than a button`() {
        for ((width, size) in docks) {
            for (frames in listOf(opening(width, size), closing(width, size))) {
                frames.forEach { assertTrue(it.barEnd - it.barStart >= size.height - .01f) }
                frames.zipWithNext().forEach { (a, b) ->
                    assertTrue(abs(a.barStart - b.barStart) < width / 8f)
                    assertTrue(abs(a.closeStart - b.closeStart) < width / 8f)
                    assertTrue(abs(a.barEnd - b.barEnd) < 6f)
                }
            }
        }
    }

    @Test
    fun `neither way drags on`() {
        for ((width, size) in docks) {
            for ((frames, limit) in listOf(opening(width, size) to .65f, closing(width, size) to .7f)) {
                val end = frames.last()
                val moving = frames.indexOfLast { abs(it.barStart - end.barStart) > 1f || abs(it.barEnd - end.barEnd) > 1f }
                assertTrue(moving * tick < limit, "$width dp took ${moving * tick} s")
            }
        }
        assertEquals(1f, searchMotionSpeed(1f))
        assertEquals(.5f, searchMotionSpeed(2f))
        // Faster system settings must leave the liquid visible.
        assertTrue(searchMotionSpeed(.5f) in 1f..1.5f)
    }

    @Test
    fun `the tabs keep their distance from the bar and are gone when it hits the edge`() {
        val tabs = 140f
        val width = 395f
        val size = pill
        for (frame in opening(width, size) + closing(width, size)) {
            assertTrue(tabs + frame.push(tabs) <= frame.closeStart - SearchDockGap + .01f)
        }
        // They start to give way before the bar is there.
        val early = opening(width, size).first { it.closeStart < tabs + SearchDockGap + 20f }
        assertTrue(early.push(tabs) < -3f)
        assertEquals(0f, closedSearchFrame(width, size).push(tabs), 0f)
        assertEquals(-tabs - SearchDockGap, openSearchFrame(width, size).push(tabs), 0f)
    }

    @Test
    fun `turning around at any moment carries on from the bar on screen`() {
        val width = 395f
        val size = pill
        for (open in listOf(true, false)) {
            val count = if (open) opening(width, size).size else closing(width, size).size
            for (turn in 1 until count) {
                val body = ChapterSearchBody(!open, width, size)
                repeat(turn) { body.advance(tick, open) }
                val shown = body.frame
                body.advance(.0001f, !open)
                assertEquals(shown.barStart, body.frame.barStart, .5f)
                assertEquals(shown.closeStart, body.frame.closeStart, .5f)
                assertEquals(shown.barEnd, body.frame.barEnd, .5f)
                assertEquals(if (open) closedSearchFrame(width, size) else openSearchFrame(width, size), body.play(!open).last())
            }
        }
    }

    @Test
    fun `the keyboard is asked for once the close button has come off`() = runBlocking {
        val motion = ChapterSearchMotion(open = false, width = 395f, pill)
        val clock = BroadcastFrameClock()
        val job = launch(clock) { motion.moveTo(open = true, width = 395f, pill, animate = true, scale = 1f) }
        var time = 8_333_333L
        var asked = 0
        while (job.isActive) {
            yield()
            clock.sendFrame(time)
            yield()
            time += 8_333_333L
            if (motion.isFocusPending) {
                if (asked++ == 0) assertFalse(motion.frame.closeJoined())
                motion.onFocused()
            }
        }
        assertEquals(1, asked)
        assertTrue(motion.isActive && motion.isCovering)
    }

    @Test
    fun `the first frame after the tap already shows the bar on its way`() = runBlocking {
        for (open in listOf(true, false)) {
            val motion = ChapterSearchMotion(!open, width = 395f, pill)
            val clock = BroadcastFrameClock()
            val job = launch(clock) { motion.moveTo(open, width = 395f, pill, animate = true, scale = 1f) }
            val before = motion.frame
            yield()
            clock.sendFrame(1_000_000_000L)
            yield()
            assertTrue(abs(motion.frame.closeStart - before.closeStart) > 1f)
            assertTrue(abs(motion.frame.closeStart - before.closeStart) < 8f)
            job.cancel()
        }
    }

    @Test
    fun `without animation the bar opens at once and still asks for the keyboard`() = runBlocking {
        val motion = ChapterSearchMotion(open = false, width = 395f, pill)
        motion.moveTo(open = true, width = 395f, pill, animate = false, scale = 0f)
        assertEquals(openSearchFrame(395f, pill), motion.frame)
        assertTrue(motion.isActive && motion.isFocusPending)
        motion.onFocused()
        motion.moveTo(open = true, width = 640f, pill, animate = false, scale = 0f)
        assertEquals(640f, motion.frame.width)
        assertFalse(motion.isFocusPending)
        motion.moveTo(open = false, width = 640f, pill, animate = false, scale = 0f)
        assertFalse(motion.isActive)
        // Unfolding changes the size of the bar as well.
        motion.moveTo(open = true, width = 640f, ChapterSearchSize.Bare, animate = false, scale = 0f)
        assertEquals(openSearchFrame(640f, ChapterSearchSize.Bare), motion.frame)
        assertFalse(ChapterSearchMotion(open = true, width = 395f, pill).isFocusPending)
    }

    @Test
    fun `an open bar is back at once after a selection and leaves the keyboard alone`() = runBlocking {
        val motion = ChapterSearchMotion(open = true, width = 395f, pill)
        motion.moveTo(open = true, width = 395f, pill, animate = true, scale = 1f, isShown = false)
        assertFalse(motion.isActive)
        // Without a frame clock this would fail if the bar moved.
        motion.moveTo(open = true, width = 395f, pill, animate = true, scale = 1f, isShown = true)
        assertTrue(motion.isActive)
        assertEquals(openSearchFrame(395f, pill), motion.frame)
        assertFalse(motion.isFocusPending)
        // A search that was closed in the meantime does not come back.
        motion.moveTo(open = true, width = 395f, pill, animate = true, scale = 1f, isShown = false)
        motion.moveTo(open = false, width = 395f, pill, animate = true, scale = 1f, isShown = false)
        motion.moveTo(open = false, width = 395f, pill, animate = true, scale = 1f, isShown = true)
        assertFalse(motion.isActive)
    }

    @Test
    fun `narrow docks still settle cleanly when opening closing and reversing`() = runBlocking {
        val narrowWidths = listOf(0f, 52f, 84f, 92f, 100f, 120f, 141f, 142f, 150f, 160f, 171f, 172f)
        for (size in ChapterSearchSize.entries) {
            for (width in narrowWidths) {
                val openBody = ChapterSearchBody(open = false, width, size)
                var openTicks = 0
                while (!openBody.advance(tick, open = true)) {
                    assertTrue(++openTicks < 360, "Opening $size at $width dp did not settle")
                }
                assertEquals(openSearchFrame(width, size), openBody.frame)
                assertTrue(openBody.frame.barEnd >= openBody.frame.barStart)
                assertEquals(0f, openBody.frame.closeStretch)
                assertEquals(0f, openBody.frame.optionsStretch)
                assertEquals(1f, openBody.frame.fieldAlpha)

                val closeBody = ChapterSearchBody(open = true, width, size)
                var closeTicks = 0
                while (!closeBody.advance(tick, open = false)) {
                    assertTrue(++closeTicks < 480, "Closing $size at $width dp did not settle")
                }
                assertEquals(closedSearchFrame(width, size), closeBody.frame)
                assertEquals(0f, closeBody.frame.fieldAlpha)

                // Reversing partway through opening must also settle without hanging.
                val reverseBody = ChapterSearchBody(open = false, width, size)
                repeat(12) { reverseBody.advance(tick, open = true) }
                var reverseTicks = 0
                while (!reverseBody.advance(tick, open = false)) {
                    assertTrue(++reverseTicks < 480, "Reversing $size at $width dp did not settle")
                }
                assertEquals(closedSearchFrame(width, size), reverseBody.frame)
            }
        }

        // Verify moveTo terminates on narrow docks where full openInset cannot fit.
        for ((width, size) in listOf(150f to pill, 120f to ChapterSearchSize.Bare)) {
            val motion = ChapterSearchMotion(open = false, width = width, size)
            val clock = BroadcastFrameClock()
            val job = launch(clock) { motion.moveTo(open = true, width = width, size, animate = true, scale = 1f) }
            var time = 8_333_333L
            var frames = 0
            while (job.isActive) {
                yield()
                clock.sendFrame(time)
                yield()
                time += 8_333_333L
                assertTrue(++frames < 360, "moveTo $size at $width dp did not terminate")
            }
            assertTrue(motion.isActive)
            assertEquals(openSearchFrame(width, size), motion.frame)
        }
    }
}
