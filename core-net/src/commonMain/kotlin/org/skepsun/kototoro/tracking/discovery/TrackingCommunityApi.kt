package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Kind of community post on a tracking site's browse/discovery page. */
object TrackingCommunityKinds {
    const val REVIEW = "REVIEW"
    const val COMMENT = "COMMENT"
}

data class TrackingCommunityPost(
    val id: String,
    val service: Int,
    val mediaKind: String,
    val kind: String,
    val title: String,
    val content: String,
    val author: String,
    val authorAvatarUrl: String? = null,
    val authorUrl: String? = null,
    val postedAt: String? = null,
    val rating: Float? = null,
    val url: String? = null,
    val repliesCount: Int? = null,
    val replyTargetId: String? = null,
    val subject: TrackingMetadata? = null,
)

data class TrackingCommunityPage(
    val posts: List<TrackingCommunityPost>,
    val hasMore: Boolean,
)

/**
 * Fetches site-wide, per-media-kind community posts (articles/reviews and discussions/comments) for tracking sites
 * that expose public community feeds.
 */
internal class TrackingCommunityApi(
    private val client: HttpClient,
    private val catalog: (PublicTrackingSite, JsonObject, String) -> TrackingMetadata,
    private val doubanBrowse: suspend (String, Int) -> TrackingPage = { _, _ -> TrackingPage(emptyList(), false) },
) {
    fun supports(site: PublicTrackingSite, mediaKind: String): Boolean =
        site.supports(mediaKind) && site in listOf(
            PublicTrackingSite.ANILIST,
            PublicTrackingSite.BANGUMI,
            PublicTrackingSite.KITSU,
            PublicTrackingSite.SHIKIMORI,
            PublicTrackingSite.MAL,
            PublicTrackingSite.DOUBAN,
        )

    suspend fun feed(site: PublicTrackingSite, mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        require(page > 0)
        if (!supports(site, mediaKind)) return TrackingCommunityPage(emptyList(), false)
        return when (site) {
            PublicTrackingSite.ANILIST -> anilist(mediaKind, kind, page)
            PublicTrackingSite.BANGUMI -> bangumi(mediaKind, kind, page)
            PublicTrackingSite.KITSU -> kitsu(mediaKind, kind, page)
            PublicTrackingSite.SHIKIMORI -> shikimori(mediaKind, kind, page)
            PublicTrackingSite.MAL -> mal(mediaKind, kind, page)
            PublicTrackingSite.DOUBAN -> douban(mediaKind, kind, page)
            else -> TrackingCommunityPage(emptyList(), false)
        }
    }

    private suspend fun anilist(mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        val mediaType = if (mediaKind == "VIDEO") "ANIME" else "MANGA"
        if (kind == TrackingCommunityKinds.COMMENT) {
            val query = """query { Page(page: $page, perPage: 15) {
                pageInfo { hasNextPage }
                threads(sort: REPLIED_AT_DESC) {
                    id title body(asHtml: false) replyCount siteUrl createdAt
                    user { id name avatar { large } siteUrl }
                    mediaCategories { $ANILIST_MEDIA_FIELDS }
                }
            } }"""
            val pageObj = postAnilist(query)
            val hasMore = pageObj.obj("pageInfo")["hasNextPage"]?.toString() == "true"
            val posts = pageObj.arr("threads").mapNotNull { el ->
                val j = el as? JsonObject ?: return@mapNotNull null
                val user = j.obj("user")
                val author = user.str("name").orEmpty()
                val title = j.str("title").orEmpty().trim()
                val body = cleanTrackingDescription(j.str("body")).orEmpty().trim()
                if (author.isBlank() || (title.isBlank() && body.isBlank())) return@mapNotNull null
                val mediaList = j.arr("mediaCategories").mapNotNull { it as? JsonObject }
                val matchedMedia = mediaList.firstOrNull { media ->
                    val t = media.str("type")
                    val f = media.str("format")
                    when (mediaKind) {
                        "VIDEO" -> t == "ANIME"
                        "NOVEL" -> t == "MANGA" && f == "NOVEL"
                        else -> t == "MANGA" && f != "NOVEL"
                    }
                } ?: mediaList.firstOrNull()
                val subject = matchedMedia?.let { catalog(PublicTrackingSite.ANILIST, it, mediaKind) }
                val threadId = j.str("id").orEmpty()
                TrackingCommunityPost(
                    id = "al_thread_$threadId",
                    service = PublicTrackingSite.ANILIST.id,
                    mediaKind = mediaKind,
                    kind = TrackingCommunityKinds.COMMENT,
                    title = title,
                    content = body.take(400),
                    author = author,
                    authorAvatarUrl = user.obj("avatar").str("large"),
                    authorUrl = user.str("siteUrl"),
                    postedAt = j.number("createdAt")?.let(::formatEpochSeconds),
                    url = j.str("siteUrl"),
                    repliesCount = j.integer("replyCount"),
                    replyTargetId = threadId.takeIf { it.isNotBlank() },
                    subject = subject,
                )
            }
            return TrackingCommunityPage(posts, hasMore)
        }
        val query = """query { Page(page: $page, perPage: 15) {
            pageInfo { hasNextPage }
            reviews(mediaType: $mediaType, sort: CREATED_AT_DESC) {
                id summary body(asHtml: false) rating score siteUrl createdAt
                user { id name avatar { large } siteUrl }
                media { $ANILIST_MEDIA_FIELDS }
            }
        } }"""
        val pageObj = postAnilist(query)
        val hasMore = pageObj.obj("pageInfo")["hasNextPage"]?.toString() == "true"
        val posts = pageObj.arr("reviews").mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val media = j.obj("media")
            val format = media.str("format")
            if (mediaKind == "NOVEL" && format != "NOVEL") return@mapNotNull null
            if (mediaKind == "MANGA" && format == "NOVEL") return@mapNotNull null
            val user = j.obj("user")
            val author = user.str("name").orEmpty()
            val summary = j.str("summary").orEmpty().trim()
            val body = cleanTrackingDescription(j.str("body")).orEmpty().trim()
            if (author.isBlank() || (summary.isBlank() && body.isBlank())) return@mapNotNull null
            val subject = media.number("id")?.let { catalog(PublicTrackingSite.ANILIST, media, mediaKind) }
            TrackingCommunityPost(
                id = "al_review_${j.str("id").orEmpty()}",
                service = PublicTrackingSite.ANILIST.id,
                mediaKind = mediaKind,
                kind = TrackingCommunityKinds.REVIEW,
                title = summary.ifBlank { body.take(48) },
                content = body.take(500),
                author = author,
                authorAvatarUrl = user.obj("avatar").str("large"),
                authorUrl = user.str("siteUrl"),
                postedAt = j.number("createdAt")?.let(::formatEpochSeconds),
                rating = j.decimal("score")?.let { it / 10f },
                url = j.str("siteUrl"),
                subject = subject,
            )
        }
        return TrackingCommunityPage(posts, hasMore)
    }

    private suspend fun bangumi(mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        val channel = if (mediaKind == "VIDEO") "anime" else "book"
        if (kind == TrackingCommunityKinds.COMMENT) {
            if (page > 1) return TrackingCommunityPage(emptyList(), false)
            val html = client.get("https://bgm.tv/rakuen/topiclist?type=subject") { expectSuccess = true }.bodyAsText()
            val items = html.split("<li id=\"item_").drop(1).take(20)
            val posts = items.mapIndexedNotNull { idx, chunk ->
                val topicMatch = Regex("""href="(/rakuen/topic/subject/(\d+)|/subject/topic/(\d+))"[^>]*>([^<]+)</a>""").find(chunk)
                    ?: return@mapIndexedNotNull null
                val href = topicMatch.groupValues[1]
                val topicId = topicMatch.groupValues[2].ifBlank { topicMatch.groupValues[3] }
                val title = topicMatch.groupValues[4].trim()
                val subjectMatch = Regex("""href="/subject/(\d+)"[^>]*>([^<]+)</a>""").find(chunk)
                val subjectId = subjectMatch?.groupValues?.get(1)?.toLongOrNull()
                val subjectTitle = subjectMatch?.groupValues?.get(2)?.trim().orEmpty()
                val author = Regex("""href="/user/[^"]+"[^>]*>([^<]+)</a>""").find(chunk)?.groupValues?.get(1)?.trim()
                    ?: "Bangumi"
                val replies = Regex("""\+(\d+)""").find(chunk)?.groupValues?.get(1)?.toIntOrNull()
                val subject = subjectId?.let {
                    TrackingMetadata(
                        service = PublicTrackingSite.BANGUMI.id,
                        remoteId = it,
                        title = subjectTitle.ifBlank { title },
                        url = "https://bgm.tv/subject/$it",
                        mediaKind = mediaKind,
                    )
                }
                TrackingCommunityPost(
                    id = "bgm_topic_${topicId.ifBlank { idx.toString() }}",
                    service = PublicTrackingSite.BANGUMI.id,
                    mediaKind = mediaKind,
                    kind = TrackingCommunityKinds.COMMENT,
                    title = title,
                    content = if (subjectTitle.isNotBlank()) "《$subjectTitle》$title" else title,
                    author = author,
                    url = "https://bgm.tv$href",
                    repliesCount = replies,
                    subject = subject,
                )
            }
            return TrackingCommunityPage(posts, false)
        }
        val html = client.get("https://bgm.tv/$channel/blog?page=$page") { expectSuccess = true }.bodyAsText()
        return parseBangumiBlogPage(html, mediaKind)
    }

    private suspend fun kitsu(mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        val offset = (page - 1) * 15
        val mediaType = if (mediaKind == "VIDEO") "anime" else "manga"
        if (kind == TrackingCommunityKinds.COMMENT) {
            val json = getJson("https://kitsu.io/api/edge/media-reactions?include=user,$mediaType&sort=-createdAt&page[limit]=15&page[offset]=$offset").jsonObject
            val included = json.arr("included").mapNotNull { it as? JsonObject }
            val users = included.filter { it.str("type") == "users" }.associateBy { it.str("id").orEmpty() }
            val mediaMap = included.filter { it.str("type") == mediaType }.associateBy { it.str("id").orEmpty() }
            val posts = json.arr("data").mapNotNull { el ->
                val item = el as? JsonObject ?: return@mapNotNull null
                val attr = item.obj("attributes")
                val reaction = attr.str("reaction").orEmpty().trim()
                if (reaction.isBlank()) return@mapNotNull null
                val rel = item.obj("relationships")
                val userAttr = rel.obj("user").obj("data").str("id")?.let { users[it]?.obj("attributes") }
                val mediaObj = rel.obj(mediaType).obj("data").str("id")?.let { mediaMap[it] }
                val subject = mediaObj?.let { catalog(PublicTrackingSite.KITSU, it, mediaKind) }
                TrackingCommunityPost(
                    id = "kitsu_react_${item.str("id").orEmpty()}",
                    service = PublicTrackingSite.KITSU.id,
                    mediaKind = mediaKind,
                    kind = TrackingCommunityKinds.COMMENT,
                    title = subject?.title.orEmpty(),
                    content = reaction,
                    author = userAttr?.str("name") ?: "Kitsu",
                    authorAvatarUrl = userAttr?.obj("avatar")?.str("medium") ?: userAttr?.obj("avatar")?.str("small"),
                    postedAt = attr.str("createdAt")?.take(10),
                    subject = subject,
                )
            }
            return TrackingCommunityPage(posts, json.arr("data").size >= 15)
        }
        val json = getJson("https://kitsu.io/api/edge/reviews?include=user,media&sort=-createdAt&page[limit]=15&page[offset]=$offset").jsonObject
        val included = json.arr("included").mapNotNull { it as? JsonObject }
        val users = included.filter { it.str("type") == "users" }.associateBy { it.str("id").orEmpty() }
        val mediaMap = included.filter { it.str("type") in listOf("anime", "manga") }.associateBy { it.str("id").orEmpty() }
        val posts = json.arr("data").mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val attr = item.obj("attributes")
            val content = cleanTrackingDescription(attr.str("content")).orEmpty().trim()
            if (content.isBlank()) return@mapNotNull null
            val rel = item.obj("relationships")
            val userAttr = rel.obj("user").obj("data").str("id")?.let { users[it]?.obj("attributes") }
            val mediaObj = rel.obj("media").obj("data").str("id")?.let { mediaMap[it] }
            val subject = mediaObj?.let { catalog(PublicTrackingSite.KITSU, it, mediaKind) }
            val id = item.str("id").orEmpty()
            TrackingCommunityPost(
                id = "kitsu_rev_$id",
                service = PublicTrackingSite.KITSU.id,
                mediaKind = mediaKind,
                kind = TrackingCommunityKinds.REVIEW,
                title = content.lineSequence().firstOrNull()?.take(48).orEmpty(),
                content = content.take(400),
                author = userAttr?.str("name") ?: "Kitsu",
                authorAvatarUrl = userAttr?.obj("avatar")?.str("medium") ?: userAttr?.obj("avatar")?.str("small"),
                postedAt = attr.str("createdAt")?.take(10),
                rating = attr.decimal("rating")?.let { it / 2f },
                url = "https://kitsu.io/reviews/$id",
                subject = subject,
            )
        }
        return TrackingCommunityPage(posts, json.arr("data").size >= 15)
    }

    private suspend fun shikimori(mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        val url = if (kind == TrackingCommunityKinds.REVIEW) {
            "https://shikimori.io/api/topics?kind=review&page=$page&limit=15"
        } else {
            "https://shikimori.io/api/topics?forum=animanga&page=$page&limit=15"
        }
        val rows = getJson(url).jsonArray
        val posts = rows.mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val user = t.obj("user")
            val author = user.str("nickname").orEmpty()
            val title = t.str("topic_title").orEmpty().trim()
            val body = cleanTrackingDescription(t.str("body") ?: t.str("html_body")).orEmpty().trim()
            if (author.isBlank() || (title.isBlank() && body.isBlank())) return@mapNotNull null
            val topicId = t.str("id").orEmpty()
            val linked = t["linked"] as? JsonObject
            val subject = linked?.number("id")?.let {
                val linkedKind = if (t.str("linked_type") == "Anime") "VIDEO" else "MANGA"
                catalog(PublicTrackingSite.SHIKIMORI, linked, linkedKind)
            }
            TrackingCommunityPost(
                id = "shiki_$topicId",
                service = PublicTrackingSite.SHIKIMORI.id,
                mediaKind = mediaKind,
                kind = kind,
                title = title.ifBlank { body.take(48) },
                content = body.take(400),
                author = author,
                authorAvatarUrl = user.obj("image").str("x80") ?: user.str("avatar"),
                authorUrl = user.str("url"),
                postedAt = t.str("created_at")?.take(10),
                url = "https://shikimori.io/forum/$topicId",
                repliesCount = t.integer("comments_count"),
                replyTargetId = topicId.takeIf { it.isNotBlank() },
                subject = subject,
            )
        }
        return TrackingCommunityPage(posts, rows.size >= 15)
    }

    private suspend fun mal(mediaKind: String, kind: String, page: Int): TrackingCommunityPage {
        if (kind == TrackingCommunityKinds.COMMENT) return TrackingCommunityPage(emptyList(), false)
        val type = if (mediaKind == "VIDEO") "anime" else "manga"
        val json = getJson("https://api.jikan.moe/v4/reviews/$type?page=$page").jsonObject
        val rows = json.arr("data")
        val posts = rows.mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val user = j.obj("user")
            val author = user.str("username").orEmpty()
            val body = j.str("review").orEmpty().trim()
            if (author.isBlank() || body.isBlank()) return@mapNotNull null
            val entry = j.obj("entry")
            val subject = entry.number("mal_id")?.let { id ->
                TrackingMetadata(
                    service = PublicTrackingSite.MAL.id,
                    remoteId = id,
                    title = entry.str("title").orEmpty(),
                    coverUrl = entry.obj("images").obj("jpg").str("image_url"),
                    url = entry.str("url") ?: "https://myanimelist.net/$type/$id",
                    mediaKind = mediaKind,
                )
            }
            TrackingCommunityPost(
                id = "mal_rev_${j.str("mal_id").orEmpty()}",
                service = PublicTrackingSite.MAL.id,
                mediaKind = mediaKind,
                kind = TrackingCommunityKinds.REVIEW,
                title = subject?.title?.takeIf { it.isNotBlank() } ?: body.lineSequence().firstOrNull()?.take(48).orEmpty(),
                content = body.take(400),
                author = author,
                authorAvatarUrl = user.obj("images").obj("jpg").str("image_url"),
                authorUrl = user.str("url"),
                postedAt = j.str("date")?.take(10),
                rating = j.decimal("score"),
                url = j.str("url"),
                subject = subject,
            )
        }
        val hasMore = json.obj("pagination")["has_next_page"]?.toString() == "true"
        return TrackingCommunityPage(posts, hasMore)
    }

    private suspend fun douban(mediaKind: String, kind: String, page: Int): TrackingCommunityPage = coroutineScope {
        val worksPage = runCatching { doubanBrowse(mediaKind, page) }.getOrNull()
            ?: return@coroutineScope TrackingCommunityPage(emptyList(), false)
        val seeds = worksPage.items.take(4)
        if (seeds.isEmpty()) return@coroutineScope TrackingCommunityPage(emptyList(), false)
        val posts = seeds.map { work ->
            async {
                val path = if (mediaKind == "VIDEO") (work.remoteType ?: "movie") else "book"
                val referer = "https://m.douban.com/$path/subject/${work.remoteId}/"
                val endpoint = if (kind == TrackingCommunityKinds.REVIEW) {
                    "https://m.douban.com/rexxar/api/v2/$path/${work.remoteId}/reviews?count=4"
                } else {
                    "https://m.douban.com/rexxar/api/v2/$path/${work.remoteId}/interests?count=4&order_by=hot"
                }
                val json = runCatching {
                    client.get(endpoint) {
                        header("Referer", referer)
                        header("User-Agent", DOUBAN_MOBILE_UA)
                    }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
                }.getOrNull() ?: return@async emptyList()
                if (kind == TrackingCommunityKinds.REVIEW) {
                    json.arr("reviews").mapNotNull { el ->
                        val j = el as? JsonObject ?: return@mapNotNull null
                        val user = j.obj("user")
                        val author = user.str("name").orEmpty()
                        val title = j.str("title").orEmpty().trim()
                        val excerpt = cleanTrackingDescription(j.str("abstract")).orEmpty().trim()
                        if (author.isBlank() || (title.isBlank() && excerpt.isBlank())) return@mapNotNull null
                        TrackingCommunityPost(
                            id = "db_rev_${j.str("id").orEmpty()}",
                            service = PublicTrackingSite.DOUBAN.id,
                            mediaKind = mediaKind,
                            kind = TrackingCommunityKinds.REVIEW,
                            title = title.ifBlank { excerpt.take(48) },
                            content = excerpt.ifBlank { title }.take(400),
                            author = author,
                            authorAvatarUrl = user.str("avatar"),
                            authorUrl = user.str("url"),
                            postedAt = j.str("create_time")?.take(10),
                            rating = j.obj("rating").decimal("value")?.let { it * 2f },
                            url = j.str("url"),
                            subject = work,
                        )
                    }
                } else {
                    json.arr("interests").mapNotNull { el ->
                        val j = el as? JsonObject ?: return@mapNotNull null
                        val user = j.obj("user")
                        val author = user.str("name").orEmpty()
                        val comment = j.str("comment").orEmpty().trim()
                        if (author.isBlank() || comment.isBlank()) return@mapNotNull null
                        TrackingCommunityPost(
                            id = "db_int_${j.str("id").orEmpty()}",
                            service = PublicTrackingSite.DOUBAN.id,
                            mediaKind = mediaKind,
                            kind = TrackingCommunityKinds.COMMENT,
                            title = work.title,
                            content = comment,
                            author = author,
                            authorAvatarUrl = user.str("avatar"),
                            authorUrl = user.str("url"),
                            postedAt = j.str("create_time")?.take(10),
                            rating = j.obj("rating").decimal("value")?.let { it * 2f },
                            subject = work,
                        )
                    }
                }
            }
        }.awaitAll().flatten()
        TrackingCommunityPage(posts, worksPage.hasMore)
    }

    private suspend fun postAnilist(query: String): JsonObject {
        val result = client.post("https://graphql.anilist.co") {
            expectSuccess = true
            jsonBody(buildJsonObject { put("query", query) })
        }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
        check(result.arr("errors").isEmpty())
        return result.obj("data").obj("Page")
    }

    private suspend fun getJson(url: String) =
        client.get(url) { expectSuccess = true }.bodyAsText().let(Json::parseToJsonElement)

    companion object {
        private const val ANILIST_MEDIA_FIELDS =
            "id type format title { userPreferred native } coverImage { large } averageScore meanScore genres startDate { year } episodes chapters siteUrl"
        private const val DOUBAN_MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    }
}

