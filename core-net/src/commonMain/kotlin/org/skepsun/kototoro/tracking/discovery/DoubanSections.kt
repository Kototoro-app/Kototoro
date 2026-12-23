package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * Douban public Rexxar v2 discovery, search, details and supplements across video, novels and manga.
 * Requests require a mobile `Referer` and mobile `User-Agent`; `doubanio.com` cover URLs also require `Referer`.
 */
internal class DoubanSections(private val client: HttpClient) {
    suspend fun page(mediaKind: String, query: TrackingQuery): TrackingPage = when (mediaKind) {
        "VIDEO" -> videoPage(query)
        "NOVEL" -> novelPage(query)
        "MANGA" -> mangaPage(query)
        else -> error("此网站不支持该作品类型")
    }

    suspend fun browse(mediaKind: String, popular: Boolean, page: Int): TrackingPage = when (mediaKind) {
        "VIDEO" -> collection(
            if (popular) "movie_showing" else "movie_top250",
            mediaKind = "VIDEO",
            page = page,
            referer = MOVIE_REFERER,
        )
        "NOVEL" -> collection(
            if (popular) "book_bestseller" else "book_top250",
            mediaKind = "NOVEL",
            page = page,
            referer = BOOK_REFERER,
        )
        "MANGA" -> recommend(
            path = "/book/recommend",
            tags = "漫画",
            sort = if (popular) "T" else "S",
            mediaKind = "MANGA",
            page = page,
            referer = BOOK_REFERER,
        )
        else -> error("此网站不支持该作品类型")
    }

