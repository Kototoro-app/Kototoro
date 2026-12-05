package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/** Kitsu's trending lists and category catalogs. Trending is one unpaged list over a period Kitsu does not state. */
internal class KitsuSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    suspend fun page(kind: String, query: TrackingQuery): TrackingPage {
        val type = if (kind == "VIDEO") "anime" else "manga"
        return when (query.sectionId) {
            Ids.TRENDING -> {
                if (query.page > 1) return TrackingPage(emptyList(), hasMore = false)
                // The manga trend ignores subtype filters; novels in it are dropped by media kind.
                val rows = http.get("$BASE/trending/$type", mapOf("limit" to "$PAGE_SIZE")).jsonObject.arr("data")
                TrackingPage(rows.mapNotNull { (it as? JsonObject)?.let { row -> item(row, kind) } }, hasMore = false)
            }
            Ids.GENRE -> {
                val category = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "缺少分类" }
                val rows = http.get("$BASE/$type", buildMap {
                    put("filter[categories]", category)
                    when (kind) {
                        "NOVEL" -> put("filter[subtype]", "novel")
                        "MANGA" -> put("filter[subtype]", MANGA_SUBTYPES)
                    }
                    put("sort", "popularityRank")
                    put("page[limit]", "$PAGE_SIZE")
                    put("page[offset]", "${(query.page - 1) * PAGE_SIZE}")
                }).jsonObject.arr("data")
                trackingPage(rows, PAGE_SIZE) { item(it, kind) }
            }
            else -> error("Unsupported Kitsu section")
        }
    }

    companion object {
        private const val BASE = "https://kitsu.io/api/edge"
        private const val PAGE_SIZE = 20
        private const val MANGA_SUBTYPES = "manga,manhwa,manhua,oneshot,oel"
    }
}
