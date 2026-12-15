package org.skepsun.kototoro.video.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PortraitEpisodeModeTest {
    @Test
    fun inlineEpisodesAreAvailableOnlyInUnlockedPortraitPhonePlayback() {
        for (flags in 0..31) {
            val portrait = flags and 1 != 0
            val tv = flags and 2 != 0
            val pip = flags and 4 != 0
            val locked = flags and 8 != 0
            val hasEpisodes = flags and 16 != 0
            assertEquals(flags == 17, canShowPortraitEpisodes(portrait, tv, pip, locked, hasEpisodes), "flags=$flags")
        }
    }
}
