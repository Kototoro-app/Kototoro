package org.skepsun.kototoro.explore.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracking.domain.TrackingDiscoveryCatalog
import org.skepsun.kototoro.tracking.domain.TrackingSectionTimeliness

class BrowseHomeRulesTest {

    @Test
    fun `a work read and updated appears once with progress and new chapters`() {
        val entries = BrowseHomeRules.upNext(
            resume = listOf(UpNextResume("a", readAt = 100, progress = 0.4f)),
            updates = listOf(UpNextUpdate("a", checkedAt = 300, newChapters = 2)),
        )
        assertEquals(listOf(UpNextEntry("a", 300, 0.4f, hasHistory = true, newChapters = 2)), entries)
    }

    @Test
    fun `entries follow the latest activity across history and updates`() {
        val entries = BrowseHomeRules.upNext(
            resume = listOf(
                UpNextResume("read-new", 500, 0.2f),
                UpNextResume("read-old", 100, null),
            ),
            updates = listOf(UpNextUpdate("updated", 300, 1)),
        )
        assertEquals(listOf("read-new", "updated", "read-old"), entries.map { it.key })
        assertFalse(entries[1].hasHistory)
        assertNull(entries[1].progress)
    }

    @Test
    fun `duplicate history rows keep the latest one`() {
        val entries = BrowseHomeRules.upNext(
            resume = listOf(UpNextResume("a", 100, 0.1f), UpNextResume("a", 200, 0.3f), UpNextResume("a", 150, 0.2f)),
            updates = emptyList(),
        )
        assertEquals(listOf(UpNextEntry("a", 200, 0.3f, true, 0)), entries)
    }

    @Test
    fun `finished works leave unless they have new chapters and empty updates are ignored`() {
        val entries = BrowseHomeRules.upNext(
            resume = listOf(UpNextResume("done", 300, 1f), UpNextResume("done-updated", 200, 1f)),
            updates = listOf(UpNextUpdate("done-updated", 100, 3), UpNextUpdate("nothing", 400, 0)),
        )
        assertEquals(listOf("done-updated"), entries.map { it.key })
        assertEquals(200, entries.single().activityAt)
    }

    @Test
    fun `the rail holds at most six cards`() {
        val resume = (1..10).map { UpNextResume("w$it", it.toLong(), 0.5f) }
        val entries = BrowseHomeRules.upNext(resume, emptyList())
        assertEquals(BrowseHomeRules.UP_NEXT_LIMIT, entries.size)
        assertEquals((10 downTo 5).map { "w$it" }, entries.map { it.key })
        assertTrue(BrowseHomeRules.upNext(resume, emptyList(), limit = 0).isEmpty())
    }

    @Test
    fun `the lead prefers today's releases then dated trends then fallback charts`() {
        assertEquals(BrowseHeroSource.DAILY_AIRING, BrowseHomeRules.heroSource(todayAiring = 3, datedTrending = 5))
        assertEquals(BrowseHeroSource.DATED_TRENDING, BrowseHomeRules.heroSource(todayAiring = 0, datedTrending = 5))
        assertEquals(
            BrowseHeroSource.SECTION_FALLBACK,
            BrowseHomeRules.heroSource(todayAiring = 0, datedTrending = 0, fallback = 4),
        )
        assertNull(BrowseHomeRules.heroSource(todayAiring = 0, datedTrending = 0))
    }

    @Test
    fun `twenty hero pages leave the entire schedule available`() {
        val smallSchedule = listOf("one", "two", "three")
        val fullSchedule = smallSchedule + (1..30).map { "work$it" }
        for (schedule in listOf(smallSchedule, fullSchedule)) {
            val hero = BrowseHomeRules.distinctRail(schedule, emptySet(), BrowseHomeRules.HERO_LIMIT) { it }
            val rail = BrowseHomeRules.distinctRail(schedule, emptySet(), schedule.size) { it }
            assertEquals(schedule.take(20), hero)
            assertEquals(schedule, rail)
        }
    }

    @Test
    fun `typed selections override compatible legacy values and unsupported values fall back`() {
        val video = listOf(5, 2, 7)
        val manga = listOf(5, 2, 6)
        assertEquals(7, BrowseHomeRules.trackingSite(0, 7, 5, video))
        assertEquals(2, BrowseHomeRules.trackingSite(0, 7, 2, manga))
        assertEquals(6, BrowseHomeRules.trackingSite(6, 5, 2, manga))
        assertEquals(5, BrowseHomeRules.trackingSite(7, 5, 2, manga))
        assertEquals(5, BrowseHomeRules.trackingSite(6, 6, 5, video))
        assertEquals(0, BrowseHomeRules.trackingSite(0, 7, 2, emptyList()))
    }

