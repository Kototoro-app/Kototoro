package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.time.Instant

class PublicTrackingApiTest {
    @Test
    fun bangumiBookSearchFiltersOnlyExplicitOpposingPlatforms() = runTest {
        withClient({
            respond("""{"data":[{"id":1,"name":"M","type":1,"platform":"漫画"},
                {"id":2,"name":"N","type":1,"platform":"小说"},{"id":3,"name":"U","type":1}]}""")
        }) { client ->
            val api = PublicTrackingApi(client)
            val manga = api.searchPage(PublicTrackingSite.BANGUMI, "Book", "MANGA")
            val novels = api.searchPage(PublicTrackingSite.BANGUMI, "Book", "NOVEL")
            assertEquals(listOf(1L, 3L), manga.items.map { it.remoteId })
            assertEquals(listOf(2L, 3L), novels.items.map { it.remoteId })
        }
    }

    @Test
    fun `anilist calendar passes local day boundaries drains pagination and deduplicates media`() = runTest {
        val day = TrackingScheduleDay(1792425600, 1792512000)
        var requests = 0
        withClient({ request ->
            requests++
            assertEquals("graphql.anilist.co", request.url.host)
            val query = Json.parseToJsonElement((request.body as TextContent).text).jsonObject["query"]!!.jsonPrimitive.content
            assertTrue(query.contains("airingAt_greater: ${day.start - 1}"))
            assertTrue(query.contains("airingAt_lesser: ${day.end}"))
            assertTrue(query.contains("page: $requests"))
            assertTrue(query.contains("sort: TIME"))
            val id = if (requests == 1) 21 else 22
            respond("""{"data":{"Page":{"pageInfo":{"hasNextPage":${requests == 1}},
                "airingSchedules":[{"airingAt":${if (requests == 1) day.start else day.end - 1},
                "media":{"id":$id,"type":"ANIME","title":{"romaji":"Scheduled $id"}}},
                {"airingAt":${day.start},"media":{"id":21,"type":"ANIME","title":{"romaji":"Duplicate"}}},
                {"airingAt":${day.start - 1},"media":{"id":23,"type":"ANIME","title":{"romaji":"Before"}}},
                {"airingAt":${day.end},"media":{"id":24,"type":"ANIME","title":{"romaji":"Tomorrow"}}}]}}}""")
        }) { client ->
            val api = PublicTrackingApi(client)
            val items = api.recommendations(PublicTrackingSite.ANILIST, "VIDEO", "calendar", 2, 1, day)
            assertEquals(listOf(21L, 22L), items.map { it.remoteId })
            assertTrue(items.all { it.service == 2 && it.mediaKind == "VIDEO" })
            assertTrue(api.recommendations(PublicTrackingSite.ANILIST, "VIDEO", "calendar", 2, 2, day).isEmpty())
            assertEquals(2, requests)
        }
    }

    @Test
    fun `shikimori calendar filters exact instants instead of weekday guesses`() = runTest {
        val day = TrackingScheduleDay(Instant.parse("2026-10-19T16:00:00Z").epochSeconds,
            Instant.parse("2026-10-20T16:00:00Z").epochSeconds)
        withClient({ request ->
            assertEquals("/api/calendar", request.url.encodedPath)
            respond("""[{"next_episode_at":"2026-10-19T15:59:59Z","anime":{"id":1,"name":"Before"}},
                {"next_episode_at":"2026-10-20T00:00:00+08:00","anime":{"id":2,"name":"Start"}},
                {"next_episode_at":"2026-10-20T10:00:00Z","anime":{"id":3,"name":"During"}},
                {"next_episode_at":"2026-10-20T18:00:00+09:00","anime":{"id":6,"name":"Earlier in another zone"}},
                {"next_episode_at":"2026-10-20T16:00:00Z","anime":{"id":4,"name":"Next day"}},
                {"next_episode_at":"unknown","anime":{"id":5,"name":"Unknown"}}]""")
        }) { client ->
            val items = PublicTrackingApi(client).recommendations(PublicTrackingSite.SHIKIMORI,
                "VIDEO", "calendar", 2, 1, day)
            assertEquals(listOf(2L, 6L, 3L), items.map { it.remoteId })
            assertTrue(items.all { it.service == 1 && it.mediaKind == "VIDEO" })
        }
    }

