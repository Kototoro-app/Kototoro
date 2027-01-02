package org.skepsun.kototoro.video.ui.compose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VideoPlayerControlsTest {

    @Test
    fun `markers show saved absolute positions but not unset values`() {
        assertEquals(null, videoMarkerTime(0L))
        assertEquals(null, videoMarkerTime(-1L))
        assertEquals("00:01", videoMarkerTime(1_250L))
        assertEquals("23:45", videoMarkerTime(1_425_000L))
        assertEquals("01:02:03", videoMarkerTime(3_723_000L))
    }

    @Test
    fun `formats short durations as minutes and seconds`() {
        assertEquals("2:05", formatPlaybackTime(125_000L))
    }

    @Test
    fun `formats long durations with an hour field`() {
        assertEquals("1:02:03", formatPlaybackTime(3_723_000L))
    }

    @Test
    fun `clamps negative duration to zero`() {
        assertEquals("0:00", formatPlaybackTime(-1L))
    }
}
