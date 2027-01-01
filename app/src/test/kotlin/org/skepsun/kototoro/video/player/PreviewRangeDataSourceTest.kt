package org.skepsun.kototoro.video.player

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Request
import org.skepsun.kototoro.core.network.CloudFlareHandlingPolicy
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.network.GZipOptions
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PreviewRangeDataSourceTest {
    @Test
    fun usesAuthorizedBoundedRangesAndCachesOnlySmallBlocks() {
        MockWebServer().use { server ->
            val block = ByteArray(128 * 1024) { (it % 127).toByte() }
            server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-131071/131078")
                .setHeader("ETag", "\"fixture\"").setBody(Buffer().write(block)))
            server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 131072-131077/131078")
                .setHeader("ETag", "\"fixture\"").setBody(Buffer().write(byteArrayOf(5, 6, 7, 8, 9, 10))))
            val fixtureSource = object : ContentSource {
                override val name = "fixture"
                override val locale = "en"
                override val contentType = ContentType.VIDEO
            }
            val requests = mutableListOf<Request>()
            var cookieJarReads = 0
            val client = OkHttpClient.Builder()
                .cookieJar(object : CookieJar {
                    override fun loadForRequest(url: HttpUrl): List<Cookie> {
                        cookieJarReads++
                        return listOf(Cookie.Builder().name("jar").value("other").hostOnlyDomain(url.host).build())
                    }
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                })
                .addInterceptor { chain ->
                    requests += chain.request()
                    chain.proceed(chain.request())
                }
                .build()
            val source = PreviewRangeDataSource(client, server.url("/video.mp4").toString(),
                mapOf("Authorization" to "Bearer fixture", "Cookie" to "fixture=1", "Range" to "bytes=0-"),
                contentSource = fixtureSource, explicitCookieIsAuthoritative = true)
            source.use {
                assertEquals(131078L, it.getSize())
                val buffer = ByteArray(4)
                assertEquals(4, it.readAt(2, buffer, 0, 4))
                assertArrayEquals(byteArrayOf(2, 3, 4, 5), buffer)
                assertEquals(4, it.readAt(131072, buffer, 0, 4))
                assertArrayEquals(byteArrayOf(5, 6, 7, 8), buffer)
                assertEquals(-1, it.readAt(131078, buffer, 0, 4))
                assertEquals(2, server.requestCount)
            }
            val first = requireNotNull(server.takeRequest())
            assertEquals("bytes=0-131071", first.getHeader("Range"))
            assertEquals("Bearer fixture", first.getHeader("Authorization"))
            assertEquals("fixture=1", first.getHeader("Cookie"))
            assertEquals("identity", first.getHeader("Accept-Encoding"))
            val second = requireNotNull(server.takeRequest())
            assertEquals("bytes=131072-131077", second.getHeader("Range"))
            assertEquals("\"fixture\"", second.getHeader("If-Range"))
            assertEquals(0, cookieJarReads, "Registered cache origin's explicit Cookie remains authoritative")
            assertEquals(2, requests.size)
            for (request in requests) {
                assertSame(fixtureSource, request.tag(ContentSource::class.java))
                assertTrue(requireNotNull(request.tag(GZipOptions::class.java)).skip)
                assertFalse(requireNotNull(request.tag(CloudFlareHandlingPolicy::class.java)).allowBrowserTransport)
            }
        }
    }

    @Test
    fun rejectsNonRangeRedirectAndMalformedRepliesWithoutReadingWholeVideo() {
        for (response in listOf(
            MockResponse().setResponseCode(200).setBody("whole video"),
            MockResponse().setResponseCode(302).setHeader("Location", "/other"),
            MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 1-3/4").setBody("bad"),
            MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-1/2").setBody("too much"),
        )) MockWebServer().use { server ->
            server.enqueue(response)
            PreviewRangeDataSource(OkHttpClient(), server.url("/video.mp4").toString(), emptyMap()).use {
                assertThrows(IOException::class.java) { it.getSize() }
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun cancelledSourceDoesNotStartAnotherRequest() {
        MockWebServer().use { server ->
            val source = PreviewRangeDataSource(OkHttpClient(), server.url("/video.mp4").toString(), emptyMap())
            source.cancel()
            assertThrows(IOException::class.java) { source.getSize() }
            assertEquals(0, server.requestCount)
        }
    }
}
