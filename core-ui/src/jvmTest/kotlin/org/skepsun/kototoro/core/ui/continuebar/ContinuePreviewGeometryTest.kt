package org.skepsun.kototoro.core.ui.continuebar

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContinuePreviewGeometryTest {

    private val insets = ContinuePreviewInsets(left = 10f, top = 40f, right = 10f, bottom = 30f)
    private val bar = ContinuePreviewRect(left = 20f, top = 700f, width = 360f, height = 58f)
    private val roundButton = ContinuePreviewRect(left = 324f, top = 760f, width = 56f, height = 56f)

    private fun target(
        anchor: ContinuePreviewRect,
        containerWidth: Float = 400f,
        contentHeight: Float = 600f,
    ) = resolveContinuePreviewTarget(
        containerWidth = containerWidth,
        containerHeight = 860f,
        insets = insets,
        maxPanelWidth = 440f,
        contentHeight = contentHeight,
        anchorCenterX = anchor.centerX,
    )

    @Test
    fun `panel starts exactly on the button it grows from`() {
        listOf(bar, roundButton).forEach { anchor ->
            assertRect(anchor, resolveContinuePreviewRect(anchor, target(anchor), progress = 0f))
        }
    }

    @Test
    fun `panel ends docked to the bottom inside the insets`() {
        val opened = resolveContinuePreviewRect(roundButton, target(roundButton), progress = 1f)

        assertRect(ContinuePreviewRect(left = 10f, top = 230f, width = 380f, height = 600f), opened)
    }

    @Test
    fun `content taller than the screen is capped below the top inset`() {
        val opened = target(bar, contentHeight = 5_000f)

        assertEquals(40f, opened.top, TOLERANCE)
        assertEquals(790f, opened.height, TOLERANCE)
    }

    @Test
    fun `wide window keeps a card on the button's side without crossing the inset`() {
        val right = target(ContinuePreviewRect(1_130f, 760f, 56f, 56f), containerWidth = 1_200f)
        val left = target(ContinuePreviewRect(14f, 760f, 56f, 56f), containerWidth = 1_200f)
        val middle = target(ContinuePreviewRect(572f, 760f, 56f, 56f), containerWidth = 1_200f)

        assertEquals(440f, right.width, TOLERANCE)
        assertEquals(1_190f, right.left + right.width, TOLERANCE)
        assertEquals(10f, left.left, TOLERANCE)
        assertEquals(600f, middle.centerX, TOLERANCE)
    }

    @Test
    fun `overshoot only lifts the top edge`() {
        val target = target(bar)
        val overshot = resolveContinuePreviewRect(bar, target, progress = 1.04f)

        assertEquals(target.left, overshot.left, TOLERANCE)
        assertEquals(target.width, overshot.width, TOLERANCE)
        assertEquals(target.bottom, overshot.bottom, TOLERANCE)
        assertTrue(overshot.top < target.top)
    }

    @Test
    fun `a pull moves the opened panel and is gone once the button is reached`() {
        val target = target(bar)

        assertEquals(target.top + 90f, resolveContinuePreviewRect(bar, target, 1f, dragOffset = 90f).top, TOLERANCE)
        assertRect(bar, resolveContinuePreviewRect(bar, target, 0f, dragOffset = 90f))
    }

    @Test
    fun `corners go from the capsule to the card`() {
        fun radius(height: Float) = resolveContinuePreviewCornerRadius(
            height = height,
            anchorHeight = 58f,
            targetHeight = 600f,
            targetRadius = 36f,
        )

        assertEquals(29f, radius(58f), TOLERANCE)
        assertEquals(36f, radius(600f), TOLERANCE)
        assertEquals(36f, radius(640f), TOLERANCE)
        assertEquals(10f, radius(20f), TOLERANCE)
    }

    @Test
    fun `poster starts centred on the bar's thumbnail and covers it`() {
        val source = coverSource(bar, collapseProgress = 0f)

        assertEquals(13f + 14f, source.centerX, TOLERANCE)
        assertEquals(29f, source.top + source.height / 2f, TOLERANCE)
        assertTrue(source.width >= 28f - TOLERANCE)
        assertTrue(source.height >= 40f - TOLERANCE)
        assertEquals(0.7f, source.width / source.height, TOLERANCE)
    }

    @Test
    fun `poster starts on the mirrored side in right-to-left layouts`() {
        assertEquals(360f - 27f, coverSource(bar, collapseProgress = 0f, isRtl = true).centerX, TOLERANCE)
    }

    @Test
    fun `poster fills the round button`() {
        val source = coverSource(roundButton, collapseProgress = 1f)

        assertEquals(28f, source.centerX, TOLERANCE)
        assertEquals(56f, source.width, TOLERANCE)
        assertEquals(80f, source.height, TOLERANCE)
    }

    @Test
    fun `button content leaves before panel content arrives`() {
        assertEquals(1f, resolveContinuePreviewBarAlpha(0f), TOLERANCE)
        assertEquals(0f, resolveContinuePreviewBodyAlpha(0f), TOLERANCE)
        assertEquals(0f, resolveContinuePreviewBarAlpha(1f), TOLERANCE)
        assertEquals(1f, resolveContinuePreviewBodyAlpha(1f), TOLERANCE)
        for (step in 0..100) {
            val progress = step / 100f
            assertTrue(resolveContinuePreviewBarAlpha(progress) * resolveContinuePreviewBodyAlpha(progress) == 0f)
        }
    }

    @Test
    fun `a pull closes by distance or by a downward flick`() {
        fun dismiss(offset: Float, velocity: Float) =
            shouldDismissContinuePreview(offset, velocity, dismissDistance = 120f, dismissVelocity = 700f)

        assertTrue(dismiss(offset = 130f, velocity = 0f))
        assertTrue(dismiss(offset = 20f, velocity = 900f))
        assertFalse(dismiss(offset = 60f, velocity = 100f))
        assertFalse(dismiss(offset = 200f, velocity = -900f))
        assertFalse(dismiss(offset = 0f, velocity = 900f))
    }

    private fun coverSource(anchor: ContinuePreviewRect, collapseProgress: Float, isRtl: Boolean = false) =
        resolveContinuePreviewCoverSource(
            anchorWidth = anchor.width,
            anchorHeight = anchor.height,
            collapseProgress = collapseProgress,
            thumbnailWidth = 28f,
            thumbnailHeight = 40f,
            thumbnailStartPadding = 13f,
            posterAspectRatio = 0.7f,
            isRtl = isRtl,
        )

    private fun assertRect(expected: ContinuePreviewRect, actual: ContinuePreviewRect) {
        assertEquals(expected.left, actual.left, TOLERANCE)
        assertEquals(expected.top, actual.top, TOLERANCE)
        assertEquals(expected.width, actual.width, TOLERANCE)
        assertEquals(expected.height, actual.height, TOLERANCE)
    }

    @Test
    fun `cover takes about a third of the card and leaves room for the buttons in a short window`() {
        assertEquals(105f, resolveContinuePreviewPosterWidth(328f, 780f), 0.5f)
        assertEquals(128f, resolveContinuePreviewPosterWidth(440f, 780f), TOLERANCE)
        // A phone held sideways: the cover's height stays below half of what is there.
        val sideways = resolveContinuePreviewPosterWidth(440f, 283f)
        assertEquals(283f * 0.45f, sideways / ContinuePreviewMetrics.PosterAspectRatio, 0.5f)
        assertEquals(56f, resolveContinuePreviewPosterWidth(328f, 60f), TOLERANCE)
    }

    @Test
    fun `a cover that is scrolled partly out of the card does not count as whole`() {
        val cover = ContinuePreviewRect(left = 28f, top = 100f, width = 128f, height = 177f)
        assertTrue(isContinuePreviewCoverWhole(cover, visible = cover))
        assertTrue(isContinuePreviewCoverWhole(cover, visible = cover.copy(top = 100.5f, height = 176.5f)))
        assertFalse(isContinuePreviewCoverWhole(cover, visible = cover.copy(top = 140f, height = 137f)))
        assertFalse(isContinuePreviewCoverWhole(cover, visible = ContinuePreviewRect(0f, 0f, 0f, 0f)))
    }

    @Test
    fun `leaving card dissolves softly at both ends`() {
        assertEquals(1f, resolveContinuePreviewDepartingAlpha(0f), TOLERANCE)
        assertEquals(1f, resolveContinuePreviewDepartingAlpha(0.05f), TOLERANCE)
        assertEquals(0.5f, resolveContinuePreviewDepartingAlpha(0.5f), TOLERANCE)
        assertEquals(0f, resolveContinuePreviewDepartingAlpha(0.95f), TOLERANCE)
        assertEquals(0f, resolveContinuePreviewDepartingAlpha(1f), TOLERANCE)
        (1..100).forEach { step ->
            val before = (step - 1) / 100f
            val now = step / 100f
            assertTrue(resolveContinuePreviewDepartingAlpha(now) <= resolveContinuePreviewDepartingAlpha(before))
        }
    }

    private companion object {
        const val TOLERANCE = 0.01f
    }
}
