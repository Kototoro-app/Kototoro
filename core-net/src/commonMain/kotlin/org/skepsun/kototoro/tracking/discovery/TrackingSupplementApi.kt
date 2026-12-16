package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

data class TrackingPerson(val id: String, val name: String, val image: String?, val url: String?, val role: String?,
    val voiceActors: List<TrackingPerson> = emptyList())
data class TrackingRelated(val item: TrackingMetadata, val relation: String)
data class TrackingCommentReply(
    val id: String,
    val author: String,
    val avatarUrl: String? = null,
    val userUrl: String? = null,
    val postedAt: String? = null,
    val content: String,
)
data class TrackingCommentThread(
    val id: String,
    val author: String,
    val avatarUrl: String? = null,
    val userUrl: String? = null,
    val rating: Float? = null,
    val status: String? = null,
    val postedAt: String? = null,
    val content: String,
    val replies: List<TrackingCommentReply> = emptyList(),
    val replyTargetId: String? = null,
    val title: String? = null,
    val url: String? = null,
    val body: TrackingArticleBody? = null,
)
data class TrackingReview(
    val id: String,
    val title: String,
    val author: String,
    val avatarUrl: String? = null,
    val userUrl: String? = null,
    val postedAt: String? = null,
    val excerpt: String,
    val url: String,
    val repliesCount: Int? = null,
    val rating: Float? = null,
    val body: TrackingArticleBody? = null,
)

enum class TrackingArticleFormat { PLAIN, MARKDOWN }

data class TrackingArticleBody(val text: String, val format: TrackingArticleFormat)

internal fun completeTrackingArticleBody(raw: String?, format: TrackingArticleFormat): TrackingArticleBody? =
    raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64_000 }?.let { TrackingArticleBody(it, format) }

internal fun hideAniListReviewSpoilers(text: String): String = buildString {
    var start = 0
    while (start < text.length) {
        val opening = text.indexOf("~!", start)
        if (opening < 0) {
            append(text, start, text.length)
            break
        }
        append(text, start, opening)
        append("•••")
        val closing = text.indexOf("!~", opening + 2)
        if (closing < 0) break
        start = closing + 2
    }
}

data class TrackingEpisode(
    val id: Long,
    val number: Float,
    val title: String,
    val originalTitle: String? = null,
    val airDate: String? = null,
    val duration: String? = null,
    val summary: String? = null,
)
data class TrackingSupplement(
    val characters: List<TrackingPerson> = emptyList(),
    val staff: List<TrackingPerson> = emptyList(),
    val related: List<TrackingRelated> = emptyList(),
    val recommendations: List<TrackingRelated> = emptyList(),
    val comments: List<TrackingCommentThread> = emptyList(),
    val reviews: List<TrackingReview> = emptyList(),
    val logoUrl: String? = null,
    val episodes: List<TrackingEpisode> = emptyList(),
)

