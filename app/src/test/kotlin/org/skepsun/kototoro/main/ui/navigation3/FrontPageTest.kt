package org.skepsun.kototoro.main.ui.navigation3

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion

class FrontPageTest {
    private val front = FrontPage()

    @Test
    fun `details leave from in front of the page they were opened from`() {
        front.set(DetailsNavKey(1), openedFrom = FavoritesNavKey)
        assertTrue(front.isDetailsFrom(FavoritesNavKey))
        assertFalse(front.isDetailsFrom(ExploreNavKey))
    }

    @Test
    fun `a change of tab or the way back from a source list has nothing in front`() {
        assertFalse(front.isDetailsFrom(FavoritesNavKey))
        front.set(ExploreNavKey, openedFrom = null)
        assertFalse(front.isDetailsFrom(FavoritesNavKey))
        front.set(ContentListNavKey("source"), openedFrom = ExploreNavKey)
        assertFalse(front.isDetailsFrom(ExploreNavKey))
    }

    @Test
    fun `details cover the page behind them for as long as they take to leave`() {
        fun glass(reduced: Boolean = false, speed: Int = 100) = GlassDetailsMotion.create(
            InterfaceStyle.IOS, ListToDetailsTransition.HERO_EXPAND, reduced, speedPercent = speed,
        )
        fun cover(
            style: ListToDetailsTransition = ListToDetailsTransition.HERO_EXPAND,
            motion: GlassDetailsMotion? = null,
            isPureEdition: Boolean = false,
        ) = detailsCoverMillis(style, motion, isPureEdition)
        assertEquals(280, cover(motion = glass()))
        assertEquals(140, cover(motion = glass(speed = 200)))
        assertEquals(0, cover(motion = glass(reduced = true)))
        assertEquals(320, cover())
        assertEquals(0, cover(ListToDetailsTransition.LEGACY_SLIDE))
        assertEquals(0, cover(motion = glass(), isPureEdition = true))
        assertEquals(0, cover(isPureEdition = true))
    }
}
