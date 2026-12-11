package org.skepsun.kototoro.video.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoPipPolicyTest {
    @Test
    fun `automatic entry requires opt in and active playback in a supported fullscreen player`() {
        assertTrue(shouldAutoEnterVideoPip(true, true, true, false, false))
        assertFalse(shouldAutoEnterVideoPip(false, true, true, false, false))
        assertFalse(shouldAutoEnterVideoPip(true, false, true, false, false))
        assertFalse(shouldAutoEnterVideoPip(true, true, false, false, false))
        assertFalse(shouldAutoEnterVideoPip(true, true, true, true, false))
        assertFalse(shouldAutoEnterVideoPip(true, true, true, false, true))
    }

    @Test
    fun `play pause action follows playback state and ignores stale commands`() {
        val paused = VideoPipActionState(playing = false, canControlPlayback = true, episodeIndex = 0, episodeCount = 2)
        assertEquals(listOf(VideoPipCommand.PREVIOUS, VideoPipCommand.PLAY, VideoPipCommand.NEXT), paused.commands())
        assertTrue(paused.isEnabled(VideoPipCommand.PLAY))
        assertFalse(paused.isEnabled(VideoPipCommand.PAUSE))
        val playing = paused.copy(playing = true)
        assertEquals(VideoPipCommand.PAUSE, playing.commands()[1])
        assertTrue(playing.isEnabled(VideoPipCommand.PAUSE))
        assertFalse(playing.isEnabled(VideoPipCommand.PLAY))
        assertFalse(paused.copy(canControlPlayback = false).isEnabled(VideoPipCommand.PLAY))
    }

    @Test
    fun `episode actions are disabled at boundaries and for an unknown episode`() {
        val first = VideoPipActionState(playing = true, canControlPlayback = true, episodeIndex = 0, episodeCount = 3)
        assertFalse(first.isEnabled(VideoPipCommand.PREVIOUS))
        assertTrue(first.isEnabled(VideoPipCommand.NEXT))
        val last = first.copy(episodeIndex = 2)
        assertTrue(last.isEnabled(VideoPipCommand.PREVIOUS))
        assertFalse(last.isEnabled(VideoPipCommand.NEXT))
        val unknown = first.copy(episodeIndex = -1)
        assertFalse(unknown.isEnabled(VideoPipCommand.PREVIOUS))
        assertFalse(unknown.isEnabled(VideoPipCommand.NEXT))
    }

    @Test
    fun `subtitle geometry shrinks in PiP without changing fullscreen preferences`() {
        assertEquals(VideoPipSubtitleGeometry(12f, 10, 8), videoPipSubtitleGeometry(20f, 40, inPip = true))
        assertEquals(VideoPipSubtitleGeometry(24f, 16, 8), videoPipSubtitleGeometry(60f, 96, inPip = true))
        assertEquals(VideoPipSubtitleGeometry(60f, 96, 32), videoPipSubtitleGeometry(60f, 96, inPip = false))
    }
}