    @Test
    fun `the main rail prefers the schedule and never invents one`() {
        val video = listOf("popular", "rating", "calendar")
        assertEquals("calendar", BrowseHomeRules.mainSection(video))
        assertEquals("calendar", BrowseHomeRules.mainSection(video, preferSeries = true))
        val simkl = listOf("popular", "calendar", "calendar_tv")
        assertEquals("calendar_tv", BrowseHomeRules.mainSection(simkl, preferSeries = true))
        assertEquals("calendar", BrowseHomeRules.mainSection(simkl))
        assertEquals("popular", BrowseHomeRules.mainSection(listOf("popular", "rating")))
        assertEquals("rating", BrowseHomeRules.mainSection(listOf("rating")))
        assertNull(BrowseHomeRules.mainSection(emptyList()))
        assertTrue(BrowseHomeRules.isSchedule("calendar_tv"))
        assertFalse(BrowseHomeRules.isSchedule("popular"))
    }

    @Test
    fun `rails drop works shown elsewhere and repeats and stop at eight`() {
        val items = listOf("lead", "a", "b", "a") + (1..10).map { "x$it" }
        val rail = BrowseHomeRules.distinctRail(items, shown = setOf("lead")) { it }
        assertEquals(listOf("a", "b") + (1..6).map { "x$it" }, rail)
        assertTrue(BrowseHomeRules.distinctRail(items, emptySet(), limit = 0) { it }.isEmpty())
    }

    private fun volume(key: String, date: String?, series: String? = null) = ReleaseCandidate(key, series, date)

    @Test
    fun `new releases lead after the schedule and before trends`() {
        assertEquals(BrowseHeroSource.NEW_RELEASE, BrowseHomeRules.heroSource(0, 5, newReleases = 1))
        assertEquals(BrowseHeroSource.DAILY_AIRING, BrowseHomeRules.heroSource(1, 0, newReleases = 1))
        assertNull(BrowseHomeRules.heroSource(0, 0, newReleases = 0))
    }

    @Test
    fun `today's releases lead and the past week fills the places left with its own dates`() {
        val releases = BrowseHomeRules.newReleases(
            listOf(volume("older", "2026-11-29"), volume("today", "2026-12-05"), volume("future", "2026-12-06"),
                volume("outside", "2026-11-28"), volume("yesterday", "2026-12-04")),
            today = "2026-12-05",
        )!!
        assertEquals(NewReleaseHeading.TODAY, releases.heading)
        assertEquals(listOf(
            NewReleaseEntry("today", "2026-12-05", true),
            NewReleaseEntry("yesterday", "2026-12-04", false),
            NewReleaseEntry("older", "2026-11-29", false),
        ), releases.entries)
    }

    @Test
    fun `a full day needs no filling and the lead holds twenty volumes`() {
        val releases = BrowseHomeRules.newReleases(
            listOf(volume("before", "2026-12-04")) + (1..30).map { volume("t$it", "2026-12-05") }, "2026-12-05")!!
        assertEquals((1..20).map { "t$it" }, releases.entries.map { it.key })
    }

    @Test
    fun `a series appears once as its latest released volume and unrelated volumes stand alone`() {
        val releases = BrowseHomeRules.newReleases(
            listOf(volume("v1", "2026-12-01", series = "s"), volume("v3", "2026-12-20", series = "s"),
                volume("v2", "2026-12-03", series = "s"), volume("s", "2026-12-02"), volume("x", "2026-12-02"),
                volume("x", "2026-12-02")),
            today = "2026-12-05",
        )!!
        assertEquals(listOf("v2", "s", "x"), releases.entries.map { it.key })
    }

    @Test
    fun `without a release today the week leads and only an empty week looks back thirty days`() {
        val week = BrowseHomeRules.newReleases(
            listOf(volume("week", "2027-01-01"), volume("month", "2026-12-20")), today = "2027-01-03")!!
        assertEquals(NewReleaseHeading.THIS_WEEK, week.heading)
        assertEquals(listOf(NewReleaseEntry("week", "2027-01-01", false)), week.entries)
        val month = BrowseHomeRules.newReleases(
            listOf(volume("edge", "2026-12-05"), volume("old", "2026-12-04")), today = "2027-01-03")!!
        assertEquals(NewReleaseHeading.THIS_WEEK, month.heading)
        assertEquals(listOf("edge"), month.entries.map { it.key })
        assertEquals("2026-12-05", BrowseHomeRules.releaseWindowStart("2027-01-03"))
    }

    @Test
    fun `future incomplete and stale dates never make a release lead`() {
        val candidates = listOf(volume("future", "2026-12-31"), volume("none", null), volume("year", "2026"),
            volume("invalid", "2026-02-30"), volume("stale", "2026-10-01"))
        assertNull(BrowseHomeRules.newReleases(candidates, "2026-12-05"))
        assertNull(BrowseHomeRules.newReleases(listOf(volume("a", "2026-12-05")), "2026-12-05", limit = 0))
    }

