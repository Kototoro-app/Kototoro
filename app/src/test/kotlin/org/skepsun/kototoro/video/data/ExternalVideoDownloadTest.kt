package org.skepsun.kototoro.video.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Parcelable
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.video.domain.VideoCandidate
import org.skepsun.kototoro.video.player.PlaybackMediaKind
import java.util.IdentityHashMap

private const val HLS = "application/vnd.apple.mpegurl"
private const val ANY = "video/*"

class ExternalVideoDownloadTest {

    private fun export(url: String, headers: Map<String, String>? = null, isTorrent: Boolean = false) =
        VideoCandidate(url, "1080p", 1080, headers, isTorrent = isTorrent).toExternalDownload("Show - E1")

    @Test
    fun `only the link and the title leave the app`() {
        assertEquals(
            ExternalVideoDownload("https://cdn.test/v.mp4?expires=1&sig=ab", "Show - E1", "v.mp4", "video/mp4"),
            export(
                "https://cdn.test/v.mp4?expires=1&sig=ab",
                mapOf("Referer" to "https://site.test/", "User-Agent" to "UA"),
            ),
        )
    }

    @Test
    fun `streams that need credentials stay in the app`() {
        for (header in listOf("Cookie", "authorization", "Proxy-Authorization", "X-Auth-Token", "X-Api-Key")) {
            assertNull(export("https://cdn.test/v.mp4", mapOf(header to "x")), header)
        }
        for (query in listOf("token", "access_token", "api_key", "PASSWORD", "session_id")) {
            assertNull(export("https://cdn.test/v.mp4?a=1&$query=x"), query)
        }
        assertNull(export("https://user:pass@cdn.test/v.mp4"))
    }

    @Test
    fun `streams another app cannot reach stay in the app`() {
        assertNull(export("magnet:?xt=urn:btih:0123", isTorrent = true))
        assertNull(export("https://cdn.test/file.torrent", isTorrent = true))
        assertNull(export("http://localhost:1/video"))
        assertNull(export("http://127.0.0.1:8080/video.mp4"))
        assertNull(export("http://[::1]:8080/video.mp4"))
        assertNull(export("http://127.0.0.2:8080/video.mp4"))
        assertNull(export("http://127.255.255.254/video.mp4"))
        assertNull(export("http://[::]:8080/video.mp4"))
        assertNull(export("http://0.0.0.0:8080/video.mp4"))
        assertNull(export("file:///sdcard/video.mp4"))
        assertNull(export(""))
    }

    @Test
    fun `without a stream or a receiver nothing is started`() {
        val context = contextWith(receivers = emptyList())
        assertFalse(ExternalDownloadHelper.open(context, null))
        assertFalse(ExternalDownloadHelper.open(context, ExternalVideoDownload("https://cdn.test/v.mp4", "t")))
        verify(exactly = 0) { context.startActivity(any()) }
    }

    @Test
    fun `the original file name is kept only when it names a video`() {
        fun named(path: String) = export("https://cdn.test/$path")!!.let { it.fileName to it.mimeType }
        assertEquals("Show E01.mkv" to "video/x-matroska", named("a/Show%20E01.MKV"))
        assertEquals("第1話.webm" to "video/webm", named("%E7%AC%AC1%E8%A9%B1.webm"))
        assertEquals("Show - E1" to "video/*", named("download"))
        assertEquals("Show - E1" to "video/*", named("setup.apk"))
        // Path separators, leading dots and bidi overrides cannot survive in the name.
        assertEquals("etc.mp4", named("..%2F..%2Fetc.mp4").first)
        assertEquals("etc.mp4", named("..%5C..%5Cetc.mp4").first)
        assertEquals("a4pm.mp4", named("a%E2%80%AE4pm.mp4").first)
        assertEquals(124, named("a".repeat(400) + ".mp4").first.length)
    }

    @Test
    fun `a title used as the file name is cleaned like one`() {
        for (path in listOf("index.m3u8", "master.m3u8", "download")) {
            fun named(title: String) = VideoCandidate("https://cdn.test/$path", "1080p", 1080, null)
                .toExternalDownload(title)!!
            assertEquals("etc passwd", named("../etc/passwd").fileName)
            assertEquals("etc passwd", named("..\\etc\\passwd").fileName)
            assertEquals("Show 4pm", named("Show \u202E4pm").fileName)
            assertEquals("Show 4pm", named("Show \u202E4pm").title)
            assertEquals(120, named("a".repeat(400)).fileName.length)
            assertTrue(named("../").fileName.isNotBlank())
        }
    }