    suspend fun search(query: String, mediaKind: String, page: Int): TrackingPage {
        val start = (page - 1) * PAGE_SIZE
        val type = if (mediaKind == "VIDEO") "movie" else "book"
        val data = get(
            "/search/subjects",
            mapOf("q" to query, "type" to type, "start" to "$start", "count" to "$PAGE_SIZE"),
            referer = SEARCH_REFERER,
        ).jsonObject
        val subjects = data.obj("subjects")
        val raw = subjects.arr("items")
        val items = raw.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val targetType = obj.str("target_type")
            if (mediaKind == "VIDEO" && targetType !in VIDEO_TYPES) return@mapNotNull null
            if (mediaKind != "VIDEO" && targetType != "book") return@mapNotNull null
            val target = obj.obj("target")
            toMetadata(target, mediaKind, forcedType = targetType)
        }
        val total = subjects.integer("total")
        val hasMore = hasMore(start, raw.size, total)
        return TrackingPage(items, hasMore)
    }

    suspend fun details(id: Long, mediaKind: String, remoteType: String? = null): TrackingMetadata {
        val path = detailPath(mediaKind, remoteType)
        val data = get("/$path/$id", referer = "https://m.douban.com/$path/subject/$id/").jsonObject
        return toMetadata(data, mediaKind, forcedType = data.str("type") ?: path)
            ?: error("追踪网站返回了无效的作品详情")
    }

    suspend fun supplement(id: Long, mediaKind: String, remoteType: String? = null): TrackingSupplement = coroutineScope {
        val path = detailPath(mediaKind, remoteType)
        val referer = "https://m.douban.com/$path/subject/$id/"
        val recsDeferred = async {
            safeGet("/$path/$id/recommendations", referer)?.let { element ->
                val rows = element as? JsonArray ?: (element as? JsonObject)?.arr("items") ?: JsonArray(emptyList())
                rows.mapNotNull { entry ->
                    val item = (entry as? JsonObject)?.let { toMetadata(it, mediaKind) } ?: return@mapNotNull null
                    TrackingRelated(item, "推荐")
                }
            }.orEmpty()
        }
        val creditsDeferred = if (path != "book") {
            async { safeGet("/$path/$id/credits", referer) as? JsonObject }
        } else {
            null
        }
        val interestsDeferred = async {
            safeGet("/$path/$id/interests?count=12&order_by=hot", referer) as? JsonObject
        }
        val reviewsDeferred = async {
            safeGet("/$path/$id/reviews?count=10", referer) as? JsonObject
        }
        val credits = creditsDeferred?.await()
        val people = credits?.arr("items").orEmpty().mapNotNull { it as? JsonObject }
        val staff = people.filter { person ->
            person.arr("roles").any { (it as? JsonPrimitive)?.contentOrNull in STAFF_ROLES }
        }.mapNotNull { toPerson(it) }.take(MAX_PEOPLE)
        val characters = people.filter { person ->
            person.arr("roles").none { (it as? JsonPrimitive)?.contentOrNull in STAFF_ROLES }
        }.mapNotNull { toPerson(it) }.take(MAX_PEOPLE)
        val comments = interestsDeferred.await()?.arr("interests").orEmpty().mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val author = user.str("name").orEmpty()
            val comment = j.str("comment").orEmpty().trim()
            if (author.isBlank() || comment.isBlank()) return@mapNotNull null
            TrackingCommentThread(
                id = j.str("id").orEmpty(),
                author = author,
                avatarUrl = user.str("avatar"),
                userUrl = user.str("url"),
                rating = j.obj("rating").decimal("value")?.let { it * 2f },
                postedAt = j.str("create_time")?.take(10),
                content = comment,
                body = completeTrackingArticleBody(comment, TrackingArticleFormat.PLAIN),
            )
        }
        val reviews = reviewsDeferred.await()?.arr("reviews").orEmpty().mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val author = user.str("name").orEmpty()
            val title = j.str("title").orEmpty().trim()
            val excerpt = cleanTrackingDescription(j.str("abstract")).orEmpty().trim()
            val url = j.str("url").orEmpty()
            if (author.isBlank() || (title.isBlank() && excerpt.isBlank())) return@mapNotNull null
            TrackingReview(
                id = j.str("id").orEmpty(),
                title = title.ifBlank { excerpt.take(48) },
                author = author,
                avatarUrl = user.str("avatar"),
                userUrl = user.str("url"),
                postedAt = j.str("create_time")?.take(10),
                excerpt = excerpt.ifBlank { title }.take(280),
                url = url,
                rating = j.obj("rating").decimal("value")?.let { it * 2f },
            )
        }
        TrackingSupplement(
            characters = characters,
            staff = staff,
            recommendations = recsDeferred.await(),
            comments = comments,
            reviews = reviews,
        )
    }

    private suspend fun videoPage(query: TrackingQuery): TrackingPage = when (query.sectionId) {
        Ids.NOW_PLAYING, Ids.POPULAR -> collection("movie_showing", "VIDEO", query.page, MOVIE_REFERER)
        Ids.WEEKLY -> unpagedCollection("movie_weekly_best", "VIDEO", query.page, MOVIE_REFERER)
        Ids.TRENDING -> collection("tv_hot", "VIDEO", query.page, TV_REFERER)
        Ids.GLOBAL_TV -> unpagedCollection("tv_global_best_weekly", "VIDEO", query.page, TV_REFERER)
        Ids.RATING -> collection("movie_top250", "VIDEO", query.page, MOVIE_REFERER)
        Ids.GENRE -> {
            val tag = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "请选择分类" }
            recommend("/movie/recommend", tag, "T", "VIDEO", query.page, MOVIE_REFERER)
        }
        else -> error("Unsupported Douban video section: ${query.sectionId}")
    }

    private suspend fun novelPage(query: TrackingQuery): TrackingPage = when (query.sectionId) {
        Ids.NEW_RELEASES -> recommend("/book/recommend", "小说", "R", "NOVEL", query.page, BOOK_REFERER)
        Ids.TRENDING -> collection("book_fiction", "NOVEL", query.page, BOOK_REFERER)
        Ids.LIGHT_NOVELS -> recommend("/book/recommend", "轻小说", "T", "NOVEL", query.page, BOOK_REFERER)
        Ids.POPULAR -> collection("book_bestseller", "NOVEL", query.page, BOOK_REFERER)
        Ids.RATING -> collection("book_top250", "NOVEL", query.page, BOOK_REFERER)
        Ids.GENRE -> {
            val tag = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "请选择标签" }
            recommend("/book/recommend", tag, "T", "NOVEL", query.page, BOOK_REFERER)
        }
        else -> error("Unsupported Douban novel section: ${query.sectionId}")
    }

    private suspend fun mangaPage(query: TrackingQuery): TrackingPage = when (query.sectionId) {
        Ids.NEW_RELEASES -> recommend("/book/recommend", "漫画", "R", "MANGA", query.page, BOOK_REFERER)
        Ids.POPULAR -> recommend("/book/recommend", "漫画", "T", "MANGA", query.page, BOOK_REFERER)
        Ids.RATING -> recommend("/book/recommend", "漫画", "S", "MANGA", query.page, BOOK_REFERER)
        Ids.GENRE -> {
            val tag = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "请选择标签" }
            val tags = if (tag == "漫画") "漫画" else "漫画,$tag"
            recommend("/book/recommend", tags, "T", "MANGA", query.page, BOOK_REFERER)
        }
        else -> error("Unsupported Douban manga section: ${query.sectionId}")
    }

    private suspend fun unpagedCollection(
        collectionId: String,
        mediaKind: String,
        page: Int,
        referer: String,
    ): TrackingPage {
        if (page > 1) return TrackingPage(emptyList(), hasMore = false)
        val result = collection(collectionId, mediaKind, page = 1, referer = referer)
        return result.copy(hasMore = false)
    }

    private suspend fun collection(
        collectionId: String,
        mediaKind: String,
        page: Int,
        referer: String,
    ): TrackingPage {
        val start = (page - 1) * PAGE_SIZE
        val data = get(
            "/subject_collection/$collectionId/items",
            mapOf("start" to "$start", "count" to "$PAGE_SIZE"),
            referer = referer,
        ).jsonObject
        val raw = data.arr("subject_collection_items")
        val items = raw.mapNotNull { (it as? JsonObject)?.let { row -> toMetadata(row, mediaKind) } }
        return TrackingPage(items, hasMore(start, raw.size, data.integer("total")))
    }

    private suspend fun recommend(
        path: String,
        tags: String,
        sort: String,
        mediaKind: String,
        page: Int,
        referer: String,
    ): TrackingPage {
        val start = (page - 1) * PAGE_SIZE
        val data = get(
            path,
            mapOf("start" to "$start", "count" to "$PAGE_SIZE", "tags" to tags, "sort" to sort),
            referer = referer,
        ).jsonObject
        val raw = data.arr("items")
        val items = raw.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val type = obj.str("type")
            // Recommend feeds occasionally mix in editorial chart cards with non-numeric IDs.
            if (mediaKind == "VIDEO" && type != null && type !in VIDEO_TYPES) return@mapNotNull null
            if (mediaKind != "VIDEO" && type != null && type != "book") return@mapNotNull null
            val item = toMetadata(obj, mediaKind) ?: return@mapNotNull null
            if (!matchesBookKind(obj, item, mediaKind)) return@mapNotNull null
            item
        }
        return TrackingPage(items, hasMore(start, raw.size, data.integer("total")))
    }

    private fun matchesBookKind(json: JsonObject, item: TrackingMetadata, mediaKind: String): Boolean {
        if (mediaKind != "MANGA" && mediaKind != "NOVEL") return true
        val haystack = buildString {
            append(item.title).append(' ')
            append(json.str("card_subtitle").orEmpty()).append(' ')
            item.tags.forEach { append(it).append(' ') }
        }
        val hasNovelMarker = NOVEL_MARKERS.any { it in haystack }
        val hasMangaMarker = MANGA_MARKERS.any { it in haystack }
        return when (mediaKind) {
            "MANGA" -> !(hasNovelMarker && !hasMangaMarker) && !("轻小说" in haystack && !("漫画版" in haystack || "漫画" in item.title))
            "NOVEL" -> !(hasMangaMarker && !hasNovelMarker)
            else -> true
        }
    }

    internal fun toMetadata(json: JsonObject, mediaKind: String, forcedType: String? = null): TrackingMetadata? {
        val id = json.number("id")?.takeIf { it > 0 } ?: return null
        val title = json.str("title") ?: return null
        val rawType = forcedType ?: json.str("type")
        val remoteType = when {
            mediaKind != "VIDEO" || rawType == "book" -> "book"
            rawType == "tv" || json.str("is_tv") == "true" -> "tv"
            else -> "movie"
        }
        val pic = json.obj("pic")
        val coverUrl = pic.str("large") ?: pic.str("normal")
            ?: json.obj("cover").str("url")
            ?: json.str("cover_url")
        val score = json.obj("rating").decimal("value")?.takeIf { it > 0f }
        val scoreMax = json.obj("rating").decimal("max")?.takeIf { it > 0f } ?: 10f
        val altTitles = buildList {
            json.str("original_title")?.let(::add)
            json.str("origin_title")?.let(::add)
            json.arr("aka").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
                .forEach(::add)
        }.filter { it != title }.distinct()
        val tags = (
            json.arr("genres").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) } +
                json.arr("tags").mapNotNull { entry ->
                    when (entry) {
                        is JsonPrimitive -> entry.contentOrNull?.takeIf(String::isNotBlank)
                        is JsonObject -> entry.str("name")
                        else -> null
                    }
                }
            ).distinct()
        val authors = (
            json.arr("directors").mapNotNull { (it as? JsonObject)?.str("name") } +
                json.arr("author").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            ).distinct()
        val pubdate = json.arr("pubdate").firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
        val releaseDate = pubdate?.takeIf(TrackingDates::isDate)
            ?: FULL_DATE_REGEX.find(json.str("card_subtitle").orEmpty())?.value?.takeIf(TrackingDates::isDate)
        val year = json.str("year")?.take(4)?.toIntOrNull()
            ?: pubdate?.take(4)?.toIntOrNull()
            ?: YEAR_REGEX.find(json.str("card_subtitle").orEmpty())?.value?.toIntOrNull()
        val canonicalUrl = if (remoteType == "book") {
            "https://book.douban.com/subject/$id/"
        } else {
            "https://movie.douban.com/subject/$id/"
        }
        return TrackingMetadata(
            service = PublicTrackingSite.DOUBAN.id,
            titleVariants = trackerTitleVariants(10, json),
            remoteId = id,
            title = title,
            alternateTitles = altTitles,
            coverUrl = coverUrl,
            description = cleanTrackingDescription(json.str("intro") ?: json.str("description")),
            score = score,
            scoreMax = scoreMax,
            tags = tags,
            authors = authors,
            year = year,
            totalChapters = if (remoteType == "tv") json.integer("episodes_count")?.takeIf { it > 0 } else null,
            url = canonicalUrl,
            mediaKind = mediaKind,
            remoteType = remoteType,
            releaseDate = releaseDate,
        )
    }

    private fun toPerson(json: JsonObject): TrackingPerson? {
        val id = json.str("id") ?: return null
        val name = json.str("name") ?: return null
        val avatar = json.obj("avatar")
        val role = json.str("character") ?: json.arr("roles")
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            .joinToString(" / ")
            .takeIf(String::isNotBlank)
        return TrackingPerson(
            id = id,
            name = name,
            image = avatar.str("large") ?: avatar.str("normal"),
            url = json.str("sharing_url"),
            role = role,
        )
    }

    private fun detailPath(mediaKind: String, remoteType: String?): String = when {
        mediaKind != "VIDEO" || remoteType == "book" -> "book"
        remoteType == "tv" -> "tv"
        else -> "movie"
    }

    private fun hasMore(start: Int, rawCount: Int, total: Int?): Boolean = when {
        rawCount <= 0 -> false
        total != null -> start + rawCount < total
        else -> rawCount >= PAGE_SIZE
    }

    private suspend fun safeGet(path: String, referer: String): JsonElement? = try {
        get(path, referer = referer)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun get(
        path: String,
        params: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
    ): JsonElement {
        val response = client.get("$BASE_API_URL$path") {
            header("Referer", referer)
            header("User-Agent", MOBILE_USER_AGENT)
            params.forEach { (key, value) -> parameter(key, value) }
        }
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        return Json.parseToJsonElement(response.bodyAsText())
    }

    companion object {
        private const val BASE_API_URL = "https://m.douban.com/rexxar/api/v2"
        private const val DEFAULT_REFERER = "https://m.douban.com/"
        private const val MOVIE_REFERER = "https://m.douban.com/movie/"
        private const val TV_REFERER = "https://m.douban.com/tv/"
        private const val BOOK_REFERER = "https://m.douban.com/book/"
        private const val SEARCH_REFERER = "https://m.douban.com/search/"
        internal const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        private const val PAGE_SIZE = 20
        private const val MAX_PEOPLE = 12
        private val VIDEO_TYPES = setOf("movie", "tv")
        private val STAFF_ROLES = setOf("导演", "编剧", "制片人", "监制")
        private val YEAR_REGEX = Regex("\\b(19|20)\\d{2}\\b")
        private val FULL_DATE_REGEX = Regex("\\b(19|20)\\d{2}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b")
        private val NOVEL_MARKERS = listOf("小说", "轻小说", "散文", "随笔", "文学", "长篇小说", "短篇小说", "文库")
        private val MANGA_MARKERS = listOf("漫画", "绘本", "连环画", "コミック", "画集")
    }
}
