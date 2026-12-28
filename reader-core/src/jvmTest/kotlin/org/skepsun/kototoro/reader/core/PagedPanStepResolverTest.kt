package org.skepsun.kototoro.reader.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PagedPanStepResolverTest {

    @Test
    fun `fit-to-height wide spread in RTL pans right-to-left then turns page`() {
        // 2912px wide page on 1812px viewport -> panRangeX = -550..550; RTL starts at -550 (right edge).
        val panX = -550f..550f
        val panY = 0f..0f

        // Next from right edge (-550) jumps straight to left edge (+550) in one step.
        val stepForward = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = -550f,
            currentOffsetY = 0f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1812f,
            viewportHeight = 2176f,
        )
        assertNotNull(stepForward)
        assertEquals(550f, stepForward!!.offsetX, 0.01f)
        assertEquals(0f, stepForward.offsetY, 0.01f)

        // Next again from left edge (+550) returns null -> turn to next page.
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
                currentOffsetX = 550f,
                currentOffsetY = 0f,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = 1812f,
                viewportHeight = 2176f,
            ),
        )

        // Prev from left edge (+550) returns to right edge (-550).
        val stepBack = PagedPanStepResolver.resolveNextPanStep(
            delta = -1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 550f,
            currentOffsetY = 0f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1812f,
            viewportHeight = 2176f,
        )
        assertNotNull(stepBack)
        assertEquals(-550f, stepBack!!.offsetX, 0.01f)

        // Prev again from right edge (-550) returns null -> turn to previous page.
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = -1,
                readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
                currentOffsetX = -550f,
                currentOffsetY = 0f,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = 1812f,
                viewportHeight = 2176f,
            ),
        )
    }

    @Test
    fun `fit-to-height wide spread in LTR pans left-to-right then turns page`() {
        val panX = -500f..500f
        val panY = 0f..0f

        // LTR starts at +500 (left edge); forward goes to -500 (right edge).
        val stepForward = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.LEFT_TO_RIGHT,
            currentOffsetX = 500f,
            currentOffsetY = 0f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1200f,
            viewportHeight = 1600f,
        )
        assertEquals(PagedPanStepTarget(-500f, 0f), stepForward)

        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.LEFT_TO_RIGHT,
                currentOffsetX = -500f,
                currentOffsetY = 0f,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = 1200f,
                viewportHeight = 1600f,
            ),
        )
    }

    @Test
    fun `fit-to-width tall page steps down vertically across multiple viewports without skipping content`() {
        // 4000px tall page on 1000px viewport -> panRangeY = -1500..1500 (3000px total travel).
        val panX = 0f..0f
        val panY = -1500f..1500f

        // Start at top (+1500). First step moves down by 90% of viewport (900px) -> +600.
        val s1 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 0f,
            currentOffsetY = 1500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1000f,
        )
        assertEquals(PagedPanStepTarget(0f, 600f), s1)

        // Second step -> -300.
        val s2 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 0f,
            currentOffsetY = 600f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1000f,
        )
        assertEquals(PagedPanStepTarget(0f, -300f), s2)

        // Third step: remaining is 1200px > 1050px snap threshold -> -1200.
        val s3 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 0f,
            currentOffsetY = -300f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1000f,
        )
        assertEquals(PagedPanStepTarget(0f, -1200f), s3)

        // Fourth step: remaining 300px <= snap threshold -> snaps cleanly to -1500 (bottom edge).
        val s4 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 0f,
            currentOffsetY = -1200f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1000f,
        )
        assertEquals(PagedPanStepTarget(0f, -1500f), s4)

        // Fifth step at bottom edge -> null (turn page).
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
                currentOffsetX = 0f,
                currentOffsetY = -1500f,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = 1000f,
                viewportHeight = 1000f,
            ),
        )
    }

    @Test
    fun `fitting page returns null immediately so page turns without delay`() {
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
                currentOffsetX = 0f,
                currentOffsetY = 0f,
                panRangeX = 0f..0f,
                panRangeY = 0f..0f,
                viewportWidth = 1080f,
                viewportHeight = 2400f,
            ),
        )
    }

    @Test
    fun `vertical primary 2D overflow sweeps columns top-to-bottom then shifts horizontally`() {
        val panX = -400f..400f
        val panY = -500f..500f

        // Start top-left (+400, +500). Forward steps down to (+400, -500).
        val s1 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.TOP_TO_BOTTOM,
            currentOffsetX = 400f,
            currentOffsetY = 500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(400f, -500f), s1)

        // Next forward shifts right (offsetX -> -400) and resets Y to top (+500).
        val s2 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.TOP_TO_BOTTOM,
            currentOffsetX = 400f,
            currentOffsetY = -500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(-400f, 500f), s2)

        // Next forward steps down second column to (-400, -500).
        val s3 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.TOP_TO_BOTTOM,
            currentOffsetX = -400f,
            currentOffsetY = 500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(-400f, -500f), s3)

        // At final corner -> returns null (turn page).
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.TOP_TO_BOTTOM,
                currentOffsetX = -400f,
                currentOffsetY = -500f,
                panRangeX = panX,
                panRangeY = panY,
                viewportWidth = 1000f,
                viewportHeight = 1200f,
            ),
        )

        // Backward from (-400, +500) returns to previous column at bottom (+400, -500).
        val back = PagedPanStepResolver.resolveNextPanStep(
            delta = -1,
            readingDirection = SceneReadingDirection.TOP_TO_BOTTOM,
            currentOffsetX = -400f,
            currentOffsetY = 500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(400f, -500f), back)
    }

    @Test
    fun `RTL 2D overflow sweeps right-to-left then advances vertically resetting to right edge`() {
        val panX = -400f..400f
        val panY = -500f..500f

        // Start top-right (-400, +500). Forward steps left to (+400, +500).
        val s1 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = -400f,
            currentOffsetY = 500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(400f, 500f), s1)

        // Next forward moves down to bottom row and resets X to RTL start (-400).
        val s2 = PagedPanStepResolver.resolveNextPanStep(
            delta = 1,
            readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
            currentOffsetX = 400f,
            currentOffsetY = 500f,
            panRangeX = panX,
            panRangeY = panY,
            viewportWidth = 1000f,
            viewportHeight = 1200f,
        )
        assertEquals(PagedPanStepTarget(-400f, -500f), s2)
    }

    @Test
    fun `non-finite offsets or ranges safely return null`() {
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.RIGHT_TO_LEFT,
                currentOffsetX = Float.NaN,
                currentOffsetY = 0f,
                panRangeX = -500f..500f,
                panRangeY = 0f..0f,
                viewportWidth = 1000f,
                viewportHeight = 1600f,
            ),
        )
        assertNull(
            PagedPanStepResolver.resolveNextPanStep(
                delta = 1,
                readingDirection = SceneReadingDirection.LEFT_TO_RIGHT,
                currentOffsetX = 0f,
                currentOffsetY = 0f,
                panRangeX = Float.NEGATIVE_INFINITY..500f,
                panRangeY = 0f..0f,
                viewportWidth = 1000f,
                viewportHeight = 1600f,
            ),
        )
    }
}
