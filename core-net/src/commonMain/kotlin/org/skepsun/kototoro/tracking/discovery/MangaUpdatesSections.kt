package org.skepsun.kototoro.tracking.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/**
 * MangaUpdates' release feed, weekly chart and filtered series catalog. Releases are scanlation releases and name only
 * their series, so each series is read once for its type and cover; the feed is mostly manga, so its novels are few.
 * The catalog's status filter is MangaUpdates' scanlation progress, not the original work's publication status.
 */
internal class MangaUpdatesSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    suspend fun page(kind: String, query: TrackingQuery): TrackingPage = when (query.sectionId) {
        Ids.RELEASES -> releases(kind, requireNotNull(query.date) { "缺少日期" }, query.page)
        Ids.WEEKLY -> series(kind, query.page, "week_pos")
        Ids.GENRE -> series(kind, query.page, "list_reading") {
            put("genre", buildJsonArray { add(requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "缺少题材" }) })
        }
        Ids.STATUS -> series(kind, query.page, "list_reading") {
            put("filters", buildJsonArray { add(requireNotNull(query.status?.takeIf { it in STATUSES }) { "缺少状态" }) })
        }
        Ids.FORMAT -> series(kind, query.page, "list_reading", typed = false) {
            put("type", buildJsonArray { add(requireNotNull(query.format?.takeIf { it in FORMATS }) { "缺少类型" }) })
        }
        else -> error("Unsupported MangaUpdates section")
    }

    private suspend fun series(
        kind: String,
        page: Int,
        order: String,
        typed: Boolean = true,
        extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {},
    ): TrackingPage {
        val body = buildJsonObject {
            put("page", page)
            put("perpage", PAGE_SIZE)
            put("orderby", order)
            if (typed && kind == "NOVEL") put("type", buildJsonArray { add("Novel") })
            extra()
        }
        val rows = http.post("$BASE/series/search", body).jsonObject.arr("results")
        return trackingPage(rows, PAGE_SIZE) { item(it.obj("record"), kind) }
    }

    /** Releases dated within the week up to [today], each series once at its newest release. */
    private suspend fun releases(kind: String, today: String, page: Int): TrackingPage {
        val body = buildJsonObject {
            put("start_date", TrackingDates.minusDays(today, RELEASE_DAYS - 1))
            put("end_date", today)
            put("orderby", "date")
            put("asc", "desc")
            put("page", page)
            put("perpage", PAGE_SIZE)
            put("include_metadata", true)
        }
        val rows = http.post("$BASE/releases/search", body).jsonObject.arr("results")
        val datesBySeries = LinkedHashMap<Long, String?>()
        for (entry in rows) {
            val obj = entry as? JsonObject ?: continue
            val id = obj.obj("metadata").obj("series").number("series_id")?.takeIf { it > 0 } ?: continue
            val date = obj.obj("record").str("release_date")?.takeIf(TrackingDates::isDate)
            if (id !in datesBySeries) {
                datesBySeries[id] = date
            }
        }
        val series = datesBySeries.keys.toList().chunked(SERIES_LOOKUPS).flatMap { batch ->
            coroutineScope {
                batch.map { id ->
                    async {
                        lookup(id, kind)?.let { meta ->
                            val date = datesBySeries[id]
                            if (date != null && meta.releaseDate == null) meta.copy(releaseDate = date) else meta
                        }
                    }
                }.awaitAll()
            }
        }.filterNotNull()
        return TrackingPage(series, hasMore = rows.size >= PAGE_SIZE)
    }

    /** A series whose details cannot be read is left out: without its type it could be of another media kind. */
    private suspend fun lookup(id: Long, kind: String): TrackingMetadata? = try {
        item(http.get("$BASE/series/$id").jsonObject, kind)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val BASE = "https://api.mangaupdates.com/v1"
        private const val PAGE_SIZE = 20
        private const val SERIES_LOOKUPS = 5

        /** Days, today included, of the release feed. */
        const val RELEASE_DAYS = 7
        val STATUSES = listOf("completed", "scanlated", "oneshots")
        val FORMATS = listOf("Manga", "Manhwa", "Manhua", "OEL")
    }
}
