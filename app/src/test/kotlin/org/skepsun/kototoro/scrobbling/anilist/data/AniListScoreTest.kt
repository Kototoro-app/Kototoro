package org.skepsun.kototoro.scrobbling.anilist.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AniListScoreTest {

    @Test
    fun hundredPointScoresDoNotBecomePerfectRatings() {
        assertEquals(0.08f, normalizeAniListScore100(8.0))
        assertEquals(0.65f, normalizeAniListScore100(65.0))
        assertEquals(0.85f, normalizeAniListScore100(85.0))
    }

    @Test
    fun zeroAndPerfectScoresKeepTheirMeaning() {
        assertEquals(0f, normalizeAniListScore100(0.0))
        assertEquals(1f, normalizeAniListScore100(100.0))
    }
}
