package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids
import kotlin.time.Instant

class TrackingSectionsTest {
    @Test
    fun `calendar dates and seasons count across months years and leap days`() {
        assertEquals("2026-11-06", TrackingDates.minusDays("2026-12-05", 29))
        assertEquals("2024-02-29", TrackingDates.plusDays("2024-02-28", 1))
        assertEquals("2025-01-01", TrackingDates.plusDays("2024-12-31", 1))
        assertEquals(0L, TrackingDates.toEpochDay("1970-01-01"))
        assertEquals("2000-03-01", TrackingDates.fromEpochDay(TrackingDates.toEpochDay("2000-02-29") + 1))
        assertFalse(TrackingDates.isDate("2026-02-29"))
        assertEquals(20261205, TrackingDates.compact("2026-12-05"))
        val fall = TrackingSeason.of("2026-12-05")
        assertEquals(TrackingSeason(2026, TrackingSeason.Season.FALL), fall)
        assertEquals(TrackingSeason(2027, TrackingSeason.Season.WINTER), fall.next())
        assertEquals(TrackingSeason(2025, TrackingSeason.Season.FALL), TrackingSeason(2026, TrackingSeason.Season.WINTER).previous())
        assertEquals(fall, TrackingSeason.parse(fall.toString()))
        assertNull(TrackingSeason.parse("2026-monsoon"))
        assertThrows(IllegalArgumentException::class.java) { TrackingQuery(Ids.RECENT_HEAT, date = "2026-13-01") }
        assertThrows(IllegalArgumentException::class.java) { TrackingQuery(Ids.RECENT_HEAT, page = 0) }
    }

