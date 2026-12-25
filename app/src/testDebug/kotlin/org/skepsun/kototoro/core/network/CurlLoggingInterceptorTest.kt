package org.skepsun.kototoro.core.network

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CurlLoggingInterceptorTest {
    @Test
    fun `large download with auth in its url is not read into memory`() {
        val size = 64L * 1024 * 1024
        var read = 0L
        val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (read == size) return -1
                val count = minOf(byteCount, size - read).toInt()
                sink.write(ByteArray(count))
                read += count
                return count.toLong()
            }

            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(CurlLoggingInterceptor())
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(206).message("")
                    .body(source.buffer().asResponseBody(null, size)).build()
            }
            .build()
        client.newCall(Request.Builder().url("https://example.org/model?auth_key=1").build()).execute().use {
            assertTrue(read < 64 * 1024, "read $read bytes")
            assertEquals(size, it.body.byteStream().use { stream -> stream.copyTo(java.io.OutputStream.nullOutputStream()) })
        }
    }
}
