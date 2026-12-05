package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonObject
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/** Shikimori's ongoing/season anime lists and the genre/status filters of its manga and ranobe catalogs. */
internal class ShikimoriSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    suspend fun page(kind: String, query: TrackingQuery): TrackingPage {
        // Novels have their own catalog; the manga one returns nothing when filtered to novel kinds.
        val catalog = when (kind) {
            "VIDEO" -> "animes"
            "NOVEL" -> "ranobe"
            else -> "mangas"
        }
        val filter = when (query.sectionId) {
            Ids.AIRING -> "status" to "ongoing"
            Ids.SEASON -> {
                val season = query.season ?: TrackingSeason.of(requireNotNull(query.date) { "缺少季度" })
                "season" to "${season.season.name.lowercase()}_${season.year}"
            }
            Ids.GENRE -> "genre" to requireNotNull(query.genre?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }) {
                "缺少题材"
            }
            Ids.STATUS -> "status" to requireNotNull(query.status?.takeIf { it in STATUSES }) { "缺少状态" }
            else -> error("Unsupported Shikimori section")
        }
        val rows = http.get("https://shikimori.io/api/$catalog", mapOf(filter, "order" to "popularity",
            "censored" to "true", "page" to "${query.page}", "limit" to "$PAGE_SIZE")).jsonArray
        return trackingPage(rows, PAGE_SIZE) { item(it, kind) }
    }

    companion object {
        private const val PAGE_SIZE = 20
        val STATUSES = listOf("anons", "ongoing", "released", "paused", "discontinued")
    }
}