    @Test
    fun `unsupported sections are rejected and chart-capable sites keep their legacy charts`() = runTest {
        for (site in PublicTrackingSite.entries) for (kind in listOf("MANGA", "NOVEL", "VIDEO")) {
            val ids = Ids.supported(site, kind)
            assertEquals(site.supportsCharts(kind), ids.isNotEmpty())
            if (ids.isNotEmpty()) assertTrue(Ids.POPULAR in ids)
            assertEquals(site.supportsCalendar(kind), Ids.CALENDAR in ids, "$site $kind")
        }
        assertFalse(Ids.FORMAT in Ids.supported(PublicTrackingSite.MANGAUPDATES, "NOVEL"))
        assertFalse(Ids.TRENDING in Ids.supported(PublicTrackingSite.KITSU, "NOVEL"))
        json({ error("no request expected") }) { client ->
            val api = PublicTrackingApi(client)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.MAL, "MANGA", TrackingQuery(Ids.SEASON)) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.SIMKL, "MANGA", TrackingQuery(Ids.TRENDING)) }
            }
        }
    }

    @Test
    fun `bangumi recent heat ranks the past thirty days by collections through the public search`() = runTest {
        val bodies = mutableListOf<JsonObject>()
        json({ request ->
            assertEquals("mirror.invalid", request.url.host)
            assertEquals("/v0/search/subjects", request.url.encodedPath)
            assertEquals("10", request.url.parameters["offset"])
            bodies += body(request)
            """{"data":[${(1..10).joinToString { """{"id":$it,"name":"作品$it","type":${if (it == 3) 2 else 1}}""" }}]}"""
        }) { client ->
            val api = PublicTrackingApi(client, bangumiBaseUrl = "https://mirror.invalid")
            val page = api.sectionPage(PublicTrackingSite.BANGUMI, "NOVEL",
                TrackingQuery(Ids.RECENT_HEAT, page = 2, date = "2026-12-05"))
            assertEquals(9, page.items.size)
            assertTrue(page.hasMore)
            val tagged = api.sectionPage(PublicTrackingSite.BANGUMI, "MANGA",
                TrackingQuery(Ids.TAG, page = 2, genre = "恋爱"))
            assertEquals((1L..10L).filter { it != 3L }, tagged.items.map { it.remoteId })
        }
        val recent = bodies[0]
        assertEquals("heat", recent["sort"]!!.jsonPrimitive.content)
        val filter = recent["filter"]!!.jsonObject
        assertEquals(listOf(">=2026-11-06", "<=2026-12-05"), filter["air_date"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("小说"), filter["tag"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("false", filter["nsfw"]!!.jsonPrimitive.content)
        assertEquals(listOf("恋爱", "漫画"), bodies[1]["filter"]!!.jsonObject["tag"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(bodies[1]["filter"]!!.jsonObject["air_date"])
    }

    @Test
    fun `bangumi new releases are one search of the past thirty days ordered by date and paged locally`() = runTest {
        val bodies = mutableListOf<JsonObject>()
        // Heat order with an announced date (14), an undated entry (15) and dates out of order.
        val dates = (1..13).map { "2026-11-${10 + it}" } + listOf("2026-12-06", null)
        json({ request ->
            assertEquals("/v0/search/subjects", request.url.encodedPath)
            assertEquals("50", request.url.parameters["limit"])
            assertEquals("0", request.url.parameters["offset"])
            bodies += body(request)
            val rows = (1..15).reversed().joinToString { id ->
                """{"id":$id,"name":"卷$id","type":1${dates[id - 1]?.let { ",\"date\":\"$it\"" } ?: ""}}"""
            }
            """{"data":[$rows]}"""
        }) { client ->
            val api = PublicTrackingApi(client)
            val first = api.sectionPage(PublicTrackingSite.BANGUMI, "MANGA", TrackingQuery(Ids.NEW_RELEASES, date = "2026-12-05"))
            assertEquals((13L downTo 4L).toList(), first.items.map { it.remoteId })
            assertTrue(first.hasMore)
            val second = api.sectionPage(PublicTrackingSite.BANGUMI, "MANGA", TrackingQuery(Ids.NEW_RELEASES, page = 2,
                date = "2026-12-05"))
            assertEquals(listOf(3L, 2L, 1L), second.items.map { it.remoteId })
            assertFalse(second.hasMore)
            val filter = bodies.first()["filter"]!!.jsonObject
            assertEquals("[\">=2026-11-06\",\"<=2026-12-05\"]", filter["air_date"].toString())
            assertEquals("heat", bodies.first()["sort"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `anilist sections pass season start window and genre as typed arguments`() = runTest {
        val queries = mutableListOf<String>()
        json({ request ->
            val query = body(request)["query"]!!.jsonPrimitive.content
            queries += query
            val rows = (1..20).joinToString { id ->
                """{"id":$id,"type":"MANGA","format":"${if (id == 2) "NOVEL" else "MANGA"}","title":{"romaji":"M$id"},
                "trending":${if (id <= 5) 0 else id}}"""
            }
            """{"data":{"Page":{"media":[$rows]}}}"""
        }) { client ->
            val api = PublicTrackingApi(client)
            val trending = api.sectionPage(PublicTrackingSite.ANILIST, "MANGA", TrackingQuery(Ids.TRENDING))
            assertEquals((6L..20L).toList(), trending.items.map { it.remoteId })
            assertTrue(trending.hasMore)
            api.sectionPage(PublicTrackingSite.ANILIST, "NOVEL", TrackingQuery(Ids.RECENT_START, page = 3, date = "2026-12-05"))
            api.sectionPage(PublicTrackingSite.ANILIST, "MANGA", TrackingQuery(Ids.GENRE, genre = "Slice of \"Life\""))
            val season = api.sectionPage(PublicTrackingSite.ANILIST, "VIDEO", TrackingQuery(Ids.NEXT_SEASON, date = "2026-12-05"))
            assertTrue(season.items.isEmpty())
            assertTrue(season.hasMore)
            api.sectionPage(PublicTrackingSite.ANILIST, "VIDEO",
                TrackingQuery(Ids.SEASON, season = TrackingSeason(2025, TrackingSeason.Season.SPRING)))
        }
        assertTrue(queries[0].contains("sort: [TRENDING_DESC, POPULARITY_DESC]") && queries[0].contains("format_in: [MANGA, ONE_SHOT]"))
        assertTrue(queries.all { it.contains("isAdult: false") })
        assertTrue(queries[1].contains("format: NOVEL") && queries[1].contains("page: 3"))
        assertTrue(queries[1].contains("startDate_greater: 20260906") && queries[1].contains("startDate_lesser: 20261206"))
        assertTrue(queries[2].contains("""genre: "Slice of \"Life\"""""))
        assertTrue(queries[3].contains("season: WINTER") && queries[3].contains("seasonYear: 2027") && queries[3].contains("type: ANIME"))
        assertTrue(queries[4].contains("season: SPRING") && queries[4].contains("seasonYear: 2025"))
    }

    @Test
    fun `mal seasons rankings and status sections keep raw paging`() = runTest {
        val requests = mutableListOf<Url>()
        json({ request ->
            requests += request.url
            assertEquals("mal-id", request.headers["X-MAL-CLIENT-ID"])
            val statusRow = { id: Int -> if (id % 2 == 0) "currently_publishing" else "finished" }
            """{"data":[${(1..20).joinToString { """{"node":{"id":$it,"title":"T$it","media_type":"${
                if (request.url.parameters["ranking_type"] == "lightnovels") "light_novel" else "manga"}",
                "status":"${statusRow(it)}"}}""" }}]}"""
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(3 to "mal-id"))
            val season = api.sectionPage(PublicTrackingSite.MAL, "VIDEO", TrackingQuery(Ids.SEASON, page = 2, date = "2026-07-01"))
            assertEquals(20, season.items.size)
            api.sectionPage(PublicTrackingSite.MAL, "VIDEO",
                TrackingQuery(Ids.SEASON_ARCHIVE, season = TrackingSeason(2019, TrackingSeason.Season.WINTER)))
            api.sectionPage(PublicTrackingSite.MAL, "VIDEO", TrackingQuery(Ids.UPCOMING))
            val publishing = api.sectionPage(PublicTrackingSite.MAL, "MANGA", TrackingQuery(Ids.STATUS, status = "publishing"))
            assertEquals((2L..20L step 2).toList(), publishing.items.map { it.remoteId })
            assertTrue(publishing.hasMore)
            val novels = api.sectionPage(PublicTrackingSite.MAL, "NOVEL", TrackingQuery(Ids.STATUS, status = "finished"))
            assertEquals(10, novels.items.size)
            assertTrue(novels.items.all { it.mediaKind == "NOVEL" })
            api.sectionPage(PublicTrackingSite.MAL, "NOVEL", TrackingQuery(Ids.LIGHT_NOVELS))
            assertThrows(IllegalStateException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.MAL, "MANGA", TrackingQuery(Ids.STATUS, status = "hiatus")) }
            }
        }
        assertEquals("/v2/anime/season/2026/summer", requests[0].encodedPath)
        assertEquals("20", requests[0].parameters["offset"])
        assertEquals("anime_num_list_users", requests[0].parameters["sort"])
        assertEquals("/v2/anime/season/2019/winter", requests[1].encodedPath)
        assertEquals("upcoming", requests[2].parameters["ranking_type"])
        assertEquals("bypopularity", requests[3].parameters["ranking_type"])
        assertTrue(requests[3].parameters["fields"]!!.endsWith(",status"))
        assertEquals("lightnovels", requests[4].parameters["ranking_type"])
        assertEquals("lightnovels", requests[5].parameters["ranking_type"])
    }

    @Test
    fun `kitsu trending is one unpaged list and categories keep manga and novel subtypes apart`() = runTest {
        val requests = mutableListOf<Url>()
        json({ request ->
            requests += request.url
            """{"data":[{"id":"1","attributes":{"canonicalTitle":"Manga","subtype":"manhwa"}},
                {"id":"2","attributes":{"canonicalTitle":"Novel","subtype":"novel"}}]}"""
        }) { client ->
            val api = PublicTrackingApi(client)
            val trend = api.sectionPage(PublicTrackingSite.KITSU, "MANGA", TrackingQuery(Ids.TRENDING))
            assertEquals(listOf(1L), trend.items.map { it.remoteId })
            assertFalse(trend.hasMore)
            assertTrue(api.sectionPage(PublicTrackingSite.KITSU, "MANGA", TrackingQuery(Ids.TRENDING, page = 2)).items.isEmpty())
            val novels = api.sectionPage(PublicTrackingSite.KITSU, "NOVEL", TrackingQuery(Ids.GENRE, page = 2, genre = "fantasy"))
            assertEquals(listOf(2L), novels.items.map { it.remoteId })
            api.sectionPage(PublicTrackingSite.KITSU, "MANGA", TrackingQuery(Ids.GENRE, genre = "romance"))
        }
        assertEquals(3, requests.size)
        assertEquals("/api/edge/trending/manga", requests[0].encodedPath)
        assertEquals("fantasy", requests[1].parameters["filter[categories]"])
        assertEquals("novel", requests[1].parameters["filter[subtype]"])
        assertEquals("20", requests[1].parameters["page[offset]"])
        assertEquals("manga,manhwa,manhua,oneshot,oel", requests[2].parameters["filter[subtype]"])
    }

    @Test
    fun `shikimori sections use the anime ranobe and manga catalogs with validated filters`() = runTest {
        val requests = mutableListOf<Url>()
        json({ request ->
            requests += request.url
            """[{"id":1,"name":"One","kind":"${if (request.url.encodedPath.contains("ranobe")) "light_novel" else "tv"}"}]"""
        }) { client ->
            val api = PublicTrackingApi(client)
            api.sectionPage(PublicTrackingSite.SHIKIMORI, "VIDEO", TrackingQuery(Ids.SEASON, date = "2026-04-01"))
            api.sectionPage(PublicTrackingSite.SHIKIMORI, "VIDEO", TrackingQuery(Ids.AIRING, page = 2))
            val ranobe = api.sectionPage(PublicTrackingSite.SHIKIMORI, "NOVEL", TrackingQuery(Ids.STATUS, status = "released"))
            assertEquals("NOVEL", ranobe.items.single().mediaKind)
            assertFalse(ranobe.hasMore)
            api.sectionPage(PublicTrackingSite.SHIKIMORI, "MANGA", TrackingQuery(Ids.GENRE, genre = "57"))
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.SHIKIMORI, "MANGA", TrackingQuery(Ids.GENRE, genre = "57&x=1")) }
            }
        }
        assertEquals("spring_2026", requests[0].parameters["season"])
        assertEquals("/api/animes", requests[0].encodedPath)
        assertEquals("ongoing", requests[1].parameters["status"])
        assertEquals("2", requests[1].parameters["page"])
        assertEquals("/api/ranobe", requests[2].encodedPath)
        assertEquals("released", requests[2].parameters["status"])
        assertEquals("/api/mangas", requests[3].encodedPath)
        assertEquals("57", requests[3].parameters["genre"])
        assertTrue(requests.all { it.parameters["order"] == "popularity" && it.parameters["censored"] == "true" })
    }

    @Test
    fun `mangaupdates reports total detail failure and propagates cancellation`() = runTest {
        val row = """{"metadata":{"series":{"series_id":11}}}"""
        val query = TrackingQuery(Ids.RELEASES, date = "2026-12-05")
        suspend fun load(detail: () -> String?) {
            json({ request ->
                if (request.url.encodedPath == "/v1/releases/search") """{"results":[$row]}""" else detail()
            }) { client ->
                PublicTrackingApi(client).sectionPage(PublicTrackingSite.MANGAUPDATES, "MANGA", query)
            }
        }
        val failure = runCatching { load { null } }.exceptionOrNull()
        assertEquals("HTTP 404", failure?.message)
        val untyped = runCatching { load { """{"series_id":11,"title":"S11"}""" } }.exceptionOrNull()
        assertTrue(untyped is IllegalArgumentException)
        val cancelled = runCatching { load { throw kotlinx.coroutines.CancellationException() } }.exceptionOrNull()
        assertTrue(cancelled is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun `mangaupdates releases read each series once and leave out unreadable and other kinds`() = runTest {
        val lookups = java.util.Collections.synchronizedList(mutableListOf<String>())
        var releaseBody: JsonObject? = null
        val series = mapOf(11L to "Manga", 12L to "Novel", 13L to "Manhua")
        json({ request ->
            when (request.url.encodedPath) {
                "/v1/releases/search" -> {
                    releaseBody = body(request)
                    val ids = listOf(11L, 12L, 11L, 13L, 14L) + List(15) { 11L }
                    ids.mapIndexed { index, id ->
                        val date = if (index == 0) "2026-12-05" else "2026-12-04"
                        """{"record":{"release_date":"$date"},"metadata":{"series":{"series_id":$id}}}"""
                    }.joinToString(prefix = """{"results":[""", postfix = "]}")
                }
                else -> {
                    val id = request.url.encodedPath.substringAfterLast('/').toLong()
                    lookups += "$id"
                    val type = series[id] ?: return@json null
                    """{"series_id":$id,"title":"S$id","type":"$type","image":{"url":{"original":"https://c/$id.jpg"}}}"""
                }
            }
        }) { client ->
            val api = PublicTrackingApi(client)
            val manga = api.sectionPage(PublicTrackingSite.MANGAUPDATES, "MANGA", TrackingQuery(Ids.RELEASES, date = "2026-12-05"))
            assertEquals(listOf(11L, 13L), manga.items.map { it.remoteId })
            assertEquals("https://c/11.jpg", manga.items.first().coverUrl)
            assertEquals(listOf("Manga", "Manhua"), manga.items.map { it.remoteType })
            assertEquals(listOf("2026-12-05", "2026-12-04"), manga.items.map { it.releaseDate })
            assertTrue(manga.hasMore)
            assertEquals(listOf("11", "12", "13", "14"), lookups.sorted())
            val novels = api.sectionPage(PublicTrackingSite.MANGAUPDATES, "NOVEL", TrackingQuery(Ids.RELEASES, date = "2026-12-05"))
            assertEquals(listOf(12L), novels.items.map { it.remoteId })
        }
        val body = releaseBody!!
        assertEquals("2026-11-29", body["start_date"]!!.jsonPrimitive.content)
        assertEquals("2026-12-05", body["end_date"]!!.jsonPrimitive.content)
        assertEquals("true", body["include_metadata"]!!.jsonPrimitive.content)
        assertNull(body["search"])
    }

    @Test
    fun `mangaupdates chart and catalog filters use the documented search keys`() = runTest {
        val bodies = mutableListOf<JsonObject>()
        json({ request ->
            assertEquals("/v1/series/search", request.url.encodedPath)
            bodies += body(request)
            """{"results":[{"record":{"series_id":1,"title":"One","type":"Novel"}}]}"""
        }) { client ->
            val api = PublicTrackingApi(client)
            assertEquals(1, api.sectionPage(PublicTrackingSite.MANGAUPDATES, "NOVEL", TrackingQuery(Ids.WEEKLY)).items.size)
            api.sectionPage(PublicTrackingSite.MANGAUPDATES, "MANGA", TrackingQuery(Ids.STATUS, status = "completed"))
            api.sectionPage(PublicTrackingSite.MANGAUPDATES, "MANGA", TrackingQuery(Ids.FORMAT, page = 2, format = "Manhwa"))
            api.sectionPage(PublicTrackingSite.MANGAUPDATES, "NOVEL", TrackingQuery(Ids.GENRE, genre = "Fantasy"))
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.MANGAUPDATES, "MANGA", TrackingQuery(Ids.FORMAT, format = "Novel")) }
            }
        }
        fun JsonObject.list(key: String) = this[key]?.jsonArray?.map { it.jsonPrimitive.content }
        assertEquals("week_pos", bodies[0]["orderby"]!!.jsonPrimitive.content)
        assertEquals(listOf("Novel"), bodies[0].list("type"))
        assertEquals(listOf("completed"), bodies[1].list("filters"))
        assertNull(bodies[1].list("type"))
        assertEquals(listOf("Manhwa"), bodies[2].list("type"))
        assertEquals("2", bodies[2]["page"]!!.jsonPrimitive.content)
        assertEquals(listOf("Fantasy"), bodies[3].list("genre"))
        assertEquals(listOf("Novel"), bodies[3].list("type"))
    }

    @Test
    fun `simkl lists address their catalog and only premieres and catalogs page`() = runTest {
        val requests = mutableListOf<Url>()
        json({ request ->
            requests += request.url
            assertEquals("simkl-id", request.url.parameters["client_id"])
            if (request.url.host == "data.simkl.in") {
                """{"calendar":[{"simkl_id":5,"date":"2026-12-05T05:00:00Z"},{"simkl_id":6,"date":"2026-12-06T05:00:00Z"}],
                    "metadata":{"5":{"title":"Film","ids":{"simkl_id":5}},"6":{"title":"Later","ids":{"simkl_id":6}}}}"""
            } else {
                (1..20).joinToString(prefix = "[", postfix = "]") { """{"title":"T$it","ids":{"simkl_id":$it}}""" }
            }
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(7 to "simkl-id"))
            val trending = api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.TRENDING_TV))
            assertEquals(20, trending.items.size)
            assertFalse(trending.hasMore)
            assertTrue(trending.items.all { it.remoteType == "tv" && it.url.startsWith("https://simkl.com/tv/") })
            assertFalse(api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.BEST)).hasMore)
            assertTrue(api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.BEST, page = 2)).items.isEmpty())
            assertTrue(api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.PREMIERES, page = 2)).hasMore)
            api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.AIRING))
            val movies = api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.CATALOG_MOVIES, page = 3))
            assertTrue(movies.items.all { it.remoteType == "movies" })
            val day = TrackingScheduleDay(Instant.parse("2026-12-04T16:00:00Z").epochSeconds,
                Instant.parse("2026-12-05T16:00:00Z").epochSeconds)
            val released = api.sectionPage(PublicTrackingSite.SIMKL, "VIDEO", TrackingQuery(Ids.CALENDAR_MOVIES, day = day))
            assertEquals(listOf(5L), released.items.map { it.remoteId })
            assertEquals("movies", released.items.single().remoteType)
        }
        assertEquals("/tv/trending/today", requests[0].encodedPath)
        assertEquals("title,overview", requests[0].parameters["extended"])
        assertEquals("/anime/best/all", requests[1].encodedPath)
        assertEquals("/anime/premieres/new", requests[2].encodedPath)
        assertEquals("2", requests[2].parameters["page"])
        assertEquals("/anime/airing", requests[3].encodedPath)
        assertEquals("/movies/genres/all/all-types/all-countries/all-years", requests[4].encodedPath)
        assertEquals("3", requests[4].parameters["page"])
        assertEquals("/calendar/v2/2026/12/movie_release.json", requests[5].encodedPath)
    }

    @Test
    fun `legacy charts and calendars stay reachable through section queries`() = runTest {
        json({ request ->
            if (request.url.encodedPath == "/calendar") """[{"weekday":{"id":6},"items":[{"id":7,"name":"Sat","type":2}]}]"""
            else """{"data":[{"id":8,"name":"Chart","type":2}]}"""
        }) { client ->
            val api = PublicTrackingApi(client)
            val day = TrackingScheduleDay(1792425600, 1792512000)
            val calendar = api.sectionPage(PublicTrackingSite.BANGUMI, "VIDEO", TrackingQuery(Ids.CALENDAR, day = day, weekday = 6))
            assertEquals(listOf(7L), calendar.items.map { it.remoteId })
            assertEquals(listOf(8L), api.sectionPage(PublicTrackingSite.BANGUMI, "VIDEO", TrackingQuery(Ids.RATING)).items.map { it.remoteId })
        }
    }

    @Test
    fun `tmdb encodes movie and tv ids separately and serves sections search details and supplements`() = runTest {
        assertEquals(200L, TmdbSections.encodeId(100L, isTv = false))
        assertEquals(201L, TmdbSections.encodeId(100L, isTv = true))
        assertEquals(100L to false, TmdbSections.decodeId(200L))
        assertEquals(100L to true, TmdbSections.decodeId(201L))

        val requests = mutableListOf<Url>()
        json({ request ->
            requests += request.url
            assertEquals("tmdb-test-key", request.url.parameters["api_key"])
            assertEquals("zh-CN", request.url.parameters["language"])
            when (request.url.encodedPath) {
                "/3/trending/all/day" -> """{"page":1,"total_pages":3,"results":[
                    {"id":100,"media_type":"movie","title":"电影甲","original_title":"Movie A","poster_path":"/m.jpg","vote_average":8.2,"release_date":"2026-05-01"},
                    {"id":100,"media_type":"tv","name":"剧集甲","original_name":"Show A","poster_path":"/t.jpg","vote_average":8.9,"first_air_date":"2026-06-02"},
                    {"id":55,"media_type":"person","name":"演员甲"}]}"""
                "/3/discover/movie" -> """{"page":2,"total_pages":2,"results":[
                    {"id":12,"title":"动画电影","poster_path":"/a.jpg","vote_average":7.8}]}"""
                "/3/search/multi" -> """{"page":1,"total_pages":1,"results":[
                    {"id":42,"media_type":"tv","name":"搜索剧集","poster_path":"/s.jpg"},
                    {"id":43,"media_type":"person","name":"路人"}]}"""
                "/3/tv/100" -> """{"id":100,"name":"剧集甲","original_name":"Show A","overview":"剧情简介",
                    "poster_path":"/t.jpg","vote_average":8.9,"first_air_date":"2026-06-02","number_of_episodes":12,
                    "genres":[{"id":16,"name":"动画"}],"created_by":[{"name":"主创甲"}],
                    "credits":{"cast":[{"id":7,"name":"演员乙","character":"主角","profile_path":"/c.jpg"}],
                    "crew":[{"id":8,"name":"导演丙","job":"Director","profile_path":"/d.jpg"}]},
                    "recommendations":{"results":[{"id":101,"name":"推荐剧","poster_path":"/r.jpg"}]}}"""
                else -> """{"page":1,"total_pages":1,"results":[]}"""
            }
        }) { client ->
            val api = PublicTrackingApi(client, mapOf(9 to "tmdb-test-key"))
            val trending = api.sectionPage(PublicTrackingSite.TMDB, "VIDEO", TrackingQuery(Ids.TRENDING))
            assertEquals(listOf(200L, 201L), trending.items.map { it.remoteId })
            assertEquals(listOf("movie", "tv"), trending.items.map { it.remoteType })
            assertEquals("https://image.tmdb.org/t/p/w500/m.jpg", trending.items[0].coverUrl)
            assertEquals("2026-05-01", trending.items[0].releaseDate)
            assertTrue(trending.hasMore)

            val genre = api.sectionPage(PublicTrackingSite.TMDB, "VIDEO", TrackingQuery(Ids.GENRE, page = 2, genre = "16"))
            assertEquals(listOf(24L), genre.items.map { it.remoteId })
            assertFalse(genre.hasMore)

            val search = api.searchPage(PublicTrackingSite.TMDB, "搜索", "VIDEO", 1)
            assertEquals(listOf(85L), search.items.map { it.remoteId })
            assertEquals("tv", search.items.single().remoteType)

            val details = api.details(PublicTrackingSite.TMDB, 201L, "VIDEO")
            assertEquals("剧集甲", details.title)
            assertEquals(12, details.totalChapters)
            assertEquals(listOf("动画"), details.tags)
            assertEquals(listOf("主创甲", "导演丙"), details.authors)
            assertEquals("https://www.themoviedb.org/tv/100", details.url)

            val supplement = api.supplement(PublicTrackingSite.TMDB, 201L, "VIDEO")
            assertEquals("演员乙", supplement.characters.single().name)
            assertEquals("主角", supplement.characters.single().role)
            assertEquals("https://www.themoviedb.org/person/7", supplement.characters.single().url)
            assertEquals("导演丙", supplement.staff.single().name)
            assertEquals(listOf(203L), supplement.recommendations.map { it.item.remoteId })

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { api.sectionPage(PublicTrackingSite.TMDB, "VIDEO", TrackingQuery(Ids.GENRE, genre = "16&x=1")) }
            }
        }
        assertEquals("16", requests.first { it.encodedPath.endsWith("/discover/movie") }.parameters["with_genres"])
        assertEquals("2", requests.first { it.encodedPath.endsWith("/discover/movie") }.parameters["page"])
    }

    @Test
    fun `douban rexxar sends mobile headers converts paging filters chart cards and loads details`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        json({ request ->
            requests += request
            assertTrue(request.headers["Referer"]?.startsWith("https://m.douban.com/") == true)
            assertEquals(DoubanSections.MOBILE_USER_AGENT, request.headers["User-Agent"])
            when (request.url.encodedPath) {
                "/rexxar/api/v2/subject_collection/movie_showing/items" -> """{"start":20,"count":20,"total":55,
                    "subject_collection_items":[{"id":"36778103","title":"悲惨世界","type":"movie","year":"2026",
                    "rating":{"value":8.3,"max":10},"cover":{"url":"https://img3.doubanio.com/p1.jpg"}}]}"""
                "/rexxar/api/v2/subject_collection/movie_weekly_best/items" -> """{"start":0,"count":20,"total":10,
                    "subject_collection_items":[{"id":"1001","title":"口碑片","type":"movie"}]}"""
                "/rexxar/api/v2/movie/recommend" -> """{"start":0,"count":20,"total":100,"items":[
                    {"id":"film_genre_31","type":"chart","title":"高分动画榜"},
                    {"id":"1291561","type":"movie","title":"千与千寻","pic":{"large":"https://img3.doubanio.com/p2.jpg"}}]}"""
                "/rexxar/api/v2/book/recommend" -> """{"start":0,"count":20,"total":1,"items":[
                    {"id":"37348589","type":"book","title":"神之山岭","pic":{"large":"https://img9.doubanio.com/b1.jpg"},
                    "card_subtitle":"梦枕貘 / 2026 / 出版社"}]}"""
                "/rexxar/api/v2/search/subjects" -> """{"subjects":{"start":0,"count":20,"total":35,"items":[
                    {"target_type":"tv","target":{"id":"36093351","title":"葬送的芙莉莲","cover_url":"https://img1.doubanio.com/t1.jpg","year":"2023"}},
                    {"target_type":"book","target":{"id":"999","title":"无关图书"}}]}}"""
                "/rexxar/api/v2/tv/36093351" -> """{"id":"36093351","title":"葬送的芙莉莲","type":"tv","is_tv":true,
                    "episodes_count":28,"intro":"冒险故事","genres":["动画","奇幻"],"rating":{"value":9.5,"max":10},
                    "pic":{"large":"https://img1.doubanio.com/t1.jpg"}}"""
                "/rexxar/api/v2/tv/36093351/credits" -> """{"items":[
                    {"id":"1","name":"斋藤圭一郎","roles":["导演"],"avatar":{"large":"https://img1.doubanio.com/c1.jpg"}},
                    {"id":"2","name":"种崎敦美","character":"芙莉莲","roles":["配音"]}]}"""
                "/rexxar/api/v2/tv/36093351/recommendations" -> """[{"id":"36093352","title":"迷宫饭","type":"tv"}]"""
                else -> """{"items":[],"total":0}"""
            }
        }) { client ->
            val api = PublicTrackingApi(client)
            val showing = api.sectionPage(PublicTrackingSite.DOUBAN, "VIDEO", TrackingQuery(Ids.NOW_PLAYING, page = 2))
            assertEquals(listOf(36778103L), showing.items.map { it.remoteId })
            assertEquals("https://movie.douban.com/subject/36778103/", showing.items.single().url)
            assertTrue(showing.hasMore)

            val weekly = api.sectionPage(PublicTrackingSite.DOUBAN, "VIDEO", TrackingQuery(Ids.WEEKLY))
            assertEquals(listOf(1001L), weekly.items.map { it.remoteId })
            assertFalse(weekly.hasMore)
            assertTrue(api.sectionPage(PublicTrackingSite.DOUBAN, "VIDEO", TrackingQuery(Ids.WEEKLY, page = 2)).items.isEmpty())

            val genre = api.sectionPage(PublicTrackingSite.DOUBAN, "VIDEO", TrackingQuery(Ids.GENRE, genre = "动画"))
            assertEquals(listOf(1291561L), genre.items.map { it.remoteId })

            val manga = api.sectionPage(PublicTrackingSite.DOUBAN, "MANGA", TrackingQuery(Ids.GENRE, genre = "日漫"))
            assertEquals(listOf(37348589L), manga.items.map { it.remoteId })
            assertEquals("book", manga.items.single().remoteType)
            assertEquals("https://book.douban.com/subject/37348589/", manga.items.single().url)
            assertFalse(manga.hasMore)

            val novels = api.sectionPage(PublicTrackingSite.DOUBAN, "NOVEL", TrackingQuery(Ids.NEW_RELEASES))
            assertEquals("NOVEL", novels.items.single().mediaKind)
            assertEquals("book", novels.items.single().remoteType)

            val search = api.searchPage(PublicTrackingSite.DOUBAN, "芙莉莲", "VIDEO", 1)
            assertEquals(listOf(36093351L), search.items.map { it.remoteId })
            assertEquals("tv", search.items.single().remoteType)
            assertTrue(search.hasMore)

            val details = api.details(PublicTrackingSite.DOUBAN, 36093351L, "VIDEO", "tv")
            assertEquals(28, details.totalChapters)
            assertEquals("tv", details.remoteType)

            val supplement = api.supplement(PublicTrackingSite.DOUBAN, 36093351L, "VIDEO", "tv")
            assertEquals("斋藤圭一郎", supplement.staff.single().name)
            assertEquals("种崎敦美", supplement.characters.single().name)
            assertEquals(listOf(36093352L), supplement.recommendations.map { it.item.remoteId })
        }
        assertEquals("20", requests[0].url.parameters["start"])
        assertEquals("20", requests[0].url.parameters["count"])
        assertEquals("动画", requests[2].url.parameters["tags"])
        assertEquals("漫画,日漫", requests[3].url.parameters["tags"])
        assertEquals("/rexxar/api/v2/book/recommend", requests[4].url.encodedPath)
        assertEquals("小说", requests[4].url.parameters["tags"])
        assertEquals("R", requests[4].url.parameters["sort"])
    }

    private fun body(request: HttpRequestData) = Json.parseToJsonElement((request.body as TextContent).text).jsonObject

    /** Null from [handler] answers 404. */
    private suspend fun json(handler: (HttpRequestData) -> String?, block: suspend (HttpClient) -> Unit) {
        val client = HttpClient(MockEngine { request ->
            val text = handler(request)
            if (text == null) respond("missing", HttpStatusCode.NotFound)
            else respond(text, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try { block(client) } finally { client.close() }
    }
}
