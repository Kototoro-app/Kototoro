package org.skepsun.kototoro.video.domain

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.download.ui.dialog.representativeDownloadEpisodes
import org.skepsun.kototoro.video.player.PlaybackMediaKind

class BatchVideoQualityTest {
    @Test
    fun `a strict cap uses the master resolution not bandwidth or the label on the container`() = runBlocking {
        val hls = candidate("https://host.test/redirect", 1080, PlaybackMediaKind.HLS)
        val chosen = selectBatchDownloadCandidate(listOf(hls), BatchVideoQuality.UP_TO_720, "") {
            VideoDownloadManifest("https://cdn.test/real/master.m3u8", master)
        }
        assertEquals("https://cdn.test/real/720.m3u8", chosen?.url)
        assertEquals(720, chosen?.resolution)
    }

    @Test
    fun `unknown and above limit cannot silently fall back even with a global preference`() = runBlocking {
        val candidates = listOf(
            candidate("https://host.test/big.mp4", 1080),
            candidate("https://host.test/unknown.mp4", null),
            candidate("https://host.test/opaque.m3u8", 360, PlaybackMediaKind.HLS),
        )
        assertNull(selectBatchDownloadCandidate(candidates, BatchVideoQuality.UP_TO_720, "1080") { null })
        assertEquals(
            1080,
            selectBatchDownloadCandidate(candidates, BatchVideoQuality.DEFAULT, "1080") {
                error("Default must not inspect a manifest")
            }?.resolution,
        )
    }

    @Test
    fun `best and capped policy can select a different stream for each episode`() = runBlocking {
        val first = listOf(candidate("https://host.test/first-480.mp4", 480), candidate("https://host.test/first-1080.mp4", 1080))
        val second = listOf(candidate("https://host.test/second-360.mp4", 360), candidate("https://host.test/second-720.mp4", 720))
        assertEquals(480, selectBatchDownloadCandidate(first, BatchVideoQuality.UP_TO_720, "") { null }?.resolution)
        assertEquals(720, selectBatchDownloadCandidate(second, BatchVideoQuality.UP_TO_720, "") { null }?.resolution)
        assertEquals(1080, selectBatchDownloadCandidate(first, BatchVideoQuality.BEST, "") { null }?.resolution)
    }

    @Test
    fun `batch probes are bounded and tokens do not take over ordinary exact choices`() {
        assertEquals(listOf(1, 6, 10), representativeDownloadEpisodes((1..10).toList()))
        assertEquals(listOf(1, 2), representativeDownloadEpisodes(listOf(1, 2)))
        assertNull(BatchVideoQuality.fromToken("720p · Server"))
        assertNull(BatchVideoQuality.fromToken(null))
        BatchVideoQuality.entries.forEach { assertEquals(it, BatchVideoQuality.fromToken(it.token)) }
    }

    private fun candidate(url: String, height: Int?, kind: PlaybackMediaKind = PlaybackMediaKind.PROGRESSIVE) =
        VideoCandidate(url, height?.let { "${it}p" }.orEmpty(), height, null, mediaKind = kind)

    private val master = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=1920x1080
        1080.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=12000000
        unknown.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1700000,RESOLUTION=1280x720
        720.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2100000,RESOLUTION=852x480
        480.m3u8
    """.trimIndent()
}
