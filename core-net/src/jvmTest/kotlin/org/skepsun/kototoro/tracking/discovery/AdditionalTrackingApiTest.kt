package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AdditionalTrackingApiTest {
    @Test
    fun `Bangumi endpoint override covers public sections without redirecting account credentials`() = runTest {
        val publicPaths = mutableListOf<String>()
        var accountRequests = 0
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val response = if (request.url.host == "mirror.invalid") {
                assertNull(request.headers[HttpHeaders.Authorization])
                publicPaths += path
                when {
                    path == "/v0/search/subjects" -> """{"data":[{"id":42,"name":"作品","type":1}]}"""
                    path == "/v0/subjects/42" -> """{"id":42,"name":"作品","type":1}"""
                    else -> "[]"
                }
            } else {
                assertEquals("api.bgm.tv", request.url.host)
                assertEquals("Bearer private-token", request.headers[HttpHeaders.Authorization])
                accountRequests++
                """{"type":3,"ep_status":8}"""
            }
            respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = PublicTrackingApi(client, bangumiBaseUrl = "https://mirror.invalid/")
            assertEquals(42L, api.search(PublicTrackingSite.BANGUMI, "作品", "MANGA").single().remoteId)
            assertEquals(42L, api.details(PublicTrackingSite.BANGUMI, 42, "MANGA").remoteId)
            api.browse(PublicTrackingSite.BANGUMI, "MANGA", true, 1)
            api.supplement(PublicTrackingSite.BANGUMI, 42, "MANGA")
            val entry = TrackingAccountApi(client, emptyMap()).entry(
                TrackingSession(5, "private-token", userId = "1"), 42, "MANGA")
            assertEquals(8, entry?.progress)
            assertEquals(1, accountRequests)
            assertEquals(setOf("/v0/search/subjects", "/v0/subjects/42", "/v0/subjects/42/characters",
                "/v0/subjects/42/persons", "/v0/subjects/42/subjects"), publicPaths.toSet())
        } finally { client.close() }
    }

    @Test
    fun `site IDs retain Android persistence identity and capabilities exclude unsupported media`() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), PublicTrackingSite.entries.map { it.id })
        assertFalse(PublicTrackingSite.SIMKL.supports("MANGA"))
        assertFalse(PublicTrackingSite.TMDB.supports("MANGA"))
        assertFalse(PublicTrackingSite.MANGAUPDATES.supports("VIDEO"))
        assertFalse(PublicTrackingSite.ANILIST.supports("UNKNOWN"))
    }

    @Test
    fun `MangaUpdates uses accepted ranking keys and preserves 64 bit series identities`() = runTest {
        val orders = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            orders += body.str("orderby").orEmpty()
            respond("""{"results":[{"record":{"series_id":9876543212345,"title":"作品","type":"Manhwa",
                "image":{"url":{"original":"https://image.invalid/full"}},"url":"https://www.mangaupdates.com/series/abc"}}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = PublicTrackingApi(client)
            val item = api.browse(PublicTrackingSite.MANGAUPDATES, "MANGA", true, 1).single()
            api.browse(PublicTrackingSite.MANGAUPDATES, "MANGA", false, 1)
            assertEquals(listOf("list_reading", "rating"), orders)
            assertEquals(9876543212345, item.remoteId)
            assertEquals("https://image.invalid/full", item.coverUrl)
        } finally { client.close() }
    }

    @Test
    fun `SIMKL movie and television searches retain endpoint context through detail resolution`() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("test-client", request.url.parameters["client_id"])
            val json = """{"ids":{"simkl":42},"title":"作品","poster":"cover"}"""
            respond(if (request.url.encodedPath.startsWith("/search/")) "[$json]" else json,
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = PublicTrackingApi(client, mapOf(7 to "test-client"))
            for (domain in listOf("tv", "movies")) {
                val found = api.videos("空 格 & ?", domain, 2).single()
                val details = api.details(PublicTrackingSite.SIMKL, found.remoteId, "VIDEO", found.remoteType!!)
                assertEquals(domain, details.remoteType)
                assertEquals("https://simkl.com/$domain/42", details.url)
            }
        } finally { client.close() }
    }

    @Test
    fun `catalog metadata cannot disguise a manga as a novel because a novel was requested`() = runTest {
        val responses = mapOf(
            PublicTrackingSite.SHIKIMORI to """{"id":42,"name":"漫画","kind":"manga"}""",
            PublicTrackingSite.MAL to """{"id":42,"title":"漫画","media_type":"manga"}""",
            PublicTrackingSite.KITSU to """{"data":{"id":"42","attributes":{"canonicalTitle":"漫画","subtype":"manga"}}}""",
            PublicTrackingSite.MANGAUPDATES to """{"series_id":42,"title":"漫画","type":"Manhwa"}""",
        )
        for ((site, response) in responses) {
            val client = HttpClient(MockEngine {
                respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            })
            try {
                assertEquals("MANGA", PublicTrackingApi(client, mapOf(3 to "id")).details(site, 42, "NOVEL").mediaKind,
                    "$site must preserve the server's explicit manga classification")
            } finally { client.close() }
        }
    }

    @Test
    fun `Shikimori novel charts and search use the ranobe catalog while manga keeps its own`() = runTest {
        val requests = mutableListOf<String>()
        jsonClient({ request ->
            assertNull(request.url.parameters["kind"])
            requests += listOfNotNull(request.url.encodedPath, request.url.parameters["order"],
                request.url.parameters["search"]).joinToString(" ")
            val kind = if (request.url.encodedPath == "/api/ranobe") "light_novel" else "manga"
            """[{"id":1,"name":"作品","kind":"$kind"},{"id":2,"name":"另一部","kind":"$kind"}]"""
        }) { client ->
            val api = PublicTrackingApi(client)
            assertEquals(2, api.browse(PublicTrackingSite.SHIKIMORI, "NOVEL", true, 1).size)
            assertEquals(2, api.recommendations(PublicTrackingSite.SHIKIMORI, "NOVEL", "rating", 1, 1).size)
            assertTrue(api.search(PublicTrackingSite.SHIKIMORI, "零", "NOVEL").all { it.mediaKind == "NOVEL" })
            api.browse(PublicTrackingSite.SHIKIMORI, "MANGA", true, 1)
            assertEquals(listOf("/api/ranobe popularity", "/api/ranobe ranked", "/api/ranobe popularity 零",
                "/api/mangas popularity"), requests)
        }
    }

    @Test
    fun `MAL novel charts come from both novel rankings and score order holds across pages`() = runTest {
        val rankings = mutableListOf<String>()
        jsonClient({ request ->
            assertEquals("/v2/manga/ranking", request.url.encodedPath)
            val ranking = request.url.parameters["ranking_type"]!!
            val offset = request.url.parameters["offset"]!!.toInt()
            val limit = request.url.parameters["limit"]!!.toInt()
            rankings += "$ranking $offset $limit"
            val light = ranking == "lightnovels"
            val rows = (offset until minOf(offset + limit, 30)).joinToString { index ->
                val id = index * 2 + if (light) 1 else 2
                val mean = 10 - (index * 2 + if (light) 0 else 1) / 100.0
                """{"node":{"id":$id,"title":"小说 $id","mean":$mean,"num_list_users":${id * 10},
                    "media_type":"${if (light) "light_novel" else "novel"}"}}"""
            }
            """{"data":[$rows]}"""
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(3 to "id"))
            val first = api.recommendationsPage(PublicTrackingSite.MAL, "NOVEL", "rating", 1, 1)
            val second = api.recommendationsPage(PublicTrackingSite.MAL, "NOVEL", "rating", 1, 2)
            val third = api.recommendationsPage(PublicTrackingSite.MAL, "NOVEL", "rating", 1, 3)
            assertEquals((1L..60L).toList(), (first.items + second.items + third.items).map { it.remoteId })
            assertEquals(listOf(true, true, false), listOf(first.hasMore, second.hasMore, third.hasMore))
            assertTrue(first.items.all { it.mediaKind == "NOVEL" })
            assertEquals(setOf("lightnovels", "novels"), rankings.map { it.substringBefore(' ') }.toSet())
            rankings.clear()
            val popular = api.browsePage(PublicTrackingSite.MAL, "NOVEL", true, 2)
            assertEquals(listOf("lightnovels 10 10", "novels 10 10"), rankings)
            assertEquals((40L downTo 21L).toList(), popular.items.map { it.remoteId })
            assertTrue(popular.hasMore)
        }
    }

    @Test
    fun `MAL manga charts keep the popularity and overall rankings`() = runTest {
        val rankings = mutableListOf<String?>()
        jsonClient({ request ->
            rankings += request.url.parameters["ranking_type"]
            """{"data":[]}"""
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(3 to "id"))
            api.browse(PublicTrackingSite.MAL, "MANGA", true, 1)
            api.browse(PublicTrackingSite.MAL, "MANGA", false, 1)
            assertEquals(listOf<String?>("bypopularity", "all"), rankings)
        }
    }

    @Test
    fun `a full site page keeps paging even when type filtering shortens or empties it`() = runTest {
        var rows = 20
        var novels = 3
        jsonClient({
            (1..rows).joinToString(prefix = """{"data":[""", postfix = "]}") { id ->
                val subtype = if (id <= novels) "novel" else "manga"
                """{"id":"$id","attributes":{"canonicalTitle":"作品 $id","subtype":"$subtype"}}"""
            }
        }) { client ->
            val api = PublicTrackingApi(client)
            suspend fun page() = api.recommendationsPage(PublicTrackingSite.KITSU, "MANGA", "popular", 1, 1)
            page().let { assertEquals(17, it.items.size); assertTrue(it.hasMore) }
            novels = 20
            page().let { assertTrue(it.items.isEmpty()); assertTrue(it.hasMore) }
            assertTrue(api.searchPage(PublicTrackingSite.KITSU, "作品", "MANGA").hasMore)
            rows = 19
            novels = 0
            page().let { assertEquals(19, it.items.size); assertFalse(it.hasMore) }
        }
    }

    @Test
    fun `invalid rows still count towards a full page on the other catalogs`() = runTest {
        jsonClient({ request ->
            if (request.url.host == "api.mangaupdates.com") {
                (1..20).joinToString(prefix = """{"results":[""", postfix = "]}") { """{"record":{"series_id":0}}""" }
            } else {
                (1..10).joinToString(prefix = "[", postfix = "]") { """{"title":"无标识"}""" }
            }
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(7 to "id"))
            val updates = api.browsePage(PublicTrackingSite.MANGAUPDATES, "MANGA", true, 1)
            val videos = api.videosPage("", "tv", 1)
            for (page in listOf(updates, videos)) {
                assertTrue(page.items.isEmpty())
                assertTrue(page.hasMore)
            }
        }
    }

    private suspend fun jsonClient(body: (HttpRequestData) -> String, block: suspend (HttpClient) -> Unit) {
        val client = HttpClient(MockEngine { request ->
            respond(body(request), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try { block(client) } finally { client.close() }
    }
}
