package org.skepsun.kototoro.video.player

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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
            val source = PreviewRangeDataSource(OkHttpClient(), server.url("/video.mp4").toString(),
                mapOf("Authorization" to "Bearer fixture", "Cookie" to "fixture=1", "Range" to "bytes=0-"))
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
