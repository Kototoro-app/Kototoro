package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.extractors.helper.AesHelper
import com.lagradost.cloudstream3.extractors.helper.CryptoJS
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.JsUnpacker
import com.lagradost.cloudstream3.utils.M3u8Helper
import com.lagradost.cloudstream3.utils.extractorApis
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.skepsun.kototoro.cloudstream.runtime.CloudstreamNewPipeDownloader

/** The library helpers Cloudstream extractors call, checked on the iOS host's classpath without a browser. */
class CloudstreamExtractorsTest {
    private val packed = "eval(function(p,a,c,k,e,d){e=function(c){return c};if(!''.replace(/^/,String))" +
        "{while(c--)d[c]=k[c]||c;k=[function(e){return d[e]}];e=function(){return'\\\\w+'};c=1};" +
        "while(c--)if(k[c])p=p.replace(new RegExp('\\\\b'+e(c)+'\\\\b','g'),k[c]);return p}" +
        "('0 1=\"2\";',3,3,'var|x|hello'.split('|'),0,{}))"

    @Test
    fun `the bundled JavaScript unpacker handles packed extractor pages`() {
        val unpacker = JsUnpacker(packed)
        assertTrue(unpacker.detect())
        val unpacked = requireNotNull(unpacker.unpack())
        assertTrue(unpacked.contains("var x=\"hello\";"), unpacked)
    }

    @Test
    fun `the bundled crypto helpers and key derivation work on this runtime`() {
        val keyAndIv = requireNotNull(AesHelper.generateKeyAndIv(byteArrayOf(1, 2, 3, 4), byteArrayOf(5, 6, 7, 8), 16, 16, 1, 1))
        assertEquals(16, keyAndIv.first.size)
        assertEquals(16, keyAndIv.second.size)
        val encrypted = CryptoJS.encrypt("secret", "cloudstream")
        assertFalse(encrypted == "cloudstream")
        assertEquals("cloudstream", CryptoJS.decrypt("secret", encrypted))
    }

    @Test
    fun `the bundled M3U8 helper turns a master playlist into stream links`() = runBlocking {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720
            high/index.m3u8
        """.trimIndent()
        val variant = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nsegment.ts\n#EXT-X-ENDLIST"
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/master.m3u8" -> MockResponse().setBody(master)
                    else -> MockResponse().setBody(variant)
                }
            }
            start()
        }
        try {
            val links = M3u8Helper.generateM3u8(
                source = "Fixture",
                streamUrl = server.url("/master.m3u8").toString(),
                referer = "https://site.example/",
                headers = mapOf("Referer" to "https://site.example/"),
                name = "Test",
            )
            val urls = links.map { it.url }.toSet()
            assertTrue(urls.contains(server.url("/low/index.m3u8").toString()), urls.toString())
            assertTrue(urls.contains(server.url("/high/index.m3u8").toString()), urls.toString())
            assertTrue(links.all { it.type == ExtractorLinkType.M3U8 })
            assertTrue(links.any { it.quality > 0 })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `extractorApis registers plugins and loadExtractor dispatches to the matching extractor`() = runBlocking {
        val extractor = object : ExtractorApi() {
            override val name = "FixtureExtractor"
            override val mainUrl = "https://extractor.fixture"
            override val requiresReferer = false

            override suspend fun getUrl(
                url: String,
                referer: String?,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ) {
                callback(ExtractorLink("FixtureExtractor", "1080p", "$mainUrl/out.m3u8", referer ?: mainUrl,
                    1080, mapOf("X-Fixture" to "1"), null, ExtractorLinkType.M3U8))
            }
        }
        extractorApis += extractor
        try {
            val links = mutableListOf<ExtractorLink>()
            val found = loadExtractor("https://extractor.fixture/embed/42", "https://site.example/", {}, links::add)
            assertTrue(found)
            assertEquals("https://extractor.fixture/out.m3u8", links.single().url)
            assertEquals("1", links.single().getAllHeaders()["X-Fixture"])
        } finally {
            extractorApis -= extractor
        }
    }

    @Test
    fun `NewPipe extractor initializes with the shared OkHttp downloader`() {
        NewPipe.init(CloudstreamNewPipeDownloader(OkHttpClient()))
        assertTrue(NewPipe.getServices().isNotEmpty())
        assertEquals("YouTube", ServiceList.YouTube.serviceInfo.name)
    }

    @Test
    fun `the iOS player keeps progressive and HLS links only`() {
        assertTrue(CloudstreamPluginHost.avPlayerPlays(ExtractorLinkType.M3U8))
        assertTrue(CloudstreamPluginHost.avPlayerPlays(ExtractorLinkType.VIDEO))
        assertFalse(CloudstreamPluginHost.avPlayerPlays(ExtractorLinkType.DASH))
        assertFalse(CloudstreamPluginHost.avPlayerPlays(ExtractorLinkType.TORRENT))
        assertFalse(CloudstreamPluginHost.avPlayerPlays(ExtractorLinkType.MAGNET))
    }
}