/** Optional detail sections load independently of the work's core metadata and local binding. */
internal class TrackingSupplementApi(
    private val client: HttpClient,
    private val clientIds: Map<Int, String>,
    private val catalog: (PublicTrackingSite, JsonObject, String) -> TrackingMetadata,
    private val bangumiBaseUrl: String,
) {
    suspend fun load(site: PublicTrackingSite, id: Long, kind: String): TrackingSupplement = when (site) {
        PublicTrackingSite.ANILIST -> anilist(id, kind)
        PublicTrackingSite.BANGUMI -> bangumi(id, kind)
        PublicTrackingSite.SHIKIMORI -> shikimori(id, kind)
        PublicTrackingSite.MAL -> mal(id, kind)
        PublicTrackingSite.KITSU -> kitsu(id, kind)
        PublicTrackingSite.MANGAUPDATES -> mangaUpdates(id)
        else -> TrackingSupplement()
    }

    private suspend fun anilist(id: Long, kind: String): TrackingSupplement = coroutineScope {
        val query = """query { Media(id: $id) {
            characters(perPage: 12) { edges { role node { id name { full } image { large } siteUrl }
                voiceActors(language: JAPANESE) { id name { full } image { large } siteUrl } } }
            staff(perPage: 12) { edges { role node { id name { full } image { large } siteUrl } } }
            relations { edges { relationType node { $RELATED_FIELDS } } }
            recommendations(perPage: 12, sort: RATING_DESC) { nodes { mediaRecommendation { $RELATED_FIELDS } } }
            reviews(perPage: 10, sort: RATING_DESC) { nodes { id summary body(asHtml: false) rating score siteUrl createdAt
                user { id name avatar { large } siteUrl } } }
            airingSchedule(perPage: 100) { nodes { id episode airingAt } }
            streamingEpisodes { title }
        } }"""
        val mediaDeferred = async {
            val result = client.post("https://graphql.anilist.co") {
                expectSuccess = true
                jsonBody(buildJsonObject { put("query", query) })
            }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
            check(result.arr("errors").isEmpty())
            result.obj("data").obj("Media")
        }
        val threadsDeferred = async {
            runCatching {
                val threadQuery = """query { Page(perPage: 12) {
                    threads(mediaCategoryId: $id, sort: REPLIED_AT_DESC) {
                        id title body(asHtml: false) createdAt replyCount siteUrl
                        user { id name avatar { large } siteUrl }
                    }
                } }"""
                val res = client.post("https://graphql.anilist.co") {
                    expectSuccess = true
                    jsonBody(buildJsonObject { put("query", threadQuery) })
                }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
                res.obj("data").obj("Page").arr("threads")
            }.getOrDefault(JsonArray(emptyList()))
        }
        val data = mediaDeferred.await()
        fun person(j: JsonObject, role: String?) = TrackingPerson(j.str("id").orEmpty(), j.obj("name").str("full").orEmpty(),
            j.obj("image").str("large"), j.str("siteUrl"), role)
        fun work(j: JsonObject) = catalog(PublicTrackingSite.ANILIST, j, kind)
        val reviews = data.obj("reviews").arr("nodes").mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val body = cleanTrackingDescription(j.str("body")?.let(::hideAniListReviewSpoilers)).orEmpty().trim()
            val summary = hideAniListReviewSpoilers(j.str("summary").orEmpty()).trim()
            val url = j.str("siteUrl").orEmpty()
            val author = user.str("name").orEmpty()
            if (author.isBlank() || (summary.isBlank() && body.isBlank())) return@mapNotNull null
            TrackingReview(
                id = j.str("id") ?: url,
                title = summary.ifBlank { body.take(48) },
                author = author,
                avatarUrl = user.obj("avatar").str("large"),
                userUrl = user.str("siteUrl"),
                postedAt = j.number("createdAt")?.let(::formatEpochSeconds),
                excerpt = body.take(280),
                url = url,
                rating = j.decimal("score")?.let { it / 10f },
                body = completeTrackingArticleBody(j.str("body"), TrackingArticleFormat.MARKDOWN),
            )
        }
        val comments = threadsDeferred.await().mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val author = user.str("name").orEmpty()
            val title = j.str("title").orEmpty().trim()
            val body = cleanTrackingDescription(j.str("body")?.let(::hideAniListReviewSpoilers)).orEmpty().trim()
            val text = listOfNotNull(title.takeIf { it.isNotBlank() }, body.takeIf { it.isNotBlank() })
                .joinToString("\n").take(600)
            if (author.isBlank() || text.isBlank()) return@mapNotNull null
            val threadId = j.str("id").orEmpty()
            TrackingCommentThread(
                id = threadId,
                author = author,
                avatarUrl = user.obj("avatar").str("large"),
                userUrl = user.str("siteUrl"),
                postedAt = j.number("createdAt")?.let(::formatEpochSeconds),
                content = text,
                replyTargetId = threadId.takeIf { it.isNotBlank() },
                title = title.takeIf { it.isNotBlank() },
                url = j.str("siteUrl"),
                body = completeTrackingArticleBody(j.str("body"), TrackingArticleFormat.MARKDOWN),
            )
        }
        val episodes = if (kind == "VIDEO") parseAniListEpisodes(data) else emptyList()
        TrackingSupplement(
            characters = data.obj("characters").arr("edges").map { it.jsonObject }.map { edge ->
                person(edge.obj("node"), edge.str("role")).copy(voiceActors = edge.arr("voiceActors").map { person(it.jsonObject, "声优") })
            },
            staff = data.obj("staff").arr("edges").map { it.jsonObject }.map { person(it.obj("node"), it.str("role")) },
            related = data.obj("relations").arr("edges").map { it.jsonObject }.map { TrackingRelated(work(it.obj("node")), it.str("relationType").orEmpty()) },
            recommendations = data.obj("recommendations").arr("nodes").map { it.jsonObject.obj("mediaRecommendation") }
                .filter { it.number("id") != null }.map { TrackingRelated(work(it), "推荐") },
            comments = comments,
            reviews = reviews,
            episodes = episodes,
        )
    }

    private suspend fun bangumi(id: Long, kind: String): TrackingSupplement = coroutineScope {
        val base = bangumiBaseUrl.trimEnd('/')
        val characters = async { get("$base/v0/subjects/$id/characters").jsonArray }
        val staff = async { get("$base/v0/subjects/$id/persons").jsonArray }
        val related = async { get("$base/v0/subjects/$id/subjects").jsonArray }
        val episodes = async {
            if (kind != "VIDEO") emptyList() else runCatching {
                get("$base/v0/episodes?subject_id=$id&type=0&limit=100").jsonObject.arr("data")
                    .mapNotNull { el ->
                        val j = el as? JsonObject ?: return@mapNotNull null
                        val epId = j.number("id") ?: return@mapNotNull null
                        val sort = j.decimal("ep") ?: j.decimal("sort") ?: return@mapNotNull null
                        val cn = j.str("name_cn")?.trim().orEmpty()
                        val raw = j.str("name")?.trim().orEmpty()
                        val title = cn.ifBlank { raw }
                        val original = raw.takeIf { it.isNotBlank() && it != title }
                        TrackingEpisode(
                            id = epId,
                            number = sort,
                            title = title,
                            originalTitle = original,
                            airDate = j.str("airdate")?.trim()?.takeIf { it.isNotBlank() },
                            duration = j.str("duration")?.trim()?.takeIf { it.isNotBlank() },
                            summary = cleanTrackingDescription(j.str("desc"))?.trim()?.takeIf { it.isNotBlank() },
                        )
                    }
                    .sortedBy { it.number }
            }.getOrDefault(emptyList())
        }
        val webHtml = async {
            runCatching {
                client.get("https://bgm.tv/subject/$id") { expectSuccess = true }.bodyAsText()
            }.getOrNull()
        }
        fun person(j: JsonObject, type: String) = TrackingPerson(j.str("id").orEmpty(), j.str("name").orEmpty(),
            j.obj("images").str("large") ?: j.obj("images").str("medium"), "https://bgm.tv/$type/${j.str("id")}", j.str("relation"))
        val html = webHtml.await()
        TrackingSupplement(
            characters = characters.await().map { it.jsonObject }.map { j ->
                person(j, "character").copy(voiceActors = j.arr("actors").map { person(it.jsonObject, "person") })
            },
            staff = staff.await().map { person(it.jsonObject, "person") },
            related = related.await().map { it.jsonObject }.filter { it.integer("type") in listOf(1, 2) }.map {
                TrackingRelated(catalog(PublicTrackingSite.BANGUMI, it, if (it.integer("type") == 2) "VIDEO" else "MANGA"), it.str("relation").orEmpty())
            },
            comments = html?.let(::parseBangumiComments).orEmpty(),
            reviews = html?.let(::parseBangumiReviews).orEmpty(),
            episodes = episodes.await(),
        )
    }

    private suspend fun shikimori(id: Long, kind: String): TrackingSupplement = coroutineScope {
        val type = if (kind == "VIDEO") "animes" else "mangas"
        val linkedType = if (kind == "VIDEO") "Anime" else "Manga"
        val roles = async { get("https://shikimori.io/api/$type/$id/roles").jsonArray }
        val works = async { get("https://shikimori.io/api/$type/$id/related").jsonArray }
        val topics = async {
            runCatching {
                get("https://shikimori.io/api/topics?linked_id=$id&linked_type=$linkedType&limit=12").jsonArray
            }.getOrDefault(JsonArray(emptyList()))
        }
        fun person(j: JsonObject, role: String?) = TrackingPerson(j.str("id").orEmpty(), j.str("russian") ?: j.str("name").orEmpty(),
            j.obj("image").str("original")?.let { if (it.startsWith('/')) "https://shikimori.io$it" else it },
            j.str("url")?.let { if (it.startsWith('/')) "https://shikimori.io$it" else it }, role)
        val people = roles.await().map { it.jsonObject }
        val topicObjects = topics.await().mapNotNull { it as? JsonObject }
        val reviews = topicObjects.filter { it.str("type") == "Review" || it.str("kind") == "review" }.mapNotNull { t ->
            val user = t.obj("user")
            val body = cleanTrackingDescription(t.str("body") ?: t.str("html_body")).orEmpty().trim()
            val title = t.str("topic_title").orEmpty().trim()
            val author = user.str("nickname").orEmpty()
            if (author.isBlank() || (title.isBlank() && body.isBlank())) return@mapNotNull null
            val topicId = t.str("id").orEmpty()
            TrackingReview(
                id = topicId,
                title = title.ifBlank { body.take(48) },
                author = author,
                avatarUrl = user.obj("image").str("x80") ?: user.str("avatar"),
                userUrl = user.str("url"),
                postedAt = t.str("created_at")?.take(10),
                excerpt = body.take(280),
                url = "https://shikimori.io/forum/$topicId",
                repliesCount = t.integer("comments_count"),
            )
        }
        val comments = topicObjects.filter { it.str("type") != "Review" && it.str("kind") != "review" }.mapNotNull { t ->
            val user = t.obj("user")
            val body = cleanTrackingDescription(t.str("body") ?: t.str("html_body")).orEmpty().trim()
            val title = t.str("topic_title").orEmpty().trim()
            val text = listOfNotNull(title.takeIf { it.isNotBlank() }, body.takeIf { it.isNotBlank() }).joinToString("\n")
            val author = user.str("nickname").orEmpty()
            if (author.isBlank() || text.isBlank()) return@mapNotNull null
            val topicId = t.str("id").orEmpty()
            TrackingCommentThread(
                id = topicId,
                author = author,
                avatarUrl = user.obj("image").str("x80") ?: user.str("avatar"),
                userUrl = user.str("url"),
                postedAt = t.str("created_at")?.take(10),
                content = text,
                replyTargetId = topicId.takeIf { it.isNotBlank() },
            )
        }
        TrackingSupplement(
            characters = people.filter { it["character"] is JsonObject }.map {
                person(it.obj("character"), it.arr("roles").joinToString { role -> (role as? JsonPrimitive)?.contentOrNull.orEmpty() })
            },
            staff = people.filter { it["person"] is JsonObject }.map {
                person(it.obj("person"), it.arr("roles").joinToString { role -> (role as? JsonPrimitive)?.contentOrNull.orEmpty() })
            },
            related = works.await().map { it.jsonObject }.mapNotNull { edge ->
                val anime = edge["anime"] as? JsonObject
                val media = anime ?: edge["manga"] as? JsonObject ?: return@mapNotNull null
                TrackingRelated(catalog(PublicTrackingSite.SHIKIMORI, media, if (anime != null) "VIDEO" else "MANGA"), edge.str("relation").orEmpty())
            },
            comments = comments,
            reviews = reviews,
        )
    }

    private suspend fun mal(id: Long, kind: String): TrackingSupplement = coroutineScope {
        val type = if (kind == "VIDEO") "anime" else "manga"
        val dataDeferred = async {
            client.get("https://api.myanimelist.net/v2/$type/$id") {
                expectSuccess = true
                header("X-MAL-CLIENT-ID", clientIds[3].orEmpty())
                parameter("fields", "related_anime,related_manga,recommendations")
            }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
        }
        val reviewsDeferred = async {
            runCatching {
                get("https://api.jikan.moe/v4/$type/$id/reviews").jsonObject.arr("data")
            }.getOrDefault(JsonArray(emptyList()))
        }
        val episodesDeferred = async {
            if (kind != "VIDEO") emptyList() else runCatching {
                get("https://api.jikan.moe/v4/anime/$id/episodes").jsonObject.arr("data")
                    .mapNotNull { el ->
                        val j = el as? JsonObject ?: return@mapNotNull null
                        val epNum = j.number("mal_id") ?: return@mapNotNull null
                        val title = j.str("title")?.trim().orEmpty()
                        val jpTitle = j.str("title_japanese")?.trim()?.takeIf { it.isNotBlank() && it != title }
                        TrackingEpisode(
                            id = epNum,
                            number = epNum.toFloat(),
                            title = title,
                            originalTitle = jpTitle,
                            airDate = j.str("aired")?.take(10)?.takeIf { it.isNotBlank() },
                        )
                    }
                    .sortedBy { it.number }
            }.getOrDefault(emptyList())
        }
        val data = dataDeferred.await()
        fun related(key: String, mediaKind: String) = data.arr(key).map { it.jsonObject }.map {
            TrackingRelated(catalog(PublicTrackingSite.MAL, it.obj("node"), mediaKind), it.str("relation_type_formatted").orEmpty())
        }
        val reviews = reviewsDeferred.await().take(10).mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val body = j.str("review").orEmpty().trim()
            val author = user.str("username").orEmpty()
            if (author.isBlank() || body.isBlank()) return@mapNotNull null
            TrackingReview(
                id = j.str("mal_id").orEmpty(),
                title = body.lineSequence().firstOrNull()?.take(48).orEmpty(),
                author = author,
                avatarUrl = user.obj("images").obj("jpg").str("image_url"),
                userUrl = user.str("url"),
                postedAt = j.str("date")?.take(10),
                excerpt = body.take(280),
                url = j.str("url").orEmpty(),
                rating = j.decimal("score"),
                body = completeTrackingArticleBody(body, TrackingArticleFormat.PLAIN),
            )
        }
        TrackingSupplement(
            related = related("related_anime", "VIDEO") + related("related_manga", "MANGA"),
            recommendations = related("recommendations", kind),
            reviews = reviews,
            episodes = episodesDeferred.await(),
        )
    }

    private suspend fun kitsu(id: Long, kind: String): TrackingSupplement = coroutineScope {
        val type = if (kind == "VIDEO") "anime" else "manga"
        val dataDeferred = async {
            get("https://kitsu.io/api/edge/$type/$id?include=mediaRelationships.destination").jsonObject
        }
        val reviewsDeferred = async {
            runCatching {
                get("https://kitsu.io/api/edge/$type/$id/reviews?page[limit]=10&include=user").jsonObject
            }.getOrNull()
        }
        val reactionsDeferred = async {
            runCatching {
                get("https://kitsu.io/api/edge/media-reactions?filter[${type}Id]=$id&include=user&sort=-upVotesCount&page[limit]=10").jsonObject
            }.getOrNull()
        }
        val episodesDeferred = async {
            runCatching {
                val resource = if (kind == "VIDEO") "episodes" else "chapters"
                get("https://kitsu.io/api/edge/$type/$id/$resource?page[limit]=20&sort=number").jsonObject
                    .arr("data").mapNotNull { el ->
                        val item = el as? JsonObject ?: return@mapNotNull null
                        val attr = item.obj("attributes")
                        val epId = item.str("id")?.toLongOrNull() ?: return@mapNotNull null
                        val num = attr.decimal("number") ?: return@mapNotNull null
                        val title = attr.str("canonicalTitle")?.trim().orEmpty()
                        val jpTitle = attr.obj("titles").str("ja_jp")?.trim()?.takeIf { it.isNotBlank() && it != title }
                        val duration = attr.integer("length")?.takeIf { it > 0 }?.let { "${it}m" }
                        TrackingEpisode(
                            id = epId,
                            number = num,
                            title = title,
                            originalTitle = jpTitle,
                            airDate = (attr.str("airdate") ?: attr.str("published"))?.take(10)?.takeIf { it.isNotBlank() },
                            duration = duration,
                            summary = cleanTrackingDescription(attr.str("synopsis"))?.trim()?.takeIf { it.isNotBlank() },
                        )
                    }
                    .sortedBy { it.number }
            }.getOrDefault(emptyList())
        }
        val data = dataDeferred.await()
        val items = data.arr("included").map { it.jsonObject }.filter { it.str("type") in listOf("anime", "manga") }
        val relationships = data.arr("included").map { it.jsonObject }.filter { it.str("type") == "mediaRelationships" }
        val reviews = reviewsDeferred.await()?.let(::parseKitsuReviews).orEmpty()
        val comments = reactionsDeferred.await()?.let(::parseKitsuReactions).orEmpty()
        TrackingSupplement(
            related = relationships.mapNotNull { edge ->
                val target = edge.obj("relationships").obj("destination").obj("data")
                val media = items.firstOrNull { it.str("id") == target.str("id") && it.str("type") == target.str("type") }
                    ?: return@mapNotNull null
                TrackingRelated(catalog(PublicTrackingSite.KITSU, media, if (media.str("type") == "anime") "VIDEO" else "MANGA"),
                    edge.obj("attributes").str("role").orEmpty())
            },
            comments = comments,
            reviews = reviews,
            episodes = episodesDeferred.await(),
        )
    }

    private suspend fun get(url: String): JsonElement = client.get(url) { expectSuccess = true }.bodyAsText().let(Json::parseToJsonElement)

    private suspend fun mangaUpdates(id: Long): TrackingSupplement {
        val comments = runCatching {
            val res = client.post("https://api.mangaupdates.com/v1/series/$id/comments/search") {
                expectSuccess = true
                jsonBody(buildJsonObject { put("page", 1); put("perpage", 12) })
            }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
            res.arr("results").mapNotNull { el ->
                val item = (el as? JsonObject)?.obj("record") ?: return@mapNotNull null
                val author = item.obj("author").str("username").orEmpty()
                val content = cleanTrackingDescription(item.str("content")).orEmpty().trim()
                if (author.isBlank() || content.isBlank()) return@mapNotNull null
                TrackingCommentThread(
                    id = item.str("id").orEmpty(),
                    author = author,
                    postedAt = item.obj("time_added").str("as_string")?.take(10),
                    content = content,
                )
            }
        }.getOrDefault(emptyList())
        return TrackingSupplement(comments = comments)
    }

    companion object {
        private const val RELATED_FIELDS = "id type format title { userPreferred native } coverImage { large } siteUrl"
    }
}

