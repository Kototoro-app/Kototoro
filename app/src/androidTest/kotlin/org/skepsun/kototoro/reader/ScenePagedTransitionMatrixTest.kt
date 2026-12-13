package org.skepsun.kototoro.reader

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.prefs.ReaderAnimation

/**
 * Improvement plan 2026-09 §5.1, row "翻页样式": SLIDE / COVER / CURL must each land the turn for
 * forward and backward input, must not turn when the drag is released back at its origin, and must
 * still settle on a legal page when a new input interrupts the running animation.
 *
 * The style comes from the persisted preference through the same path the app uses:
 * `DEFAULT`/`NONE` -> SLIDE, `ADVANCED` -> COVER, `SIMULATION` -> CURL.
 *
 * Assertions read the reader's own reported page, because the plan makes that state the source of
 * truth. What accessibility is told is asserted separately: [announcedPageFollowsTheReaderState]
 * currently fails and is kept as the reproduction of a known defect.
 */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class ScenePagedTransitionMatrixTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun slideForwardTurnLandsOnTheNextPage() = verifyForwardTurn(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun coverForwardTurnLandsOnTheNextPage() = verifyForwardTurn(ReaderAnimation.ADVANCED, "COVER")

    @Test
    fun slideBackwardTurnLandsOnThePreviousPage() = verifyBackwardTurn(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun coverBackwardTurnLandsOnThePreviousPage() = verifyBackwardTurn(ReaderAnimation.ADVANCED, "COVER")

    @Test
    fun curlBackwardTurnLandsOnThePreviousPage() = verifyBackwardTurn(ReaderAnimation.SIMULATION, "CURL")

    @Test
    fun slideCancelledDragKeepsTheSettledPage() = verifyCancelledDrag(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun coverCancelledDragKeepsTheSettledPage() = verifyCancelledDrag(ReaderAnimation.ADVANCED, "COVER")

    @Test
    fun coverAcceptsTheSameTapTargetAgainAfterSwipingBack() {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = ReaderAnimation.ADVANCED).use { host ->
            host.launch()
            host.requestPage(1)
            host.awaitActivePage(1, "first tap")
            host.requestPage(null) // The controller acknowledges the settled page.
            host.swipeBackward()
            host.awaitActivePage(0, "swipe back")
            host.requestPage(1)
            host.awaitActivePage(1, "second tap", timeoutMs = 2_000)
        }
    }

    @Test
    fun reverseSwipeReleasesThePendingTapTarget() {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = ReaderAnimation.ADVANCED).use { host ->
            host.launch()
            host.requestPage(1, smooth = true)
            SystemClock.sleep(90)
            host.swipeBackwardDuringTurn()
            host.holdSettled(400)
            assertTrue("interrupted tap still owns navigation", !host.hasPendingRequest())
            assertEquals(0, host.activePageIndex())
            host.requestPage(1, smooth = true)
            host.awaitActivePage(1, "tap after interruption", timeoutMs = 2_000)
        }
    }

    @Test
    fun curlCancelledDragKeepsTheSettledPage() = verifyCancelledDrag(ReaderAnimation.SIMULATION, "CURL")

    @Test
    fun slideInterruptedTurnSettlesOnALegalPage() = verifyInterruptedTurn(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun coverInterruptedTurnSettlesOnALegalPage() = verifyInterruptedTurn(ReaderAnimation.ADVANCED, "COVER")

    @Test
    fun curlInterruptedTurnSettlesOnALegalPage() = verifyInterruptedTurn(ReaderAnimation.SIMULATION, "CURL")

    @Test
    fun slideDragDuringATurnCanTakeOverTheAnimation() = verifyDragInterruptsTurn(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun coverDragDuringATurnCanTakeOverTheAnimation() = verifyDragInterruptsTurn(ReaderAnimation.ADVANCED, "COVER")

    /** A tap that starts during a turn is consumed and must not be replayed after the turn lands. */
    @Test
    fun tapDuringATurnLetsTheTurnLand() = verifyTapDuringTurn(ReaderAnimation.DEFAULT, "SLIDE")

    @Test
    fun tapDuringACurlTurnLetsTheTurnLand() = verifyTapDuringTurn(ReaderAnimation.SIMULATION, "CURL")

    private fun verifyTapDuringTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.swipeForward()
            // The turn animation runs 220ms; tap while it is still on screen.
            host.tapCenter()
            host.awaitActivePageWithin(setOf(0, 1), "$style page after the tap")
            assertEquals("$style: the turn must land on the next page", 1, host.activePageIndex())
        }
    }

    /** A double tap that starts during a turn is discarded; a later double tap still works normally. */
    @Test
    fun doubleTapDuringATurnSettlesAndKeepsTurning() = verifyDoubleTapDuringTurn(ReaderAnimation.SIMULATION, "CURL")

    private fun verifyDoubleTapDuringTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.swipeForward()
            host.doubleTap()
            host.awaitActivePage(1, "$style turn after blocked double tap")
            host.holdSettled(600)
            val settled = host.activePageIndex()
            assertEquals("$style: the turn must land on the next page", 1, settled)
            // Zoom back to fit first: at 2.5x a drag pans the page instead of turning it, so the
            // follow-up turn only proves the pager is alive once the zoom is undone.
            host.doubleTap()
            host.holdSettled(600)
            host.swipeForwardCommitting()
            host.holdSettled(400)
            assertTrue(
                "$style: the reader must turn pages again after the interruption (was $settled, now ${host.activePageIndex()})",
                host.activePageIndex() >= 0 && host.activePageIndex() != settled,
            )
        }
    }

    @Test
    fun gestureStartedDuringATurnIsNotReplayedAfterItSettles() = verifyGestureDiscardedDuringTurn(
        ReaderAnimation.DEFAULT,
        "SLIDE",
    )

    private fun verifyGestureDiscardedDuringTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.swipeForward()
            // This tap starts inside the 220ms settle window. A second tap after the turn must still
            // be a single tap; if the first one leaked into lastTapPosition it would become a double
            // tap and zoom the page, causing the following swipe to pan instead of turn.
            host.tapCenter()
            host.awaitActivePage(1, "$style page after the turn")
            host.tapCenter()
            host.swipeForwardCommitting()
            host.awaitActivePage(2, "$style page after a post-turn swipe")
            assertEquals("$style: a gesture from the animation must not be replayed", 2, host.activePageIndex())
        }
    }

    /**
     * The announcement must follow the reader state on its own: no extra input, no extra frame
     * requested by the test. This was the red half of the fix pair for ESR tsk_8ea8dffe.
     */
    @Test
    fun announcedPageFollowsTheReaderState() {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = ReaderAnimation.DEFAULT).use { host ->
            host.launch()
            host.awaitActivePage(0, "initial state")
            host.swipeForward()
            host.awaitActivePage(1, "page turn")
            host.holdSettled(1_500)
            assertEquals("announced page after the turn", 2, host.announcedPageNumber())
        }
    }

    /**
     * CURL's forward turn is unreliable in this harness: the same injected swipe turned the page in
     * one run and left it untouched in two others, while SLIDE and COVER turned it every time.
     * Either CURL needs a drag shape this harness does not produce, or the style drops turns; the
     * two must be told apart before the cell can be called either way.
     */
    @Ignore("CURL forward turn is flaky in this harness: needs input-shape vs dropped-turn triage")
    @Test
    fun curlForwardTurnLandsOnTheNextPage() = verifyForwardTurn(ReaderAnimation.SIMULATION, "CURL")

    /**
     * Finding 1 disposition (ESR tsk_8ea8dffe): does one more frame, produced without changing the
     * page, make the announcement catch up? The turn is asserted to have committed first, so this
     * cannot pass by measuring a swipe that never landed.
     */
    @Test
    fun announcedPageCatchesUpAfterOneMoreFrame() {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = ReaderAnimation.DEFAULT).use { host ->
            host.launch()
            host.awaitActivePage(0, "initial state")
            host.swipeForwardCommitting()
            host.awaitActivePage(1, "page turn")
            host.holdSettled(1_500)
            host.tapCenter()
            host.holdSettled(1_000)
            assertEquals("announced page after one more frame", 2, host.announcedPageNumber())
        }
    }

    // ---------------------------------------------------------------------------------------------

    private fun verifyForwardTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.swipeForwardCommitting()
            host.awaitActivePage(1, "$style forward turn")
            assertEquals("$style forward turn", 1, host.activePageIndex())
        }
    }

    private fun verifyBackwardTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation, initialPage = 1).use { host ->
            host.launch()
            host.awaitActivePage(1, "$style initial state")
            host.swipeBackwardCommitting()
            host.awaitActivePage(0, "$style backward turn")
            assertEquals("$style backward turn", 0, host.activePageIndex())
        }
    }

    private fun verifyCancelledDrag(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation, initialPage = 1).use { host ->
            host.launch()
            host.awaitActivePage(1, "$style initial state")
            host.cancelledDrag()
            host.holdSettled(600)
            assertEquals("$style cancelled drag", 1, host.activePageIndex())
        }
    }

    private fun verifyInterruptedTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.interruptedTurn()
            host.awaitActivePageWithin(setOf(0, 1), "$style interrupted turn")
        }
    }

    private fun verifyDragInterruptsTurn(animation: ReaderAnimation, style: String) {
        hiltRule.inject()
        ScenePagedTransitionHarness(pageAnimation = animation).use { host ->
            host.launch()
            host.awaitActivePage(0, "$style initial state")
            host.startForwardTurn()
            SystemClock.sleep(90)
            // The first swipe is still settling when this opposite drag begins. It must take over
            // after touch slop and return to page 0 instead of being discarded.
            host.swipeBackwardDuringTurn()
            host.awaitActivePage(0, "$style interrupted by reverse drag")
        }
    }
}