internal fun parseBangumiBlogPage(html: String, mediaKind: String): TrackingCommunityPage {
    val listBlock = html.substringAfter("id=\"entry_list\"", "")
        .ifBlank { html.substringAfter("id=\"news_list\"", "") }
        .substringBefore("<div id=\"footer\"", "")
    if (listBlock.isBlank()) return TrackingCommunityPage(emptyList(), false)
    val items = listBlock.split("<div class=\"item").drop(1).take(15)
    val posts = items.mapIndexedNotNull { idx, item ->
        val linkMatch = Regex("""<h2 class="title">\s*<a[^>]*href="(/blog/\d+|https?://bgm\.tv/blog/\d+)"[^>]*>([^<]+)</a>""", RegexOption.DOT_MATCHES_ALL).find(item)
            ?: Regex("""href="(/blog/\d+|https?://bgm\.tv/blog/\d+)"[^>]*>([^<]+)</a>""").find(item)
            ?: return@mapIndexedNotNull null
        val href = linkMatch.groupValues[1].trim()
        val title = linkMatch.groupValues[2].trim()
        val author = Regex("""href="/user/[^"]+"[^>]*>([^<]+)</a>""").find(item)?.groupValues?.get(1)?.trim() ?: "Bangumi"
        val excerpt = Regex("""class="content"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
            .find(item)?.groupValues?.get(1)?.let(::cleanTrackingDescription)?.trim().orEmpty()
        val subjectMatch = Regex("""href="/subject/(\d+)"[^>]*>([^<]+)</a>""").find(item)
        val subjectId = subjectMatch?.groupValues?.get(1)?.toLongOrNull()
        val subjectTitle = subjectMatch?.groupValues?.get(2)?.trim().orEmpty()
        val cover = Regex("""src="(//[^"]+|https?://[^"]+)"[^>]*class="cover"""").find(item)?.groupValues?.get(1)
            ?.let { if (it.startsWith("//")) "https:$it" else it }
        val subject = subjectId?.let {
            TrackingMetadata(
                service = PublicTrackingSite.BANGUMI.id,
                remoteId = it,
                title = subjectTitle.ifBlank { title },
                coverUrl = cover,
                url = "https://bgm.tv/subject/$it",
                mediaKind = mediaKind,
            )
        }
        val url = if (href.startsWith("/")) "https://bgm.tv$href" else href
        TrackingCommunityPost(
            id = "bgm_blog_${href.substringAfter("/blog/").substringBefore("/").ifBlank { idx.toString() }}",
            service = PublicTrackingSite.BANGUMI.id,
            mediaKind = mediaKind,
            kind = TrackingCommunityKinds.REVIEW,
            title = title,
            content = excerpt.ifBlank { title }.take(400),
            author = author,
            url = url,
            subject = subject,
        )
    }
    return TrackingCommunityPage(posts, items.size >= 10)
}
