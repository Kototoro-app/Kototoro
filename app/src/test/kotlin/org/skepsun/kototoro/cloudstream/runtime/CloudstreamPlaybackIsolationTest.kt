package org.skepsun.kototoro.cloudstream.runtime

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newAudioFile
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.INFER_TYPE
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentExternalTrack

class CloudstreamPlaybackIsolationTest {

    @Test
    fun `switching anime starts the requested first episode and its subtitles`() = runTest {
        val api = PlaybackApi("Anime isolation")
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val first = animeChapters(api, source, "first")
        val second = animeChapters(api, source, "second")

        assertPlayback(catalog, first[0])
        assertPlayback(catalog, second[0])
        assertPlayback(catalog, second[1])
        assertPlayback(catalog, first[0])
        assertEquals(listOf(first[0].url, second[0].url, second[1].url), api.requests)
    }

    @Test
    fun `persisted chapters sharing an old id resolve their own links`() = runTest {
        val api = PlaybackApi("Legacy isolation")
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val first = animeChapters(api, source, "first")[0].copy(id = 1L)
        val second = animeChapters(api, source, "second")[0].copy(id = 1L)

        assertPlayback(CloudstreamCatalog(source, object : CloudstreamPlatform {}), first)
        assertPlayback(CloudstreamCatalog(source, object : CloudstreamPlatform {}), second)
        assertEquals(listOf(first.url, second.url), api.requests)
    }

    @Test
    fun `numbered chapter ids preserve the persisted anime and tv identities`() = runTest {
        val api = PlaybackApi("Chapter isolation")
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val first = animeChapters(api, source, "first")[0]
        val second = animeChapters(api, source, "second")[0]
        // Existing IDs are scoped to a title by storage; playback cache keys must supply their own isolation.
        assertEquals(429914384622516331L, first.id)
        assertEquals(429914384622516331L, second.id)
        val refreshed = api.newAnimeLoadResponse("Renamed", "https://example.test/renamed", TvType.Anime) {
            episodes[DubStatus.Subbed] = listOf(
                api.newEpisode("https://example.test/refreshed-locator") {
                    season = 1
                    episode = 1
                },
            )
        }
        assertEquals(first.id, mapCloudstreamChapters(refreshed, source).single().id)

        suspend fun tvChapter(title: String) = mapCloudstreamChapters(
            api.newTvSeriesLoadResponse(
                title, "https://example.test/$title", TvType.TvSeries,
                listOf(
                    api.newEpisode("https://example.test/$title/1") {
                        season = 1
                        episode = 1
                    },
                ),
            ),
            source,
        ).single()
        assertEquals(4933655571639901666L, tvChapter("first").id)
        assertEquals(4933655571639901666L, tvChapter("second").id)
    }

    @Test
    fun `unnumbered chapter ids preserve the persisted locator identity`() = runTest {
        val api = PlaybackApi("Chapter isolation")
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val response = api.newAnimeLoadResponse("Special", "https://example.test/anime", TvType.Anime) {
            episodes[DubStatus.Subbed] = listOf(api.newEpisode("https://example.test/special"))
        }

        assertEquals(5335887828024379882L, mapCloudstreamChapters(response, source).single().id)
    }

    @Test
    fun `refreshed locator resolves again without changing the chapter id`() = runTest {
        val api = PlaybackApi("Locator isolation")
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val chapter = animeChapters(api, source, "first")[0]
        val refreshed = chapter.copy(url = "https://example.test/refreshed")

        assertPlayback(catalog, chapter)
        assertPlayback(catalog, refreshed)
        assertEquals("${refreshed.url}/video.m3u8", catalog.getPages(refreshed).single().url)
        assertEquals(listOf(chapter.url, refreshed.url), api.requests)
    }

    @Test
    fun `separate DASH audio and headers survive live callbacks and cached playback`() = runTest {
        val api = PlaybackApi("DASH audio", separateAudio = true)
        val source = CloudstreamSource(api, "test.cs3", "test.isolation")
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val chapter = animeChapters(api, source, "first").first()
        val expectedTracks = listOf(
            ContentExternalTrack(
                "${chapter.url}/audio.m4a?token=audio",
                "",
                mapOf("Referer" to "https://audio.example.test", "user-agent" to "Audio client"),
            ),
            ContentExternalTrack("${chapter.url}/alternate.m4a", "", mapOf("User-Agent" to USER_AGENT)),
        )

        val live = catalog.playbackEvents(chapter).filterIsInstance<CloudstreamPlaybackEvent.Link>().toList().single()
        assertEquals(ExtractorLinkType.VIDEO, live.type)
        assertEquals("${chapter.url}/video.m4s", live.page.url)
        assertEquals(expectedTracks, live.audioTracks)
        assertEquals(1, live.page.externalSubtitleTracks.size)

        val cached = catalog.playbackEvents(chapter).filterIsInstance<CloudstreamPlaybackEvent.Link>().toList().single()
        assertEquals(expectedTracks, cached.audioTracks)
        assertEquals(expectedTracks, catalog.getPlaybackLinks(chapter).single().audioTracks)
        assertEquals(listOf(chapter.url), api.requests)
    }

