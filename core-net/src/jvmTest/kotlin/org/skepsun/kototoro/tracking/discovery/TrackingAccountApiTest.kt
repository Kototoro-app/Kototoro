package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrackingAccountApiTest {
    private val configs = (1..7).associateWith { TrackingClientConfig("client-$it", "secret-$it") } +
        (9 to TrackingClientConfig("tmdb-key"))

    @Test
    fun `reader report does not roll back a tracker after importing chapter twelve`() =
        readerReport(target = 8, firstProgress = 12, expectReads = 1)

    @Test
    fun `reader report does not send an equal count`() =
        readerReport(target = 12, firstProgress = 12, expectReads = 1)

    @Test
    fun `reader report advances to thirteen with only a progress mutation`() =
        readerReport(target = 13, firstProgress = 12, expectReads = 2, expectWrite = true)

    @Test
    fun `reader report refuses an entry replaced before reporting`() =
        readerReport(target = 13, firstProgress = 12, firstEntry = 81, expectReads = 1)

    @Test
    fun `reader report refuses a changed revision on the final read`() =
        readerReport(target = 13, firstProgress = 12, secondRevision = 5, expectReads = 2)

    @Test
    fun `reader report refuses a binding or account change immediately before upload`() =
        readerReport(target = 13, firstProgress = 12, expectReads = 2, staleBeforeWrite = true)

    @Test
    fun `reader report rejects a token whose viewer differs from the captured account`() =
        readerReport(target = 13, firstProgress = 12, viewer = 2, expectReads = 1)

    @Test
    fun `reader report holds when the remote progress is unknown`() =
        readerReport(target = 13, firstProgress = null, expectReads = 1)

    private fun readerReport(
        target: Int,
        firstProgress: Int?,
        firstEntry: Int = 80,
        secondRevision: Int = 4,
        viewer: Int = 1,
        expectReads: Int,
        expectWrite: Boolean = false,
        staleBeforeWrite: Boolean = false,
    ) = runTest {
        var reads = 0
        var writes = 0
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
            val query = json(request.body.toByteArray().decodeToString()).str("query").orEmpty()
            if (query.startsWith("mutation")) {
                writes++
                assertTrue(expectWrite)
                assertTrue(query.contains("SaveMediaListEntry(id: 80, progress: 13)"))
                assertFalse(query.contains("status"))
                assertFalse(query.contains("score"))
                assertFalse(query.contains("notes"))
                respondJson("""{"data":{"SaveMediaListEntry":{"id":80,"userId":1,"mediaId":42,"progress":13,"updatedAt":6}}}""")
            } else {
                reads++
                val revision = if (reads == 1) 4 else secondRevision
                respondJson("""{"data":{"Viewer":{"id":$viewer},"MediaList":{"id":$firstEntry,"userId":1,"mediaId":42,"progress":$firstProgress,"updatedAt":$revision}}}""")
            }
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val written = api.reportAniListProgress(TrackingSession(2, "token", userId = "1"), 42, 80, target) {
                !staleBeforeWrite || reads == 0
            }
            assertEquals(expectWrite, written)
            assertEquals(expectReads, reads)
            assertEquals(if (expectWrite) 1 else 0, writes)
        } finally {
            client.close()
        }
    }

    @Test
    fun `manual tracking creates entries in every service and an absent rating remains unrated`() = runTest {
        for (service in 1..7) {
            val calls = mutableListOf<String>()
            val client = HttpClient(MockEngine { request ->
                val path = request.url.encodedPath
                calls += path
                assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
                when (service) {
                    1 -> {
                        val rate = json(request.body.toByteArray().decodeToString()).obj("user_rate")
                        assertEquals("watching", rate.str("status"))
                        assertEquals("Anime", rate.str("target_type"))
                        assertEquals(12, rate.integer("episodes"))
                        respondJson("""{"id":80,"status":"watching","episodes":12,"score":0}""")
                    }
                    2 -> respondJson("""{"data":{"SaveMediaListEntry":{"id":80,"status":"CURRENT","progress":12,"score":0}}}""")
                    3 -> {
                        val form = parseQueryString(request.body.toByteArray().decodeToString())
                        assertEquals("watching", form["status"])
                        assertEquals("12", form["num_watched_episodes"])
                        respondJson("{}")
                    }
                    4 -> {
                        val data = json(request.body.toByteArray().decodeToString()).obj("data")
                        assertEquals("42", data.obj("relationships").obj("anime").obj("data").str("id"))
                        assertEquals("1", data.obj("relationships").obj("user").obj("data").str("id"))
                        assertEquals(JsonNull, data.obj("attributes")["ratingTwenty"])
                        respondJson("""{"data":{"id":"80","attributes":{"status":"current","progress":12}}}""")
                    }
                    5 -> {
                        if (path.endsWith("/episodes")) {
                            if (request.method == HttpMethod.Get) {
                                respondJson("""{"data":[{"episode":{"id":101,"sort":1},"type":0}]}""")
                            } else {
                                val body = json(request.body.toByteArray().decodeToString())
                                assertEquals(2, body.integer("type"))
                                assertEquals(listOf(101), body.arr("episode_id").map { it.jsonPrimitive.int })
                                respondJson("{}")
                            }
                        } else {
                            val body = json(request.body.toByteArray().decodeToString())
                            assertEquals(3, body.integer("type"))
                            assertNull(body["ep_status"])
                            respondJson("{}")
                        }
                    }
                    6 -> if (path.endsWith("/rating")) respondJson("{}", HttpStatusCode.NotFound) else respondJson("{}")
                    else -> if (path.endsWith("/ratings/remove")) respondJson("""{"not_found":{"shows":[{"ids":{"simkl":42}}]}}""")
                        else respondJson("{}")
                }
            })
            try {
                val value = TrackingAccountApi(client, configs).update(TrackingSession(service, "token", userId = "1"),
                    if (service == 6) "MANGA" else "VIDEO", TrackingEntry(42, status = "READING", progress = 12), false)
                assertEquals("READING", value.status)
                assertEquals(12, value.progress)
                assertEquals(0f, value.score)
                assertTrue(calls.isNotEmpty())
            } finally { client.close() }
        }
    }

    @Test
    fun `refresh rotates tokens without losing the verified account identity`() = runTest {
        val client = HttpClient(MockEngine { request ->
            val fields = parseQueryString(request.body.toByteArray().decodeToString())
            assertEquals("refresh_token", fields["grant_type"])
            assertEquals("previous-refresh", fields["refresh_token"])
            respondJson("""{"access_token":"new-token","refresh_token":"rotated-refresh"}""")
        })
        try {
            val previous = TrackingSession(2, "old-token", "previous-refresh", "42", "Reader")
            val result = TrackingAccountApi(client, configs).refresh(previous)
            assertEquals(previous.copy(accessToken = "new-token", refreshToken = "rotated-refresh"), result)
        } finally { client.close() }
    }

    @Test
    fun `SIMKL logical failure is not acknowledged as a successful progress write`() = runTest {
        val client = HttpClient(MockEngine {
            respondJson("""{"not_found":{"shows":[{"ids":{"simkl":42}}]}}""")
        })
        try {
            org.junit.jupiter.api.assertThrows<IllegalStateException> {
                kotlinx.coroutines.runBlocking {
                    TrackingAccountApi(client, configs).advance(TrackingSession(7, "token", userId = "1"),
                        "VIDEO", TrackingEntry(42, progress = 1), 2)
                }
            }
        } finally { client.close() }
    }

    @Test
    fun `OAuth binds state redirect and MAL verifier to the registered client`() = runTest {
        val client = HttpClient(MockEngine { error("Authorization URL must not make a request") })
        try {
            val api = TrackingAccountApi(client, configs)
            for ((service, host) in mapOf(1 to "shikimori-auth", 2 to "anilist-auth", 3 to "mal-auth", 5 to "bangumi-auth", 7 to "simkl-auth")) {
                val url = Url(api.authorizationUrl(service, "random-state", "x".repeat(64)))
                assertEquals("random-state", url.parameters["state"])
                assertEquals("kototoro://$host", url.parameters["redirect_uri"])
                assertEquals("client-$service", url.parameters["client_id"])
                assertNull(url.parameters["client_secret"])
                if (service == 3) assertEquals("x".repeat(64), url.parameters["code_challenge"])
            }
        } finally { client.close() }
    }

    @Test
    fun `password login verifies identity and never retains the password`() = runTest {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/token")) {
                val form = parseQueryString(request.body.toByteArray().decodeToString())
                assertEquals("correct;with&symbols", form["password"])
                respondJson("""{"access_token":"test-token","refresh_token":"refresh"}""")
            } else {
                assertEquals("Bearer test-token", request.headers[HttpHeaders.Authorization])
                respondJson("""{"data":[{"id":"42","attributes":{"name":"Reader"}}]}""")
            }
        })
        try {
            val session = TrackingAccountApi(client, configs).login(4, "me@example.invalid", "correct;with&symbols")
            assertEquals("42", session.userId)
            assertEquals("Reader", session.username)
            assertFalse(Json.encodeToString(session).contains("correct"))
        } finally { client.close() }
    }

    @Test
    fun `automatic advance sends only progress for each service and preserves the returned record`() = runTest {
        for (service in 1..7) {
            var calls = 0
            val client = HttpClient(MockEngine { request ->
                calls++
                assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
                val text = request.body.toByteArray().decodeToString()
                assertFalse(text.contains("secret note"))
                assertFalse(text.contains("rating"))
                assertFalse(text.contains("score"))
                when (service) {
                    1 -> assertEquals("""{"user_rate":{"episodes":12}}""", text)
                    2 -> {
                        val query = json(text).str("query")!!
                        assertTrue(query.contains("progress: 12")); assertFalse(query.contains("status:"))
                    }
                    3 -> assertEquals("num_watched_episodes=12", text)
                    4 -> assertEquals(setOf("progress"), json(text).obj("data").obj("attributes").keys)
                    5 -> assertEquals("""{"ep_status":12}""", text)
                    6 -> assertEquals("POST", request.method.value)
                    7 -> {
                        val show = json(text).arr("shows").single().jsonObject
                        assertEquals(listOf(11, 12), show.arr("episodes").map { it.jsonObject.integer("number") })
                        assertNull(show["to"]); assertNull(show["status"])
                    }
                }
                if (service == 2) respondJson("""{"data":{"SaveMediaListEntry":{"id":80}}}""") else respondJson("{}")
            })
            try {
                val before = TrackingEntry(42, 80, "COMPLETED", 10, 9f, "secret note")
                val after = TrackingAccountApi(client, configs).advance(TrackingSession(service, "token", userId = "1"),
                    if (service == 5 || service == 6) "MANGA" else "VIDEO", before, 12)
                assertEquals(before.copy(progress = 12), after)
                assertEquals(1, calls)
            } finally { client.close() }
        }
    }

    @Test
    fun `manual AniList update uses raw score independently of account score format and escapes notes`() = runTest {
        val client = HttpClient(MockEngine { request ->
            val query = json((request.body as TextContent).text).str("query")!!
            assertTrue(query.contains("scoreRaw: 80"))
            assertTrue(query.contains(JsonPrimitive("line\n\"quoted\"").toString()))
            respondJson("""{"data":{"SaveMediaListEntry":{"id":80,"status":"CURRENT","progress":12,"score":8,"notes":"ok"}}}""")
        })
        try {
            val result = TrackingAccountApi(client, configs).update(TrackingSession(2, "token", userId = "1"), "MANGA",
                TrackingEntry(42, status = "READING", progress = 12, score = 8f, note = "line\n\"quoted\""), true)
            assertEquals(8f, result.score)
            assertEquals("READING", result.status)
        } finally { client.close() }
    }

    @Test
    fun `missing Bangumi collection is distinct from unauthorized access`() = runTest {
        val client = HttpClient(MockEngine { request ->
            respondJson("{}", if (request.url.encodedPath.endsWith("/42")) HttpStatusCode.NotFound else HttpStatusCode.Unauthorized)
        })
        try {
            val api = TrackingAccountApi(client, configs)
            assertNull(api.entry(TrackingSession(5, "token", userId = "1"), 42, "MANGA"))
            org.junit.jupiter.api.assertThrows<io.ktor.client.plugins.ClientRequestException> {
                kotlinx.coroutines.runBlocking { api.entry(TrackingSession(5, "token", userId = "1"), 43, "MANGA") }
            }
        } finally { client.close() }
    }

    @Test
    fun `Bangumi video sync omits ep_status on collection and updates episodes via episode endpoint`() = runTest {
        val calls = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val text = if (request.method == HttpMethod.Get) "" else request.body.toByteArray().decodeToString()
            calls += "${request.method.value} $path $text".trim()
            when {
                path == "/v0/users/-/collections/42" -> {
                    val body = json(text)
                    assertEquals(3, body.integer("type"))
                    assertNull(body["ep_status"])
                    assertNull(body["rate"])
                    assertNull(body["comment"])
                    respondJson("{}")
                }
                path == "/v0/users/-/collections/42/episodes" && request.method == HttpMethod.Get ->
                    respondJson("""{"data":[{"episode":{"id":10,"sort":1},"type":2},{"episode":{"id":11,"sort":2},"type":0},{"episode":{"id":12,"sort":3},"type":0}]}""")
                path == "/v0/users/-/collections/42/episodes" && request.method == HttpMethod.Patch ->
                    respondJson("{}")
                else -> error("Unexpected request: ${request.method.value} $path")
            }
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val session = TrackingSession(5, "token", userId = "1", accountHandle = "sai")
            api.update(session, "VIDEO", TrackingEntry(42, status = "READING", progress = 2), false)
            assertEquals("POST /v0/users/-/collections/42 {\"type\":3}", calls[0])
            assertTrue(calls[1].startsWith("GET /v0/users/-/collections/42/episodes"))
            assertEquals("PATCH /v0/users/-/collections/42/episodes {\"episode_id\":[11],\"type\":2}", calls[2])

            calls.clear()
            api.advance(session, "VIDEO", TrackingEntry(42, status = "READING", progress = 1), 3)
            assertTrue(calls[0].startsWith("GET /v0/users/-/collections/42/episodes"))
            assertEquals("PATCH /v0/users/-/collections/42/episodes {\"episode_id\":[11,12],\"type\":2}", calls[1])
        } finally { client.close() }
    }

    @Test
    fun `Bangumi entry falls back to username from me when legacy session only has numeric UID`() = runTest {
        val paths = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            paths += path
            when (path) {
                "/v0/users/1/collections/42" -> respondJson("""{"title":"Not Found"}""", HttpStatusCode.NotFound)
                "/v0/me" -> respondJson("""{"id":1,"username":"sai","nickname":"Sai"}""")
                "/v0/users/sai/collections/42" -> respondJson("""{"subject_id":42,"type":3,"ep_status":5,"rate":8,"comment":"good"}""")
                else -> error("Unexpected path: $path")
            }
        })
        try {
            val entry = TrackingAccountApi(client, configs).entry(TrackingSession(5, "token", userId = "1"), 42, "VIDEO")
            assertNotNull(entry)
            assertEquals("READING", entry!!.status)
            assertEquals(5, entry.progress)
            assertEquals(8f, entry.score)
            assertEquals(listOf("/v0/users/1/collections/42", "/v0/me", "/v0/users/sai/collections/42"), paths)
        } finally { client.close() }
    }

    @Test
    fun `MangaUpdates reads array lists and preserves an existing user rating`() = runTest {
        val client = HttpClient(MockEngine { request ->
            respondJson(when {
                request.url.encodedPath.endsWith("/lists") -> """[{"list_id":0,"type":"read"}]"""
                request.url.encodedPath.endsWith("/search") -> """{"results":[{"record":{"series":{"id":42},"status":{"chapter":12}}}]}"""
                else -> """{"rating":9}"""
            })
        })
        try {
            val entry = TrackingAccountApi(client, configs).entry(TrackingSession(6, "token", userId = "1"), 42, "MANGA")!!
            assertEquals("READING", entry.status); assertEquals(9f, entry.score); assertEquals(12, entry.progress)
        } finally { client.close() }
    }

    @Test
    fun `unsupported media and invalid progress fail before any write`() = runTest {
        val client = HttpClient(MockEngine { error("Must not send a write") })
        try {
            val api = TrackingAccountApi(client, configs)
            for (entry in listOf(TrackingEntry(0), TrackingEntry(42, progress = -1), TrackingEntry(42, score = Float.NaN))) {
                org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                    kotlinx.coroutines.runBlocking { api.update(TrackingSession(2, "token"), "MANGA", entry, true) }
                }
            }
            org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                kotlinx.coroutines.runBlocking { api.update(TrackingSession(7, "token"), "MANGA", TrackingEntry(42), false) }
            }
        } finally { client.close() }
    }

    @Test
    fun `TMDB sign-in turns the approved request token into a session and reads the account`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("tmdb-key", request.url.parameters["api_key"])
            assertNull(request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/3/authentication/token/new" -> respondJson("""{"success":true,"request_token":"req-token"}""")
                "/3/authentication/session/new" -> {
                    assertEquals("POST", request.method.value)
                    assertEquals("approved-token", json(request.body.toByteArray().decodeToString()).str("request_token"))
                    respondJson("""{"success":true,"session_id":"sess-1"}""")
                }
                "/3/account" -> {
                    assertEquals("sess-1", request.url.parameters["session_id"])
                    respondJson("""{"id":77,"username":"","name":"Viewer","avatar":{"gravatar":{"hash":"abc"},"tmdb":{"avatar_path":"/me.jpg"}}}""")
                }
                else -> error("Unexpected ${request.url}")
            }
        })
        try {
            val api = TrackingAccountApi(client, configs)
            assertEquals("https://www.themoviedb.org/authenticate/req-token?redirect_to=kototoro://tmdb-auth",
                api.authorizationUrl(9, "state", "verifier"))
            val session = api.authorize(9, "approved-token", "")
            assertEquals(TrackingSession(9, "sess-1", null, "77", "Viewer", "https://image.tmdb.org/t/p/w185/me.jpg"), session)
        } finally { client.close() }
    }

    @Test
    fun `AniList profile lookup fills the avatar of a session saved without one`() = runTest {
        val client = HttpClient(MockEngine {
            respondJson("""{"data":{"Viewer":{"id":9,"name":"me","avatar":{"large":"https://s4.anilist.co/a.png"}}}}""")
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val saved = TrackingSession(2, "token", "refresh", "9", "me")
            assertEquals(
                saved.copy(avatarUrl = "https://s4.anilist.co/a.png"),
                api.profile(saved),
            )
        } finally { client.close() }
    }

    @Test
    fun `TMDB avatar falls back to gravatar and failures never expose the key or session`() = runTest {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath == "/3/account") respondJson("""{"id":5,"username":"me","avatar":{"gravatar":{"hash":"abc"},"tmdb":{"avatar_path":null}}}""")
            else respondJson("""{"status_message":"Invalid"}""", HttpStatusCode.Unauthorized)
        })
        try {
            val api = TrackingAccountApi(client, configs)
            assertEquals("https://www.gravatar.com/avatar/abc", api.connectToken(9, "sess-1").avatarUrl)
            val error = org.junit.jupiter.api.assertThrows<RedactedResponseException> {
                kotlinx.coroutines.runBlocking { api.entry(TrackingSession(9, "sess-1", userId = "5"), 84, "VIDEO") }
            }
            assertEquals(401, error.response.status.value)
            assertFalse(error.message.contains("tmdb-key")); assertFalse(error.message.contains("sess-1"))
        } finally { client.close() }
    }

    @Test
    fun `TMDB maps watchlist to planned and ratings to completed for movies and shows`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("sess", request.url.parameters["session_id"])
            respondJson(when (request.url.encodedPath) {
                "/3/account/5/watchlist/movies" -> """{"results":[{"id":10,"title":"电影"}],"total_pages":1}"""
                "/3/account/5/watchlist/tv" -> """{"results":[{"id":20,"name":"剧集"}],"total_pages":1}"""
                "/3/account/5/rated/movies" -> """{"results":[{"id":11,"title":"评分电影","rating":8.5}]}"""
                "/3/movie/10/account_states" -> """{"id":10,"rated":false,"watchlist":true}"""
                "/3/tv/20/account_states" -> """{"id":20,"rated":{"value":7.5},"watchlist":false}"""
                "/3/movie/12/account_states" -> """{"id":12,"rated":false,"watchlist":false}"""
                else -> error("Unexpected ${request.url}")
            })
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val session = TrackingSession(9, "sess", userId = "5")
            val planned = api.collection(session, "VIDEO", "PLANNED", 1)
            assertEquals(listOf(20L, 41L), planned.map { it.item.remoteId })
            assertEquals(listOf("movie", "tv"), planned.map { it.item.remoteType })
            assertTrue(planned.all { it.entry.status == "PLANNED" && it.entry.score == 0f })
            val rated = api.collection(session, "VIDEO_MOVIE", "COMPLETED", 1).single()
            assertEquals(22L, rated.item.remoteId); assertEquals(8.5f, rated.entry.score); assertEquals("COMPLETED", rated.entry.status)
            assertTrue(api.collection(session, "VIDEO", "READING", 1).isEmpty())
            assertEquals("PLANNED", api.entry(session, 20, "VIDEO")!!.status)
            api.entry(session, 41, "VIDEO_TV")!!.let { assertEquals("COMPLETED", it.status); assertEquals(7.5f, it.score) }
            assertNull(api.entry(session, 24, "VIDEO"))
        } finally { client.close() }
    }

    @Test
    fun `TMDB update toggles the watchlist, rounds ratings to half steps and ignores progress and notes`() = runTest {
        val calls = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val body = request.body.toByteArray().decodeToString()
            calls += "${request.method.value} ${request.url.encodedPath} $body"
            if (request.method == HttpMethod.Delete) respondJson("{}", HttpStatusCode.NotFound) else respondJson("""{"success":true}""")
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val session = TrackingSession(9, "sess", userId = "5")
            val planned = api.update(session, "VIDEO", TrackingEntry(41, status = "PLANNED", progress = 3, score = 7.3f, note = "n"), false)
            assertEquals(TrackingEntry(41, status = "PLANNED", score = 7.5f, remoteStatus = "watchlist"), planned)
            assertEquals("""POST /3/account/5/watchlist {"media_type":"tv","media_id":20,"watchlist":true}""", calls[0])
            assertEquals("""POST /3/tv/20/rating {"value":7.5}""", calls[1])
            calls.clear()
            api.update(session, "VIDEO", TrackingEntry(20, status = "COMPLETED", score = 0.1f), true)
            assertEquals("""POST /3/account/5/watchlist {"media_type":"movie","media_id":10,"watchlist":false}""", calls[0])
            assertEquals("""POST /3/movie/10/rating {"value":0.5}""", calls[1])
            calls.clear()
            api.update(session, "VIDEO", TrackingEntry(20, status = "DROPPED"), true)
            assertTrue(calls[1].startsWith("DELETE /3/movie/10/rating"))
            calls.clear()
            assertEquals(TrackingEntry(20, progress = 1), api.advance(session, "VIDEO", TrackingEntry(20, progress = 1), 2))
            assertTrue(calls.isEmpty())
        } finally { client.close() }
    }

    @Test
    fun `personalized recommendations are limited to supported sites and kinds`() {
        val api = TrackingAccountApi(HttpClient(MockEngine { error("no request") }), configs)
        for (kind in listOf("VIDEO", "MANGA", "NOVEL")) assertTrue(api.supportsPersonalizedRecommendations(2, kind))
        assertTrue(api.supportsPersonalizedRecommendations(3, "VIDEO"))
        assertFalse(api.supportsPersonalizedRecommendations(3, "MANGA"))
        assertTrue(api.supportsPersonalizedRecommendations(9, "VIDEO"))
        assertFalse(api.supportsPersonalizedRecommendations(9, "NOVEL"))
        for (service in listOf(1, 4, 5, 6, 7, 10)) assertFalse(api.supportsPersonalizedRecommendations(service, "VIDEO"))
    }

    @Test
    fun `MAL suggestions page with offsets and report more from paging next`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("/v2/anime/suggestions", request.url.encodedPath)
            assertEquals("20", request.url.parameters["offset"])
            assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
            respondJson("""{"data":[{"node":{"id":1,"title":"A","main_picture":{"large":"https://img/a.jpg"},"mean":8.1,
                "start_date":"2020-04-01","num_episodes":12}},{"node":{"id":1,"title":"A"}},{"node":{"id":2,"title":"B"}}],
                "paging":{"next":"https://api.myanimelist.net/v2/anime/suggestions?offset=40"}}""")
        })
        try {
            val page = TrackingAccountApi(client, configs).personalizedRecommendations(TrackingSession(3, "token"), "VIDEO", 2)
            assertEquals(listOf(1L, 2L), page.items.map { it.remoteId })
            assertEquals(2020, page.items.first().year); assertEquals(12, page.items.first().totalChapters)
            assertTrue(page.hasMore)
        } finally { client.close() }
    }

    @Test
    fun `AniList recommendations keep the requested kind and skip works already on the list`() = runTest {
        val client = HttpClient(MockEngine { request ->
            val query = json(request.body.toByteArray().decodeToString()).str("query")!!
            assertTrue(query.contains("onList: true")); assertTrue(query.contains("page: 3"))
            respondJson("""{"data":{"Page":{"pageInfo":{"hasNextPage":true},"recommendations":[
                {"mediaRecommendation":{"id":1,"type":"MANGA","format":"NOVEL","title":{"userPreferred":"Novel"},"mediaListEntry":null}},
                {"mediaRecommendation":{"id":2,"type":"MANGA","format":"MANGA","title":{"userPreferred":"Manga"},"mediaListEntry":null}},
                {"mediaRecommendation":{"id":3,"type":"MANGA","format":"NOVEL","title":{"userPreferred":"Read"},"mediaListEntry":{"id":9}}},
                {"mediaRecommendation":null},
                {"mediaRecommendation":{"id":1,"type":"MANGA","format":"NOVEL","title":{"userPreferred":"Novel"}}}]}}}""")
        })
        try {
            val page = TrackingAccountApi(client, configs).personalizedRecommendations(TrackingSession(2, "token", userId = "1"), "NOVEL", 3)
            assertEquals(listOf(1L), page.items.map { it.remoteId })
            assertEquals("NOVEL", page.items.single().mediaKind)
            assertTrue(page.hasMore)
        } finally { client.close() }
    }

    @Test
    fun `TMDB recommendations seed from top ratings and leave out titles already on the account`() = runTest {
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requested += path
            respondJson(when (path) {
                "/3/account/5/rated/movies" -> """{"results":[{"id":1,"title":"M1","rating":6},{"id":2,"title":"M2","rating":9}]}"""
                "/3/account/5/rated/tv" -> """{"results":[{"id":3,"name":"T3","rating":8}]}"""
                "/3/account/5/watchlist/movies" -> """{"results":[{"id":4,"title":"W4"},{"id":5,"title":"W5"}]}"""
                "/3/account/5/watchlist/tv" -> """{"results":[]}"""
                "/3/movie/2/recommendations" -> """{"results":[{"id":100,"title":"R100","media_type":"movie"},{"id":1,"title":"M1","media_type":"movie"}]}"""
                "/3/tv/3/recommendations" -> """{"results":[{"id":200,"name":"R200","media_type":"tv"},{"id":100,"title":"R100","media_type":"movie"}]}"""
                "/3/movie/1/recommendations" -> """{"results":[{"id":4,"title":"W4","media_type":"movie"},{"id":300,"title":"R300"}]}"""
                "/3/movie/4/recommendations" -> """{"results":[{"id":400,"title":"R400"}]}"""
                else -> error("Unexpected $path")
            })
        })
        try {
            val api = TrackingAccountApi(client, configs)
            val session = TrackingSession(9, "sess", userId = "5")
            val page = api.personalizedRecommendations(session, "VIDEO", 1)
            assertEquals(listOf(200L, 401L, 800L, 600L), page.items.map { it.remoteId })
            assertFalse(page.hasMore)
            assertFalse(requested.contains("/3/movie/5/recommendations"))
            assertTrue(api.personalizedRecommendations(session, "VIDEO", 2).items.isEmpty())
        } finally { client.close() }
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun MockRequestHandleScope.respondJson(value: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(value, status, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
}
