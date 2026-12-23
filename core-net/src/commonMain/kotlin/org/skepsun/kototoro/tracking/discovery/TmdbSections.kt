package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * TMDB v3 discovery, search, details and supplements. Movies and TV shows share one video catalog,
 * so IDs follow Android `TmdbRepository`'s encoding (`tmdbId * 2 + (if (isTv) 1 else 0)`).
 */
internal class TmdbSections(
    private val client: HttpClient,
    private val clientIds: Map<Int, String>,
    private val titleLanguage: () -> String? = { null },
) {
    private data class QuerySpec(
        val path: String,
        val defaultIsTv: Boolean?,
        val extra: Map<String, String> = emptyMap(),
        val excludeAnimation: Boolean = false,
        /** Date the section's works air on; shown instead of the (often years old) first air date. */
        val airDate: String? = null,
    )

    suspend fun page(query: TrackingQuery): TrackingPage {
        val page = query.page
        val spec = when (query.sectionId) {
            Ids.TRENDING -> QuerySpec("/trending/all/day", null, excludeAnimation = true)
            Ids.TRENDING_MOVIES -> QuerySpec("/trending/movie/week", false, excludeAnimation = true)
            Ids.TRENDING_TV -> QuerySpec("/trending/tv/week", true, excludeAnimation = true)
            Ids.AIRING -> QuerySpec(
                "/tv/airing_today", true, excludeAnimation = true,
                airDate = query.date?.takeIf(TrackingDates::isDate),
            )
            Ids.NOW_PLAYING -> QuerySpec("/movie/now_playing", false, excludeAnimation = true)
            Ids.UPCOMING -> QuerySpec("/movie/upcoming", false, excludeAnimation = true)
            Ids.POPULAR -> QuerySpec("/movie/popular", false, excludeAnimation = true)
            Ids.RATING -> QuerySpec("/movie/top_rated", false, excludeAnimation = true)
            Ids.AIRING_ANIME -> {
                val today = query.date?.takeIf(TrackingDates::isDate) ?: "2026-01-01"
                // Everything with an episode airing today (long-running series included), most popular first.
                QuerySpec(
                    "/discover/tv",
                    true,
                    mapOf(
                        "sort_by" to "popularity.desc",
                        "with_origin_country" to "JP",
                        "with_genres" to ANIMATION_GENRE_ID,
                        "include_adult" to "false",
                        "air_date.gte" to today,
                        "air_date.lte" to today,
                        "timezone" to "Asia/Tokyo",
                    ),
                    airDate = today,
                )
            }
            Ids.ANIME_TV -> QuerySpec(
                "/discover/tv",
                true,
                mapOf(
                    "sort_by" to "popularity.desc",
                    "with_origin_country" to "JP",
                    "with_genres" to ANIMATION_GENRE_ID,
                    "vote_count.gte" to "20",
                    "include_adult" to "false",
                ),
            )
            Ids.ANIME_MOVIES -> QuerySpec(
                "/discover/movie",
                false,
                mapOf(
                    "sort_by" to "popularity.desc",
                    "with_genres" to ANIMATION_GENRE_ID,
                    "vote_count.gte" to "20",
                    "include_adult" to "false",
                ),
            )
            Ids.ANIME_RATING -> QuerySpec(
                "/discover/tv",
                true,
                mapOf(
                    "sort_by" to "vote_average.desc",
                    "with_genres" to ANIMATION_GENRE_ID,
                    "vote_count.gte" to "100",
                    "include_adult" to "false",
                ),
            )
            Ids.GENRE -> {
                val genre = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "请选择类型" }
                require(genre.all(Char::isDigit)) { "无效的类型编号" }
                QuerySpec(
                    "/discover/movie",
                    false,
                    mapOf(
                        "with_genres" to genre,
                        "sort_by" to "popularity.desc",
                        "vote_count.gte" to "20",
                        "include_adult" to "false",
                    ),
                )
            }
            else -> error("Unsupported TMDB section: ${query.sectionId}")
        }
        if (!spec.excludeAnimation) {
            val data = getPage(spec.path, spec.extra + ("page" to "$page"))
            return toPage(data, page, spec.defaultIsTv, false, spec.airDate)
        }
        // Dropping animation leaves a live-action page well short of a screenful, so one page here is two TMDB pages.
        val firstRaw = page * 2 - 1
        val first = toPage(getPage(spec.path, spec.extra + ("page" to "$firstRaw")), firstRaw, spec.defaultIsTv, true, spec.airDate)
        if (!first.hasMore) return first
        val second = toPage(
            getPage(spec.path, spec.extra + ("page" to "${firstRaw + 1}")), firstRaw + 1, spec.defaultIsTv, true, spec.airDate,
        )
        return TrackingPage((first.items + second.items).distinctBy { it.remoteId }, second.hasMore)
    }

    suspend fun browse(popular: Boolean, page: Int): TrackingPage {
        val path = if (popular) "/movie/popular" else "/movie/top_rated"
        return toPage(getPage(path, mapOf("page" to "$page")), page, defaultIsTv = false)
    }

    suspend fun search(query: String, page: Int): TrackingPage {
        val data = getPage(
            "/search/multi",
            mapOf("query" to query, "page" to "$page", "include_adult" to "false"),
        )
        return toPage(data, page, defaultIsTv = null)
    }

    suspend fun details(id: Long): TrackingMetadata {
        val (tmdbId, isTv) = decodeId(id)
        val data = get(
            "/${mediaPath(isTv)}/$tmdbId",
            mapOf("append_to_response" to "credits,images,translations", "include_image_language" to "zh,en,ja,null"),
        )
        return toMetadata(data, defaultIsTv = isTv, fullDetails = true)
            ?: error("追踪网站返回了无效的作品详情")
    }

    suspend fun supplement(id: Long): TrackingSupplement {
        val (tmdbId, isTv) = decodeId(id)
        val data = get(
            "/${mediaPath(isTv)}/$tmdbId",
            mapOf(
                "append_to_response" to "credits,recommendations,reviews,images",
                "include_image_language" to "zh,en,ja,null",
            ),
        )
        val credits = data.obj("credits")
        val cast = credits.arr("cast").mapNotNull { entry ->
            val person = entry as? JsonObject ?: return@mapNotNull null
            val pid = person.str("id") ?: return@mapNotNull null
            val actorName = person.str("name") ?: return@mapNotNull null
            TrackingPerson(
                id = pid,
                name = actorName,
                image = person.str("profile_path")?.let { AVATAR_URL + it },
                url = "$BASE_WEB_URL/person/$pid",
                role = person.str("character"),
            )
        }.take(MAX_PEOPLE)
        val staff = credits.arr("crew").mapNotNull { entry ->
            val person = entry as? JsonObject ?: return@mapNotNull null
            val job = person.str("job") ?: return@mapNotNull null
            if (job !in STAFF_JOBS) return@mapNotNull null
            val pid = person.str("id") ?: return@mapNotNull null
            val name = person.str("name") ?: return@mapNotNull null
            TrackingPerson(
                id = pid,
                name = name,
                image = person.str("profile_path")?.let { AVATAR_URL + it },
                url = "$BASE_WEB_URL/person/$pid",
                role = job,
            )
        }.distinctBy { it.id to it.role }.take(MAX_PEOPLE)
        val recommendations = data.obj("recommendations").arr("results").mapNotNull { entry ->
            val item = (entry as? JsonObject)?.let { toMetadata(it, defaultIsTv = isTv) } ?: return@mapNotNull null
            TrackingRelated(item, "推荐")
        }
        val reviews = data.obj("reviews").arr("results").mapNotNull { entry ->
            val r = entry as? JsonObject ?: return@mapNotNull null
            val content = cleanTrackingDescription(r.str("content")).orEmpty().trim()
            val author = r.str("author").orEmpty().ifBlank { r.obj("author_details").str("username").orEmpty() }
            if (content.isBlank() || author.isBlank()) return@mapNotNull null
            val avatarPath = r.obj("author_details").str("avatar_path")
            val avatarUrl = avatarPath?.let {
                if (it.startsWith("/http")) it.drop(1) else if (it.startsWith("/")) AVATAR_URL + it else it
            }
            TrackingReview(
                id = r.str("id").orEmpty(),
                title = content.lineSequence().firstOrNull()?.take(48).orEmpty(),
                author = author,
                avatarUrl = avatarUrl,
                postedAt = r.str("created_at")?.take(10),
                excerpt = content.take(280),
                url = r.str("url").orEmpty(),
                rating = r.obj("author_details").decimal("rating"),
                body = completeTrackingArticleBody(r.str("content"), TrackingArticleFormat.MARKDOWN),
            )
        }.take(10)
        val episodes = if (isTv) {
            val seasonNumbers = data.arr("seasons").mapNotNull { entry ->
                (entry as? JsonObject)?.integer("season_number")?.takeIf { it > 0 }
            }.sorted().take(3)
            val result = mutableListOf<TrackingEpisode>()
            var runningNumber = 0
            for (seasonNumber in seasonNumbers) {
                val seasonData = runCatching { get("/tv/$tmdbId/season/$seasonNumber") }.getOrNull() ?: continue
                seasonData.arr("episodes").forEach { entry ->
                    val ep = entry as? JsonObject ?: return@forEach
                    val epId = ep.number("id") ?: return@forEach
                    val epNum = ep.integer("episode_number") ?: return@forEach
                    runningNumber += 1
                    val rawTitle = ep.str("name")?.trim().orEmpty()
                    val title = if (seasonNumbers.size > 1 && rawTitle.isNotBlank()) "S${seasonNumber}E${epNum} · $rawTitle" else rawTitle
                    val duration = ep.integer("runtime")?.takeIf { it > 0 }?.let { "${it}m" }
                    result += TrackingEpisode(
                        id = epId,
                        number = if (seasonNumbers.size > 1) runningNumber.toFloat() else epNum.toFloat(),
                        title = title,
                        airDate = ep.str("air_date")?.trim()?.takeIf { it.isNotBlank() },
                        duration = duration,
                        summary = cleanTrackingDescription(ep.str("overview"))?.trim()?.takeIf { it.isNotBlank() },
                    )
                }
            }
            result
        } else {
            emptyList()
        }
        return TrackingSupplement(
            characters = cast,
            staff = staff,
            recommendations = recommendations,
            reviews = reviews,
            logoUrl = bestLogoUrl(data.obj("images")),
            episodes = episodes,
        )
    }

    suspend fun personProfile(id: Int): TrackingEntityProfile {
        val data = get("/person/$id", mapOf("append_to_response" to "combined_credits"))
        val name = data.str("name") ?: error("Person unavailable")
        check(data.integer("id") == id) { "Invalid profile identity" }
        val credits = data.obj("combined_credits")
        val allCredits = buildList {
            for ((list, role) in listOf("cast" to "character", "crew" to "job")) {
                credits.arr(list).forEach { element ->
                    val row = element as? JsonObject ?: return@forEach
                    if (row.str("media_type") !in listOf("movie", "tv")) return@forEach
                    val item = toMetadata(row, defaultIsTv = null) ?: return@forEach
                    add(TrackingRelated(item, row.str(role).orEmpty()))
                }
            }
        }
        val works = allCredits.groupBy { it.item.remoteId }.values.take(24).map { sameWork ->
            sameWork.first().copy(relation = sameWork.map { it.relation }.filter(String::isNotBlank)
                .distinct().joinToString(" · "))
        }
        return TrackingEntityProfile(
            TrackingPerson(id.toString(), name, data.str("profile_path")?.let { AVATAR_URL + it },
                "$BASE_WEB_URL/person/$id", data.str("known_for_department")),
            data.arr("also_known_as").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
                .filter { it.isNotBlank() && it != name }.distinct().take(8),
            cleanTrackingDescription(data.str("biography")),
            emptyList(),
            works,
            incomplete = data["combined_credits"] !is JsonObject,
        )
    }

    private fun toPage(
        data: JsonObject,
        page: Int,
        defaultIsTv: Boolean?,
        excludeAnimation: Boolean = false,
        airDate: String? = null,
    ): TrackingPage {
        val rows = data.arr("results")
        val items = rows.mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            if (excludeAnimation && hasGenre(row, ANIMATION_GENRE_ID_INT)) return@mapNotNull null
            toMetadata(row, defaultIsTv)?.let { if (airDate != null) it.copy(releaseDate = airDate) else it }
        }
        val totalPages = data.integer("total_pages")
        val hasMore = if (totalPages != null) page < totalPages && rows.isNotEmpty() else rows.size >= PAGE_SIZE
        return TrackingPage(items, hasMore)
    }

    private fun hasGenre(row: JsonObject, genreId: Int): Boolean =
        row.arr("genre_ids").any { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() == genreId } ||
            row.arr("genres").any { (it as? JsonObject)?.integer("id") == genreId }

    internal fun toMetadata(json: JsonObject, defaultIsTv: Boolean?, fullDetails: Boolean = false): TrackingMetadata? {
        val isTv = when (json.str("media_type")) {
            "tv" -> true
            "movie" -> false
            else -> defaultIsTv ?: return null
        }
        val tmdbId = json.number("id")?.takeIf { it > 0 } ?: return null
        val title = json.str(if (isTv) "name" else "title") ?: return null
        val original = json.str(if (isTv) "original_name" else "original_title")
        val date = json.str(if (isTv) "first_air_date" else "release_date")
        val genres = json.arr("genres").mapNotNull { (it as? JsonObject)?.str("name") }
        val authors = if (fullDetails) {
            val creators = json.arr("created_by").mapNotNull { (it as? JsonObject)?.str("name") }
            val crew = json.obj("credits").arr("crew").mapNotNull { entry ->
                val person = entry as? JsonObject ?: return@mapNotNull null
                if (person.str("job") in STAFF_JOBS) person.str("name") else null
            }
            (creators + crew).distinct().take(MAX_PEOPLE)
        } else {
            emptyList()
        }
        return TrackingMetadata(
            service = PublicTrackingSite.TMDB.id,
            remoteId = encodeId(tmdbId, isTv),
            title = title,
            alternateTitles = listOfNotNull(original).filter { it != title },
            coverUrl = json.str("poster_path")?.let { IMAGE_URL + it },
            description = cleanTrackingDescription(json.str("overview")),
            score = json.decimal("vote_average")?.takeIf { it > 0f },
            scoreMax = 10f,
            tags = genres,
            authors = authors,
            year = date?.take(4)?.toIntOrNull(),
            totalChapters = if (isTv) json.integer("number_of_episodes")?.takeIf { it > 0 } else null,
            url = "$BASE_WEB_URL/${mediaPath(isTv)}/$tmdbId",
            mediaKind = "VIDEO",
            remoteType = mediaPath(isTv),
            releaseDate = date?.takeIf(TrackingDates::isDate),
            logoUrl = bestLogoUrl(json.obj("images")),
            titleVariants = trackerTitleVariants(9, json),
        )
    }

    private fun bestLogoUrl(images: JsonObject): String? {
        val logos = images.arr("logos").mapNotNull { it as? JsonObject }
            .filter {
                val path = it.str("file_path") ?: return@filter false
                !path.endsWith(".svg", ignoreCase = true)
            }
        if (logos.isEmpty()) return null
        val preferredOrder = listOf("zh", "en", "ja", null)
        val chosen = preferredOrder.firstNotNullOfOrNull { lang ->
            logos.firstOrNull { it.str("iso_639_1") == lang }
        } ?: logos.first()
        return chosen.str("file_path")?.let { IMAGE_URL + it }
    }

    private suspend fun getPage(path: String, params: Map<String, String>): JsonObject =
        tmdbTitlePage(LANGUAGE, titleLanguage()) { get(path, params, it) }

    private suspend fun get(path: String, params: Map<String, String> = emptyMap(), language: String = LANGUAGE): JsonObject {
        val apiKey = clientIds[PublicTrackingSite.TMDB.id]?.takeIf { it.isNotBlank() }
            ?: error("此网站缺少应用配置")
        val response = client.get("$BASE_API_URL$path") {
            parameter("api_key", apiKey)
            parameter("language", language)
            params.forEach { (key, value) -> parameter(key, value) }
        }
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    companion object {
        private const val BASE_API_URL = "https://api.themoviedb.org/3"
        private const val BASE_WEB_URL = "https://www.themoviedb.org"
        private const val IMAGE_URL = "https://image.tmdb.org/t/p/w500"
        private const val AVATAR_URL = "https://image.tmdb.org/t/p/w185"
        private const val LANGUAGE = "zh-CN"
        private const val PAGE_SIZE = 20
        private const val MAX_PEOPLE = 12
        private const val ANIMATION_GENRE_ID = "16"
        private const val ANIMATION_GENRE_ID_INT = 16
        private val STAFF_JOBS = setOf("Director", "Writer", "Screenplay", "Creator")

        fun encodeId(tmdbId: Long, isTv: Boolean): Long = tmdbId * 2 + if (isTv) 1 else 0

        fun decodeId(id: Long): Pair<Long, Boolean> = (id shr 1) to (id and 1L == 1L)

        private fun mediaPath(isTv: Boolean) = if (isTv) "tv" else "movie"
    }
}
