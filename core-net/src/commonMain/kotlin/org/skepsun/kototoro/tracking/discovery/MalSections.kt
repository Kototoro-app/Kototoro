package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * MyAnimeList's native sections. The official API has no publishing/finished charts, so the status section filters the
 * popularity chart (manga) or the light novel chart (novels) page by page; a page can hold fewer works than it reads.
 */
internal class MalSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    suspend fun page(kind: String, query: TrackingQuery): TrackingPage {
        val offset = "${(query.page - 1) * PAGE_SIZE}"
        return when (query.sectionId) {
            Ids.SEASON, Ids.SEASON_ARCHIVE -> {
                val season = query.season ?: TrackingSeason.of(requireNotNull(query.date) { "缺少季度" })
                val rows = http.get("$BASE/anime/season/${season.year}/${season.season.name.lowercase()}",
                    mapOf("sort" to "anime_num_list_users", "limit" to "$PAGE_SIZE", "offset" to offset,
                        "fields" to MAL_LIST_FIELDS), PublicTrackingSite.MAL).jsonObject.arr("data")
                trackingPage(rows, PAGE_SIZE) { item(it.obj("node"), kind) }
            }
            Ids.AIRING, Ids.UPCOMING -> ranking("anime", query.sectionId, offset, kind)
            Ids.LIGHT_NOVELS -> ranking("manga", "lightnovels", offset, kind)
            Ids.STATUS -> {
                val wanted = STATUSES[query.status] ?: error("缺少连载状态")
                val chart = if (kind == "NOVEL") "lightnovels" else "bypopularity"
                val rows = http.get("$BASE/manga/ranking", mapOf("ranking_type" to chart, "limit" to "$PAGE_SIZE",
                    "offset" to offset, "fields" to "$MAL_LIST_FIELDS,status"), PublicTrackingSite.MAL)
                    .jsonObject.arr("data")
                TrackingPage(rows.mapNotNull { (it as? JsonObject)?.obj("node") }
                    .filter { it.str("status") == wanted }.map { item(it, kind) }, hasMore = rows.size >= PAGE_SIZE)
            }
            else -> error("Unsupported MyAnimeList section")
        }
    }

    private suspend fun ranking(type: String, ranking: String, offset: String, kind: String): TrackingPage {
        val rows = http.get("$BASE/$type/ranking", mapOf("ranking_type" to ranking, "limit" to "$PAGE_SIZE",
            "offset" to offset, "fields" to MAL_LIST_FIELDS), PublicTrackingSite.MAL).jsonObject.arr("data")
        return trackingPage(rows, PAGE_SIZE) { item(it.obj("node"), kind) }
    }

    companion object {
        private const val BASE = "https://api.myanimelist.net/v2"
        private const val PAGE_SIZE = 20

        /** Status option values and the `status` MAL reports for them. */
        val STATUSES = mapOf("publishing" to "currently_publishing", "finished" to "finished")
    }
}
