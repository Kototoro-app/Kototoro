package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal const val MAL_LIST_FIELDS = "id,title,alternative_titles,main_picture,mean,media_type"
private const val MAL_RANKING_DEPTH = 500

/** Catalog protocols used by the native clients. No proxy or third-party catalog is required. */
internal class AdditionalTrackingApi(private val client: HttpClient, private val clientIds: Map<Int, String>) {
    internal val http = TrackingHttp(client, clientIds)

    fun catalogItem(site: PublicTrackingSite, json: JsonObject, kind: String): TrackingMetadata = when (site) {
        PublicTrackingSite.SHIKIMORI -> shikimori(json, kind)
        PublicTrackingSite.MAL -> mal(json, kind)
        PublicTrackingSite.MANGAUPDATES -> mangaUpdates(json, kind)
        PublicTrackingSite.SIMKL -> simkl(json)
        else -> error("Unsupported catalog")
    }
    suspend fun search(site: PublicTrackingSite, query: String, kind: String, page: Int): TrackingPage =
        list(site, kind, page, query, true)

    suspend fun browse(site: PublicTrackingSite, kind: String, popular: Boolean, page: Int): TrackingPage =
        list(site, kind, page, null, popular)

    suspend fun calendar(site: PublicTrackingSite, day: TrackingScheduleDay, remoteType: String, page: Int): List<TrackingMetadata> {
        if (page > 1) return emptyList()
        return when (site) {
            PublicTrackingSite.SHIKIMORI -> get("https://shikimori.io/api/calendar").jsonArray
                .map { it.jsonObject }.filter { inDay(it.str("next_episode_at"), day) }
                .sortedBy { Instant.parse(it.str("next_episode_at")!!).epochSeconds }
                .map { shikimori(it.obj("anime"), "VIDEO") }
            PublicTrackingSite.SIMKL -> {
                require(remoteType in listOf("anime", "tv", "movies"))
                // Movies are dated by their release, series and anime by their next episode.
                val file = if (remoteType == "movies") "movie_release" else remoteType
                // Local dates may span two UTC months; the v2 archives contain the exact UTC airing timestamps.
                val months = listOf(day.start, day.end - 1).map { Instant.fromEpochSeconds(it).toString().take(7) }.distinct()
                val results = ArrayList<Pair<Long, TrackingMetadata>>()
                for (month in months) {
                    val year = month.substringBefore('-')
                    val number = month.substringAfter('-').toInt()
                    val data = get("https://data.simkl.in/calendar/v2/$year/$number/$file.json", site = site).jsonObject
                    val metadata = data.obj("metadata")
                    for (entry in data.arr("calendar").map { it.jsonObject }) {
                        val date = entry.str("date")
                        if (!inDay(date, day)) continue
                        val id = entry.number("simkl_id") ?: continue
                        val item = simkl(metadata.obj(id.toString()), remoteType)
                        results += Instant.parse(date!!).epochSeconds to item
                    }
                }
                results.sortedBy { it.first }.map { it.second }
            }
            else -> error("此网站不支持每日放送")
        }
    }

    private fun inDay(date: String?, day: TrackingScheduleDay): Boolean {
        val instant = date?.let { runCatching { Instant.parse(it).epochSeconds }.getOrNull() } ?: return false
        return instant >= day.start && instant < day.end
    }

    private suspend fun list(site: PublicTrackingSite, kind: String, page: Int, query: String?, popular: Boolean): TrackingPage {
        val type = if (kind == "VIDEO") "anime" else "manga"
        return when (site) {
            PublicTrackingSite.SHIKIMORI -> {
                // Novels have their own catalog; the manga one returns nothing when filtered to novel kinds.
                val catalog = if (kind == "NOVEL") "ranobe" else "${type}s"
                val value = get("https://shikimori.io/api/$catalog", mapOf(
                    "page" to "$page", "limit" to "20", "order" to if (popular) "popularity" else "ranked",
                ) + listOfNotNull(query?.let { "search" to it }).toMap())
                sitePage(site, value.jsonArray) { shikimori(it, kind) }
            }
            PublicTrackingSite.MAL -> {
                if (query == null && kind == "NOVEL") return malNovelRanking(popular, page)
                val path = if (query == null) "ranking" else ""
                val params = mapOf("limit" to "20", "offset" to "${(page - 1) * 20}",
                    "fields" to MAL_LIST_FIELDS) +
                    if (query == null) mapOf("ranking_type" to if (popular) "bypopularity" else "all") else mapOf("q" to query)
                val data = get("https://api.myanimelist.net/v2/$type/$path".trimEnd('/'), params, site).jsonObject
                sitePage(site, data.arr("data")) { mal(it.obj("node"), kind) }
            }
            PublicTrackingSite.MANGAUPDATES -> {
                val body = buildJsonObject {
                    put("page", page); put("perpage", 20)
                    if (query != null) put("search", query)
                    // With no keyword, "score" is search relevance and degrades to alphabetical order.
                    else put("orderby", if (popular) "list_reading" else "rating")
                    if (kind == "NOVEL") put("type", buildJsonArray { add("Novel") })
                }
                val data = client.post("https://api.mangaupdates.com/v1/series/search") {
                    expectSuccess = true
                    jsonBody(body)
                }.bodyAsText()
                sitePage(site, Json.parseToJsonElement(data).jsonObject.arr("results")) {
                    mangaUpdates(it.obj("record"), kind)
                }
            }
            PublicTrackingSite.SIMKL -> videos(query.orEmpty(), "anime", page)
            else -> error("Unsupported catalog")
        }.filter { it.remoteId > 0 && it.title.isNotBlank() }
    }

