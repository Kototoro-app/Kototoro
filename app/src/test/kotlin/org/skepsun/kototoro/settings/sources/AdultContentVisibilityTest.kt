package org.skepsun.kototoro.settings.sources

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.BOOKMARKS
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.FAVOURITES
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.FEED
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.HISTORY
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.SOURCES_AND_BROWSE
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.SUGGESTIONS
import org.skepsun.kototoro.settings.compose.AdultContentFilterTarget.UPDATES

class AdultContentVisibilityTest {

    private val hidden = HashSet<AdultContentFilterTarget>()
    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isNsfwContentDisabled } answers { SOURCES_AND_BROWSE in hidden }
        every { isNsfwContentDisabled = any() } answers { hide(SOURCES_AND_BROWSE, firstArg()) }
        every { isHistoryExcludeNsfw } answers { HISTORY in hidden }
        every { isHistoryExcludeNsfw = any() } answers { hide(HISTORY, firstArg()) }
        every { isFavouritesExcludeNsfw } answers { FAVOURITES in hidden }
        every { isFavouritesExcludeNsfw = any() } answers { hide(FAVOURITES, firstArg()) }
        every { isFeedExcludeNsfw } answers { FEED in hidden }
        every { isFeedExcludeNsfw = any() } answers { hide(FEED, firstArg()) }
        every { isTrackerNsfwDisabled } answers { UPDATES in hidden }
        every { isTrackerNsfwDisabled = any() } answers { hide(UPDATES, firstArg()) }
        every { isSuggestionsExcludeNsfw } answers { SUGGESTIONS in hidden }
        every { isSuggestionsExcludeNsfw = any() } answers { hide(SUGGESTIONS, firstArg()) }
        every { isBookmarksExcludeNsfw } answers { BOOKMARKS in hidden }
        every { isBookmarksExcludeNsfw = any() } answers { hide(BOOKMARKS, firstArg()) }
    }

    private fun hide(target: AdultContentFilterTarget, isHidden: Boolean) {
        if (isHidden) hidden += target else hidden -= target
    }

    @Test
    fun `an untouched app shows adult content and any other combination is custom`() {
        assertEquals(AdultContentVisibility.SHOWN, AdultContentVisibility.of(emptySet()))
        assertEquals(AdultContentVisibility.HIDDEN, AdultContentVisibility.of(AdultContentFilterTarget.entries.toSet()))
        assertEquals(
            AdultContentVisibility.BROWSE_ONLY,
            AdultContentVisibility.of(setOf(HISTORY, FAVOURITES, FEED, UPDATES, SUGGESTIONS, BOOKMARKS)),
        )
        AdultContentFilterTarget.entries.forEach {
            assertEquals(AdultContentVisibility.CUSTOM, AdultContentVisibility.of(setOf(it)), it.name)
            assertEquals(
                if (it == SOURCES_AND_BROWSE) AdultContentVisibility.BROWSE_ONLY else AdultContentVisibility.CUSTOM,
                AdultContentVisibility.of(AdultContentFilterTarget.entries.toSet() - it),
                it.name,
            )
        }
    }

    @Test
    fun `an answer writes every switch and reads back as itself`() {
        for (from in AdultContentVisibility.entries) for (to in AdultContentVisibility.entries) {
            settings.hideAdultContentFrom(from.hiddenFrom ?: setOf(HISTORY, FEED))
            settings.hideAdultContentFrom(to.hiddenFrom ?: continue)
            assertEquals(to.hiddenFrom, hidden)
            assertEquals(to, AdultContentVisibility.of(AdultContentFilterTarget.entries.filterTo(HashSet()) {
                settings.isAdultContentHiddenFrom(it)
            }))
        }
    }

    @Test
    fun `switches that stay are not written and suggestions are rebuilt only when they change`() {
        assertFalse(settings.hideAdultContentFrom(setOf(HISTORY)))
        verify(exactly = 1) { settings.isHistoryExcludeNsfw = any() }
        verify(exactly = 0) { settings.isNsfwContentDisabled = any() }
        assertTrue(settings.hideAdultContentFrom(setOf(HISTORY, SUGGESTIONS)))
        assertTrue(settings.hideAdultContentFrom(setOf(HISTORY, SUGGESTIONS, SOURCES_AND_BROWSE)))
        assertFalse(settings.hideAdultContentFrom(setOf(SUGGESTIONS, SOURCES_AND_BROWSE)))
        verify(exactly = 2) { settings.isHistoryExcludeNsfw = any() }
    }
}
