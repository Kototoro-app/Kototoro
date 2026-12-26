package org.skepsun.kototoro.main.ui.compose

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.Velocity
import androidx.lifecycle.Lifecycle
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewBounds
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewInsets
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewMotion
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewRect

@OptIn(ExperimentalCoroutinesApi::class)
class ContinuePreviewControllerTest {

    private class SteppingFrameClock : MonotonicFrameClock {
        private var now = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            now += 8_333_333L
            return onFrame(now)
        }
    }

    private class Fixture(scope: TestScope, reducedMotion: Boolean = false) {
        val motion = ContinuePreviewMotion(isRtl = false) {
            ContinuePreviewBounds(400f, 860f, ContinuePreviewInsets(8f, 40f, 8f, 30f), 440f, 36f, density = 1f)
        }
        var liveAnchor: ContinuePreviewAnchor? = Bar
        var closedCount = 0
        val frameScope = CoroutineScope(StandardTestDispatcher(scope.testScheduler)) + SteppingFrameClock()
        val controller = ContinuePreviewController(
            motion = motion,
            scope = frameScope,
            density = Density(1f),
            initialAnchor = Bar,
            currentAnchor = { liveAnchor },
            onClosed = { closedCount++ },
        ).also { it.reducedMotion = reducedMotion }

        fun pull(delta: Float) = controller.onPostScroll(Offset.Zero, Offset(0f, delta), NestedScrollSource.UserInput)
    }

    private fun TestScope.openedFixture(reducedMotion: Boolean = false) = Fixture(this, reducedMotion).also {
        it.frameScope.launch { it.controller.open() }
        advanceUntilIdle()
        assertEquals(1f, it.motion.progress, 1e-4f)
    }

    @Test
    fun `the still of the leaving card covers the card and its shadow but nothing outside the window`() {
        val window = Size(1000f, 2000f)
        assertEquals(
            IntRect(52, 850, 949, 1949),
            ContinuePreviewRect(100.4f, 898.5f, 800f, 1002f).stillArea(window, margin = 48f),
        )
        assertEquals(
            IntRect(0, 0, 1000, 2000),
            ContinuePreviewRect(10f, 20f, 980f, 1970f).stillArea(window, margin = 48f),
        )
        // Never empty, which a layer cannot be recorded with.
        val gone = ContinuePreviewRect(-300f, 500f, 100f, 100f).stillArea(window, margin = 48f)
        assertEquals(1, gone.width)
    }

    @Test
    fun `the still of the leaving card stays where it was taken`() = runTest {
        val card = LeavingCard()
        val before = IntRect(50, 800, 950, 1950)
        val unfolding = IntRect(50, 700, 950, 1950)
        assertEquals(before, card.place(before))
        card.freeze { null }
        // Without a picture the card itself is still drawn, wherever it is.
        assertEquals(unfolding, card.place(unfolding))
        card.place(before)
        card.freeze {
            card.place(unfolding)
            mockk<ImageBitmap>()
        }
        assertEquals(before, card.place(unfolding))
    }

    @Test
    fun `closing shrinks into the button's current place and reports once`() = runTest {
        val fixture = openedFixture()
        val moved = Bar.rect.copy(left = 60f, top = 500f)
        fixture.liveAnchor = Bar.copy(rect = moved)

        fixture.controller.close()
        fixture.controller.close()
        assertEquals(0, fixture.closedCount)
        advanceUntilIdle()

        assertEquals(moved, fixture.motion.anchor)
        assertEquals(0f, fixture.motion.progress, 1e-4f)
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `buttons that cannot be seen yet take no taps`() = runTest {
        val fixture = Fixture(this)
        assertFalse(fixture.controller.takesActions, "a second tap on the button must not reach the card")
        fixture.motion.progress = 0.4f
        assertFalse(fixture.controller.takesActions)
        fixture.motion.progress = 0.7f
        assertTrue(fixture.controller.takesActions)

        fixture.frameScope.launch { fixture.controller.open() }
        advanceUntilIdle()
        assertTrue(fixture.controller.takesActions)
        fixture.controller.close()
        assertFalse(fixture.controller.takesActions)
    }

    @Test
    fun `closing keeps the last known place when the button is gone`() = runTest {
        val fixture = openedFixture()
        fixture.liveAnchor = null

        fixture.controller.close()
        advanceUntilIdle()

        assertEquals(Bar.rect, fixture.motion.anchor)
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `rotating swaps the button the panel returns to`() = runTest {
        val fixture = openedFixture()
        assertEquals(ContinuePreviewOrigin.FLOATING_BAR, fixture.controller.origin)
        fixture.liveAnchor = RoundButton

        fixture.controller.followAnchor()
        assertEquals(ContinuePreviewOrigin.ROUND_BUTTON, fixture.controller.origin)
        assertEquals(RoundButton.rect, fixture.motion.anchor)
        assertEquals(1f, fixture.motion.anchorCollapseProgress, 1e-4f)
        assertEquals(1f, fixture.motion.progress, 1e-4f)

        fixture.liveAnchor = Bar
        fixture.controller.close()
        assertEquals(ContinuePreviewOrigin.FLOATING_BAR, fixture.controller.origin)
        assertEquals(0f, fixture.motion.anchorCollapseProgress, 1e-4f)
        advanceUntilIdle()
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `short pull springs back and a long one closes`() = runTest {
        val fixture = openedFixture()

        fixture.pull(60f)
        assertEquals(60f, fixture.motion.dragOffset, 1e-4f)
        fixture.controller.onPreFling(Velocity.Zero)
        advanceUntilIdle()
        assertEquals(0f, fixture.motion.dragOffset, 0.02f)
        assertEquals(0, fixture.closedCount)

        fixture.pull(200f)
        fixture.controller.onPreFling(Velocity.Zero)
        advanceUntilIdle()
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `pushing back up returns the pull before the content scrolls`() = runTest {
        val fixture = openedFixture()
        fixture.pull(50f)

        val consumed = fixture.controller.onPreScroll(Offset(0f, -80f), NestedScrollSource.UserInput)

        assertEquals(-50f, consumed.y, 1e-4f)
        assertEquals(0f, fixture.motion.dragOffset, 1e-4f)
    }

    @Test
    fun `a fling that reaches the top does not pull the panel`() = runTest {
        val fixture = openedFixture()

        val consumed = fixture.controller.onPostScroll(
            Offset.Zero,
            Offset(0f, 300f),
            NestedScrollSource.SideEffect,
        )

        assertEquals(Offset.Zero, consumed)
        assertEquals(0f, fixture.motion.dragOffset, 1e-4f)
    }

    @Test
    fun `a wheel never pulls the panel, and a finger after it does`() = runTest {
        val fixture = openedFixture()

        fixture.controller.noteScrollInput()
        fixture.pull(40f)
        assertEquals(0f, fixture.motion.dragOffset, 1e-4f, "nothing would ever settle this pull")

        fixture.controller.notePressedInput()
        fixture.pull(40f)
        assertEquals(40f, fixture.motion.dragOffset, 1e-4f)
    }

    @Test
    fun `a wheel can still push back what a finger pulled`() = runTest {
        val fixture = openedFixture()
        fixture.pull(50f)

        fixture.controller.noteScrollInput()
        fixture.controller.onPreScroll(Offset(0f, -50f), NestedScrollSource.UserInput)

        assertEquals(0f, fixture.motion.dragOffset, 1e-4f)
    }

    @Test
    fun `the card waits for a slow resume and goes once the reader covers it`() = runTest {
        val states = MutableStateFlow(Lifecycle.State.RESUMED)
        val job = launch { delay(10_000) }
        val isCovered = async { awaitReaderCover(job, states) }
        advanceTimeBy(9_000)
        assertTrue(isCovered.isActive)
        advanceTimeBy(1_500)
        states.value = Lifecycle.State.STARTED
        runCurrent()
        assertTrue(isCovered.isActive, "a dialog may still give the screen back")
        states.value = Lifecycle.State.CREATED
        assertTrue(isCovered.await())
    }

    @Test
    fun `the card stays when resuming failed or opened nothing`() = runTest {
        val states = MutableStateFlow(Lifecycle.State.RESUMED)
        val failed = Job().apply { cancel() }
        assertFalse(awaitReaderCover(failed, states))
        assertEquals(0L, testScheduler.currentTime, "Continue works again at once")
        assertFalse(awaitReaderCover(null, states))
    }

    @Test
    fun `cancelled back swipe restores the panel`() = runTest {
        val fixture = openedFixture()

        fixture.controller.previewBack(1f)
        assertTrue(fixture.motion.progress in 0.85f..0.95f)
        fixture.controller.settle()
        advanceUntilIdle()

        assertEquals(1f, fixture.motion.progress, 1e-4f)
        assertEquals(0, fixture.closedCount)
    }

    @Test
    fun `leaving follows the page's own clock and ends with it`() = runTest {
        val fixture = openedFixture()
        val page = mutableStateOf<Float?>(null)
        var openedPages = 0

        var pagesWhenFrozen = -1
        fixture.controller.leave(
            freeze = { pagesWhenFrozen = openedPages },
            openPage = { openedPages++ },
            pageMillis = { page.value },
        )
        assertTrue(fixture.controller.isLeaving)
        assertEquals(0, openedPages, "the cover below the panel is placed before the page opens")
        runCurrent()
        assertEquals(1, openedPages)
        assertEquals(0, pagesWhenFrozen, "the panel is frozen before the page moves anything")

        page.setAndNotify(0f)
        runCurrent()
        assertEquals(0f, fixture.controller.departure, 1e-4f)
        page.setAndNotify(102.5f)
        runCurrent()
        assertEquals(0.5f, fixture.controller.departure, 1e-4f)
        assertEquals(0, fixture.closedCount)

        page.setAndNotify(205f)
        runCurrent()
        assertEquals(1f, fixture.controller.departure, 1e-4f)
        assertEquals(0, fixture.closedCount, "it is only taken apart once the page has settled")

        page.setAndNotify(450f)
        runCurrent()
        assertEquals(1, fixture.closedCount)
        assertEquals(1f, fixture.motion.progress, 1e-4f)
    }

    @Test
    fun `going back while the panel still dissolves does not bring it back`() = runTest {
        val fixture = openedFixture()
        val page = mutableStateOf<Float?>(null)
        fixture.controller.leave(openPage = { }, pageMillis = { page.value })
        runCurrent()
        page.setAndNotify(120f)
        runCurrent()

        page.setAndNotify(null)
        runCurrent()

        assertEquals(1f, fixture.controller.departure, 1e-4f)
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `a page without a clock gets a fade of the panel's own`() = runTest {
        val fixture = openedFixture()
        var openedPages = 0

        fixture.controller.leave(openPage = { openedPages++ })
        assertEquals(0f, fixture.controller.departure, 1e-4f)
        advanceUntilIdle()

        assertEquals(1, openedPages)
        assertEquals(1f, fixture.controller.departure, 1e-4f)
        assertEquals(1, fixture.closedCount)
    }

    @Test
    fun `cover returns to where the button shows it`() {
        val density = Density(1f)

        val (thumbnail, radius) = Bar.coverPlace(density, isRtl = false)
        assertEquals(Rect(33f, 709f, 61f, 749f), thumbnail)
        assertEquals(6f, radius.value, 1e-4f)
        assertEquals(Rect(339f, 709f, 367f, 749f), Bar.coverPlace(density, isRtl = true).first)

        val (round, roundRadius) = RoundButton.coverPlace(density, isRtl = false)
        assertEquals(Rect(340f, 80f, 380f, 120f), round)
        assertEquals(20f, roundRadius.value, 1e-4f)
    }

    @Test
    fun `reduced motion opens closes and leaves without frames in between`() = runTest {
        val closing = openedFixture(reducedMotion = true)
        closing.controller.close()
        assertEquals(1, closing.closedCount)

        val leaving = openedFixture(reducedMotion = true)
        var openedPages = 0
        leaving.controller.leave(openPage = { openedPages++ })
        assertFalse(leaving.controller.isLeaving)
        assertEquals(1, openedPages)
        assertEquals(1, leaving.closedCount)
    }

    private fun MutableState<Float?>.setAndNotify(millis: Float?) {
        value = millis
        Snapshot.sendApplyNotifications()
    }

    private companion object {
        val Bar = ContinuePreviewAnchor(
            origin = ContinuePreviewOrigin.FLOATING_BAR,
            rect = ContinuePreviewRect(left = 20f, top = 700f, width = 360f, height = 58f),
            collapseProgress = 0f,
        )
        val RoundButton = ContinuePreviewAnchor(
            origin = ContinuePreviewOrigin.ROUND_BUTTON,
            rect = ContinuePreviewRect(left = 340f, top = 80f, width = 40f, height = 40f),
            collapseProgress = 1f,
        )
    }
}
