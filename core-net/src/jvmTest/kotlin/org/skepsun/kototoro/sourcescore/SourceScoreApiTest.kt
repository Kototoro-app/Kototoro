package org.skepsun.kototoro.sourcescore

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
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
}
