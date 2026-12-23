package org.skepsun.kototoro.lnreader

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The shared half of a plugin's `fetch`: RequestInit mapping, response JSON, cookies and platform failures. */
@OptIn(ExperimentalEncodingApi::class)
class LNReaderFetchTest {
    private class RecordingHttp(
        override val userAgent: String? = null,
        override val followsRedirects: Boolean = true,
        private val handler: (LNReaderHttpRequest) -> LNReaderHttpResponse,
    ) : LNReaderHttp {
        val requests = mutableListOf<LNReaderHttpRequest>()
        override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
            requests += request
            return handler(request)
        }

        override fun decode(bytes: ByteArray, charset: String): String? = "decoded($charset):${bytes.size}"
    }

    private suspend fun fetchJson(http: LNReaderHttp, init: String? = null, url: String = "https://example.com/page"): JsonObject =
        Json.parseToJsonElement(LNReaderFetch(http).fetch(url, init, null)).jsonObject

    @Test
    fun requestInitMapsReferrerFormBodyUserAgentAndCookies() = runBlockingTest {
        val http = RecordingHttp(userAgent = "KototoroTest/1.0") { request ->
            LNReaderHttpResponse(200, "OK", request.url, listOf("Content-Type" to "text/plain"), "done".encodeToByteArray())
        }
        val cookies = InMemoryLNReaderCookieJar().apply {
            import("https://example.com/", listOf("session=s1; Domain=.example.com; Path=/"))
        }
        val json = Json.parseToJsonElement(LNReaderFetch(http, cookies).fetch(
            "https://example.com/chapter",
            """{"method":"POST","referrer":"https://ref.example/path?x=1","body":{"q":"a b"},"headers":{"Cookie":"theme=dark"}}""",
            null,
        )).jsonObject
        val request = http.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://ref.example/path?x=1", request.headers.single { it.first == "Referer" }.second)
        assertEquals("https://ref.example", request.headers.single { it.first == "Origin" }.second)
        assertEquals("application/x-www-form-urlencoded", request.headers.single { it.first == "Content-Type" }.second)
        assertEquals("KototoroTest/1.0", request.headers.single { it.first == "User-Agent" }.second)
        assertEquals("theme=dark; session=s1", request.headers.single { it.first == "Cookie" }.second)
        assertEquals("q=a+b", request.body!!.decodeToString())
        assertEquals("true", json["ok"]?.jsonPrimitive?.content)
        assertEquals("done", json["text"]?.jsonPrimitive?.content)
        assertEquals("false", json["redirected"]?.jsonPrimitive?.content)
    }

    @Test
    fun errorStatusesHeadersCharsetAndBinaryPayloadsReachThePlugin() = runBlockingTest {
        var response = LNReaderHttpResponse(404, "Not Found", "https://example.com/page",
            listOf("Set-Cookie" to "a=1", "Set-Cookie" to "b=2"), "missing chapter".encodeToByteArray())
        val http = RecordingHttp { response }
        val notFound = fetchJson(http)
        assertFalse(notFound["ok"]!!.jsonPrimitive.boolean)
        assertEquals(404, notFound["status"]!!.jsonPrimitive.int)
        assertEquals("missing chapter", notFound["text"]!!.jsonPrimitive.content)
        assertEquals("a=1, b=2", notFound["headers"]!!.jsonObject["Set-Cookie"]!!.jsonPrimitive.content)

        val bytes = byteArrayOf(0, -1, 1, -128, 127)
        response = LNReaderHttpResponse(200, "OK", "https://example.com/page",
            listOf("Content-Type" to "application/octet-stream"), bytes)
        val binary = fetchJson(http)
        assertEquals(bytes.toList(), Base64.decode(binary["bodyBase64"]!!.jsonPrimitive.content).toList())

        response = LNReaderHttpResponse(200, "OK", "https://example.com/page",
            listOf("Content-Type" to "text/html; charset=gbk"), "ignored".encodeToByteArray())
        assertEquals("decoded(gbk):7", fetchJson(http)["text"]?.jsonPrimitive?.content)
        response = LNReaderHttpResponse(200, "OK", "https://example.com/page",
            listOf("Content-Type" to "text/plain"), "ignored".encodeToByteArray())
        assertEquals("decoded(windows-1251):7",
            fetchJson(http, """{"__responseCharset":"windows-1251"}""")["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun invalidUrlsNeverReachThePlatform() = runBlockingTest {
        val http = RecordingHttp { error("should not execute") }
        val json = fetchJson(http, url = "file:///etc/passwd")
        assertFalse(json["ok"]!!.jsonPrimitive.boolean)
        assertEquals("0", json["status"]!!.jsonPrimitive.content)
        assertEquals("Security Error", json["statusText"]!!.jsonPrimitive.content)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun fatalPlatformFailuresEndTheCallAndKeepTheirCause() = runBlockingTest {
        val fatal = IllegalStateException("browser verification needed")
        val http = object : LNReaderHttp {
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse = error("offline")
            override fun decode(bytes: ByteArray, charset: String): String? = null
            override fun fatalOf(error: Exception): Exception? = fatal
        }
        val fetch = LNReaderFetch(http)
        val json = Json.parseToJsonElement(fetch.fetch("https://example.com/", null, null)).jsonObject
        assertEquals("403", json["status"]!!.jsonPrimitive.content)
        assertSame(fatal, fetch.pendingFatal)
        assertNull(fetch.challengedRequest)
    }
}
