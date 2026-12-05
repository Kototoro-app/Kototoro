package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Request helpers shared by the site adapters; the platform's client keeps its engine, proxy and timeouts. */
internal class TrackingHttp(val client: HttpClient, private val clientIds: Map<Int, String>) {
    /** A GET whose failure is an exception; MAL and SIMKL requests carry the app's public client ID. */
    suspend fun get(
        url: String,
        params: Map<String, String> = emptyMap(),
        site: PublicTrackingSite? = null,
    ): JsonElement {
        val response = client.get(url) {
            params.forEach { (key, value) -> parameter(key, value) }
            if (site == PublicTrackingSite.MAL || site == PublicTrackingSite.SIMKL) {
                val id = clientIds[site.id]?.takeIf { it.isNotBlank() } ?: error("此网站缺少应用配置")
                if (site == PublicTrackingSite.MAL) header("X-MAL-CLIENT-ID", id) else {
                    parameter("client_id", id)
                    parameter("app-name", "Kototoro")
                    parameter("app-version", "1.0")
                    header("User-Agent", "Kototoro/1.0")
                }
            }
        }
        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
        return Json.parseToJsonElement(response.bodyAsText())
    }

    suspend fun post(url: String, body: JsonElement, params: Map<String, String> = emptyMap()): JsonElement =
        client.preparePost(url) {
            expectSuccess = true
            params.forEach { (key, value) -> parameter(key, value) }
            jsonBody(body)
        }.execute { Json.parseToJsonElement(it.bodyAsText()) }

    /** AniList GraphQL `data`; GraphQL errors are failures, not empty results. */
    suspend fun anilist(query: String): JsonObject {
        val result = client.preparePost("https://graphql.anilist.co") {
            expectSuccess = true
            header("Content-Type", "application/json")
            setBody(JsonObject(mapOf("query" to JsonPrimitive(query))).toString())
        }.execute { Json.parseToJsonElement(it.bodyAsText()) as? JsonObject ?: error("AniList 返回了无效的数据") }
        check(result.arr("errors").isEmpty()) { "AniList 请求失败，请稍后重试" }
        return result["data"] as? JsonObject ?: error("AniList 返回了无效的数据")
    }
}

/** A page whose [TrackingPage.hasMore] is decided by the site's raw row count, before any row is dropped. */
internal fun trackingPage(rows: List<JsonElement>, pageSize: Int, item: (JsonObject) -> TrackingMetadata) =
    TrackingPage(rows.mapNotNull { (it as? JsonObject)?.let(item) }, hasMore = rows.size >= pageSize)

/** Drops rows without identity or of another media kind; paging stays as the site reported it. */
internal fun TrackingPage.valid(kind: String) =
    filter { it.remoteId > 0 && it.title.isNotBlank() && it.mediaKind == kind }