    @Test
    fun `playlists keep a telling name and get the HLS type`() {
        val hls = "application/vnd.apple.mpegurl"
        fun named(path: String, kind: PlaybackMediaKind = PlaybackMediaKind.AUTO) =
            VideoCandidate("https://cdn.test/$path", "1080p", 1080, null, mediaKind = kind)
                .toExternalDownload("Show - E1")!!.let { it.fileName to it.mimeType }
        assertEquals("Show E01.m3u8" to hls, named("a/Show%20E01.M3U8?expires=1"))
        for (generic in listOf("index.m3u8", "MASTER.m3u8", "playlist.m3u8", ".m3u8")) {
            assertEquals("Show - E1" to hls, named(generic), generic)
        }
        assertEquals("etc.m3u8" to hls, named("..%2F..%2Fetc.m3u8"))
        assertEquals("a8u3m.m3u8" to hls, named("a%E2%80%AE8u3m.m3u8"))
        assertEquals(125, named("a".repeat(400) + ".m3u8").first.length)
        assertEquals("Show - E1" to hls, named("play/v.mp4", PlaybackMediaKind.HLS))
        assertNull(export("https://cdn.test/index.m3u8?token=x"))
        assertNull(export("https://cdn.test/index.m3u8", mapOf("Cookie" to "x")))
    }

    @Test
    fun `an app that takes HLS playlists gets that type`() = withIntents { log ->
        val context = contextByType(log, HLS to listOf("dm.app"), ANY to listOf("dm.app", "player.app"))
        assertTrue(ExternalDownloadHelper.open(context, playlist, "dm.app"))
        assertEquals(listOf("dm.app $HLS"), log.started)
    }

    @Test
    fun `a preferred app that only takes videos gets the playlist as a video`() = withIntents { log ->
        val hlsElsewhere = contextByType(log, HLS to listOf("player.app"), ANY to listOf("dm.app"))
        assertTrue(ExternalDownloadHelper.open(hlsElsewhere, playlist, "dm.app"))
        val hlsNowhere = contextByType(log, HLS to emptyList(), ANY to listOf("dm.app"))
        assertTrue(ExternalDownloadHelper.open(hlsNowhere, playlist, "dm.app"))
        assertEquals(listOf("dm.app $ANY", "dm.app $ANY"), log.started)
    }

    @Test
    fun `the chooser offers a playlist to apps of both types`() = withIntents { log ->
        val both = contextByType(log, HLS to listOf("player.app"), ANY to listOf("dm.app"))
        assertTrue(ExternalDownloadHelper.open(both, playlist, "gone.app"))
        val videoOnly = contextByType(log, HLS to emptyList(), ANY to listOf("dm.app"))
        assertTrue(ExternalDownloadHelper.open(videoOnly, playlist))
        assertEquals(listOf("chooser $HLS + $ANY", "chooser $ANY"), log.started)
    }

    @Test
    fun `a playlist no app takes is left to the built-in downloader`() = withIntents { log ->
        val context = contextByType(log, HLS to emptyList(), ANY to emptyList())
        assertFalse(ExternalDownloadHelper.open(context, playlist, "dm.app"))
        assertEquals(emptyList<String?>(), log.started)
    }

    @Test
    fun `the preferred app is opened directly and the chooser replaces a missing one`() {
        mockkStatic(Intent::class)
        mockkConstructor(Intent::class)
        try {
            val chooser = mockk<Intent>()
            val direct = mockk<Intent>()
            every { Intent.createChooser(any(), any()) } returns chooser
            every { anyConstructed<Intent>().setPackage("dm.app") } returns direct
            val context = contextWith(receivers = listOf(receiver("player.app"), receiver("dm.app")))
            val download = ExternalVideoDownload("https://cdn.test/v.mp4", "t")

            assertTrue(ExternalDownloadHelper.open(context, download, "dm.app"))
            verify(exactly = 1) { context.startActivity(direct) }
            verify(exactly = 0) { context.startActivity(chooser) }

            assertTrue(ExternalDownloadHelper.open(context, download, "gone.app"))
            verify(exactly = 1) { context.startActivity(chooser) }

            every { context.startActivity(direct) } throws SecurityException()
            assertTrue(ExternalDownloadHelper.open(context, download, "dm.app"))
            verify(exactly = 2) { context.startActivity(chooser) }

            assertFalse(ExternalDownloadHelper.open(contextWith(emptyList()), download, "dm.app"))
        } finally {
            unmockkConstructor(Intent::class)
            unmockkStatic(Intent::class)
        }
    }