    /**
     * MyAnimeList ranks light novels and other novels in two separate score charts and has no popularity chart for
     * either. Score order merges the heads of both charts, so it holds across pages up to [MAL_RANKING_DEPTH];
     * popular order takes half a page from each chart and orders it by the number of lists containing the work.
     */
    private suspend fun malNovelRanking(popular: Boolean, page: Int): TrackingPage {
        val size = PublicTrackingSite.MAL.pageSize
        val depth = page * size
        if (!popular && depth > MAL_RANKING_DEPTH) return TrackingPage(emptyList(), hasMore = false)
        val limit = if (popular) size / 2 else depth
        val offset = if (popular) (page - 1) * limit else 0
        val charts = listOf("lightnovels", "novels").map { ranking ->
            get("https://api.myanimelist.net/v2/manga/ranking", mapOf("ranking_type" to ranking, "limit" to "$limit",
                "offset" to "$offset", "fields" to "$MAL_LIST_FIELDS,num_list_users"), PublicTrackingSite.MAL)
                .jsonObject.arr("data").map { it.jsonObject.obj("node") }
        }
        val full = charts.any { it.size >= limit }
        val merged = charts.flatten().distinctBy { it.number("id") }
        val ordered = if (popular) merged.sortedByDescending { it.number("num_list_users") ?: 0 }
            else merged.sortedByDescending { it.decimal("mean") ?: 0f }
        val items = if (popular) ordered else ordered.drop(depth - size).take(size)
        val hasMore = if (popular) full else depth < MAL_RANKING_DEPTH && (full || ordered.size > depth)
        return TrackingPage(items.map { mal(it, "NOVEL") }.filter { it.remoteId > 0 && it.title.isNotBlank() }, hasMore)
    }

    private fun sitePage(site: PublicTrackingSite, rows: JsonArray, item: (JsonObject) -> TrackingMetadata) =
        TrackingPage(rows.map { item(it.jsonObject) }, hasMore = rows.size >= site.pageSize)

    suspend fun details(site: PublicTrackingSite, id: Long, kind: String, remoteType: String = "anime"): TrackingMetadata {
        val type = if (kind == "VIDEO") "anime" else "manga"
        return when (site) {
            PublicTrackingSite.SHIKIMORI -> shikimori(get("https://shikimori.io/api/${type}s/$id").jsonObject, kind)
            PublicTrackingSite.MAL -> mal(get("https://api.myanimelist.net/v2/$type/$id", mapOf("fields" to
                "id,title,alternative_titles,main_picture,synopsis,mean,start_date,num_chapters,num_episodes,genres,authors,media_type"), site).jsonObject, kind)
            PublicTrackingSite.MANGAUPDATES -> mangaUpdates(get("https://api.mangaupdates.com/v1/series/$id").jsonObject, kind)
            PublicTrackingSite.SIMKL -> {
                require(remoteType in listOf("anime", "tv", "movies"))
                simkl(get("https://api.simkl.com/$remoteType/$id", mapOf("extended" to "full"), site).jsonObject, remoteType)
            }
            else -> error("Unsupported catalog")
        }
    }

    suspend fun videos(query: String, remoteType: String, page: Int): TrackingPage {
        require(remoteType in listOf("anime", "tv", "movies") && page > 0)
        val text = query.trim()
        val path = if (text.isNotEmpty()) "search/${if (remoteType == "movies") "movie" else remoteType}"
            else "$remoteType/genres/all/all-types/all-countries/all-years"
        val rows = get("https://api.simkl.com/$path", mapOf("page" to "$page", "limit" to "10", "extended" to "full") +
            if (text.isNotEmpty()) mapOf("q" to text) else emptyMap(), PublicTrackingSite.SIMKL).jsonArray
        return sitePage(PublicTrackingSite.SIMKL, rows) { simkl(it, remoteType) }
            .filter { it.remoteId > 0 && it.title.isNotBlank() }
    }

    private suspend fun get(url: String, params: Map<String, String> = emptyMap(), site: PublicTrackingSite? = null): JsonElement =
        http.get(url, params, site)

