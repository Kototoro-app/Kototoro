package org.skepsun.kototoro.scrobbling.common.ui.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.config.TrackerTitleKind.READ
import org.skepsun.kototoro.scrobbling.common.ui.config.TrackerTitleKind.WATCH

class BulkTrackerTitleMatcherTest {

    private fun pairs(
        favourites: List<LibraryMatchTitle<Int>>,
        tracker: List<LibraryMatchTitle<Int>>,
    ) = matchTrackerTitles(favourites, tracker).map { (left, right) -> left.key to right.key }

    @Test
    fun matchesOnlyUniqueNormalizedTitlesOfTheSameKind() {
        val favourites = listOf(
            LibraryMatchTitle(1, " Ｆｕｌｌｍｅｔａｌ　 １２ ", READ),
            LibraryMatchTitle(2, "Fullmetal 12", WATCH),
            LibraryMatchTitle(3, "One Piece 2", READ),
        )
        val tracker = listOf(
            LibraryMatchTitle(4, "fullmetal 12", READ),
            LibraryMatchTitle(5, "Fullmetal 12", WATCH),
            LibraryMatchTitle(6, "One Piece", READ),
        )
        assertEquals(listOf(1 to 4, 2 to 5), pairs(favourites, tracker))
    }

    @Test
    fun skipsAmbiguousOrBlankTitlesOnEitherSide() {
        val favourites = listOf(
            LibraryMatchTitle(1, "Duplicate Local", READ),
            LibraryMatchTitle(2, "duplicate local", READ),
            LibraryMatchTitle(3, "Duplicate Remote", WATCH),
            LibraryMatchTitle(4, "", WATCH),
        )
        val tracker = listOf(
            LibraryMatchTitle(5, "Duplicate Local", READ),
            LibraryMatchTitle(6, "Duplicate Remote", WATCH),
            LibraryMatchTitle(7, " DUPLICATE REMOTE ", WATCH),
            LibraryMatchTitle(8, "　", WATCH),
        )
        assertTrue(pairs(favourites, tracker).isEmpty())
    }

    @Test
    fun matchesThroughAliasesAndPunctuation() {
        // A Chinese source title with its romaji alias, against AniList's romaji title; and a
        // Bangumi Chinese name against a cached alias on the remote side.
        val favourites = listOf(
            LibraryMatchTitle(1, listOf("辉夜大小姐想让我告白", "Kaguya-sama wa Kokurasetai"), READ),
            LibraryMatchTitle(2, listOf("葬送的芙莉莲"), READ),
        )
        val tracker = listOf(
            LibraryMatchTitle(10, listOf("Kaguya-sama: wa Kokurasetai"), READ),
            LibraryMatchTitle(11, listOf("Sousou no Frieren", "葬送的芙莉莲"), READ),
        )
        assertEquals(listOf(1 to 10, 2 to 11), pairs(favourites, tracker))
    }

    @Test
    fun aliasesThatPointAtTwoEntriesOrAreSharedByTwoWorksAreSkipped() {
        val favourites = listOf(
            // Its title and alias name two different entries.
            LibraryMatchTitle(1, listOf("Alpha", "Beta"), READ),
            // Two works claim the same entry through different names.
            LibraryMatchTitle(2, listOf("Gamma"), READ),
            LibraryMatchTitle(3, listOf("Gamma Alias"), READ),
        )
        val tracker = listOf(
            LibraryMatchTitle(10, "Alpha", READ),
            LibraryMatchTitle(11, "Beta", READ),
            LibraryMatchTitle(12, listOf("Gamma", "Gamma Alias"), READ),
        )
        assertTrue(pairs(favourites, tracker).isEmpty())
    }

    @Test
    fun mapsSyncedMediaTypesPerService() {
        assertEquals(READ, trackerKind(ScrobblerService.ANILIST, "MANGA"))
        assertEquals(WATCH, trackerKind(ScrobblerService.ANILIST, "ANIME"))
        assertEquals(READ, trackerKind(ScrobblerService.MAL, "manga"))
        assertEquals(WATCH, trackerKind(ScrobblerService.SHIKIMORI, "Anime"))
        assertEquals(READ, trackerKind(ScrobblerService.BANGUMI, "1"))
        assertEquals(WATCH, trackerKind(ScrobblerService.BANGUMI, "2"))
        // MangaUpdates' library sync stores no type.
        assertEquals(READ, trackerKind(ScrobblerService.MANGAUPDATES, ""))
        assertEquals(WATCH, trackerKind(ScrobblerService.TMDB, "tv"))
        assertNull(trackerKind(ScrobblerService.ANILIST, ""))
        assertNull(trackerKind(ScrobblerService.BANGUMI, "3"))
    }
}
