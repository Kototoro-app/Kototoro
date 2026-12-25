package org.skepsun.kototoro.tracking.discovery

/** An anime broadcast season as the sites name it: winter is January to March of [year]. */
data class TrackingSeason(val year: Int, val season: Season) {
    enum class Season { WINTER, SPRING, SUMMER, FALL }

    init { require(year in 1900..9999) }

    fun next(): TrackingSeason = if (season == Season.FALL) TrackingSeason(year + 1, Season.WINTER)
        else TrackingSeason(year, Season.entries[season.ordinal + 1])

    fun previous(): TrackingSeason = if (season == Season.WINTER) TrackingSeason(year - 1, Season.FALL)
        else TrackingSeason(year, Season.entries[season.ordinal - 1])

    /** `2026-fall`, the form [parse] reads. */
    override fun toString(): String = "$year-${season.name.lowercase()}"

    companion object {
        /** The season a calendar date (yyyy-MM-dd) falls in. */
        fun of(date: String): TrackingSeason {
            val (year, month) = TrackingDates.yearMonth(date)
            return TrackingSeason(year, Season.entries[(month - 1) / 3])
        }

        fun parse(value: String): TrackingSeason? {
            val year = value.substringBefore('-').toIntOrNull() ?: return null
            val season = Season.entries.firstOrNull { it.name.equals(value.substringAfter('-'), true) } ?: return null
            return runCatching { TrackingSeason(year, season) }.getOrNull()
        }
    }
}

/**
 * One request of a site's native discovery section (see [TrackingSectionIds]). Which parameters a section reads is
 * stated by its descriptor in `core-domain` (`TrackingDiscoveryCatalog`); the others are ignored.
 */
data class TrackingQuery(
    val sectionId: String,
    val page: Int = 1,
    /**
     * The reader's local date (yyyy-MM-dd). Windows such as "the past 30 days", a release month or the current season
     * are counted back from it; releases dated after it are left out.
     */
    val date: String? = null,
    /** Local day boundaries of a release calendar. */
    val day: TrackingScheduleDay? = null,
    /** ISO weekday (1 = Monday) of a weekly schedule; derived from [day] when the site publishes one per weekday. */
    val weekday: Int = 0,
    /** Season of a season section; defaults to the season of [date] (the next one for an upcoming-season section). */
    val season: TrackingSeason? = null,
    /** An option value of the section's genre or tag list. */
    val genre: String? = null,
    /** An option value of the section's status list. */
    val status: String? = null,
    /** An option value of the section's format (publication type) list. */
    val format: String? = null,
) {
    init {
        require(page > 0)
        require(date == null || TrackingDates.isDate(date)) { "无效的日期" }
        require(weekday in 0..7)
    }
}

/** Section IDs shared with `core-domain`'s descriptors; values are persisted by the apps, so never rename one. */
object TrackingSectionIds {
    const val CALENDAR = "calendar"
    const val CALENDAR_TV = "calendar_tv"
    const val CALENDAR_MOVIES = "calendar_movies"
    const val POPULAR = "popular"
    const val RATING = "rating"
    const val RECENT_HEAT = "recent_heat"
    const val NEW_RELEASES = "new_releases"
    const val TAG = "tag"
    const val GENRE = "genre"
    const val STATUS = "status"
    const val FORMAT = "format"
    const val TRENDING = "trending"
    const val TRENDING_TV = "trending_tv"
    const val TRENDING_MOVIES = "trending_movies"
    const val SEASON = "season"
    const val NEXT_SEASON = "next_season"
    const val SEASON_ARCHIVE = "season_archive"
    const val RECENT_START = "recent_start"
    const val AIRING = "airing"
    const val AIRING_TV = "airing_tv"
    const val UPCOMING = "upcoming"
    const val LIGHT_NOVELS = "light_novels"
    const val RELEASES = "releases"
    const val WEEKLY = "weekly"
    const val PREMIERES = "premieres"
    const val PREMIERES_TV = "premieres_tv"
    const val BEST = "best"
    const val BEST_TV = "best_tv"
    const val CATALOG = "catalog"
    const val CATALOG_TV = "catalog_tv"
    const val CATALOG_MOVIES = "catalog_movies"
    const val NOW_PLAYING = "now_playing"
    const val GLOBAL_TV = "global_tv"
    const val AIRING_ANIME = "airing_anime"
    const val ANIME_TV = "anime_tv"
    const val ANIME_MOVIES = "anime_movies"
    const val ANIME_RATING = "anime_rating"

    /** The SIMKL catalog (`anime`, `tv` or `movies`) a SIMKL section ID addresses. */
    fun simklType(sectionId: String): String = when {
        sectionId.endsWith("_tv") -> "tv"
        sectionId.endsWith("_movies") -> "movies"
        else -> "anime"
    }

