package org.skepsun.kototoro.download.ui.worker

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoDownloadSubtitleSelectionTest {

    @Test
    fun `legacy jobs keep all external subtitles and none keeps no subtitles`() {
        assertTrue(VideoDownloadSubtitleSelection.includes(null, null, ""))
        assertFalse(VideoDownloadSubtitleSelection.includes(VideoDownloadSubtitleSelection.NONE, "en", "English"))
    }

    @Test
    fun `language choice survives refreshed title and URL without selecting another language`() {
        val english = VideoDownloadSubtitleSelection.key(" en_US ", "English")
        assertEquals("language:en-us", english)
        assertTrue(VideoDownloadSubtitleSelection.includes(english, "EN-us", "English SDH"))
        assertFalse(VideoDownloadSubtitleSelection.includes(english, "ar", "Arabic"))
    }

    @Test
    fun `label-only extensions work and stale selections never fall back to all`() {
        val english = VideoDownloadSubtitleSelection.key(null, "English")
        assertTrue(VideoDownloadSubtitleSelection.includes(english, "und", " english "))
        assertFalse(VideoDownloadSubtitleSelection.includes(english, null, "Arabic"))
        assertFalse(VideoDownloadSubtitleSelection.includes("unexpected-value", null, "English"))
    }
}