    @Test
    fun `simkl v2 calendar joins metadata across UTC months and retains TV identity`() = runTest {
        val day = TrackingScheduleDay(Instant.parse("2026-10-31T16:00:00Z").epochSeconds,
            Instant.parse("2026-11-01T16:00:00Z").epochSeconds)
        var requests = 0
        withClient({ request ->
            requests++
            assertEquals("data.simkl.in", request.url.host)
            assertEquals("test-client", request.url.parameters["client_id"])
            assertEquals("Kototoro", request.url.parameters["app-name"])
            val october = request.url.encodedPath.contains("/10/")
            assertEquals("/calendar/v2/2026/${if (october) 10 else 11}/tv.json", request.url.encodedPath)
            val date = if (october) "2026-10-31T17:00:00Z" else "2026-11-01T15:59:59Z"
            val id = if (october) 31 else 32
            respond("""{"calendar":[{"simkl_id":$id,"date":"$date"},
                {"simkl_id":$id,"date":"2026-11-01T16:00:00Z"}],
                "metadata":{"$id":{"title":"TV $id","ids":{"simkl_id":$id},
                "alt_titles":[{"name":"Alternate $id"}],"poster":"poster$id"}}}""")
        }) { client ->
            val items = PublicTrackingApi(client, mapOf(7 to "test-client")).recommendations(
                PublicTrackingSite.SIMKL, "VIDEO", "calendar_tv", 7, 1, day)
            assertEquals(listOf(31L, 32L), items.map { it.remoteId })
            assertTrue(items.all { it.remoteType == "tv" && it.url.contains("/tv/") })
            assertEquals(listOf("Alternate 31"), items.first().alternateTitles)
            assertEquals(2, requests)
        }
    }

    @Test
    fun `calendar capability does not advertise book releases or unsupported video schedules`() {
        for (site in PublicTrackingSite.entries) {
            assertFalse(site.supportsCalendar("MANGA"))
            assertFalse(site.supportsCalendar("NOVEL"))
        }
        assertFalse(PublicTrackingSite.KITSU.supportsCalendar("VIDEO"))
        assertFalse(PublicTrackingSite.MAL.supportsCalendar("VIDEO"))
        assertThrows(IllegalArgumentException::class.java) { TrackingScheduleDay(10, 10) }
        assertThrows(IllegalArgumentException::class.java) { TrackingScheduleDay(10, 10 + 27 * 3600) }
    }

