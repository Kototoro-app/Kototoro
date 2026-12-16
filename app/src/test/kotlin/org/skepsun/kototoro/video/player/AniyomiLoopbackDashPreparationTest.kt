package org.skepsun.kototoro.video.player

import androidx.media3.common.Player
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AniyomiLoopbackDashPreparationTest {
    @Test
    fun noTracksOnlyFailsOncePreparationIsTerminal() {
        val attempt = AniyomiLoopbackDashPreparation("current")
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_READY, false, false))
        attempt.markQualifyingManifest()
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_BUFFERING, false, false))
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_IDLE, false, false))
        assertTrue(attempt.hasNoPlayableTracks("current", "current", Player.STATE_READY, false, false))
        assertTrue(attempt.hasNoPlayableTracks("current", "current", Player.STATE_ENDED, false, false))
    }

    @Test
    fun aSingleAudioOrVideoTrackIsPlayable() {
        val attempt = AniyomiLoopbackDashPreparation("current")
        attempt.markQualifyingManifest()
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_READY, true, false))
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_READY, false, true))
        assertFalse(attempt.hasNoPlayableTracks("current", "current", Player.STATE_READY, true, true))
    }

    @Test
    fun stalePreparationCannotFailNewPlayback() {
        val old = AniyomiLoopbackDashPreparation("old")
        val current = AniyomiLoopbackDashPreparation("new")
        old.markQualifyingManifest()
        assertFalse(old.hasNoPlayableTracks("new", "old", Player.STATE_READY, false, false))
        assertFalse(old.hasNoPlayableTracks("old", "new", Player.STATE_READY, false, false))
        assertFalse(old.hasNoPlayableTracks("new", "new", Player.STATE_READY, false, false))
        assertFalse(current.hasNoPlayableTracks("new", "new", Player.STATE_READY, false, false))
    }
}
