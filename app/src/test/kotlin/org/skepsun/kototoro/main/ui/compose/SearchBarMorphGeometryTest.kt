package org.skepsun.kototoro.main.ui.compose

import androidx.compose.ui.geometry.Rect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchBarMorphGeometryTest {

    @Test
    fun `fromRootBounds converts anchor relative to root origin`() {
        val rect = SearchBarMorphRect.fromRootBounds(
            anchorInRoot = Rect(left = 120f, top = 84f, right = 252f, bottom = 216f),
            rootBounds = Rect(left = 20f, top = 10f, right = 1080f, bottom = 2400f),
        )
        assertEquals(SearchBarMorphRect(left = 100f, top = 74f, width = 132f, height = 132f), rect)
    }

    @Test
    fun `fromRootBounds returns null for null or empty bounds`() {
        assertNull(SearchBarMorphRect.fromRootBounds(null, Rect(0f, 0f, 100f, 100f)))
        assertNull(SearchBarMorphRect.fromRootBounds(Rect.Zero, Rect(0f, 0f, 100f, 100f)))
    }

    @Test
    fun `interpolateSearchBarRect preserves exact height and vertical position across morph`() {
        val anchor = SearchBarMorphRect(left = 48f, top = 110f, width = 132f, height = 132f)
        val target = SearchBarMorphRect(left = 48f, top = 110f, width = 820f, height = 132f)

        val start = interpolateSearchBarRect(anchor, target, 0f)
        val mid = interpolateSearchBarRect(anchor, target, 0.5f)
        val end = interpolateSearchBarRect(anchor, target, 1f)

        assertEquals(anchor, start)
        assertEquals(target, end)
        assertEquals(48f, mid.left, 0.01f)
        assertEquals(110f, mid.top, 0.01f)
        assertEquals(476f, mid.width, 0.01f)
        assertEquals(132f, mid.height, 0.01f)
    }

    @Test
    fun `interpolateSearchBarRect expands bidirectionally from middle pill`() {
        val anchor = SearchBarMorphRect(left = 260f, top = 110f, width = 440f, height = 132f)
        val target = SearchBarMorphRect(left = 48f, top = 110f, width = 820f, height = 132f)

        val mid = interpolateSearchBarRect(anchor, target, 0.5f)
        assertEquals(154f, mid.left, 0.01f)
        assertEquals(630f, mid.width, 0.01f)
        assertEquals(132f, mid.height, 0.01f)
    }

    @Test
    fun `interpolateSearchBarRect falls back to target when anchor is missing`() {
        val target = SearchBarMorphRect(left = 48f, top = 110f, width = 820f, height = 132f)
        assertEquals(target, interpolateSearchBarRect(null, target, 0f))
        assertEquals(target, interpolateSearchBarRect(null, target, 0.5f))
    }

    @Test
    fun `top chrome fades completely by halfway through morph`() {
        assertEquals(1f, computeTopChromeSearchFade(0f), 0.001f)
        assertTrue(computeTopChromeSearchFade(0.25f) in 0.3f..0.6f)
        assertEquals(0f, computeTopChromeSearchFade(0.5f), 0.001f)
        assertEquals(0f, computeTopChromeSearchFade(1f), 0.001f)
    }

    @Test
    fun `field text fades in smoothly for compact circle and stays visible for wide pill`() {
        assertEquals(0f, computeMorphingFieldTextAlpha(0f, startsCompactCircle = true), 0.001f)
        assertEquals(1f, computeMorphingFieldTextAlpha(1f, startsCompactCircle = true), 0.001f)
        assertEquals(1f, computeMorphingFieldTextAlpha(0f, startsCompactCircle = false), 0.001f)
    }

    @Test
    fun `close button blooms in scale and alpha cleanly`() {
        assertEquals(0f, computeCloseButtonAlpha(0f), 0.001f)
        assertEquals(1f, computeCloseButtonAlpha(1f), 0.001f)
        assertTrue(computeCloseButtonScale(0f) < computeCloseButtonScale(0.5f))
        assertEquals(1f, computeCloseButtonScale(1f), 0.001f)
    }

    @Test
    fun `interpolateSearchBarRect preserves subtle spring overshoot without flat-topping`() {
        val anchor = SearchBarMorphRect(left = 200f, top = 110f, width = 300f, height = 132f)
        val target = SearchBarMorphRect(left = 48f, top = 110f, width = 820f, height = 132f)

        val overshoot = interpolateSearchBarRect(anchor, target, 1.04f)
        assertTrue(overshoot.width > target.width)
        assertTrue(overshoot.left < target.left)
        assertEquals(132f, overshoot.height, 0.01f)
    }

    @Test
    fun `resting and active placeholders cross-fade cleanly to prevent dismiss flash`() {
        // Wide pill: frame 0 shows resting placeholder ("Search...") and hides active placeholder.
        assertEquals(1f, computeRestingPlaceholderAlpha(0f, startsCompactCircle = false), 0.001f)
        assertEquals(0f, computeActivePlaceholderAlpha(0f, startsCompactCircle = false), 0.001f)
        // Settled: resting placeholder hidden, active placeholder ("Search AniList") fully visible.
        assertEquals(0f, computeRestingPlaceholderAlpha(1f, startsCompactCircle = false), 0.001f)
        assertEquals(1f, computeActivePlaceholderAlpha(1f, startsCompactCircle = false), 0.001f)
        // Compact circle: resting placeholder never shows.
        assertEquals(0f, computeRestingPlaceholderAlpha(0f, startsCompactCircle = true), 0.001f)
        assertEquals(0f, computeActivePlaceholderAlpha(0f, startsCompactCircle = true), 0.001f)
        assertEquals(1f, computeActivePlaceholderAlpha(1f, startsCompactCircle = true), 0.001f)
    }
}
