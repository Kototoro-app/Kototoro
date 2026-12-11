package org.skepsun.kototoro.scrobbling.common.ui.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.scrobbling.common.ui.config.TrackerTitleKind.ANIME
import org.skepsun.kototoro.scrobbling.common.ui.config.TrackerTitleKind.MANGA

class BulkTrackerTitleMatcherTest {

    @Test
    fun matchesOnlyUniqueNormalizedTitlesOfTheSameKind() {
        val favourites = listOf(
            LibraryMatchTitle(1, " Ｆｕｌｌｍｅｔａｌ　 １２ ", MANGA),
            LibraryMatchTitle(2, "Fullmetal 12", ANIME),
            LibraryMatchTitle(3, "One Piece 2", MANGA),
        )
        val tracker = listOf(
            LibraryMatchTitle(4, "fullmetal\u00a012", MANGA),
            LibraryMatchTitle(5, "Fullmetal 12", ANIME),
            LibraryMatchTitle(6, "One Piece", MANGA),
        )
        assertEquals(
            listOf(1 to 4, 2 to 5),
            matchTrackerTitles(favourites, tracker).map { (left, right) -> left.key to right.key },
        )
    }

    @Test
    fun skipsAmbiguousOrBlankTitlesOnEitherSide() {
        val favourites = listOf(
            LibraryMatchTitle(1, "Duplicate Local", MANGA),
            LibraryMatchTitle(2, "duplicate local", MANGA),
            LibraryMatchTitle(3, "Duplicate Remote", ANIME),
            LibraryMatchTitle(4, "", ANIME),
        )
        val tracker = listOf(
            LibraryMatchTitle(5, "Duplicate Local", MANGA),
            LibraryMatchTitle(6, "Duplicate Remote", ANIME),
            LibraryMatchTitle(7, " DUPLICATE REMOTE ", ANIME),
            LibraryMatchTitle(8, "　", ANIME),
        )
        assertTrue(matchTrackerTitles(favourites, tracker).isEmpty())
    }
}
