package org.skepsun.kototoro.main.ui.compose

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContinueBarCollapseControllerTest {

    private class SteppingFrameClock(
        private val frameStepNanos: Long = 16_666_667L,
    ) : MonotonicFrameClock {
        private var currentNanos = 0L
        val observedFrames = mutableListOf<Float>()
        var onFrame: (() -> Float)? = null

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            currentNanos += frameStepNanos
            val result = onFrame(currentNanos)
            this.onFrame?.invoke()?.let(observedFrames::add)
            return result
        }
    }

    @Test
    fun `small scrolls do not scrub or trigger collapse or expand`() = runTest {
        val controller = newController(reducedMotion = true)

        controller.onScrollDelta(-40f)
        assertEquals(0f, controller.progress, 1e-4f)
        assertFalse(controller.isCollapsedTarget)

        controller.onScrollEnded(velocityY = 0f)
        controller.onScrollDelta(-40f)
        assertEquals(0f, controller.progress, 1e-4f)
        assertFalse(controller.isCollapsedTarget)

        controller.onScrollDelta(-40f)
        assertEquals(1f, controller.progress, 1e-4f)
        assertTrue(controller.isCollapsedTarget)

        controller.onScrollDelta(-300f)
        controller.onScrollDelta(65f)
        assertEquals(1f, controller.progress, 1e-4f)
        assertTrue(controller.isCollapsedTarget)

        controller.onScrollDelta(50f)
        assertEquals(0f, controller.progress, 1e-4f)
        assertFalse(controller.isCollapsedTarget)
    }

    @Test
    fun `collapse and expand use bouncy underdamped springs that overshoot and settle cleanly`() = runTest {
        val clock = SteppingFrameClock()
        val animScope = CoroutineScope(StandardTestDispatcher(testScheduler)) + clock
        val controller = newController(reducedMotion = false, scopeOverride = animScope)
        clock.onFrame = { controller.progress }

        controller.onScrollDelta(-80f)
        advanceUntilIdle()

        assertEquals(1f, controller.progress, 1e-4f)
        assertTrue(
            clock.observedFrames.any { it > 1.015f },
            "Expected collapse spring to overshoot past 1.0f for tactile bounce, max=${clock.observedFrames.maxOrNull()}",
        )

        clock.observedFrames.clear()
        controller.onScrollDelta(-200f)
        controller.onScrollDelta(120f)
        advanceUntilIdle()

        assertEquals(0f, controller.progress, 1e-4f)
        assertTrue(
            clock.observedFrames.any { it < -0.02f },
            "Expected expand spring to overshoot below 0.0f for tactile bounce, min=${clock.observedFrames.minOrNull()}",
        )
    }

    @Test
    fun `enabling reducedMotion mid-spring stops active animation and snaps to target`() = runTest {
        val clock = SteppingFrameClock()
        val animScope = CoroutineScope(StandardTestDispatcher(testScheduler)) + clock
        val controller = newController(reducedMotion = false, scopeOverride = animScope)

        controller.onScrollDelta(-80f)
        // Flip reducedMotion on before the spring finishes.
        controller.reducedMotion = true
        assertEquals(1f, controller.progress, 1e-4f)
        assertTrue(controller.isCollapsedTarget)

        runCurrent()
        advanceUntilIdle()
        assertEquals(1f, controller.progress, 1e-4f)
    }

    @Test
    fun `restored tab expand leaves scroll depth unknown until top is confirmed`() = runTest {
        val controller = newController(reducedMotion = true)

        controller.animateToExpanded(confirmAtTop = false)
        controller.onScrollDelta(-75f)
        assertTrue(controller.isCollapsedTarget)

        // 60px up on a restored tab must stay collapsed (depth unknown, 60 < 108).
        controller.onScrollDelta(60f)
        assertTrue(controller.isCollapsedTarget)

        // Reaching top overscroll confirms top and expands cleanly.
        controller.onTopOverscroll(25f)
        assertFalse(controller.isCollapsedTarget)
    }

    @Test
    fun `top overscroll and decisive flings trigger transitions while reduced motion snaps without overshoot`() = runTest {
        val controller = newController(reducedMotion = true)

        controller.onScrollDelta(-30f)
        controller.onScrollEnded(velocityY = -1000f)
        assertEquals(1f, controller.progress, 1e-4f)
        assertTrue(controller.isCollapsedTarget)

        controller.onTopOverscroll(10f)
        assertEquals(1f, controller.progress, 1e-4f)
        controller.onTopOverscroll(15f)
        assertEquals(0f, controller.progress, 1e-4f)
        assertFalse(controller.isCollapsedTarget)
    }

    @Test
    fun `snapToExpanded resets active state immediately`() = runTest {
        val clock = SteppingFrameClock()
        val animScope = CoroutineScope(StandardTestDispatcher(testScheduler)) + clock
        val controller = newController(reducedMotion = false, scopeOverride = animScope)

        controller.onScrollDelta(-80f)
        advanceUntilIdle()
        assertEquals(1f, controller.progress, 1e-4f)

        controller.snapToExpanded()
        assertEquals(0f, controller.progress, 1e-4f)
        assertFalse(controller.isCollapsedTarget)
    }

    private fun TestScope.newController(
        reducedMotion: Boolean,
        scopeOverride: CoroutineScope? = null,
    ): ContinueBarCollapseController = ContinueBarCollapseController(
        scope = scopeOverride ?: TestScope(StandardTestDispatcher(testScheduler)),
        collapseThresholdPx = 72f,
        expandThresholdPx = 108f,
        topExpandZonePx = 18f,
        minUpwardScrollNearTopPx = 24f,
        topOverscrollExpandThresholdPx = 22f,
        collapseFlingVelocityPxPerSec = 950f,
        expandFlingVelocityPxPerSec = 1150f,
        collapseFlingMinDistancePx = 24f,
        expandFlingMinDistancePx = 32f,
        reducedMotion = reducedMotion,
    )
}
