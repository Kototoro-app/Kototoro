package org.skepsun.kototoro.sourcescore

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class SourceScoreApiTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun api(handler: suspend MockRequestHandleScope.() -> HttpResponseData) = SourceScoreApi(
        HttpClient(MockEngine { request ->
            requests += request
            handler()
        }),
        "https://score.example/",
    )

    @Test
    fun `asks for a region with the shared user agent and the known version`() = runTest {
        val api = api { respond("""{"schema":1,"x":2}""", headers = headersOf(HttpHeaders.ETag, "W/\"1-CN-ab\"")) }
        assertEquals(SourceScoreResponse.Updated("""{"schema":1,"x":2}""", "W/\"1-CN-ab\""), api.scores("CN"))
        api.scores("CN", "W/\"1-CN-ab\"")
        assertEquals("https://score.example/v1/sources/scores?region=CN", requests[0].url.toString())
        assertEquals(listOf("kototoro-score/1"), requests[0].headers.getAll(HttpHeaders.UserAgent))
        assertNull(requests[0].headers[HttpHeaders.IfNoneMatch])
        assertEquals("W/\"1-CN-ab\"", requests[1].headers[HttpHeaders.IfNoneMatch])
        assertTrue(requests.none { HttpHeaders.Cookie in it.headers })
    }

    @Test
    fun `tells every kind of answer apart`() = runTest {
        assertSame(SourceScoreResponse.NotModified, api { respond("", HttpStatusCode.NotModified) }.scores("CN", "e"))
        assertEquals(SourceScoreResponse.UnsupportedSchema(2), api { respond("""{"schema":2}""") }.scores("CN"))
        for (body in listOf("", "<html>", "[]", "{}", """{"schema":"x"}""", """{"schema":0}""", """{"schema":1""")) {
            assertSame(SourceScoreResponse.Malformed, api { respond(body) }.scores("CN"), body)
        }
        assertEquals(SourceScoreResponse.HttpError(503), api { respond("", HttpStatusCode.ServiceUnavailable) }.scores("CN"))
        val network = api { throw IOException("down") }.scores("CN") as SourceScoreResponse.NetworkError
        assertEquals("down", network.cause.message)
    }

    @Test
    fun `cancellation is not an answer`() {
        assertThrows(CancellationException::class.java) {
            runTest { api { throw CancellationException("stop") }.scores("CN") }
        }
    }

    private fun metaJson(powBits: Int = 18) = """{"v":1,"schema":1,"algo":1,"pow_bits":$powBits,
        "today":"2026-12-28","upload_days":{"from":"2026-12-25","to":"2026-12-27"},
        "withdraw_days":{"from":"2026-12-21","to":"2026-12-27"},
        "limits":{"body_bytes":65536,"rows":256,"sources":128,"writes_per_day":4}}"""

    @Test
    fun `meta is parsed and cached in memory for five minutes unless refreshed`() = runTest {
        var now = 1_000_000L
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            respond(metaJson(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val api = SourceScoreApi(client, "https://score.example/", nowMillis = { now })
        val first = api.meta() as SourceScoreMetaResponse.Ok
        assertEquals(18, first.meta.powBits)
        assertEquals("2026-12-27", first.meta.uploadTo)
        assertEquals("2026-12-21", first.meta.withdrawFrom)
        assertEquals(65536, first.meta.limits.bodyBytes)
        assertEquals(256, first.meta.limits.rows)
        assertEquals(128, first.meta.limits.sources)
        assertEquals(4, first.meta.limits.writesPerDay)
        assertEquals(1, calls)
        api.meta()
        assertEquals(1, calls)
        now += SourceScoreApi.META_CACHE_MILLIS - 1
        api.meta()
        assertEquals(1, calls)
        now += 1
        api.meta()
        assertEquals(2, calls)
        api.meta(forceRefresh = true)
        assertEquals(3, calls)
    }

    @Test
    fun `forced meta refresh sends no-cache and meta 429 or 503 keeps Retry-After`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        var reply: MockRequestHandleScope.() -> HttpResponseData = {
            respond(metaJson(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = SourceScoreApi(
            HttpClient(MockEngine { request ->
                requests += request
                reply()
            }),
            "https://score.example/",
        )
        assertEquals(18, (api.meta() as SourceScoreMetaResponse.Ok).meta.powBits)
        assertNull(requests.single().headers[HttpHeaders.CacheControl])
        assertEquals(18, (api.meta(forceRefresh = true) as SourceScoreMetaResponse.Ok).meta.powBits)
        assertEquals("no-cache", requests[1].headers[HttpHeaders.CacheControl])

        reply = {
            respond(
                """{"error":"rate_limited","retry_after":7200}""",
                HttpStatusCode.TooManyRequests,
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf("7200")),
            )
        }
        assertEquals(
            SourceScoreMetaResponse.HttpError(429, 7200),
            api.meta(forceRefresh = true),
        )
        reply = {
            respond(
                """{"error":"busy","retry_after":90000}""",
                HttpStatusCode.ServiceUnavailable,
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf("90000")),
            )
        }
        assertEquals(
            SourceScoreMetaResponse.HttpError(503, 90000),
            api.meta(forceRefresh = true),
        )
    }

    @Test
    fun `meta distinguishes malformed, http and network answers`() = runTest {
        val broken = listOf(
            "",
            "[]",
            """{"v":2,"pow_bits":18}""",
            metaJson(powBits = 23),
            metaJson().replace("\"body_bytes\":65536", "\"body_bytes\":0"),
            metaJson().replace("2026-12-28", "28-12-2026"),
            metaJson().replace("2026-12-28", "2026-02-30"),
            metaJson().replace("2026-12-28", "2026-02-29"),
            metaJson().replace("2026-12-28", "-026-12-31"),
            metaJson().replace("\"limits\":{\"body_bytes\":65536,\"rows\":256,\"sources\":128,\"writes_per_day\":4}", "\"limits\":{}"),
        )
        for (body in broken) {
            assertSame(SourceScoreMetaResponse.Malformed, api { respond(body) }.meta(), body)
        }
        assertEquals(
            SourceScoreMetaResponse.HttpError(503),
            api { respond("", HttpStatusCode.ServiceUnavailable) }.meta(),
        )
        val network = api { throw IOException("down") }.meta() as SourceScoreMetaResponse.NetworkError
        assertEquals("down", network.cause.message)
    }

    @Test
    fun `probes are posted as raw JSON bytes with fixed headers and no cookie or content encoding`() = runTest {
        val body = """{"v":1,"day":"2026-12-27","rid":"r","region":"APAC","probes":[]}""".encodeToByteArray()
        val api = api { respond("""{"accepted":1}""", HttpStatusCode.Accepted) }
        assertEquals(
            SourceScoreUploadResponse.Accepted("""{"accepted":1}"""),
            api.postProbes(body, "25659"),
        )
        val request = requests.single()
        assertEquals("https://score.example/v1/sources/probes", request.url.toString())
        assertArrayEquals(body, request.body.toByteArray())
        assertEquals(listOf("kototoro-score/1"), request.headers.getAll(HttpHeaders.UserAgent))
        assertEquals(ContentType.Application.Json, request.body.contentType)
        assertNull(request.headers[HttpHeaders.Cookie])
        assertNull(request.headers[HttpHeaders.ContentEncoding])
        assertEquals("25659", request.headers[SourceScoreApi.HEADER_POW])
        api.postProbes(byteArrayOf(1, 2, 3), null)
        assertNull(requests[1].headers[SourceScoreApi.HEADER_POW])
    }

    @Test
    fun `post answers tell accepted, dropped, pow, rate limit and unavailable apart`() = runTest {
        suspend fun post(
            status: HttpStatusCode,
            body: String = "",
            headers: io.ktor.http.Headers = headersOf(),
        ) = api { respond(body, status, headers) }.postProbes(byteArrayOf(1), "0")

        assertEquals(
            SourceScoreUploadResponse.Rejected(400, "bad_probe"),
            post(HttpStatusCode.BadRequest, """{"error":"bad_probe"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.Rejected(413, "body_too_large"),
            post(HttpStatusCode.PayloadTooLarge, """{"error":"body_too_large"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.Rejected(415, "unsupported_encoding"),
            post(HttpStatusCode.UnsupportedMediaType, """{"error":"unsupported_encoding"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.Rejected(422, "too_many_rows"),
            post(HttpStatusCode.UnprocessableEntity, """{"error":"too_many_rows"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.PowRefused("pow_required"),
            post(HttpStatusCode.Forbidden, """{"error":"pow_required"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.PowRefused("pow_invalid"),
            post(HttpStatusCode.Forbidden, """{"error":"pow_invalid"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.Rejected(403, "forbidden"),
            post(HttpStatusCode.Forbidden, """{"error":"forbidden"}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.RateLimited(21600, "rate_limited"),
            post(
                HttpStatusCode.TooManyRequests,
                """{"error":"rate_limited","retry_after":21600}""",
                headersOf(HttpHeaders.RetryAfter, "21600"),
            ),
        )
        assertEquals(
            SourceScoreUploadResponse.RateLimited(120, "rate_limited"),
            post(HttpStatusCode.TooManyRequests, """{"error":"rate_limited","retry_after":120}"""),
        )
        assertEquals(
            SourceScoreUploadResponse.Unavailable(300),
            post(HttpStatusCode.ServiceUnavailable, """{"error":"busy"}""", headersOf(HttpHeaders.RetryAfter, "300")),
        )
        assertEquals(SourceScoreUploadResponse.HttpError(500), post(HttpStatusCode.InternalServerError))
        val network = api { throw IOException("down") }.postProbes(byteArrayOf(1), "0") as SourceScoreUploadResponse.NetworkError
        assertEquals("down", network.cause.message)
    }
}
