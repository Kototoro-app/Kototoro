package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Public read protocol shared with Android; the caller retains its client, auth and mirror policy. */
class BangumiDiscoveryApi(private val client: HttpClient) {
    suspend fun calendar(baseUrl: String = BASE_URL): String =
        client.prepareGet("${baseUrl.trimEnd('/')}/calendar") {
            expectSuccess = true
        }.execute { it.bodyAsText() }

    suspend fun search(query: String, offset: Int, isAnime: Boolean, baseUrl: String = BASE_URL): String =
        client.preparePost("${baseUrl.trimEnd('/')}/v0/search/subjects") {
            expectSuccess = true
            url.parameters.append("limit", "10")
            url.parameters.append("offset", offset.toString())
            header("Content-Type", "application/json")
            setBody(JsonObject(mapOf(
                "keyword" to JsonPrimitive(query),
                "filter" to JsonObject(mapOf("type" to JsonArray(listOf(JsonPrimitive(if (isAnime) 2 else 1))))),
            )).toString())
        }.execute { it.bodyAsText() }

    suspend fun details(id: Long, baseUrl: String = BASE_URL): String {
        require(id > 0)
        return client.prepareGet("${baseUrl.trimEnd('/')}/v0/subjects/$id") {
            expectSuccess = true
        }.execute { it.bodyAsText() }
    }

    /**
     * Single novel volumes (book category 1002, not series entries) of one month, newest date first. The month's
     * announced future dates come first and undated entries last; an [offset] past the total is an error.
     */
    suspend fun bookReleases(year: Int, month: Int, offset: Int, limit: Int, baseUrl: String = BASE_URL): String =
        bookVolumes(NOVEL_CATEGORY, year, month, offset, limit, baseUrl)

    /** Single volumes of a book [category] ([MANGA_CATEGORY] or [NOVEL_CATEGORY]) of one month, as [bookReleases]. */
    suspend fun bookVolumes(
        category: Int,
        year: Int,
        month: Int,
        offset: Int,
        limit: Int,
        baseUrl: String = BASE_URL,
    ): String {
        require(category > 0 && year > 0 && month in 1..12 && offset >= 0 && limit in 1..50)
        return client.prepareGet("${baseUrl.trimEnd('/')}/v0/subjects") {
            expectSuccess = true
            // This month listing is much heavier than the other endpoints (9-48 s measured), so the client's default
            // request timeout cut it off and the home never showed any release.
            timeout { requestTimeoutMillis = BOOK_LISTING_TIMEOUT_MILLIS }
            url.parameters.append("type", "1")
            url.parameters.append("cat", category.toString())
            url.parameters.append("series", "false")
            url.parameters.append("sort", "date")
            url.parameters.append("year", year.toString())
            url.parameters.append("month", month.toString())
            url.parameters.append("limit", limit.toString())
            url.parameters.append("offset", offset.toString())
        }.execute { it.bodyAsText() }
    }

    /**
     * The public subject search with an empty keyword: [sort] is `heat` (collections), `rank` or `score`; [filter] is
     * the search filter object (type, tag, air_date range, nsfw). Unlike the keyword [search] it reads any page size.
     */
    suspend fun searchSubjects(
        filter: JsonObject,
        sort: String,
        offset: Int,
        limit: Int,
        baseUrl: String = BASE_URL,
    ): String {
        require(offset >= 0 && limit in 1..50 && sort in listOf("heat", "rank", "score", "match"))
        return client.preparePost("${baseUrl.trimEnd('/')}/v0/search/subjects") {
            expectSuccess = true
            url.parameters.append("limit", limit.toString())
            url.parameters.append("offset", offset.toString())
            header("Content-Type", "application/json")
            setBody(JsonObject(mapOf("keyword" to JsonPrimitive(""), "sort" to JsonPrimitive(sort),
                "filter" to filter)).toString())
        }.execute { it.bodyAsText() }
    }

    /** Related subjects; a volume names its series with the relation "系列". */
    suspend fun relatedSubjects(id: Long, baseUrl: String = BASE_URL): String {
        require(id > 0)
        return client.prepareGet("${baseUrl.trimEnd('/')}/v0/subjects/$id/subjects") {
            expectSuccess = true
        }.execute { it.bodyAsText() }
    }

    companion object {
        const val BASE_URL = "https://api.bgm.tv"
        const val BOOK_LISTING_TIMEOUT_MILLIS = 90_000L
        const val MANGA_CATEGORY = 1001
        const val NOVEL_CATEGORY = 1002
    }
}
