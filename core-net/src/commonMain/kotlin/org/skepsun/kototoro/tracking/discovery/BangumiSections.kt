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
    ): TrackingPage {
        val anime = kind == "VIDEO"
        // The book type holds both manga and novels; the site's own platform tag tells them apart.
        val tags = listOfNotNull(tag, if (anime) null else if (kind == "NOVEL") "小说" else "漫画")
        val filter = JsonObject(buildMap {
            put("type", JsonArray(listOf(JsonPrimitive(if (anime) 2 else 1))))
            put("nsfw", JsonPrimitive(false))
            if (tags.isNotEmpty()) put("tag", JsonArray(tags.map(::JsonPrimitive)))
            extra?.let { put(it.first, it.second) }
        })
        val rows = Json.parseToJsonElement(api.searchSubjects(filter, sort, (page - 1) * size, size, baseUrl))
            .jsonObject.arr("data")
        return trackingPage(rows, size) { item(it, kind) }
    }

    /**
     * Single volumes of the month of [today], newest first, without announced future dates or undated entries. The
     * month listing puts future dates first, so it is read from its start until the requested page is filled.
     */
    private suspend fun newReleases(kind: String, today: String, page: Int): TrackingPage {
        val (year, month) = TrackingDates.yearMonth(today)
        val category = if (kind == "NOVEL") BangumiDiscoveryApi.NOVEL_CATEGORY else BangumiDiscoveryApi.MANGA_CATEGORY
        val wanted = page * size
        val released = ArrayList<TrackingMetadata>()
        var offset = 0
        var exhausted = false
        var requests = 0
        while (released.size <= wanted) {
            check(requests++ < MAX_MONTH_REQUESTS) { "Bangumi 新刊分页超出范围" }
            val data = Json.parseToJsonElement(api.bookVolumes(category, year, month, offset, MONTH_PAGE, baseUrl))
                .jsonObject
            val rows = data.arr("data").mapNotNull { it as? JsonObject }
            for (row in rows) {
                if (row.str("nsfw") == "true") continue
                val volume = item(row, kind)
                val date = volume.releaseDate ?: continue
                if (date <= today) released += volume
            }
            offset += rows.size
            // Offsets past the total are rejected by the site.
            if (rows.isEmpty() || offset >= (data.integer("total") ?: 0)) {
                exhausted = true
                break
            }
        }
        return TrackingPage(released.drop(wanted - size).take(size), hasMore = !exhausted || released.size > wanted)
    }

    companion object {
        /** Days, today included, of the recent section's window. */
        const val RECENT_DAYS = 30
        private const val MONTH_PAGE = 50
        private const val MAX_MONTH_REQUESTS = 40
    }
}