    private fun home(site: Int, kind: String, preferSeries: Boolean = false) =
        BrowseHomeRules.homeSections(TrackingDiscoveryCatalog.sections(site, kind), preferSeries).map { it.sectionId }

    @Test
    fun `home previews all default-loadable timely sections each site offers for the kind`() {
        val c = TrackingDiscoveryCatalog
        assertEquals(listOf(c.CALENDAR, c.RECENT_HEAT, c.RATING), home(c.BANGUMI, "VIDEO"))
        assertEquals(listOf(c.NEW_RELEASES, c.RECENT_HEAT, c.RATING), home(c.BANGUMI, "NOVEL"))
        assertEquals(listOf(c.CALENDAR, c.TRENDING, c.SEASON, c.NEXT_SEASON, c.RATING), home(c.ANILIST, "VIDEO"))
        assertEquals(listOf(c.TRENDING, c.RECENT_START, c.POPULAR, c.RATING), home(c.ANILIST, "MANGA"))
        assertEquals(listOf(c.SEASON, c.AIRING, c.UPCOMING, c.RATING), home(c.MAL, "VIDEO"))
        assertEquals(listOf(c.TRENDING, c.POPULAR, c.RATING), home(c.KITSU, "VIDEO"))
        assertEquals(listOf(c.CALENDAR, c.AIRING, c.SEASON, c.RATING), home(c.SHIKIMORI, "VIDEO"))
        assertEquals(listOf(c.RELEASES, c.WEEKLY, c.RATING, c.POPULAR), home(c.MANGAUPDATES, "NOVEL"))
        assertEquals(listOf(c.CALENDAR, c.TRENDING, c.PREMIERES, c.AIRING, c.BEST), home(c.SIMKL, "VIDEO"))
        assertEquals(
            listOf(c.CALENDAR_TV, c.TRENDING_TV, c.PREMIERES_TV, c.AIRING_TV, c.BEST_TV),
            home(c.SIMKL, "VIDEO", preferSeries = true),
        )
        assertEquals(
            listOf(c.TRENDING, c.AIRING, c.NOW_PLAYING, c.UPCOMING, c.TRENDING_MOVIES, c.TRENDING_TV, c.POPULAR, c.RATING),
            home(c.TMDB, "VIDEO"),
        )
        assertEquals(listOf(c.NOW_PLAYING, c.WEEKLY, c.TRENDING, c.GLOBAL_TV, c.RATING), home(c.DOUBAN, "VIDEO"))
        assertEquals(listOf(c.NEW_RELEASES, c.TRENDING, c.LIGHT_NOVELS, c.POPULAR, c.RATING), home(c.DOUBAN, "NOVEL"))
        assertEquals(listOf(c.NEW_RELEASES, c.POPULAR, c.RATING), home(c.DOUBAN, "MANGA"))
        assertTrue(home(c.SIMKL, "MANGA").isEmpty())
    }

    @Test
    fun `all-time charts only fill places nothing recent takes and catalogs never preview`() {
        val c = TrackingDiscoveryCatalog
        val mal = BrowseHomeRules.homeSections(c.sections(c.MAL, "MANGA"))
        assertEquals(listOf(c.RATING, c.POPULAR), mal.map { it.sectionId })
        assertTrue(mal.all { it.isAllTime && !it.note.isNullOrBlank() })
        assertEquals(listOf(c.POPULAR, c.RATING), home(c.KITSU, "NOVEL"))
        for (site in listOf(1, 2, 3, 4, 5, 6, 7, 9, 10)) for (kind in listOf("MANGA", "NOVEL", "VIDEO")) for (series in listOf(false, true)) {
            val sections = BrowseHomeRules.homeSections(c.sections(site, kind), series)
            assertTrue(sections.size <= BrowseHomeRules.HOME_SECTION_LIMIT)
            assertTrue(sections.all { it.loadsByDefault && it.timeliness != TrackingSectionTimeliness.CATALOG })
            assertEquals(sections.sortedBy { it.timeliness.ordinal }, sections)
            assertTrue(sections.none { it.simklType == "movies" })
        }
        assertTrue(BrowseHomeRules.homeSections(c.sections(c.ANILIST, "VIDEO"), limit = 0).isEmpty())
    }