internal fun parseAniListEpisodes(media: JsonObject): List<TrackingEpisode> {
    val titlesByNumber = mutableMapOf<Int, String>()
    media.arr("streamingEpisodes").forEachIndexed { idx, el ->
        val raw = (el as? JsonObject)?.str("title")?.trim().orEmpty()
        if (raw.isBlank()) return@forEachIndexed
        val match = Regex("""^(?:Episode|Ep\.?)\s*(\d+)\s*[-–—:]?\s*(.*)$""", RegexOption.IGNORE_CASE).find(raw)
        if (match != null) {
            val num = match.groupValues[1].toIntOrNull()
            val clean = match.groupValues[2].trim().ifBlank { raw }
            if (num != null && num > 0) titlesByNumber.getOrPut(num) { clean }
        } else {
            titlesByNumber.getOrPut(idx + 1) { raw }
        }
    }
    val scheduled = media.obj("airingSchedule").arr("nodes").mapNotNull { el ->
        val j = el as? JsonObject ?: return@mapNotNull null
        val ep = j.integer("episode") ?: return@mapNotNull null
        val epId = j.number("id") ?: ep.toLong()
        val airDate = j.number("airingAt")?.let(::formatEpochSeconds)
        TrackingEpisode(
            id = epId,
            number = ep.toFloat(),
            title = titlesByNumber[ep].orEmpty(),
            airDate = airDate,
        )
    }
    if (scheduled.isNotEmpty()) {
        val seen = scheduled.mapTo(mutableSetOf()) { it.number.toInt() }
        val extra = titlesByNumber.filterKeys { it !in seen }.map { (num, title) ->
            TrackingEpisode(id = num.toLong(), number = num.toFloat(), title = title)
        }
        return (scheduled + extra).sortedBy { it.number }
    }
    return titlesByNumber.entries.sortedBy { it.key }.map { (num, title) ->
        TrackingEpisode(id = num.toLong(), number = num.toFloat(), title = title)
    }
}