    internal fun shikimori(j: JsonObject, kind: String): TrackingMetadata {
        val id = j.number("id") ?: 0
        val image = j.obj("image").str("original")
        return TrackingMetadata(1, id, j.str("russian") ?: j.str("name").orEmpty(),
            listOfNotNull(j.str("name")), image?.let { if (it.startsWith("/")) "https://shikimori.io$it" else it },
            cleanTrackingDescription(j.str("description")), j.decimal("score"),
            tags = j.arr("genres").mapNotNull { it.jsonObject.str("name") },
            year = j.str("aired_on")?.take(4)?.toIntOrNull(),
            totalChapters = j.integer(if (kind == "VIDEO") "episodes" else "chapters"),
            titleVariants = trackerTitleVariants(1, j),
            url = "https://shikimori.io/${if (kind == "VIDEO") "animes" else "mangas"}/$id",
            mediaKind = when {
                kind == "VIDEO" -> "VIDEO"
                j.str("kind") in listOf("light_novel", "novel") -> "NOVEL"
                j.str("kind") != null -> "MANGA"
                else -> kind
            })
    }

    internal fun mal(j: JsonObject, kind: String): TrackingMetadata {
        val id = j.number("id") ?: 0
        val alts = j.obj("alternative_titles")
        return TrackingMetadata(3, id, j.str("title").orEmpty(),
            alts.arr("synonyms").mapNotNull { (it as? JsonPrimitive)?.contentOrNull } + listOfNotNull(alts.str("ja"), alts.str("en")),
            j.obj("main_picture").str("large") ?: j.obj("main_picture").str("medium"),
            cleanTrackingDescription(j.str("synopsis")), j.decimal("mean"),
            tags = j.arr("genres").mapNotNull { it.jsonObject.str("name") },
            authors = j.arr("authors").map { it.jsonObject.obj("node") }
                .map { listOfNotNull(it.str("first_name"), it.str("last_name")).joinToString(" ") }.filter(String::isNotBlank),
            year = j.str("start_date")?.take(4)?.toIntOrNull(),
            totalChapters = j.integer(if (kind == "VIDEO") "num_episodes" else "num_chapters"),
            titleVariants = trackerTitleVariants(3, j),
            url = "https://myanimelist.net/${if (kind == "VIDEO") "anime" else "manga"}/$id",
            mediaKind = when {
                kind == "VIDEO" -> "VIDEO"
                j.str("media_type") in listOf("light_novel", "novel") -> "NOVEL"
                j.str("media_type") != null -> "MANGA"
                else -> kind
            })
    }

    internal fun mangaUpdates(j: JsonObject, kind: String): TrackingMetadata = TrackingMetadata(
        6, j.number("series_id") ?: 0, j.str("title").orEmpty(),
        j.arr("associated").mapNotNull { it.jsonObject.str("title") },
        j.obj("image").obj("url").str("original"), cleanTrackingDescription(j.str("description")),
        j.decimal("bayesian_rating"), tags = j.arr("genres").mapNotNull { it.jsonObject.str("genre") },
        authors = j.arr("authors").mapNotNull { it.jsonObject.str("name") }.distinct(),
        year = j.str("year")?.take(4)?.toIntOrNull(), url = j.str("url") ?: "https://www.mangaupdates.com",
        mediaKind = when {
            j.str("type")?.contains("Novel", true) == true -> "NOVEL"
            j.str("type") != null -> "MANGA"
            else -> kind
        },
    )

    internal fun simkl(raw: JsonObject, remoteType: String = "anime"): TrackingMetadata {
        val j = (raw["show"] as? JsonObject) ?: (raw["movie"] as? JsonObject) ?: raw
        val id = j.obj("ids").number("simkl_id") ?: j.obj("ids").number("simkl") ?: j.number("id") ?: 0
        return TrackingMetadata(7, id, j.str("title").orEmpty(),
            (listOfNotNull(j.str("title_en"), j.str("title_romaji")) +
                j.arr("alt_titles").mapNotNull { it.jsonObject.str("name") }).distinct(),
            j.str("poster")?.let { if (it.startsWith("https://")) it else "https://simkl.in/posters/${it}_m.jpg" },
            cleanTrackingDescription(j.str("overview")), j.obj("ratings").obj("simkl").decimal("rating"),
            tags = j.arr("genres").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            year = j.integer("year"), totalChapters = j.integer("total_episodes"),
            titleVariants = trackerTitleVariants(7, j),
            url = "https://simkl.com/$remoteType/$id", mediaKind = "VIDEO", remoteType = remoteType)
    }
}

internal fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.arr(key: String) = this[key] as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
internal fun JsonObject.number(key: String) = str(key)?.toLongOrNull()
internal fun JsonObject.integer(key: String) = str(key)?.toIntOrNull()
internal fun JsonObject.decimal(key: String) = str(key)?.toFloatOrNull()?.takeIf { it.isFinite() }
internal fun HttpRequestBuilder.jsonBody(body: JsonElement) { contentType(ContentType.Application.Json); setBody(body.toString()) }

fun cleanTrackingDescription(value: String?): String? = value?.replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n")
    ?.replace(Regex("<[^>]+>"), "")?.replace("&nbsp;", " ")?.replace("&amp;", "&")
    ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&#039;", "'")
    ?.replace(Regex("\\n[ \\t]*\\n(?:[ \\t]*\\n)+"), "\n\n")?.trim()?.takeIf(String::isNotBlank)
