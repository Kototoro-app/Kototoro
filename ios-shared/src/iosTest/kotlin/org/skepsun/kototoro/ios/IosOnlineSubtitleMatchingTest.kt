package org.skepsun.kototoro.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IosOnlineSubtitleMatchingTest {
    @Test fun decodesMovieAndTvTrackingIds() {
        assertEquals("12345", IosOnlineSubtitles.tmdbIdForBinding("24690", "movie"))
        assertEquals("12345", IosOnlineSubtitles.tmdbIdForBinding("24691", "tv"))
    }

    @Test fun rejectsUnknownMismatchedOrMalformedIds() {
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("24690", "tv"))
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("24691", "movie"))
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("24691", "other"))
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("1", "tv"))
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("-3", "tv"))
        assertNull(IosOnlineSubtitles.tmdbIdForBinding("invalid", "movie"))
    }
}