internal fun parseKitsuReviews(json: JsonObject): List<TrackingReview> {
    val users = json.arr("included").mapNotNull { it as? JsonObject }
        .filter { it.str("type") == "users" }
        .associateBy { it.str("id").orEmpty() }
    return json.arr("data").mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val attr = item.obj("attributes")
        val content = cleanTrackingDescription(attr.str("content")).orEmpty().trim()
        if (content.isBlank()) return@mapNotNull null
        val userId = item.obj("relationships").obj("user").obj("data").str("id")
        val userAttr = userId?.let { users[it]?.obj("attributes") }
        val author = userAttr?.str("name") ?: "Kitsu"
        val id = item.str("id").orEmpty()
        TrackingReview(
            id = id,
            title = content.lineSequence().firstOrNull()?.take(48).orEmpty(),
            author = author,
            avatarUrl = userAttr?.obj("avatar")?.str("medium") ?: userAttr?.obj("avatar")?.str("small"),
            postedAt = attr.str("createdAt")?.take(10),
            excerpt = content.take(280),
            url = "https://kitsu.io/reviews/$id",
            rating = attr.decimal("rating")?.let { it / 2f },
            body = completeTrackingArticleBody(attr.str("content"), TrackingArticleFormat.PLAIN),
        )
    }
}