    @Test
    fun `every supported site and media kind has a lead section with timely feeds preferred`() {
        val c = TrackingDiscoveryCatalog
        fun hero(site: Int, kind: String, preferAnime: Boolean = false) =
            BrowseHomeRules.heroSection(c.sections(site, kind), preferAnime = preferAnime)?.sectionId
        assertEquals(c.TRENDING, hero(c.ANILIST, "NOVEL"))
        assertEquals(c.NEW_RELEASES, hero(c.BANGUMI, "MANGA"))
        assertEquals(c.CALENDAR, hero(c.BANGUMI, "VIDEO"))
        assertEquals(c.TRENDING, hero(c.TMDB, "VIDEO"))
        assertEquals(c.AIRING_ANIME, hero(c.TMDB, "VIDEO", preferAnime = true))
        assertEquals(c.NOW_PLAYING, hero(c.DOUBAN, "VIDEO"))
        assertEquals(c.NEW_RELEASES, hero(c.DOUBAN, "MANGA"))
        assertEquals(c.NEW_RELEASES, hero(c.DOUBAN, "NOVEL"))
        assertEquals(c.TRENDING, hero(c.KITSU, "VIDEO"))
        assertEquals(c.POPULAR, hero(c.KITSU, "NOVEL"))
        assertEquals(c.SEASON, hero(c.MAL, "VIDEO"))
        assertEquals(c.POPULAR, hero(c.SHIKIMORI, "NOVEL"))
        for (site in listOf(1, 2, 3, 4, 5, 6, 7, 9, 10)) for (kind in listOf("MANGA", "NOVEL", "VIDEO")) {
            val sections = c.sections(site, kind)
            if (sections.isNotEmpty()) {
                assertTrue(BrowseHomeRules.heroSection(sections) != null, "Missing hero for $site $kind")
            }
        }
    }
    @Test
    fun `the lead picks from every timely section and the rails below move up past it`() {
        val c = TrackingDiscoveryCatalog
        fun lead(site: Int, kind: String, series: Boolean = false, anime: Boolean = false) =
            BrowseHomeRules.heroSection(c.sections(site, kind), series, anime)?.sectionId
        fun below(site: Int, kind: String, series: Boolean = false, anime: Boolean = false): List<String> {
            val sections = c.sections(site, kind)
            val hero = BrowseHomeRules.heroSection(sections, series, anime)
            return BrowseHomeRules.homeSections(sections, series, excludedSectionId = hero?.sectionId, preferAnime = anime)
                .map { it.sectionId }
        }
        assertEquals(c.NEW_RELEASES, lead(c.BANGUMI, "NOVEL"))
        assertEquals(listOf(c.RECENT_HEAT, c.RATING), below(c.BANGUMI, "NOVEL"))
        assertEquals(c.TRENDING, lead(c.ANILIST, "NOVEL"))
        assertEquals(listOf(c.RECENT_START, c.POPULAR, c.RATING), below(c.ANILIST, "NOVEL"))
        assertEquals(c.CALENDAR, lead(c.BANGUMI, "VIDEO"))
        assertEquals(listOf(c.RECENT_HEAT, c.RATING), below(c.BANGUMI, "VIDEO"))
        assertEquals(c.CALENDAR_TV, lead(c.SIMKL, "VIDEO", series = true))
        assertTrue(c.CALENDAR_TV !in below(c.SIMKL, "VIDEO", series = true))
        assertEquals(c.TRENDING, lead(c.TMDB, "VIDEO"))
        assertEquals(
            listOf(c.AIRING, c.NOW_PLAYING, c.UPCOMING, c.TRENDING_MOVIES, c.TRENDING_TV, c.POPULAR, c.RATING),
            below(c.TMDB, "VIDEO"),
        )
        assertEquals(c.AIRING_ANIME, lead(c.TMDB, "VIDEO", anime = true))
        assertEquals(listOf(c.ANIME_TV, c.ANIME_MOVIES, c.ANIME_RATING), below(c.TMDB, "VIDEO", anime = true))
        assertEquals(c.NOW_PLAYING, lead(c.DOUBAN, "VIDEO"))
        assertEquals(listOf(c.WEEKLY, c.TRENDING, c.GLOBAL_TV, c.RATING), below(c.DOUBAN, "VIDEO"))
        assertEquals(c.TRENDING, lead(c.KITSU, "VIDEO"))
        assertEquals(listOf(c.POPULAR, c.RATING), below(c.KITSU, "VIDEO"))
        for (site in listOf(1, 2, 3, 4, 5, 6, 7, 9, 10)) for (kind in listOf("MANGA", "NOVEL", "VIDEO")) for (series in listOf(false, true)) {
            val rails = below(site, kind, series)
            assertTrue(rails.size <= BrowseHomeRules.HOME_SECTION_LIMIT)
            assertTrue(lead(site, kind, series) !in rails)
        }
        assertEquals(20, BrowseHomeRules.HERO_LIMIT)
        assertEquals(8, BrowseHomeRules.HOME_SECTION_LIMIT)
    }
}