    @Test
    fun `bangumi calendar respects mirror weekday finite paging and anime identity`() = runTest {
        var requests = 0
        withClient({ request ->
            requests++
            assertEquals("mirror.invalid", request.url.host)
            assertEquals("/api/calendar", request.url.encodedPath)
            respond("""[{"weekday":{"id":1},"items":[{"id":11,"type":2,"name":"Monday"}]},
                {"weekday":{"id":2},"items":[{"id":22,"type":2,"name_cn":"周二动画",
                "images":{"medium":"https://image.invalid/22.jpg"}},
                {"id":22,"type":2,"name":"duplicate"},{"id":23,"type":1,"name":"book"},
                {"id":0,"type":2,"name":"invalid"}]}]""")
        }) { client ->
            val api = PublicTrackingApi(client, bangumiBaseUrl = "https://mirror.invalid/api/")
            val items = api.recommendations(PublicTrackingSite.BANGUMI, "VIDEO", "calendar", 2, 1)
            assertEquals(listOf(22L), items.map { it.remoteId })
            assertEquals("周二动画", items.single().title)
            assertEquals("VIDEO", items.single().mediaKind)
            assertEquals("https://image.invalid/22.jpg", items.single().coverUrl)
            assertTrue(api.recommendations(PublicTrackingSite.BANGUMI, "VIDEO", "calendar", 2, 2).isEmpty())
            assertEquals(1, requests)
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking {
                    api.recommendations(PublicTrackingSite.BANGUMI, "MANGA", "calendar", 2, 1)
                }
            }
        }
    }

    @Test
    fun `book trends use recent activity and strictly separate manga from novels`() = runTest {
        var requests = 0
        withClient({ request ->
            requests++
            assertEquals("graphql.anilist.co", request.url.host)
            val query = Json.parseToJsonElement((request.body as TextContent).text).jsonObject["query"]!!.jsonPrimitive.content
            assertTrue(query.contains("sort: TRENDING_DESC"))
            assertTrue(query.contains("type: MANGA"))
            assertTrue(query.contains("isAdult: false"))
            assertTrue(query.contains(if (requests == 1) "format_in: [MANGA, ONE_SHOT]" else "format: NOVEL"))
            val rows = listOf(
                Triple(1, "MANGA", 4), Triple(2, "ONE_SHOT", 3), Triple(3, "NOVEL", 2),
                Triple(4, "MANGA", 0), Triple(5, "NOVEL", 0), Triple(6, "UNKNOWN", 9),
            ).joinToString { (id, format, activity) ->
                """{"id":$id,"type":"MANGA","format":"$format","trending":$activity,
                    "title":{"romaji":"Book $id"},"coverImage":{"extraLarge":"https://example.invalid/$id.jpg"}}"""
            }
            respond("""{"data":{"Page":{"media":[$rows]}}}""")
        }) { client ->
            val api = PublicTrackingApi(client)
            assertEquals(listOf(1L, 2L), api.bookTrends(PublicTrackingSite.ANILIST, "MANGA").map { it.remoteId })
            val novels = api.bookTrends(PublicTrackingSite.ANILIST, "NOVEL")
            assertEquals(listOf(3L), novels.map { it.remoteId })
            assertEquals("NOVEL", novels.single().mediaKind)
            assertTrue(api.bookTrends(PublicTrackingSite.ANILIST, "VIDEO").isEmpty())
            assertTrue(api.bookTrends(PublicTrackingSite.BANGUMI, "MANGA").isEmpty())
            assertEquals(2, requests)
        }
    }

    @Test
    fun `tracking candidates reflect exact media support`() {
        for (kind in listOf("MANGA", "NOVEL")) {
            assertTrue(PublicTrackingSite.MANGAUPDATES.supports(kind))
            assertFalse(PublicTrackingSite.SIMKL.supports(kind))
            assertFalse(PublicTrackingSite.TMDB.supports(kind))
            assertTrue(PublicTrackingSite.DOUBAN.supports(kind))
        }
        assertTrue(PublicTrackingSite.SIMKL.supports("VIDEO"))
        assertTrue(PublicTrackingSite.TMDB.supports("VIDEO"))
        assertTrue(PublicTrackingSite.DOUBAN.supports("VIDEO"))
        assertFalse(PublicTrackingSite.MANGAUPDATES.supports("VIDEO"))
        assertTrue(PublicTrackingSite.entries.none { it.supports("ALL") })
        for (site in PublicTrackingSite.entries) {
            val expectedAccount = site != PublicTrackingSite.DOUBAN
            assertEquals(expectedAccount, site.supportsAccount, "$site supportsAccount")
            assertEquals(expectedAccount && site !in setOf(PublicTrackingSite.TMDB, PublicTrackingSite.COMICK), site.supportsProgress, "$site supportsProgress")
        }
    }

    @Test
    fun `bangumi returns all Saturday subjects in provider order and switches by weekday`() = runTest {
        withClient({
            val saturday = (1..9).joinToString { id ->
                val title = if (id == 1) "名侦探柯南" else "Saturday $id"
                """{"id":$id,"type":2,"name":"$title"}"""
            }
            respond("""[{"weekday":{"id":6},"items":[$saturday]},
                {"weekday":{"id":7},"items":[{"id":71,"type":2,"name":"Sunday"}]}]""")
        }) { client ->
            val api = PublicTrackingApi(client)
            val saturday = api.recommendations(PublicTrackingSite.BANGUMI, "VIDEO", "calendar", 6, 1)
            val sunday = api.recommendations(PublicTrackingSite.BANGUMI, "VIDEO", "calendar", 7, 1)
            assertEquals((1L..9L).toList(), saturday.map { it.remoteId })
            assertEquals("名侦探柯南", saturday.first().title)
            assertEquals(listOf(71L), sunday.map { it.remoteId })
        }
    }

    @Test
    fun `recommendation spaces do not mix manga with novels`() = runTest {
        withClient({ request ->
            val filter = Json.parseToJsonElement((request.body as TextContent).text).jsonObject["filter"]!!.jsonObject
            assertEquals("小说", filter["tag"]!!.jsonArray.single().jsonPrimitive.content)
            respond("""{"data":[{"id":1,"type":1,"name":"小说"}]}""")
        }) { client ->
            assertEquals("NOVEL", PublicTrackingApi(client)
                .recommendations(PublicTrackingSite.BANGUMI, "NOVEL", "popular", 1, 1).single().mediaKind)
        }
        withClient({ respond("""{"data":{"Page":{"media":[
            {"id":1,"type":"MANGA","format":"NOVEL","title":{"native":"小说"}},
            {"id":2,"type":"MANGA","format":"MANGA","title":{"native":"漫画"}}]}}}""") }) { client ->
            val items = PublicTrackingApi(client).recommendations(PublicTrackingSite.ANILIST, "MANGA", "popular", 1, 1)
            assertEquals(listOf(2L), items.map { it.remoteId })
        }
    }

    @Test
    fun `bangumi preserves mirror query unicode media type and page offset`() = runTest {
        withClient({ request ->
            assertEquals("mirror.invalid", request.url.host)
            assertEquals("/api/v0/search/subjects", request.url.encodedPath)
            assertEquals("30", request.url.parameters["offset"])
            val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
            assertEquals("葬送 + & \" ? #", body["keyword"]?.jsonPrimitive?.content)
            assertEquals(2, body["filter"]?.jsonObject?.get("type")?.jsonArray?.single()?.jsonPrimitive?.int)
            respond("""{"data":[]}""")
        }) { client ->
            BangumiDiscoveryApi(client).search("葬送 + & \" ? #", 30, true, "https://mirror.invalid/api/")
        }
    }

    @Test
    fun `bangumi details map full cover summary tags scores and infobox authors`() = runTest {
        withClient({ request ->
            assertEquals("/v0/subjects/42", request.url.encodedPath)
            respond("""{"id":42,"name":"Original","name_cn":"中文标题","type":2,"summary":"简介",
                "images":{"large":"https://image.invalid/full.jpg"},"rating":{"score":8.7},
                "date":"2024-01-01","eps":28,"tags":[{"name":"冒险"}],
                "infobox":[{"key":"导演","value":[{"v":"导演甲"}]}]}""")
        }) { client ->
            val item = PublicTrackingApi(client).details(PublicTrackingSite.BANGUMI, 42, "VIDEO")
            assertEquals("中文标题", item.title)
            assertEquals(listOf("Original"), item.alternateTitles)
            assertEquals("https://image.invalid/full.jpg", item.coverUrl)
            assertEquals("简介", item.description)
            assertEquals(8.7f, item.score)
            assertEquals(listOf("导演甲"), item.authors)
            assertEquals(2024, item.year)
            assertEquals(28, item.totalChapters)
            assertEquals("VIDEO", item.mediaKind)
        }
    }

    @Test
    fun `anilist novel searches encode quotes as data and retain page and format`() = runTest {
        withClient({ request ->
            assertEquals("graphql.anilist.co", request.url.host)
            val query = Json.parseToJsonElement((request.body as TextContent).text).jsonObject["query"]!!.jsonPrimitive.content
            assertTrue(query.contains("page: 3"))
            assertTrue(query.contains("type: MANGA"))
            assertTrue(query.contains("format: NOVEL"))
            assertTrue(query.contains(JsonPrimitive("a\"b\\c").toString()))
            respond("""{"data":{"Page":{"media":[{"id":12,"title":{"native":"小说"},"format":"NOVEL",
                "meanScore":82,"description":"简介","coverImage":{"large":"https://img.invalid/12"}}]}}}""")
        }) { client ->
            val item = PublicTrackingApi(client).search(PublicTrackingSite.ANILIST, "a\"b\\c", "NOVEL", 3).single()
            assertEquals("小说", item.title)
            assertEquals("NOVEL", item.mediaKind)
            assertEquals(100f, item.scoreMax)
        }
    }

    @Test
    fun `kitsu search encodes reserved text characters and uses exact media type for details`() = runTest {
        withClient({ request ->
            if (request.url.encodedPath.endsWith("/17")) {
                assertEquals("/api/edge/anime/17", request.url.encodedPath)
                respond("""{"data":{"id":"17","attributes":{"canonicalTitle":"动画","slug":"anime-slug",
                    "averageRating":"79.5","posterImage":{"original":"https://img.invalid/17"}}},"included":[]}""")
            } else {
                assertEquals("空 格 + & ? #", request.url.parameters["filter[text]"])
                assertEquals("20", request.url.parameters["page[offset]"])
                assertEquals("/api/edge/manga", request.url.encodedPath)
                respond("""{"data":[]}""")
            }
        }) { client ->
            val api = PublicTrackingApi(client)
            api.search(PublicTrackingSite.KITSU, "空 格 + & ? #", "MANGA", 2)
            val item = api.details(PublicTrackingSite.KITSU, 17, "VIDEO")
            assertEquals("https://kitsu.io/anime/anime-slug", item.url)
            assertEquals(79.5f, item.score)
        }
    }

    @Test
    fun `errors malformed identities and cancellation remain failures instead of empty success`() = runTest {
        withClient({ respond("""{"errors":[{"message":"rate limited"}],"data":null}""") }) { client ->
            assertThrows(IllegalStateException::class.java) {
                kotlinx.coroutines.runBlocking { PublicTrackingApi(client).search(PublicTrackingSite.ANILIST, "test", "MANGA") }
            }
        }
        withClient({ respond("""{"id":43,"name":"Wrong identity"}""") }) { client ->
            assertThrows(IllegalArgumentException::class.java) {
                kotlinx.coroutines.runBlocking { PublicTrackingApi(client).details(PublicTrackingSite.BANGUMI, 42, "MANGA") }
            }
        }
        withClient({ throw CancellationException("cancelled") }) { client ->
            assertThrows(CancellationException::class.java) {
                kotlinx.coroutines.runBlocking { PublicTrackingApi(client).search(PublicTrackingSite.KITSU, "test", "MANGA") }
            }
        }
        withClient({ respond("unavailable", HttpStatusCode.ServiceUnavailable) }) { client ->
            assertThrows(io.ktor.client.plugins.ServerResponseException::class.java) {
                kotlinx.coroutines.runBlocking { PublicTrackingApi(client).details(PublicTrackingSite.BANGUMI, 42, "MANGA") }
            }
        }
    }

    @Test
    fun `bangumi releases come from one search newest first and resolve series after the list is shown`() = runTest {
        var searches = 0
        val lookups = mutableListOf<Long>()
        fun row(id: Int, date: String?, cover: Boolean = true) =
            """{"id":$id,"type":1,"name":"卷 $id","date":${date?.let { "\"$it\"" }},
                "images":${if (cover) """{"large":"https://image.invalid/$id"}""" else "null"}}"""
        withClient({ request ->
            assertEquals("mirror.invalid", request.url.host)
            val path = request.url.encodedPath
            if (path == "/v0/search/subjects") {
                searches++
                assertEquals("50", request.url.parameters["limit"])
                val sent = (request.body as io.ktor.http.content.TextContent).text
                assertTrue(""""air_date":[">=2026-12-07","<=2027-01-05"]""" in sent.replace(" ", ""), sent)
                assertTrue(""""tag":["小说"]""" in sent.replace(" ", ""), sent)
                // Heat order: not by date; one undated, one coverless, one before the window.
                respond("""{"total":7,"data":[${listOf(
                    row(3, "2026-12-31"), row(1, "2027-01-05"), row(95, null), row(4, "2026-12-07"),
                    row(93, "2027-01-01", cover = false), row(2, "2027-01-02"), row(96, "2026-12-06"),
                ).joinToString()}]}""")
            } else {
                val id = path.removeSuffix("/subjects").substringAfterLast('/').toLong()
                lookups += id
                when (id) {
                    1L, 3L -> respond("""[{"id":7,"type":4,"relation":"系列"},{"id":8,"type":1,"relation":"前传"},
                        {"id":500,"type":1,"relation":"系列"}]""")
                    2L -> respond("[]")
                    else -> respond("down", HttpStatusCode.ServiceUnavailable)
                }
            }
        }) { client ->
            val api = PublicTrackingApi(client, bangumiBaseUrl = "https://mirror.invalid/")
            val partials = mutableListOf<List<Long>>()
            val items = api.bookReleases(PublicTrackingSite.BANGUMI, "NOVEL", "2026-12-07", "2027-01-05",
                onPartial = { partials += it.map { item -> item.remoteId } })
            assertEquals(1, searches)
            assertEquals(listOf(1L, 2L, 3L, 4L), items.map { it.remoteId })
            assertEquals(listOf("2027-01-05", "2027-01-02", "2026-12-31", "2026-12-07"), items.map { it.releaseDate })
            // The list is handed out once, before any series lookup, and the lookups follow.
            assertEquals(listOf(listOf(1L, 2L, 3L, 4L)), partials)
            assertEquals(listOf(500L, null, 500L, null), items.map { it.seriesId })
            assertTrue(items.all { it.mediaKind == "NOVEL" && it.service == 5 })
            assertEquals(setOf(1L, 2L, 3L, 4L), lookups.toSet())

            lookups.clear()
            val newest = api.bookReleases(PublicTrackingSite.BANGUMI, "NOVEL", "2026-12-07", "2027-01-05", limit = 1)
            assertEquals(listOf(1L), newest.map { it.remoteId })
            assertEquals(listOf(1L), lookups)
        }
    }

    @Test
    fun `book releases are offered for bangumi manga and novels`() = runTest {
        withClient({ error("no request expected") }) { client ->
            val api = PublicTrackingApi(client)
            for (site in PublicTrackingSite.entries) {
                for (kind in listOf("MANGA", "NOVEL", "VIDEO")) {
                    val supported = site == PublicTrackingSite.BANGUMI && kind in listOf("MANGA", "NOVEL")
                    assertEquals(supported, site.supportsBookReleases(kind))
                    if (!supported) assertTrue(api.bookReleases(site, kind, "2026-11-06", "2026-12-05").isEmpty())
                }
            }
        }
    }

    @Test
    fun `tmdb separates live action and anime sections`() = runTest {
        val paths = mutableListOf<String>()
        withClient({ request ->
            paths += request.url.encodedPath + "?" + request.url.encodedQuery
            when {
                request.url.encodedPath.endsWith("/trending/all/day") -> respond(
                    """{"page":1,"total_pages":1,"results":[
                        {"id":1,"media_type":"tv","name":"Live Drama","genre_ids":[18],"first_air_date":"2026-12-01"},
                        {"id":2,"media_type":"tv","name":"Anime Show","genre_ids":[16,18],"first_air_date":"2026-12-01"}
                    ]}"""
                )
                request.url.encodedPath.endsWith("/discover/tv") -> respond(
                    """{"page":1,"total_pages":1,"results":[
                        {"id":2,"name":"Anime Show","genre_ids":[16],"first_air_date":"2026-11-01"}
                    ]}"""
                )
                else -> error("Unexpected ${request.url}")
            }
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(PublicTrackingSite.TMDB.id to "test-key"))
            val live = api.sectionPage(PublicTrackingSite.TMDB, "VIDEO", TrackingQuery(TrackingSectionIds.TRENDING, 1))
            assertEquals(listOf("Live Drama"), live.items.map { it.title })

            val anime = api.sectionPage(
                PublicTrackingSite.TMDB,
                "VIDEO",
                TrackingQuery(TrackingSectionIds.AIRING_ANIME, 1, date = "2026-12-06"),
            )
            assertEquals(listOf("Anime Show"), anime.items.map { it.title })
            assertTrue(paths.last().contains("with_genres=16"))
            assertTrue(paths.last().contains("with_origin_country=JP"))
            assertTrue(paths.last().contains("air_date.gte=2026-12-06"))
            assertTrue(paths.last().contains("air_date.lte=2026-12-06"))
            assertTrue("first_air_date.gte" !in paths.last())
            assertEquals("2026-12-06", anime.items.single().releaseDate)
        }
    }

    @Test
    fun `douban manga excludes novel-marked books`() = runTest {
        withClient({
            respond(
                """{"items":[
                    {"id":"101","type":"book","title":"纯正漫画","tags":[{"name":"漫画"}],"pubdate":["2026-12-01"]},
                    {"id":"102","type":"book","title":"某轻小说","tags":[{"name":"轻小说"},{"name":"小说"}],"card_subtitle":"作者 / 小说"}
                ],"total":2}"""
            )
        }) { client ->
            val api = PublicTrackingApi(client)
            val page = api.sectionPage(PublicTrackingSite.DOUBAN, "MANGA", TrackingQuery(TrackingSectionIds.NEW_RELEASES, 1))
            assertEquals(listOf("纯正漫画"), page.items.map { it.title })
            assertEquals("2026-12-01", page.items.single().releaseDate)
        }
    }

    @Test
    fun `a failed release listing stays a failure`() = runTest {
        withClient({ respond("down", HttpStatusCode.ServiceUnavailable) }) { client ->
            assertThrows(io.ktor.client.plugins.ServerResponseException::class.java) {
                kotlinx.coroutines.runBlocking {
                    PublicTrackingApi(client).bookReleases(PublicTrackingSite.BANGUMI, "NOVEL", "2026-11-06", "2026-12-05")
                }
            }
        }
    }

    private suspend fun withClient(handler: MockRequestHandler, block: suspend (HttpClient) -> Unit) {
        val engine = MockEngine(handler)
        val client = HttpClient(engine)
        try { block(client) } finally { client.close(); engine.close() }
    }
}
