package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * Bangumi's native sections beyond the calendar and the all-time charts. Only the public `api.bgm.tv` protocol is used:
 * the site's own "注目" ranking is a private endpoint, so the recent section ranks the past 30 days' works by
 * collections.
 */
internal class BangumiSections(
    private val api: BangumiDiscoveryApi,
    private val baseUrl: String,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    private val size = PublicTrackingSite.BANGUMI.pageSize

    suspend fun page(kind: String, query: TrackingQuery): TrackingPage = when (query.sectionId) {
        Ids.RECENT_HEAT -> {
            val today = requireNotNull(query.date) { "缺少日期" }
            val since = TrackingDates.minusDays(today, RECENT_DAYS - 1)
            search(kind, query.page, "heat", "air_date" to JsonArray(listOf(JsonPrimitive(">=$since"),
                JsonPrimitive("<=$today"))))
        }
        Ids.TAG -> {
            val tag = requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "缺少标签" }
            search(kind, query.page, "heat", tag = tag)
        }
        Ids.NEW_RELEASES -> newReleases(kind, requireNotNull(query.date) { "缺少日期" }, query.page)
        else -> error("Unsupported Bangumi section")
    }

    private suspend fun search(
        kind: String,
        page: Int,
        sort: String,
        extra: Pair<String, JsonArray>? = null,
        tag: String? = null,
    ): TrackingPage = trackingPage(searchRows(kind, page, sort, extra, tag, size), size) { item(it, kind) }

    private suspend fun searchRows(
        kind: String,
        page: Int,
        sort: String,
        extra: Pair<String, JsonArray>?,
        tag: String?,
        limit: Int,
    ): JsonArray {
        val anime = kind == "VIDEO"
        // The book type holds both manga and novels; the site's own platform tag tells them apart.
        val tags = listOfNotNull(tag, if (anime) null else if (kind == "NOVEL") "小说" else "漫画")
        val filter = JsonObject(buildMap {
            put("type", JsonArray(listOf(JsonPrimitive(if (anime) 2 else 1))))
            put("nsfw", JsonPrimitive(false))
            if (tags.isNotEmpty()) put("tag", JsonArray(tags.map(::JsonPrimitive)))
            extra?.let { put(it.first, it.second) }
        })
        return Json.parseToJsonElement(api.searchSubjects(filter, sort, (page - 1) * limit, limit, baseUrl))
            .jsonObject.arr("data")
    }

    /**
     * Works of the book [kind] released from [since] to [today] (yyyy-MM-dd), newest first. One search request: the
     * site's per-month volume listing puts the month's announced future dates first and each of its pages takes
     * 9-48 s, so reaching released volumes took minutes. The search ranks by collections and reads at most
     * [RECENT_LIMIT] works, so a window with more releases than that keeps its most collected ones; it cannot tell
     * single volumes from other books, which is why the section says "近期发售".
     */
    suspend fun recentReleases(kind: String, since: String, today: String): List<TrackingMetadata> {
        val range = "air_date" to JsonArray(listOf(JsonPrimitive(">=$since"), JsonPrimitive("<=$today")))
        return searchRows(kind, 1, "heat", range, null, RECENT_LIMIT)
            .mapNotNull { (it as? JsonObject)?.let { row -> item(row, kind) } }
            .filter { (it.releaseDate ?: "") in since..today }
            .sortedByDescending { it.releaseDate }
    }

    private suspend fun newReleases(kind: String, today: String, page: Int): TrackingPage {
        val since = TrackingDates.minusDays(today, RECENT_DAYS - 1)
        val all = recentReleases(kind, since, today)
        return TrackingPage(all.drop((page - 1) * size).take(size), hasMore = all.size > page * size)
    }

    companion object {
        /** Days, today included, of the recent section's window. */
        const val RECENT_DAYS = 30
        /** The most works one search reads (the site's page-size limit). */
        const val RECENT_LIMIT = 50
    }
}
