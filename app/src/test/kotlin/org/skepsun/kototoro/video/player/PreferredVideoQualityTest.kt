package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.animesource.model.Video
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PreferredVideoQualityTest {
    private fun video(title: String, resolution: Int? = null, preferred: Boolean = false) =
        Video(videoUrl = "https://example.org/$title", videoTitle = title, resolution = resolution, preferred = preferred)

    private val videos = listOf(video("A - 1080p", preferred = true), video("A - 720p"), video("A - 360p"))

    @Test
    fun picksTheBestStreamWithinTheLimit() {
        assertEquals(1, videos.indexOfPreferredQuality(720))
        assertEquals(2, videos.indexOfPreferredQuality(480))
    }

    @Test
    fun picksTheSmallestWhenAllExceedTheLimit() {
        assertEquals(1, listOf(video("1080p"), video("720p", 720)).indexOfPreferredQuality(360))
    }

    @Test
    fun keepsTheDefaultDubWhenItFitsAndLeavesItOtherwise() {
        val dubs = listOf(
            video("Sub 1080p", preferred = true), video("Sub 360p"), video("Dub 480p"),
        )
        assertEquals(1, dubs.indexOfPreferredQuality(480))
        assertEquals(2, listOf(dubs[0], dubs[0], dubs[2]).indexOfPreferredQuality(480))
    }

    @Test
    fun keepsTheCallersDefaultWithoutPreferenceOrKnownQualities() {
        assertNull(videos.indexOfPreferredQuality(0))
        assertNull(listOf(video("Mirror 1"), video("Mirror 2")).indexOfPreferredQuality(480))
    }

    @Test
    fun onlyFittingOrUnlabelledAdaptiveStreamsStartEarly() {
        assertEquals(true, video("480p").fitsStreamingQuality(480, adaptive = false))
        assertEquals(false, video("1080p").fitsStreamingQuality(480, adaptive = true))
        assertEquals(true, video("Mirror").fitsStreamingQuality(480, adaptive = true))
        assertEquals(false, video("Mirror").fitsStreamingQuality(480, adaptive = false))
    }

    @Test
    fun aHandPickedHigherStreamLiftsTheLimit() {
        assertEquals(480, streamingHeightLimit(480, null))
        assertEquals(480, streamingHeightLimit(480, RememberedVideoStream("A", 360)))
        assertEquals(0, streamingHeightLimit(480, RememberedVideoStream("A", 1080)))
        assertEquals(0, streamingHeightLimit(0, null))
    }
}
