package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Anonymous v2 catalog only; this adapter cannot read or mutate account data. */
internal class MangaBakaCatalog(private val client: HttpClient) {
    private val pageSize = PublicTrackingSite.MANGABAKA.pageSize
    private val comicTypes = listOf("manga", "manhwa", "manhua", "oel", "other")

    suspend fun search(query: String, kind: String, page: Int): TrackingPage =
        catalog(kind, page, query = query)

    /** Documented anonymous v2 series sort values; the server, not the current result page, ranks the list. */
    suspend fun browse(kind: String, sort: String, page: Int): TrackingPage {
        require(sort in setOf("popularity_asc", "score_desc", "trending_7d"))
        return catalog(kind, page, sort = sort)
    }

    private suspend fun catalog(
        kind: String, page: Int, query: String? = null, sort: String? = null,
    ): TrackingPage {
        require(kind == "MANGA" || kind == "NOVEL")
        require(page > 0)
        if (page > 12_000 / pageSize) return TrackingPage(emptyList(), false)
        val response = client.prepareGet("$BASE/search") {
            expectSuccess = true
            query?.let { url.parameters.append("q", it) }
            sort?.let { url.parameters.append("sort_by", it) }
            url.parameters.append("page", page.toString())
            url.parameters.append("limit", pageSize.toString())
            for (type in if (kind == "NOVEL") listOf("novel") else comicTypes) {
                url.parameters.append("type", type)
            }
            for (rating in listOf("safe", "suggestive")) url.parameters.append("content_rating", rating)
        }.execute { Json.parseToJsonElement(it.bodyAsText()).jsonObject }
        val items = response.arr("data").mapNotNull { (it as? JsonObject)?.let(::item) }
        // The shared catalog pager is indexed. Only use next as a continuation signal; never fetch a supplied URL.
        val hasMore = page < 12_000 / pageSize && !response.obj("pagination").str("next").isNullOrBlank()
        return TrackingPage(items.filter { it.mediaKind == kind }.distinctBy { it.remoteId }, hasMore)
    }

    suspend fun details(id: Long, kind: String): TrackingMetadata {
        val response = client.prepareGet("$BASE/$id") { expectSuccess = true }.execute {
            Json.parseToJsonElement(it.bodyAsText()).jsonObject
        }
        return requireNotNull(item(response.obj("data"))?.takeIf { it.remoteId == id && it.mediaKind == kind }) {
            "追踪网站返回了无效的作品详情"
        }
    }

    internal fun item(row: JsonObject): TrackingMetadata? {
        val id = row.number("id")?.takeIf { it > 0 } ?: return null
        if (row.str("state") != "active") return null
        if (row.str("content_rating") !in listOf("safe", "suggestive")) return null
        val type = row.str("type")
        val kind = when (type) {
            "novel" -> "NOVEL"
            in comicTypes -> "MANGA"
            else -> return null
        }
        val originalLanguage = row.str("original_language")
        val titles = row.arr("titles").mapNotNull { it as? JsonObject }
        val title = (titles.firstOrNull { it.str("language") == "en" && it.str("is_primary") == "true" }
            ?: titles.firstOrNull { it.str("language") == originalLanguage && it.str("is_primary") == "true" }
            ?: titles.firstOrNull { !it.str("title").isNullOrBlank() })?.str("title")
            ?.takeIf(String::isNotBlank) ?: return null
        val cover = row.obj("cover").str("url_template")?.replace("{width}", "350")?.replace("{format}", "webp")
            ?.let { allowedUrl(it, setOf("cdn.mangabaka.org")) }
        return TrackingMetadata(
            service = PublicTrackingSite.MANGABAKA.id,
            remoteId = id,
            title = title,
            alternateTitles = titles.mapNotNull { it.str("title")?.takeIf(String::isNotBlank) }
                .distinct().filterNot { it == title },
            coverUrl = cover,
            description = row.str("description")?.takeIf(String::isNotBlank),
            score = row.str("rating")?.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..100f },
            scoreMax = 100f,
            authors = row.arr("authors").mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() },
            year = row.obj("published").str("start_date")?.take(4)?.toIntOrNull(),
            totalChapters = row.integer("total_chapters")?.takeIf { it > 0 },
            url = row.str("canonical_url")?.let { allowedUrl(it, setOf("mangabaka.org")) }
                ?: "https://mangabaka.org/series/$id",
            mediaKind = kind,
            remoteType = type,
            titleVariants = trackerTitleVariants(8, row),
        )
    }

    private fun allowedUrl(value: String, hosts: Set<String>): String? =
        runCatching { Url(value) }.getOrNull()
            ?.takeIf { it.protocol == URLProtocol.HTTPS && it.host in hosts && it.user == null && it.port == 443 }
            ?.toString()

    private companion object {
        const val BASE = "https://api.mangabaka.org/v2/series"
    }
}
