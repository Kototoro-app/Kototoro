package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.http.content.OutgoingContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MangaBakaAccountProtocolTest {
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val state = "test-state-of-reasonable-length"
    private val config = MangaBakaOAuthConfig("fixture-client", "org.skepsun.fixture://callback")
    private val subject = "42"
    private val access = "fixture-access"

    @Test
    fun `authorization requires S256 exact redirect issuer and one matching state`() {
        val url = Url(MangaBakaOAuth.url(config, state, verifier))
        assertEquals("mangabaka.org", url.host)
        assertEquals("/auth/oauth2/authorize", url.encodedPath)
        assertEquals("S256", url.parameters["code_challenge_method"])
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", url.parameters["code_challenge"])
        assertEquals("openid profile library.read library.write offline_access", url.parameters["scope"])
        assertNull(url.parameters["client_secret"])
        val callback = "${config.redirect}?iss=https%3A%2F%2Fmangabaka.org%2Fauth&code=only&state=$state"
        assertEquals("only", MangaBakaOAuth.callback(config, callback, state))
        for (invalid in listOf(callback.replace("callback", "other"), callback.replace("mangabaka.org", "elsewhere.example"),
            callback.replace("state=$state", "state=wrong"), "$callback&code=duplicate", "$callback&error=access_denied",
            callback.replace("iss=", "missing="), "$callback#fragment")) {
            assertThrows(IllegalArgumentException::class.java) { MangaBakaOAuth.callback(config, invalid, state) }
        }
    }

    @Test
    fun `OAuth identifies validated subject and rotates refreshed token without a second dependent request`() = runTest {
        var requests = 0
        HttpClient(MockEngine { req ->
            requests++
            assertEquals("mangabaka.org", req.url.host)
            when (requests) {
                1, 3 -> {
                    assertEquals("/auth/oauth2/token", req.url.encodedPath)
                    assertNull(req.headers[HttpHeaders.Authorization])
                    val form = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    assertTrue("client_id=fixture-client" in form)
                    assertFalse("client_secret" in form)
                    if (requests == 1) {
                        assertTrue("code_verifier=$verifier" in form)
                        respond("""{"access_token":"$access","token_type":"Bearer","refresh_token":"fixture-old"}""")
                    } else {
                        assertTrue("refresh_token=fixture-old" in form)
                        respond("""{"access_token":"fixture-new","token_type":"Bearer","refresh_token":"fixture-rotated"}""")
                    }
                }
                2 -> {
                    assertEquals("/auth/oauth2/userinfo", req.url.encodedPath)
                    assertEquals("Bearer $access", req.headers[HttpHeaders.Authorization])
                    respond("""{"sub":"$subject","preferred_username":"User"}""")
                }
                else -> error("unexpected request")
            }
        }).use { client ->
            val api = MangaBakaAccountProtocol(client, config)
            val session = api.authorize("fixture-code", verifier)
            assertEquals(8, session.service)
            assertEquals(subject, session.userId)
            assertEquals("User", session.username)
            val renewed = api.refresh(session)
            assertEquals("fixture-new", renewed.accessToken)
            assertEquals("fixture-rotated", renewed.refreshToken)
            assertEquals(subject, renewed.userId)
        }
        assertEquals(3, requests)
    }

    @Test
    fun `progress uses series route and patches only chapter after fresh remote verification`() = runTest {
        val session = TrackingSession(8, access, userId = subject)
        var reads = 0
        var writes = 0
        HttpClient(MockEngine { req ->
            assertEquals("api.mangabaka.org", req.url.host)
            assertEquals("Bearer $access", req.headers[HttpHeaders.Authorization])
            assertEquals("/v1/my/library/1995", req.url.encodedPath)
            when (req.method) {
                HttpMethod.Get -> {
                    reads++
                    if (reads == 1) respond("{}", HttpStatusCode.NotFound)
                    else respond("""{"data":{"id":99,"series_id":1995,"user_id":"${if (reads == 4) "50" else subject}",
                        "state":"reading","progress_chapter":16.5,"progress_volume":2,"rating":91,"note":"Preserve"}}""")
                }
                HttpMethod.Patch -> {
                    writes++
                    assertEquals("""{"progress_chapter":17}""", (req.body as TextContent).text)
                    respond("""{"data":true}""")
                }
                else -> error("unexpected request")
            }
        }).use { client ->
            val api = MangaBakaAccountProtocol(client, config)
            assertFalse(api.advance(session, 1995, 17))
            assertFalse(api.advance(session, 1995, 16))
            assertTrue(api.advance(session, 1995, 17))
            assertTrue(runCatching { api.advance(session, 1995, 20) }.isFailure)
        }
        assertEquals(4, reads)
        assertEquals(1, writes)
    }

    @Test
    fun `collection supports media and state filters and keeps personal score separate from catalog rating`() = runTest {
        val session = TrackingSession(8, access, userId = subject)
        HttpClient(MockEngine { req ->
            assertEquals("/v2/my/library", req.url.encodedPath)
            assertEquals(listOf("novel"), req.url.parameters.getAll("type"))
            assertEquals(listOf("plan_to_read", "considering"), req.url.parameters.getAll("state"))
            assertEquals(listOf("safe", "suggestive"), req.url.parameters.getAll("content_rating"))
            assertEquals("2", req.url.parameters["page"])
            assertEquals("Bearer $access", req.headers[HttpHeaders.Authorization])
            respond("""{"pagination":{"next":null},"data":[{"entry":{"id":95,"series_id":1995,
                "user_id":"$subject","state":"considering","rating":91},"series":{"id":1995,
                "state":"active","type":"novel","content_rating":"safe","rating":77.01,
                "titles":[{"title":"Novel","language":"en","is_primary":true}]}}]}""")
        }).use { client ->
            val api = MangaBakaAccountProtocol(client, config)
            val page = api.collection(session, "NOVEL", "PLANNED", 2)
            assertFalse(page.hasMore)
            val item = page.items.single()
            assertEquals(77.01f, item.item.score)
            assertEquals(9.1f, item.entry.score)
            assertEquals("considering", item.entry.remoteStatus)
        }
    }

    @Test
    fun `explicit edit never rewrites chapter remote state or other fields that were not selected`() = runTest {
        val session = TrackingSession(8, access, userId = subject)
        var reads = 0
        var writes = 0
        HttpClient(MockEngine { req ->
            assertEquals("/v1/my/library/1995", req.url.encodedPath)
            if (req.method == HttpMethod.Get) {
                reads++
                respond("""{"data":{"id":99,"series_id":1995,"user_id":"$subject",
                    "state":"considering","progress_chapter":16.5,"rating":${if (writes == 0) "91" else "null"},
                    "note":"Untouched"}}""")
            } else {
                assertEquals(HttpMethod.Patch, req.method)
                assertEquals("""{"rating":null}""", (req.body as TextContent).text)
                writes++
                respond("""{"data":true}""")
            }
        }).use { client ->
            val api = MangaBakaAccountProtocol(client, config)
            assertEquals(0f, api.edit(session, 1995, score = 0f)?.score)
        }
        assertEquals(2, reads)
        assertEquals(1, writes)
    }

    @Test
    fun `app account entry point rejects wrong callback then identifies creates and revokes via documented routes`() = runTest {
        var requests = 0
        HttpClient(MockEngine { req ->
            requests++
            when (requests) {
                1 -> {
                    assertEquals("/auth/oauth2/token", req.url.encodedPath)
                    assertTrue("code=one-time-test-code" in (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
                    respond("""{"access_token":"$access","token_type":"Bearer","refresh_token":"fixture-revoke"}""")
                }
                2 -> respond("""{"sub":"$subject","preferred_username":"User"}""")
                3, 4 -> {
                    assertEquals(HttpMethod.Get, req.method)
                    assertEquals("/v1/my/library/1995", req.url.encodedPath)
                    respond("{}", HttpStatusCode.NotFound)
                }
                5 -> {
                    assertEquals(HttpMethod.Post, req.method)
                    assertEquals("""{"state":"reading","progress_chapter":2}""", (req.body as TextContent).text)
                    respond("""{"data":true}""", HttpStatusCode.Created)
                }
                6 -> respond("""{"data":{"id":99,"series_id":1995,"user_id":"$subject","state":"reading","progress_chapter":2}}""")
                7 -> {
                    assertEquals("/auth/oauth2/revoke", req.url.encodedPath)
                    val form = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    assertTrue("token=fixture-revoke" in form)
                    assertFalse("client_secret" in form)
                    respond("")
                }
                else -> error("unexpected network interaction")
            }
        }).use { client ->
            val api = TrackingAccountApi(client, emptyMap(), config.clientId, config.redirect)
            assertEquals("S256", Url(api.authorizationUrl(8, state, verifier)).parameters["code_challenge_method"])
            val query = "?iss=https%3A%2F%2Fmangabaka.org%2Fauth&code=one-time-test-code&state=$state"
            assertTrue(runCatching { api.authorizeMangaBakaCallback("kototoro://wrong$query", state, verifier) }.isFailure)
            val session = api.authorizeMangaBakaCallback(config.redirect + query, state, verifier)
            assertNull(api.entry(session, 1995, "MANGA"))
            assertEquals(2, api.update(session, "MANGA", TrackingEntry(1995, status = "READING", progress = 2), false).progress)
            api.revokeMangaBaka(session)
        }
        assertEquals(7, requests)
    }

    @Test
    fun `credentials are never sent to a redirect or wrong service`() = runTest {
        var requests = 0
        HttpClient(MockEngine { req ->
            requests++
            assertEquals("api.mangabaka.org", req.url.host)
            respond("{}", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://example.invalid"))
        }).use { client ->
            val api = MangaBakaAccountProtocol(client, config)
            assertTrue(runCatching { api.advance(TrackingSession(3, access, userId = subject), 1995, 17) }.isFailure)
            assertTrue(runCatching { api.advance(TrackingSession(8, access, userId = subject), 1995, 17) }.isFailure)
        }
        assertEquals(1, requests)
    }
}