    @Test
    fun `provider getVideoInterceptor is resolved for live and cached playback links`() = runTest {
        val interceptor = Interceptor { chain -> chain.proceed(chain.request()) }
        val api = PlaybackApi("Interceptor provider", videoInterceptorProvider = { interceptor })
        val source = CloudstreamSource(api, "test.cs3", "test.interceptor")
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val chapter = animeChapters(api, source, "first").first()

        val live = catalog.playbackEvents(chapter).filterIsInstance<CloudstreamPlaybackEvent.Link>().toList().single()
        val cached = catalog.playbackEvents(chapter).filterIsInstance<CloudstreamPlaybackEvent.Link>().toList().single()

        assertSame(interceptor, live.videoInterceptor)
        assertSame(interceptor, cached.videoInterceptor)
        assertEquals(listOf(chapter.url), api.requests)
    }

    @Test
    fun `throwing getVideoInterceptor degrades to null without breaking link resolution`() = runTest {
        val api = PlaybackApi("Broken interceptor", videoInterceptorProvider = { error("boom") })
        val source = CloudstreamSource(api, "test.cs3", "test.broken-interceptor")
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val chapter = animeChapters(api, source, "first").first()

        val link = catalog.playbackEvents(chapter).filterIsInstance<CloudstreamPlaybackEvent.Link>().toList().single()

        assertEquals("${chapter.url}/video.m3u8", link.page.url)
        assertNull(link.videoInterceptor)
    }

    @Test
    fun `download snapshot keeps parallel server results and late subtitles`() = runTest {
        val api = object : MainAPI() {
            override var name = "Parallel download servers"
            override var mainUrl = "https://example.test"

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean = coroutineScope {
                (1..96).map { index ->
                    async(Dispatchers.Default) {
                        callback(
                            newExtractorLink(
                                source = "Server $index",
                                name = "",
                                url = "$data/video-$index.m3u8",
                                type = ExtractorLinkType.M3U8,
                            ) {
                                quality = when (index % 3) {
                                    0 -> 0
                                    1 -> Qualities.Unknown.value
                                    else -> 1080
                                }
                                referer = mainUrl
                            },
                        )
                    }
                }.awaitAll()
                subtitleCallback(newSubtitleFile("English", "$data/english.vtt"))
                true
            }
        }
        val source = CloudstreamSource(api, "test.cs3", "test.parallel-download")
        val chapter = animeChapters(api, source, "parallel").first()
        val catalog = CloudstreamCatalog(source, object : CloudstreamPlatform {})
        val links = catalog.getPlaybackLinks(chapter).associateBy { it.page.playbackLabel }

        assertEquals((1..96).map { "Server $it" }.toSet(), links.keys)
        assertNull(links.getValue("Server 1").page.playbackQuality)
        assertEquals(1080, links.getValue("Server 2").page.playbackQuality)
        assertNull(links.getValue("Server 3").page.playbackQuality)
        assertEquals(
            setOf("${chapter.url}/english.vtt"),
            links.values.flatMap { it.page.externalSubtitleTracks.map(ContentExternalTrack::url) }.toSet(),
        )
        assertEquals(
            96,
            links.values.count { it.page.externalSubtitleTracks.size == 1 },
        )
    }

    private suspend fun assertPlayback(catalog: CloudstreamCatalog, chapter: ContentChapter) {
        val events = catalog.playbackEvents(chapter).toList()
        val page = events.filterIsInstance<CloudstreamPlaybackEvent.Link>().single().page
        assertEquals("${chapter.url}/video.m3u8", page.url)
        assertEquals(
            listOf("${chapter.url}/sub.vtt"),
            events.filterIsInstance<CloudstreamPlaybackEvent.Subtitle>().map { it.track.url },
        )
    }

    private suspend fun animeChapters(api: MainAPI, source: CloudstreamSource, title: String) = mapCloudstreamChapters(
        api.newAnimeLoadResponse(title, "https://example.test/$title", TvType.Anime) {
            episodes[DubStatus.Subbed] = (1..2).map { number ->
                api.newEpisode("https://example.test/$title/$number") {
                    season = 1
                    episode = number
                }
            }
        },
        source,
    )

    private class PlaybackApi(
        override var name: String,
        private val separateAudio: Boolean = false,
        private val videoInterceptorProvider: ((ExtractorLink) -> Interceptor?)? = null,
    ) : MainAPI() {
        override var mainUrl = "https://example.test"
        val requests = mutableListOf<String>()

        override fun getVideoInterceptor(extractorLink: ExtractorLink): Interceptor? =
            videoInterceptorProvider?.invoke(extractorLink)

        override suspend fun loadLinks(
            data: String,
            isCasting: Boolean,
            subtitleCallback: (SubtitleFile) -> Unit,
            callback: (ExtractorLink) -> Unit,
        ): Boolean {
            requests += data
            subtitleCallback(newSubtitleFile("English", "$data/sub.vtt"))
            callback(
                newExtractorLink(
                    source = name,
                    name = "Server",
                    url = if (separateAudio) "$data/video.m4s" else "$data/video.m3u8",
                    type = if (separateAudio) INFER_TYPE else ExtractorLinkType.M3U8,
                ) {
                    referer = mainUrl
                    quality = 1080
                    if (separateAudio) {
                        audioTracks = listOf(
                            newAudioFile("$data/audio.m4a?token=audio") {
                                headers = mapOf("Referer" to "https://audio.example.test", "user-agent" to "Audio client")
                            },
                            newAudioFile("$data/alternate.m4a"),
                            newAudioFile(""),
                        )
                    }
                },
            )
            return true
        }
    }
}
