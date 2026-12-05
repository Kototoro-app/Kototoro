package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * SIMKL's lists for its anime, TV and movie catalogs. Trending (today), airing (today, in SIMKL's time zone) and best
 * (all time) are single unpaged lists; premieres and the catalogs page. Calendars stay with the existing calendar path.
 */
internal class SimklSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
    private val catalog: suspend (String, Int) -> TrackingPage,
) {
    suspend fun page(query: TrackingQuery): TrackingPage {
        val type = Ids.simklType(query.sectionId)
        val id = query.sectionId.removeSuffix("_tv").removeSuffix("_movies")
        if (id == Ids.CATALOG) return catalog(type, query.page)
        val paged = id == Ids.PREMIERES
        if (!paged && query.page > 1) return TrackingPage(emptyList(), hasMore = false)
        val (path, params) = when (id) {
            Ids.TRENDING -> "trending/today" to mapOf("extended" to "title,overview")
            Ids.PREMIERES -> "premieres/new" to mapOf("type" to "all", "page" to "${query.page}",
                "limit" to "$PAGE_SIZE", "extended" to "title,overview")
            Ids.AIRING -> "airing" to mapOf("date" to "today", "sort" to "popularity")
            Ids.BEST -> "best/all" to mapOf("type" to "all")
            else -> error("Unsupported SIMKL section")
        }
        val rows = http.get("https://api.simkl.com/$type/$path", params, PublicTrackingSite.SIMKL).jsonArray
        val items = rows.mapNotNull { (it as? JsonObject)?.let { row -> item(row, type) } }
        return TrackingPage(items, hasMore = paged && rows.size >= PAGE_SIZE)
    }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
