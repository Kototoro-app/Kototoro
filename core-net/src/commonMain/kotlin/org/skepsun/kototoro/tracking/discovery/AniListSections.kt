package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds as Ids

/** AniList's native sections; every query excludes adult works and keeps manga and novels apart by format. */
internal class AniListSections(
    private val http: TrackingHttp,
    private val item: (JsonObject, String) -> TrackingMetadata,
) {
    suspend fun page(kind: String, query: TrackingQuery): TrackingPage {
        val anime = kind == "VIDEO"
        val args = buildList {
            add("type: ${if (anime) "ANIME" else "MANGA"}")
            add("isAdult: false")
            when (kind) {
                "NOVEL" -> add("format: NOVEL")
                "MANGA" -> add("format_in: [MANGA, ONE_SHOT]")
            }
            when (query.sectionId) {
                Ids.TRENDING -> add("sort: [TRENDING_DESC, POPULARITY_DESC]")
                Ids.SEASON, Ids.NEXT_SEASON -> {
                    val season = query.season ?: TrackingSeason.of(requireNotNull(query.date) { "缺少季度" })
                        .let { if (query.sectionId == Ids.NEXT_SEASON) it.next() else it }
                    add("season: ${season.season.name}")
                    add("seasonYear: ${season.year}")
                    add("sort: POPULARITY_DESC")
                }
                Ids.RECENT_START -> {
                    val today = requireNotNull(query.date) { "缺少日期" }
                    val since = TrackingDates.minusDays(today, RECENT_START_DAYS)
                    add("startDate_greater: ${TrackingDates.compact(since)}")
                    add("startDate_lesser: ${TrackingDates.compact(TrackingDates.plusDays(today, 1))}")
                    add("sort: POPULARITY_DESC")
                }
                Ids.GENRE -> {
                    add("genre: ${JsonPrimitive(requireNotNull(query.genre?.takeIf(String::isNotBlank)) { "缺少题材" })}")
                    add("sort: POPULARITY_DESC")
                }
                else -> error("Unsupported AniList section")
            }
        }
        val rows = http.anilist("""query { Page(page: ${query.page}, perPage: $PAGE_SIZE) {
            media(${args.joinToString(", ")}) { $FIELDS } } }""").obj("Page").arr("media")
        val trending = query.sectionId == Ids.TRENDING
        // Zero activity in the past hour is not evidence of a trend.
        val shown = if (trending) rows.filter { (it as? JsonObject)?.integer("trending")?.let { n -> n > 0 } == true }
            else rows
        return TrackingPage(shown.mapNotNull { (it as? JsonObject)?.let { row -> item(row, kind) } },
            hasMore = rows.size >= PAGE_SIZE)
    }

    companion object {
        /** Days before today in which a work's first chapter or volume counts as a recent start. */
        const val RECENT_START_DAYS = 90
        private const val PAGE_SIZE = 20
        private const val FIELDS = """id type format title { userPreferred romaji native english }
            coverImage { extraLarge large medium } siteUrl meanScore genres startDate { year month day } episodes chapters
            trending"""
    }
}
