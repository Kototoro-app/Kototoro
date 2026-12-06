package org.skepsun.kototoro.explore.home

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.skepsun.kototoro.tracking.domain.TrackingDiscoverySection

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

/** A dated single volume as a site lists it. */
data class ReleaseCandidate(
    val key: String,
    /** Identifies the volume's series; null when it cannot be related, so the volume stands for itself. */
    val seriesKey: String?,
    /** yyyy-MM-dd; null or incomplete dates never qualify. */
    val releaseDate: String?,
)

data class NewReleaseEntry(val key: String, val releaseDate: String, val releasedToday: Boolean)

/** The release lead: what its heading may claim and the volumes in it, newest first. */
data class NewReleases(val heading: NewReleaseHeading, val entries: List<NewReleaseEntry>)

enum class NewReleaseHeading {
    /** At least one volume is dated today; earlier ones only fill the remaining places. */
    TODAY,

    /** Nothing is dated today: the past week's volumes, or the past 30 days' when the week has none. */
    THIS_WEEK,
}

object BrowseHomeRules {
    /** Wide cards in the "up next" rail. */
    const val UP_NEXT_LIMIT = 6

    /** Works in the immersive lead at the top of the page. */
    const val HERO_LIMIT = 20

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
     * Where the immersive lead at the top of the page comes from, best first: today's scheduled works, then dated
     * new releases, then recent/dated trends, and finally a site's fallback chart when it offers no recent feed.
     */
    fun heroSource(
        todayAiring: Int,
        datedTrending: Int,
        newReleases: Int = 0,
        fallback: Int = 0,
    ): BrowseHeroSource? = when {
        todayAiring > 0 -> BrowseHeroSource.DAILY_AIRING
        newReleases > 0 -> BrowseHeroSource.NEW_RELEASE
        datedTrending > 0 -> BrowseHeroSource.DATED_TRENDING
        fallback > 0 -> BrowseHeroSource.SECTION_FALLBACK
        else -> null
    }

    /** Days, today included, that fill the release lead. */
    const val RELEASE_WEEK_DAYS = 7

    /** Days, today included, searched when the week has no release; also how far back a site needs to be asked. */
    const val RELEASE_LOOKBACK_DAYS = 30

    /** The earliest date (yyyy-MM-dd) the release lead can show on [today] (yyyy-MM-dd). */
    fun releaseWindowStart(today: String): String = daysBack(LocalDate.parse(today), RELEASE_LOOKBACK_DAYS).toString()

    /**
     * The release lead on [today] (yyyy-MM-dd, the reader's local date). Announced future dates and incomplete dates
     * are dropped and each series appears once, as its latest released volume. With a release dated today the past
     * week fills the places left; without one the week's releases lead, or the past 30 days' when the week is empty.
     * Null when there is nothing to show. Volumes of one date keep the site's order.
     */
    fun newReleases(candidates: List<ReleaseCandidate>, today: String, limit: Int = HERO_LIMIT): NewReleases? {
        if (limit <= 0) return null
        val now = LocalDate.parse(today)
        val released = candidates
            .mapNotNull { candidate ->
                val date = candidate.releaseDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (date == null || date > now) null else candidate to date
            }
            .sortedByDescending { it.second }
            .distinctBy { (candidate, _) -> candidate.seriesKey?.let { "series:$it" } ?: "single:${candidate.key}" }
            .distinctBy { it.first.key }
        fun within(days: Int) = daysBack(now, days).let { start -> released.filter { it.second >= start } }
        val week = within(RELEASE_WEEK_DAYS)
        val shown = week.ifEmpty { within(RELEASE_LOOKBACK_DAYS) }.take(limit)
        if (shown.isEmpty()) return null
        val entries = shown.map { (candidate, date) -> NewReleaseEntry(candidate.key, date.toString(), date == now) }
        val heading = if (entries.first().releasedToday) NewReleaseHeading.TODAY else NewReleaseHeading.THIS_WEEK
        return NewReleases(heading, entries)
    }

    /** The first date of a window of [days] days ending on [last]. */
    private fun daysBack(last: LocalDate, days: Int): LocalDate = last.minus(days - 1, DateTimeUnit.DAY)

    /** Site sections previewed on the home page. */
    const val HOME_SECTION_LIMIT = 8

    /**
     * The site's preview rails on the home page among its [sections] for the space's media kind (core-domain
     * `TrackingDiscoveryCatalog.sections`): at most [limit] sections that load without a choice from the reader, the
     * most time-bound first, the site's own order breaking ties. On SIMKL [preferSeries] keeps the TV lists and
     * otherwise the anime ones; movies stay on the site's page. All-time charts only take places nothing more recent
     * fills, and keep their note so the rail can say what they rank.
     *
     * [excludedSectionId] is the section the immersive lead already shows (see [heroSection]); the rails leave it out
     * and the next sections move up. Pass it only while the lead actually has works, so the page never loses the
     * section when the lead is empty.
     */
    fun homeSections(
        sections: List<TrackingDiscoverySection>,
        preferSeries: Boolean = false,
        limit: Int = HOME_SECTION_LIMIT,
        excludedSectionId: String? = null,
        preferAnime: Boolean = false,
    ): List<TrackingDiscoverySection> {
        if (limit <= 0) return emptyList()
        return candidateSections(sections, preferSeries, preferAnime)
            .filter { it.sectionId != excludedSectionId }
            .take(limit)
    }

    /**
     * The section whose works may lead the page among all of the site's [sections] that load without a choice,
     * preferring timely sections ([TrackingDiscoverySection.canLeadHero]) and falling back to the highest-ranked
     * default-loadable chart so every supported site/kind has an immersive lead.
     */
    fun heroSection(
        sections: List<TrackingDiscoverySection>,
        preferSeries: Boolean = false,
        preferAnime: Boolean = false,
    ): TrackingDiscoverySection? {
        val candidates = candidateSections(sections, preferSeries, preferAnime)
        return candidates.firstOrNull { it.canLeadHero } ?: candidates.firstOrNull()
    }

    /** Sections the home may preview: loaded without a choice, SIMKL/TMDB mode kept, most time-bound first. */
    private fun candidateSections(
        sections: List<TrackingDiscoverySection>,
        preferSeries: Boolean,
        preferAnime: Boolean,
    ): List<TrackingDiscoverySection> {
        val simklType = if (preferSeries) "tv" else "anime"
        val tmdbMode = if (preferAnime) "anime" else "live"
        return sections
            .filter {
                it.loadsByDefault &&
                    (it.simklType == null || it.simklType == simklType) &&
                    (it.tmdbMode == null || it.tmdbMode == tmdbMode)
            }
            .distinctBy { it.sectionId }
            .sortedBy { it.timeliness.ordinal }
    }

    /**
     * The single main rail of the first browse home: the release schedule when there is one ([preferSeries] picks
     * SIMKL's series schedule over its anime one), otherwise the popularity, then score chart. Kept for callers not yet
     * on [homeSections].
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

    /** Dated volumes released today or recently. */
    NEW_RELEASE,

    /** A trending chart the site limits to a stated recent period (week, season). */
    DATED_TRENDING,

    /** A site's highest-ranked chart when it publishes no schedule or recent feed. */
    SECTION_FALLBACK,
}
