package org.skepsun.kototoro.explore.home

/**
 * Rules of the browse home page (iOS first): which works the "up next" rail offers, where the immersive lead comes
 * from and which site section fills the main rail. Pure values, so every platform can derive the same page.
 */

/** A work being read: the latest history row of one work. */
data class UpNextResume(
    val key: String,
    /** Epoch milliseconds of the last reading activity. */
    val readAt: Long,
    /** 0…1, or null when no progress is stored. */
    val progress: Float?,
)

/** New chapters the update checker found for a saved work. */
data class UpNextUpdate(
    val key: String,
    /** Epoch milliseconds of the check that found them. */
    val checkedAt: Long,
    val newChapters: Int,
)

/** One wide card of the "up next" rail: a work to resume, a work with new chapters, or both at once. */
data class UpNextEntry(
    val key: String,
    val activityAt: Long,
    /** Present when the work has reading history. */
    val progress: Float?,
    val hasHistory: Boolean,
    /** 0 when the work has no pending update. */
    val newChapters: Int,
)

object BrowseHomeRules {
    /** Wide cards in the "up next" rail. */
    const val UP_NEXT_LIMIT = 6

    const val HERO_LIMIT = 5

    /** Keep an existing per-kind selection, otherwise inherit the old site only if it supports the kind. */
    fun trackingSite(saved: Int, legacy: Int, fallback: Int, candidates: List<Int>): Int =
        listOf(saved, legacy, fallback).firstOrNull { it in candidates } ?: candidates.firstOrNull() ?: 0

    /** Works in a borderless rail. */
    const val RAIL_LIMIT = 8

    /** Works in the suggestion collage: one large card and four small ones. */
    const val COLLAGE_SIZE = 5

    /** Progress from which a work counts as read to the end, as the library's cards mark it. */
    const val FINISHED_PROGRESS = 0.995f

    /**
     * Merges reading history and favourite updates into one rail, most recent activity first. A work appears once:
     * a work both read and updated keeps its progress and its new-chapter count, and its latest activity orders it.
     * Works read to the end leave the rail unless they have new chapters; updates without new chapters are ignored.
     */
    fun upNext(
        resume: List<UpNextResume>,
        updates: List<UpNextUpdate>,
        limit: Int = UP_NEXT_LIMIT,
    ): List<UpNextEntry> {
        if (limit <= 0) return emptyList()
        val merged = LinkedHashMap<String, UpNextEntry>()
        for (item in resume) {
            val previous = merged[item.key]
            if (previous != null && previous.activityAt >= item.readAt) continue
            merged[item.key] = UpNextEntry(item.key, item.readAt, item.progress, hasHistory = true, newChapters = 0)
        }
        for (update in updates) {
            if (update.newChapters <= 0) continue
            val previous = merged[update.key]
            merged[update.key] = if (previous == null) {
                UpNextEntry(update.key, update.checkedAt, progress = null, hasHistory = false, update.newChapters)
            } else {
                previous.copy(
                    activityAt = maxOf(previous.activityAt, update.checkedAt),
                    newChapters = maxOf(previous.newChapters, update.newChapters),
                )
            }
        }
        return merged.values
            .filter { it.newChapters > 0 || (it.progress ?: 0f) < FINISHED_PROGRESS }
            // Stable: equal times keep history before updates, each in its stored order.
            .sortedByDescending { it.activityAt }
            .take(limit)
    }

    /**
     * Where the immersive lead at the top of the page comes from, best first. The lead is today's scheduled work when the
     * site publishes a schedule; otherwise only a chart the site itself limits to a stated recent period may lead.
     * All-time popularity or score charts never lead: with neither source the lead is left out (null).
     */
    fun heroSource(todayAiring: Int, datedTrending: Int): BrowseHeroSource? = when {
        todayAiring > 0 -> BrowseHeroSource.DAILY_AIRING
        datedTrending > 0 -> BrowseHeroSource.DATED_TRENDING
        else -> null
    }

    /**
     * The site section of the main rail among the [sections] the site offers for the space's media kind: the
     * release schedule when there is one ([preferSeries] picks SIMKL's series schedule over its anime one),
     * otherwise the site's own popularity, then score chart. Null when the site offers nothing for the kind.
     */
    fun mainSection(sections: List<String>, preferSeries: Boolean = false): String? {
        if (preferSeries && CALENDAR_SERIES in sections) return CALENDAR_SERIES
        return listOf(CALENDAR, POPULAR, RATING).firstOrNull { it in sections }
    }

    fun isSchedule(section: String): Boolean = section.startsWith(CALENDAR)

    /**
     * A rail's works without the ones another part of the page already shows (the lead or an earlier rail),
     * cut to [limit]. Order is kept; repeated keys within the rail are dropped too.
     */
    fun <T> distinctRail(items: List<T>, shown: Set<String>, limit: Int = RAIL_LIMIT, key: (T) -> String): List<T> {
        if (limit <= 0) return emptyList()
        val seen = HashSet(shown)
        val result = ArrayList<T>(minOf(items.size, limit))
        for (item in items) {
            if (!seen.add(key(item))) continue
            result += item
            if (result.size == limit) break
        }
        return result
    }

    const val CALENDAR = "calendar"
    const val CALENDAR_SERIES = "calendar_tv"
    const val POPULAR = "popular"
    const val RATING = "rating"
}

enum class BrowseHeroSource {
    /** Today's entries of the site's release schedule. */
    DAILY_AIRING,

    /** A trending chart the site limits to a stated recent period (week, season). */
    DATED_TRENDING,
}
