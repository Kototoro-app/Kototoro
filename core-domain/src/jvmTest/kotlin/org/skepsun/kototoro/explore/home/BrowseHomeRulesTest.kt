package org.skepsun.kototoro.explore.home

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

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
    fun `the lead prefers today's releases then dated trends and is otherwise left out`() {
        assertEquals(BrowseHeroSource.DAILY_AIRING, BrowseHomeRules.heroSource(todayAiring = 3, datedTrending = 5))
        assertEquals(BrowseHeroSource.DATED_TRENDING, BrowseHomeRules.heroSource(todayAiring = 0, datedTrending = 5))
        assertNull(BrowseHomeRules.heroSource(todayAiring = 0, datedTrending = 0))
    }

    @Test
    fun `five hero pages leave the entire schedule available`() {
        val smallSchedule = listOf("one", "two", "three")
        val fullSchedule = smallSchedule + (1..8).map { "work$it" }
        for (schedule in listOf(smallSchedule, fullSchedule)) {
            val hero = BrowseHomeRules.distinctRail(schedule, emptySet(), BrowseHomeRules.HERO_LIMIT) { it }
            val rail = BrowseHomeRules.distinctRail(schedule, emptySet(), schedule.size) { it }
            assertEquals(schedule.take(5), hero)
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
}