internal fun parseKitsuReactions(json: JsonObject): List<TrackingCommentThread> {
    val users = json.arr("included").mapNotNull { it as? JsonObject }
        .filter { it.str("type") == "users" }
        .associateBy { it.str("id").orEmpty() }
    return json.arr("data").mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val attr = item.obj("attributes")
        val reaction = attr.str("reaction").orEmpty().trim()
        if (reaction.isBlank()) return@mapNotNull null
        val userId = item.obj("relationships").obj("user").obj("data").str("id")
        val userAttr = userId?.let { users[it]?.obj("attributes") }
        val author = userAttr?.str("name") ?: "Kitsu"
        TrackingCommentThread(
            id = item.str("id").orEmpty(),
            author = author,
            avatarUrl = userAttr?.obj("avatar")?.str("medium") ?: userAttr?.obj("avatar")?.str("small"),
            postedAt = attr.str("createdAt")?.take(10),
            content = reaction,
            body = completeTrackingArticleBody(reaction, TrackingArticleFormat.PLAIN),
        )
    }
}

internal fun parseBangumiComments(html: String): List<TrackingCommentThread> {
    val commentBox = html.substringAfter("id=\"comment_box\"", "").substringBefore("<div id=\"footer\"", "")
    if (commentBox.isBlank()) return emptyList()
    val chunks = commentBox.split("data-item-user=\"").drop(1).take(15)
    return chunks.mapIndexedNotNull { index, chunk ->
        val userId = chunk.substringBefore("\"").trim()
        val author = Regex("""class="l"[^>]*>([^<]+)</a>""").find(chunk)?.groupValues?.get(1)?.trim().orEmpty()
        val comment = Regex("""<p class="comment"[^>]*>([\s\S]*?)</p>""")
            .find(chunk)?.groupValues?.get(1)?.let(::cleanTrackingDescription)?.trim().orEmpty()
        if (author.isBlank() || comment.isBlank()) return@mapIndexedNotNull null
        val avatar = Regex("""url\('?(//[^')]+|https?://[^')]+)'?\)""").find(chunk)?.groupValues?.get(1)
            ?.let { if (it.startsWith("//")) "https:$it" else it }
        val rating = Regex("""stars(\d+)""").find(chunk)?.groupValues?.get(1)?.toFloatOrNull()
        val postedAt = Regex("""@\s*([0-9\-: ]+)""").find(chunk)?.groupValues?.get(1)?.trim()
        TrackingCommentThread(
            id = userId.ifBlank { "bgm_$index" },
            author = author,
            avatarUrl = avatar,
            userUrl = userId.takeIf { it.isNotBlank() }?.let { "https://bgm.tv/user/$it" },
            rating = rating,
            postedAt = postedAt,
            content = comment,
        )
    }
}

