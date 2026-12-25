package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Anonymous ComicK public catalog. Never sends account credentials. */
internal class ComicKCatalog(parent: HttpClient) {
    private val client = parent.config { followRedirects = false }
    private val mutex = Mutex()
    private val cache = linkedMapOf<Long, TrackingMetadata>()

    private suspend fun remember(items: List<TrackingMetadata>) {
        mutex.withLock {
            items.forEach { cache[it.remoteId] = it }
            while (cache.size > 500) cache.remove(cache.keys.first())
        }
    }

    suspend fun search(query: String, kind: String, page: Int): TrackingPage {
        require(page > 0)
        val text = query.trim().take(100)
        if (text.length < 2 || page > 50) return TrackingPage(emptyList(), false)
        val type = ComicKAccountProtocol.mediaType(kind)
        val value = get("/v1.0/search", mapOf("q" to text, "page" to page.toString(), "limit" to "20",
            "media_type" to type, "accept_mature_content" to "false"))
        val rows = value as? JsonArray ?: value.jsonObject.arr("data")
        val items = rows.mapNotNull { (it as? JsonObject)?.let { row -> publicItem(row, kind) } }.distinctBy { it.remoteId }
        remember(items)
        // Raw search results may contain another media kind; preserve server page continuation.
        return TrackingPage(items, rows.size >= 20 && page < 50)
    }

    suspend fun section(kind: String, section: String, page: Int): TrackingPage {
        require(kind == "MANGA")
        if (page != 1) return TrackingPage(emptyList(), false)
        val root = get("/top", mapOf("type" to "trending", "accept_mature_content" to "false")).jsonObject
        val rows = when (section) {
            TrackingSectionIds.POPULAR -> root.arr("rank")
            TrackingSectionIds.WEEKLY -> root.obj("trending").arr("7")
            else -> error("ComicK does not support this section")
        }
        val items = rows.mapNotNull { (it as? JsonObject)?.let { row -> publicItem(row, kind) } }.distinctBy { it.remoteId }
        remember(items)
        return TrackingPage(items, false)
    }

    // The anonymous catalog supports search and chart snapshots. Do not invent a detail endpoint from a
    // mutable slug; authenticated callers can fetch exact HID details via TrackingAccountApi.comickDetails.
    suspend fun details(id: Long, kind: String? = null): TrackingMetadata {
        val hid = ComicKTitleId.decode(id)
        val item = mutex.withLock { cache[id] }
            ?: error("ComicK title needs a catalog search or authenticated details lookup")
        require(item.rawHid == hid && (kind == null || item.mediaKind == kind))
        return item
    }

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JsonElement =
        client.get("https://api.comick.dev$path") {
            expectSuccess = true
            header("Accept", "application/json")
            params.forEach { (k, v) -> parameter(k, v) }
        }.bodyAsText().let { Json.parseToJsonElement(it) }

    private fun publicItem(row: JsonObject, kind: String): TrackingMetadata? {
        val type = ComicKAccountProtocol.mediaType(kind)
        // Comic rows have legacy md_* names; anime must self-identify, not rely on the search parameter.
        val reported = row.str("media_type")
        if (kind == "VIDEO" && reported != "anime") return null
        if (kind == "MANGA" && reported != null && reported !in setOf("manga", "comic", "manhwa", "manhua")) return null
        if (row.str("content_rating") in setOf("erotica", "pornographic", "adult", "hentai")) return null
        val normalized = JsonObject(row + ("media_type" to JsonPrimitive(type)))
        // One malformed or unrepresentable row must not take down the whole chart or result page.
        return try {
            comickItem(normalized, kind, anonymous = true)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

}

internal fun comickHttpsUrl(value: String): String? = runCatching { Url(value) }.getOrNull()
    ?.takeIf { it.protocol == URLProtocol.HTTPS && it.host.isNotBlank() && it.user == null && it.password == null && it.port == 443 }
    ?.toString()

/** Slugs may keep the original script (Korean, for example), so encode them instead of requiring ASCII. */
private fun comickSlugPath(slug: String): String? = slug.takeIf {
    it.isNotBlank() && it.length <= 240 && it != "." && it != ".." &&
        it.none { char -> char.isISOControl() || char in "/\\?#" }
}?.encodeURLPathPart()

/** Both authenticated and anonymous catalog rows use the title HID and never internal numeric IDs. */
internal fun comickItem(row: JsonObject, kind: String, anonymous: Boolean = false): TrackingMetadata {
    val expected = ComicKAccountProtocol.mediaType(kind)
    require(row.str("media_type") == expected) { "ComicK returned a different media kind" }
    val hid = requireNotNull(row.str("hid")) { "ComicK title identifier missing" }
    val id = ComicKTitleId.encode(hid)
    val title = requireNotNull(row.str("title")?.takeIf(String::isNotBlank)) { "ComicK title missing" }
    val alternatives = (row.arr("titles") + row.arr("md_titles")).mapNotNull { it as? JsonObject }
    val variantTitles = trackerTitleVariants(11, row)
    val slug = row.str("slug")?.let(::comickSlugPath)
    val url = row.str("url")?.let(::comickHttpsUrl)?.takeIf { Url(it).host == "comick.dev" } ?:
        requireNotNull(slug) { "ComicK title URL missing" }.let { "https://comick.dev/${if (kind == "MANGA") "comic" else "anime"}/$it" }
    val cover = row.str("cover_url")?.let(::comickHttpsUrl)
        ?: row.arr("md_covers").mapNotNull { it as? JsonObject }.firstNotNullOfOrNull { cover ->
            cover.str("b2key")?.takeIf { it.matches(Regex("[A-Za-z0-9_./-]{1,240}")) &&
                ".." !in it && !it.startsWith("/") }?.let { "https://meo.comick.pictures/$it" }
        }
    return TrackingMetadata(PublicTrackingSite.COMICK.id, id, title,
        alternateTitles = alternatives.mapNotNull { it.str("title") }.filter { it.isNotBlank() && it != title }.distinct(),
        coverUrl = cover, description = row.str("description") ?: row.str("desc"),
        score = (row.decimal("bayesian_rating") ?: row.decimal("rating").takeIf { anonymous })?.takeIf { it.isFinite() && it in 0f..10f },
        year = row.integer("year"), totalChapters = if (kind == "VIDEO") row.integer("total_units")?.takeIf { it > 0 } else null,
        url = url, mediaKind = kind, remoteType = expected, titleVariants = variantTitles, rawHid = hid)
}