    /**
     * Every section [PublicTrackingApi.sectionPage] serves for the site and media kind, including the legacy
     * `popular`/`rating` charts that older callers request through `recommendationsPage`.
     */
    fun supported(site: PublicTrackingSite, kind: String): Set<String> {
        if (!site.supports(kind)) return emptySet()
        val video = kind == "VIDEO"
        return when (site) {
            PublicTrackingSite.BANGUMI -> if (video) setOf(CALENDAR, RECENT_HEAT, RATING, POPULAR, TAG)
                else setOf(NEW_RELEASES, RECENT_HEAT, RATING, POPULAR, TAG)
            PublicTrackingSite.ANILIST -> if (video) setOf(CALENDAR, TRENDING, SEASON, NEXT_SEASON, POPULAR, RATING)
                else setOf(TRENDING, RECENT_START, POPULAR, RATING, GENRE)
            PublicTrackingSite.MAL -> when (kind) {
                "VIDEO" -> setOf(SEASON, AIRING, UPCOMING, SEASON_ARCHIVE, POPULAR, RATING)
                "NOVEL" -> setOf(LIGHT_NOVELS, POPULAR, RATING, STATUS)
                else -> setOf(POPULAR, RATING, STATUS)
            }
            PublicTrackingSite.KITSU -> if (kind == "NOVEL") setOf(GENRE, POPULAR, RATING)
                else setOf(TRENDING, GENRE, POPULAR, RATING)
            PublicTrackingSite.SHIKIMORI -> if (video) setOf(CALENDAR, AIRING, SEASON, POPULAR, RATING)
                else setOf(POPULAR, RATING, GENRE, STATUS)
            PublicTrackingSite.MANGAUPDATES -> setOf(RELEASES, WEEKLY, POPULAR, RATING, GENRE, STATUS) +
                if (kind == "MANGA") setOf(FORMAT) else emptySet()
            PublicTrackingSite.SIMKL -> setOf(POPULAR, CALENDAR, CALENDAR_TV, CALENDAR_MOVIES, TRENDING, TRENDING_TV,
                TRENDING_MOVIES, PREMIERES, PREMIERES_TV, AIRING, AIRING_TV, BEST, BEST_TV, CATALOG, CATALOG_TV,
                CATALOG_MOVIES)
            PublicTrackingSite.TMDB -> setOf(TRENDING, TRENDING_MOVIES, TRENDING_TV, AIRING, NOW_PLAYING, UPCOMING,
                POPULAR, RATING, AIRING_ANIME, ANIME_TV, ANIME_MOVIES, ANIME_RATING, GENRE)
            PublicTrackingSite.MANGABAKA -> setOf(TRENDING, POPULAR, RATING)
            PublicTrackingSite.COMICK -> if (kind == "MANGA") setOf(POPULAR, WEEKLY) else emptySet()
            PublicTrackingSite.DOUBAN -> when (kind) {
                "VIDEO" -> setOf(NOW_PLAYING, WEEKLY, TRENDING, GLOBAL_TV, POPULAR, RATING, GENRE)
                "NOVEL" -> setOf(NEW_RELEASES, TRENDING, LIGHT_NOVELS, POPULAR, RATING, GENRE)
                else -> setOf(NEW_RELEASES, POPULAR, RATING, GENRE)
            }
        }
    }

    fun isCalendar(sectionId: String): Boolean = sectionId.startsWith(CALENDAR)
}

/** Proleptic Gregorian calendar dates (yyyy-MM-dd) without a time zone; no platform date library is needed. */
internal object TrackingDates {
    private val DATE = Regex("[1-9]\\d{3}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")

    fun isDate(value: String): Boolean = DATE.matches(value) && runCatching { toEpochDay(value) }.isSuccess

    fun yearMonth(date: String): Pair<Int, Int> {
        require(isDate(date)) { "无效的日期" }
        return date.substring(0, 4).toInt() to date.substring(5, 7).toInt()
    }

    fun minusDays(date: String, days: Int): String = fromEpochDay(toEpochDay(date) - days)

    fun plusDays(date: String, days: Int): String = fromEpochDay(toEpochDay(date) + days)

    /** yyyyMMdd, AniList's fuzzy date integer. */
    fun compact(date: String): Int = date.replace("-", "").toInt()

    fun toEpochDay(date: String): Long {
        require(DATE.matches(date)) { "无效的日期" }
        val year = date.substring(0, 4).toLong()
        val month = date.substring(5, 7).toInt()
        val day = date.substring(8, 10).toInt()
        require(day <= monthLength(year, month)) { "无效的日期" }
        // Howard Hinnant's days_from_civil.
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    fun fromEpochDay(epochDay: Long): String {
        val z = epochDay + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = if (mp < 10) mp + 3 else mp - 9
        val year = yoe + era * 400 + if (month <= 2) 1 else 0
        fun pad(value: Long, width: Int) = value.toString().padStart(width, '0')
        return "${pad(year, 4)}-${pad(month, 2)}-${pad(day, 2)}"
    }

    private fun monthLength(year: Long, month: Int): Int = when (month) {
        2 -> if ((year % 4 == 0L && year % 100 != 0L) || year % 400 == 0L) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
}