    @Test
    fun `installed apps are listed once, without this app or private activities`() {
        mockkConstructor(Intent::class)
        try {
            every { anyConstructed<Intent>().setDataAndType(any(), any()) } returns mockk()
            val context = contextWith(
                listOf(
                    receiver("dm.app", "Zeta"), receiver("dm.app", "Zeta 2"), receiver("player.app", "alpha"),
                    receiver("self.app"), receiver("private.app", exported = false),
                ),
            )
            assertEquals(
                listOf(ExternalDownloadApp("player.app", "alpha"), ExternalDownloadApp("dm.app", "Zeta")),
                ExternalDownloadHelper.findApps(context),
            )
        } finally {
            unmockkConstructor(Intent::class)
        }
    }

    @Test
    fun `a receiver opens the chooser and a failed start falls back`() {
        mockkStatic(Intent::class)
        try {
            val chooser = mockk<Intent>()
            every { Intent.createChooser(any(), any()) } returns chooser
            val context = contextWith(receivers = listOf(ResolveInfo()))
            val download = ExternalVideoDownload("https://cdn.test/v.mp4", "t")
            assertTrue(ExternalDownloadHelper.open(context, download))
            verify(exactly = 1) { context.startActivity(chooser) }

            every { context.startActivity(any()) } throws ActivityNotFoundException()
            assertFalse(ExternalDownloadHelper.open(context, download))
        } finally {
            unmockkStatic(Intent::class)
        }
    }

    private val playlist = ExternalVideoDownload("https://cdn.test/index.m3u8", "t", mimeType = HLS)

    /** Android's Intent does nothing in unit tests, so what each one would do is kept beside it as text. */
    private fun withIntents(test: (IntentLog) -> Unit) {
        mockkStatic(Intent::class)
        mockkConstructor(Intent::class)
        try {
            val log = IntentLog()
            every { anyConstructed<Intent>().setDataAndType(any(), any()) } answers {
                log.lastType = secondArg()
                mockk()
            }
            every { anyConstructed<Intent>().setPackage(any()) } answers {
                mockk<Intent>().also { log.labels[it] = "${firstArg<String>()} ${log.lastType}" }
            }
            every { Intent.createChooser(any(), any()) } answers {
                val chooser = mockk<Intent>()
                log.labels[chooser] = "chooser ${log.labels[firstArg<Intent>()]}"
                every { chooser.putExtra(Intent.EXTRA_ALTERNATE_INTENTS, any<Array<Parcelable>>()) } answers {
                    log.labels[chooser] += secondArg<Array<*>>().joinToString("") { " + ${log.labels[it]}" }
                    chooser
                }
                chooser
            }
            test(log)
        } finally {
            unmockkConstructor(Intent::class)
            unmockkStatic(Intent::class)
        }
    }

    private class IntentLog {
        val labels = IdentityHashMap<Any?, String>()
        val started = mutableListOf<String?>()
        var lastType = ""
    }

    private fun contextByType(log: IntentLog, vararg receivers: Pair<String, List<String>>): Context {
        val packages = mockk<PackageManager>()
        every { packages.queryIntentActivities(any<Intent>(), any<Int>()) } answers {
            log.labels[firstArg<Intent>()] = log.lastType
            receivers.toMap().getValue(log.lastType).map { receiver(it) }
        }
        return mockk(relaxed = true) {
            every { packageManager } returns packages
            every { startActivity(any()) } answers { log.started += log.labels[firstArg<Intent>()] }
        }
    }

    private fun contextWith(receivers: List<ResolveInfo>): Context {
        val packages = mockk<PackageManager>()
        every { packages.queryIntentActivities(any<Intent>(), any<Int>()) } returns receivers
        return mockk(relaxed = true) {
            every { packageManager } returns packages
            every { packageName } returns "self.app"
        }
    }

    private fun receiver(app: String, name: String = app, exported: Boolean = true) = mockk<ResolveInfo> {
        every { loadLabel(any()) } returns name
    }.also {
        it.activityInfo = ActivityInfo().apply {
            packageName = app
            this.exported = exported
        }
    }
}