internal fun parseBangumiReviews(html: String): List<TrackingReview> {
    val entryList = html.substringAfter("id=\"entry_list\"", "").substringBefore("<div id=\"footer\"", "")
    if (entryList.isBlank()) return emptyList()
    val items = entryList.split("<div class=\"item").drop(1).take(10)
    return items.mapIndexedNotNull { index, item ->
        val linkMatch = Regex("""href="(/blog/\d+|https?://bgm\.tv/blog/\d+)"[^>]*>([^<]+)</a>""").find(item)
            ?: return@mapIndexedNotNull null
        val href = linkMatch.groupValues[1].trim()
        val title = linkMatch.groupValues[2].trim()
        val author = Regex("""href="/user/[^"]+"[^>]*>([^<]+)</a>""").find(item)?.groupValues?.get(1)?.trim().orEmpty()
        val excerpt = Regex("""class="content"[^>]*>([\s\S]*?)</div>""")
            .find(item)?.groupValues?.get(1)?.let(::cleanTrackingDescription)?.trim().orEmpty()
        if (title.isBlank() || author.isBlank()) return@mapIndexedNotNull null
        val url = if (href.startsWith("/")) "https://bgm.tv$href" else href
        TrackingReview(
            id = href.substringAfter("/blog/").substringBefore("/").ifBlank { "bgm_rev_$index" },
            title = title,
            author = author,
            excerpt = excerpt.ifBlank { title }.take(280),
            url = url,
        )
    }
}

internal fun formatEpochSeconds(seconds: Long): String {
    if (seconds <= 0L) return ""
    // Simple UTC YYYY-MM-DD formatting without java.time for KMP commonMain
    val days = seconds / 86400L
    var z = days + 719468L
    val era = (if (z >= 0) z else z - 146096L) / 146097L
    val doe = z - era * 146097L
    val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
    val y = yoe + era * 400L
    val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
    val mp = (5L * doy + 2L) / 153L
    val d = doy - (153L * mp + 2L) / 5L + 1L
    val m = mp + (if (mp < 10L) 3L else -9L)
    val year = y + (if (m <= 2L) 1L else 0L)
    return "${year.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
}
