package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MangaBakaCatalogTest {
    private val site = PublicTrackingSite.MANGABAKA

    @Test
    fun `public book search and paging use v2 typed records and anonymous safe filters`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Get, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals("api.mangabaka.org", request.url.host)
            assertEquals("/v2/series/search", request.url.encodedPath)
            assertEquals("query + query", request.url.parameters["q"])
            assertEquals(listOf("safe", "suggestive"), request.url.parameters.getAll("content_rating"))
            assertEquals(listOf("novel"), request.url.parameters.getAll("type"))
            assertEquals(requests.toString(), request.url.parameters["page"])
            if (requests == 1) {
                val comic = record.replace("\"type\":\"novel\"", "\"type\":\"manhwa\"")
                respond("""{"status":200,"pagination":{"next":"https://invalid.example/"},"data":[$comic]}""")
            } else {
                val adult = record.replace("\"safe\"", "\"pornographic\"")
                val unknown = record.replace("\"safe\"", "null").replace("1995", "2000")
                val unclassified = record.replace("\"novel\"", "\"future_type\"").replace("1995", "2001")
                respond("""{"status":200,"pagination":{"next":null},"data":[$record,$record,$adult,$unknown,$unclassified]}""")
            }
        }).use { client ->
            val api = PublicTrackingApi(client)
            assertEquals(TrackingPage(emptyList(), true), api.searchPage(site, "query + query", "NOVEL", 1))
            val last = api.searchPage(site, "query + query", "NOVEL", 2)
            val row = last.items.single()
            assertEquals(8, row.service)
            assertEquals(1995L, row.remoteId)
            assertEquals("NOVEL", row.mediaKind)
            assertEquals("Localized title", row.title)
            assertEquals(listOf("Original"), row.alternateTitles)
            assertEquals("https://cdn.mangabaka.org/plain/w350/test.webp", row.coverUrl)
            assertEquals(87.06f, row.score)
            assertEquals(100f, row.scoreMax)
            assertFalse(last.hasMore)
            assertFalse(api.searchPage(site, "query + query", "NOVEL", 601).hasMore)
        }
        assertEquals(2, requests)
    }

    @Test
    fun `details enforce requested kind and keep public discovery separate from account capability`() = runTest {
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Get, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals("/v2/series/1995", request.url.encodedPath)
            respond("""{"status":200,"data":$record}""")
        }).use { client ->
            val api = PublicTrackingApi(client)
            val row = api.details(site, 1995, "NOVEL")
            assertEquals("https://mangabaka.org/novel/1995/title", row.url)
            assertEquals(12, row.totalChapters)
            assertEquals(2021, row.year)
            assertEquals(listOf("Writer"), row.authors)
            assertTrue(runCatching { api.details(site, 1995, "MANGA") }.isFailure)
            assertFalse(site.supports("VIDEO"))
            assertTrue(site.supportsCharts)
            assertTrue(site.supportsAccount)
            assertTrue(site.supportsProgress)
            assertFalse(api.supportsCommunity(site, "NOVEL"))
            assertTrue(api.supportsSection(site, "NOVEL", TrackingSectionIds.POPULAR))
            assertFalse(api.supportsSection(site, "VIDEO", TrackingSectionIds.POPULAR))
            assertFalse(api.supportsSection(site, "MANGA", TrackingSectionIds.CALENDAR))
        }
        assertEquals(2, requests)
    }

    @Test
    fun `native discovery uses typed server sorting and retains continuation after filtered rows`() = runTest {
        val types = listOf("manga", "manhwa", "manhua", "oel", "other")
        val comic = record.replace("\"type\":\"novel\"", "\"type\":\"manhwa\"").replace("1995", "2000")
        val adult = record.replace("\"safe\"", "\"pornographic\"")
        val expected = listOf(
            Triple("NOVEL", TrackingSectionIds.TRENDING, "trending_7d"),
            Triple("MANGA", TrackingSectionIds.POPULAR, "popularity_asc"),
            Triple("NOVEL", TrackingSectionIds.RATING, "score_desc"),
        )
        var requests = 0
        HttpClient(MockEngine { request ->
            val (kind, _, sort) = expected[requests / 2]
            val page = requests % 2 + 1
            requests++
            assertEquals(HttpMethod.Get, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals("api.mangabaka.org", request.url.host)
            assertEquals("/v2/series/search", request.url.encodedPath)
            assertNull(request.url.parameters["q"])
            assertEquals(sort, request.url.parameters["sort_by"])
            assertEquals(page.toString(), request.url.parameters["page"])
            assertEquals("20", request.url.parameters["limit"])
            assertEquals(if (kind == "MANGA") types else listOf("novel"), request.url.parameters.getAll("type"))
            assertEquals(listOf("safe", "suggestive"), request.url.parameters.getAll("content_rating"))
            val right = if (kind == "MANGA") comic else record
            val wrong = if (kind == "MANGA") record else comic
            if (page == 1) respond("""{"status":200,"pagination":{"next":"https://untrusted.example/"},"data":[$wrong,$adult]}""")
            else respond("""{"status":200,"pagination":{"next":null},"data":[$right,$right,$wrong,$adult]}""")
        }).use { client ->
            val api = PublicTrackingApi(client)
            for ((kind, section, _) in expected) {
                assertEquals(TrackingPage(emptyList(), true), api.sectionPage(site, kind, TrackingQuery(section, 1)))
                val last = api.sectionPage(site, kind, TrackingQuery(section, 2))
                assertEquals(kind, last.items.single().mediaKind)
                assertFalse(last.hasMore)
                assertEquals(TrackingPage(emptyList(), false), api.sectionPage(site, kind, TrackingQuery(section, 601)))
            }
        }
        assertEquals(expected.size * 2, requests)
    }

    private val record = """{"id":1995,"state":"active","type":"novel","content_rating":"safe","rating":87.06,
        "authors":["Writer"],"total_chapters":12,"published":{"start_date":"2021-04-21"},
        "canonical_url":"https://mangabaka.org/novel/1995/title","original_language":"ja",
        "titles":[{"title":"Original","language":"ja","is_primary":true},
            {"title":"Localized title","language":"en","is_primary":true}],
        "cover":{"url_template":"https://cdn.mangabaka.org/plain/w{width}/test.{format}"}}"""
}
