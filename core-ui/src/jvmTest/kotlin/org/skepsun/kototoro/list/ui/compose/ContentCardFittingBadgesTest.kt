package org.skepsun.kototoro.list.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContentCardFittingBadgesTest {
    private val keys = listOf("favorite", "pin", "score")
    private val widths = listOf(14, 14, 20)

    @Test
    fun everyBadgeIsKeptWhileTheyFitExactly() {
        assertEquals(listOf(0, 1, 2), contentCardFittingBadges(keys, widths, 48))
    }

    @Test
    fun narrowCoverDropsTheHeartFirstAndTheScoreLast() {
        assertEquals(listOf(1, 2), contentCardFittingBadges(keys, widths, 47))
        assertEquals(listOf(2), contentCardFittingBadges(keys, widths, 33))
        assertEquals(emptyList<Int>(), contentCardFittingBadges(keys, widths, 19))
    }

    @Test
    fun everyPlatedBadgeHasAPlaceInTheDropOrder() {
        val plated = ContentCardBadgeOrder.filter { it !in ContentCardBareBadges }
        assertEquals(listOf(plated.indexOf("score")), contentCardFittingBadges(plated, plated.map { 1 }, 1))
    }
}
