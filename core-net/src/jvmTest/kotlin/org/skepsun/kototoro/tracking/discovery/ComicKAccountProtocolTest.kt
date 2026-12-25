package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ComicKAccountProtocolTest {
    private val hid = "CzcseUMi"
    private val key = ComicKTitleId.encode(hid)
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val state = "fixture-state-of-reasonable-length"
    private val config = ComicKOAuthConfig("fixture-client")
    private val account = "12345678-1234-4123-8123-123456789abc"
    private val session = TrackingSession(11, "access", "refresh", account, "Reader",
        grantedScopes = "library:read library:write offline_access")

    @Test
    fun `legacy positive key is bijective and rejects incompatible opaque HIDs`() {
        val values = listOf("A", "AA", "AAAAAAAA", "CzcseUMi", "LEBXou_a", "0FiLFYD1",
            "__________", "----------", "aBc-123_")
        assertEquals(values.size, values.map(ComicKTitleId::encode).distinct().size)
        values.forEach {
            assertTrue(ComicKTitleId.encode(it) > 0)
            assertEquals(it, ComicKTitleId.decode(ComicKTitleId.encode(it)))
        }
        for (bad in listOf("", "a/b", "a+b", "a".repeat(11), "a".repeat(64), "á")) {
            assertThrows(IllegalArgumentException::class.java) { ComicKTitleId.encode(bad) }
        }
        for (bad in listOf(0L, -1L, 1L, 2L, Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { ComicKTitleId.decode(bad) }
        }
    }

    @Test
    fun `OAuth uses S256 exact native or loopback callback and one validated state`() {
        for (redirect in listOf(ComicKOAuth.REDIRECT_URI, ComicKOAuth.DESKTOP_REDIRECT_URI)) {
            val conf = ComicKOAuthConfig("fixture-client", redirect)
            val params = Url(ComicKOAuth.url(conf, state, verifier)).parameters
            assertEquals(redirect, params["redirect_uri"])
            assertEquals(ComicKOAuth.RESOURCE, params["resource"])
            assertEquals("S256", params["code_challenge_method"])
            assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", params["code_challenge"])
            assertNull(params["client_secret"])
            val callback = "$redirect?code=one&state=$state"
            assertEquals("one", ComicKOAuth.callback(conf, callback, state))
            for (bad in listOf(callback.replace("/oauth/comick", "/oauth/other"), "$callback&code=double",
                "$callback&state=$state", "$callback&error=access_denied", "$callback#fragment")) {
                assertThrows(IllegalArgumentException::class.java) { ComicKOAuth.callback(conf, bad, state) }
            }
        }
    }

    @Test
    fun `profile preserves opaque account id and read-only grants refresh with rotation`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            when (requests) {
                1, 3 -> {
                    assertEquals("comick.dev", request.url.host)
                    val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    assertTrue(body.contains("client_id=fixture-client"))
                    assertFalse(body.contains("client_secret"))
                    assertTrue(body.contains("resource="))
                    assertNull(request.headers[HttpHeaders.Authorization])
                    if (requests == 1) respond("""{"access_token":"access","token_type":"Bearer",
                        "scope":"library:read offline_access","refresh_token":"refresh"}""")
                    else respond("""{"access_token":"access2","token_type":"Bearer",
                        "scope":"library:read offline_access","refresh_token":"refresh2"}""")
                }
                2 -> {
                    assertEquals("/integrations/v1/me", request.url.encodedPath)
                    assertEquals("Bearer access", request.headers[HttpHeaders.Authorization])
                    respond("""{"id":"$account","username":"Reader"}""")
                }
                else -> error("unexpected HTTP call")
            }
        }).use { client ->
            val api = ComicKAccountProtocol(client, config)
            val first = api.authorize("code", verifier)
            assertEquals(account, first.userId)
            assertFalse(first.canWriteComick)
            val refreshed = api.refresh(first)
            assertEquals("refresh2", refreshed.refreshToken)
            assertEquals(account, refreshed.userId)
            assertFalse(refreshed.canWriteComick)
        }
        assertEquals(3, requests)
    }

    @Test
    fun `exact progress retains decimal explicit zero nonnumeric or unknown and ignores continue pointer`() {
        for (raw in listOf("\"12.5\"", "\"0\"", "\"Prologue\"", "null")) {
            val value = ComicKAccountProtocol.parseEntry(row(raw), key, "MANGA")
            assertEquals(raw.takeIf { it != "null" }?.trim('"'), value.rawProgress)
            assertEquals("2.5", value.rawVolume)
            assertEquals(hid, value.rawHid)
            assertEquals(0, value.progress)
            assertEquals(8.5f, value.score)
        }
        val unknown = ComicKAccountProtocol.parseEntry(row("null", missing = true), key, "MANGA")
        assertNull(unknown.rawProgress)
        assertNull(unknown.rawVolume)
        assertThrows(IllegalArgumentException::class.java) { ComicKAccountProtocol.parseEntry(row("12"), key) }
    }

    @Test
    fun `manual progress patches exact string and keeps volume score and status out of payload`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals("/integrations/v1/me/library/$hid", request.url.encodedPath)
            assertEquals("Bearer access", request.headers[HttpHeaders.Authorization])
            when (request.method) {
                HttpMethod.Get -> respond("""{"data":${row("\"12.5\"")}}""")
                HttpMethod.Patch -> {
                    val payload = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    assertEquals(setOf("progress"), payload.keys)
                    assertEquals("13.5", payload.obj("progress").str("number"))
                    assertEquals("2.5", payload.obj("progress").str("volume"))
                    respond("""{"data":${row("\"13.5\"")}}""")
                }
                else -> error("Unexpected request")
            }
        }).use { client ->
            val api = ComicKAccountProtocol(client)
            val result = api.edit(session, key, progress = "13.5")
            assertEquals("13.5", result?.rawProgress)
            assertEquals(8.5f, result?.score)
        }
        assertEquals(2, requests)
    }

    @Test
    fun `read-only grant cannot write and nonmatching HID is rejected`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Get, request.method)
            respond("""{"data":${row("\"12.5\"")}}""")
        }).use { client ->
            val api = ComicKAccountProtocol(client)
            val readonly = session.copy(grantedScopes = "library:read")
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking { api.edit(readonly, key, status = "COMPLETED") }
            }
            assertThrows(IllegalArgumentException::class.java) {
                ComicKAccountProtocol.parseEntry(row("\"0\""), ComicKTitleId.encode("LEBXou_a"))
            }
        }
        assertEquals(1, requests)
    }

    @Test
    fun `account list cursor stays exact and scope filter remains identical`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals("/integrations/v1/me/library", request.url.encodedPath)
            assertEquals("manga", request.url.parameters["media_type"])
            assertNull(request.url.parameters["status"])
            if (requests == 1) {
                assertNull(request.url.parameters["cursor"])
                respond("""{"data":[${row("\"0\"")}],"next_cursor":"opaque+=token"}""")
            } else {
                assertEquals("opaque+=token", request.url.parameters["cursor"])
                respond("""{"data":[],"next_cursor":null}""")
            }
        }).use { client ->
            val api = ComicKAccountProtocol(client)
            val first = api.collection(session, "MANGA", "ALL", 1)
            assertTrue(first.hasMore)
            assertEquals("0", first.items.single().entry.rawProgress)
            assertNull(first.items.single().item.totalChapters)
            assertFalse(api.collection(session, "MANGA", "ALL", 2).hasMore)
        }
        assertEquals(2, requests)
    }

    @Test
    fun `public ComicK charts use actual manga shape and no fabricated video sections`() = runTest {
        var requests = 0
        val comic = """{"hid":"$hid","slug":"one-piece","title":"One Piece","content_rating":"safe",
            "md_titles":[{"title":"ワンピース","lang":"ja","is_default":false}]}"""
        HttpClient(MockEngine { request ->
            requests++
            assertEquals("/top", request.url.encodedPath)
            assertEquals("false", request.url.parameters["accept_mature_content"])
            respond("""{"rank":[$comic],"trending":{"7":[$comic]}}""")
        }).use { client ->
            val api = PublicTrackingApi(client)
            val page = api.sectionPage(PublicTrackingSite.COMICK, "MANGA", TrackingQuery(TrackingSectionIds.POPULAR))
            val item = page.items.single()
            assertEquals(hid, item.rawHid)
            assertEquals("ワンピース", item.titleVariants["ja"])
            assertNull(item.totalChapters)
            assertFalse(page.hasMore)
            assertEquals(item, api.comickDetails(item.remoteId))
            assertFalse(api.supportsSection(PublicTrackingSite.COMICK, "VIDEO", TrackingSectionIds.POPULAR))
            assertEquals(item, api.sectionPage(PublicTrackingSite.COMICK, "MANGA", TrackingQuery(TrackingSectionIds.WEEKLY)).items.single())
            assertTrue(api.sectionPage(PublicTrackingSite.COMICK, "MANGA", TrackingQuery(TrackingSectionIds.WEEKLY, page = 2)).items.isEmpty())
        }
        assertEquals(2, requests)
    }

    @Test
    fun `a non-ASCII slug is encoded and a malformed row does not hide the rest of a chart`() = runTest {
        HttpClient(MockEngine {
            respond("""{"rank":[],"trending":{"7":[
                {"hid":"k1yI50cb","slug":"즉사기-들고","title":"Insta-Kill"},
                {"hid":"${"a".repeat(20)}","slug":"long","title":"Long HID"},
                {"hid":"LEBXou_a","slug":"../escape","title":"Bad slug"},
                {"hid":"$hid","slug":"one-piece","title":"One Piece"}]}}""")
        }).use { client ->
            val items = PublicTrackingApi(client)
                .sectionPage(PublicTrackingSite.COMICK, "MANGA", TrackingQuery(TrackingSectionIds.WEEKLY)).items
            assertEquals(listOf("k1yI50cb", hid), items.map { it.rawHid })
            assertEquals("https://comick.dev/comic/%EC%A6%89%EC%82%AC%EA%B8%B0-%EB%93%A4%EA%B3%A0", items.first().url)
        }
    }

    @Test
    fun `an unsupported HID is skipped in the account list instead of failing it`() = runTest {
        val long = JsonObject(row("\"1\"") + ("hid" to JsonPrimitive("a".repeat(20))))
        HttpClient(MockEngine { respond("""{"data":[$long,${row("\"2\"")}],"next_cursor":null}""") }).use { client ->
            val page = ComicKAccountProtocol(client).collection(session, "MANGA", "ALL", 1)
            assertEquals(listOf(hid), page.items.map { it.entry.rawHid })
        }
    }

    private fun row(number: String, missing: Boolean = false): JsonObject = Json.parseToJsonElement(
        """{"hid":"$hid","slug":"one-piece","title":"One Piece","media_type":"manga","status":1,"rating":8.5,
            "url":"https://comick.dev/comic/one-piece","last_released_number":"999","total_units":999,
            "continue_entry":{"number":"13","unit":"chapter"},
            "progress":${if (missing) "null" else """{"number":$number,"volume":"2.5","unit":"chapter"}"""}}"""
    ).jsonObject
}
