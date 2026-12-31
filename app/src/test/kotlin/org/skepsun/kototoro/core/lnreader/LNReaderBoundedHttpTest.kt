package org.skepsun.kototoro.core.lnreader

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.lnreader.LNReaderHttpRequest
import org.skepsun.kototoro.lnreader.LNReaderResourceBudget
import org.skepsun.kototoro.lnreader.LNReaderResourceLimitException
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class LNReaderBoundedHttpTest {
    @Test
    fun rejectsKnownAndChunkedOversizedResponse() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val body = ByteArray(2 * 1024 * 1024 + 1)
            server.enqueue(MockResponse().setBody(Buffer().write(body)))
            server.enqueue(MockResponse().setChunkedBody(Buffer().write(body), 4096))
            repeat(2) {
                val budget = LNReaderResourceBudget(64)
                val http = OkHttpLNReaderHttp(OkHttpClient(), null, budget)
                assertThrows(LNReaderResourceLimitException::class.java) {
                    runBlocking { http.execute(LNReaderHttpRequest(server.url("/large").toString(), "GET", emptyList(), null)) }
                }
                assertThrows(LNReaderResourceLimitException::class.java) { budget.throwIfFailed() }
            }
        }
    }

    @Test
    fun checksActualDecompressedBytesNotCompressedLength() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val oversized = ByteArray(2 * 1024 * 1024 + 1)
            val compressed = ByteArrayOutputStream().also { output ->
                GZIPOutputStream(output).use { it.write(oversized) }
            }.toByteArray()
            server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(compressed)))
            server.enqueue(MockResponse().setChunkedBody("normal", 2))
            val blocked = OkHttpLNReaderHttp(OkHttpClient(), null, LNReaderResourceBudget(64))
            assertThrows(LNReaderResourceLimitException::class.java) {
                runBlocking { blocked.execute(LNReaderHttpRequest(server.url("/gzip").toString(), "GET", emptyList(), null)) }
            }
            val allowed = OkHttpLNReaderHttp(OkHttpClient(), null, LNReaderResourceBudget(64))
            val result = allowed.execute(LNReaderHttpRequest(server.url("/normal").toString(), "GET", emptyList(), null))
            assertEquals("normal", result.body.decodeToString())
        }
    }
}
