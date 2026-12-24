package org.skepsun.kototoro.tracking.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds
import org.skepsun.kototoro.tracking.domain.TrackingDiscoveryCatalog as C

class TrackingDiscoveryCatalogTest {
    private val kinds = listOf("MANGA", "NOVEL", "VIDEO")

    @Test
    fun `every described section is served by the network layer for exactly the kinds the site covers`() {
        for (site in PublicTrackingSite.entries) for (kind in kinds) {
            val sections = C.sections(site.id, kind)
            assertEquals(site.supportsCharts(kind), sections.isNotEmpty(), "$site $kind")
            val served = TrackingSectionIds.supported(site, kind)
            for (section in sections) {
                assertTrue(section.sectionId in served, "$site $kind ${section.sectionId}")
                assertEquals(site.id, section.site)
                assertTrue(kind in section.mediaKinds)
            }
            assertEquals(sections.size, sections.map { it.sectionId }.toSet().size, "$site $kind has duplicate IDs")
            assertEquals(site.supportsCalendar(kind), sections.any { it.sectionId == C.CALENDAR }, "$site $kind")
        }
    }

    @Test
    fun `section IDs and site numbers match the network constants`() {
        assertEquals(TrackingSectionIds.CALENDAR, C.CALENDAR)
        assertEquals(TrackingSectionIds.RECENT_HEAT, C.RECENT_HEAT)
        assertEquals(TrackingSectionIds.NEW_RELEASES, C.NEW_RELEASES)
        assertEquals(TrackingSectionIds.SEASON_ARCHIVE, C.SEASON_ARCHIVE)
        assertEquals(TrackingSectionIds.CATALOG_MOVIES, C.CATALOG_MOVIES)
        assertEquals(TrackingSectionIds.LIGHT_NOVELS, C.LIGHT_NOVELS)
        assertEquals(TrackingSectionIds.NOW_PLAYING, C.NOW_PLAYING)
        assertEquals(TrackingSectionIds.GLOBAL_TV, C.GLOBAL_TV)
        assertEquals(listOf(C.SHIKIMORI, C.ANILIST, C.MAL, C.KITSU, C.BANGUMI, C.MANGAUPDATES, C.SIMKL, C.MANGABAKA, C.TMDB, C.DOUBAN, C.COMICK),
            PublicTrackingSite.entries.filter { it.supportsCharts }.map { it.id })
    }

    @Test
    fun `parameters options notes and SIMKL catalogs are stated honestly`() {
        for (site in PublicTrackingSite.entries.filter { it.supportsCharts }.map { it.id }) for (kind in kinds) for (section in C.sections(site, kind)) {
            val choice = section.parameter in listOf(TrackingSectionParameter.GENRE, TrackingSectionParameter.STATUS,
                TrackingSectionParameter.FORMAT)
            assertEquals(choice, section.options.isNotEmpty(), section.toString())
            assertEquals(section.options.size, section.options.map { it.value }.toSet().size)
            if (section.isAllTime) assertFalse(section.note.isNullOrBlank(), section.toString())
            if (site == C.SIMKL) assertEquals(TrackingSectionIds.simklType(section.sectionId), section.simklType)
            else assertNull(section.simklType)
            if (section.isSchedule) assertFalse(section.paged)
        }
    }

    @Test
    fun `the agreed native sections are present for every site`() {
        fun ids(site: Int, kind: String) = C.sections(site, kind).map { it.sectionId }.toSet()
        assertEquals(setOf(C.CALENDAR, C.RECENT_HEAT, C.RATING, C.TAG), ids(C.BANGUMI, "VIDEO"))
        assertEquals(setOf(C.NEW_RELEASES, C.RECENT_HEAT, C.RATING, C.TAG), ids(C.BANGUMI, "NOVEL"))
        assertEquals(setOf(C.CALENDAR, C.TRENDING, C.SEASON, C.NEXT_SEASON, C.RATING), ids(C.ANILIST, "VIDEO"))
        assertEquals(setOf(C.TRENDING, C.RECENT_START, C.POPULAR, C.RATING, C.GENRE), ids(C.ANILIST, "MANGA"))
        assertEquals(setOf(C.SEASON, C.SEASON_ARCHIVE, C.AIRING, C.UPCOMING, C.RATING), ids(C.MAL, "VIDEO"))
        assertTrue(ids(C.MAL, "NOVEL").containsAll(setOf(C.LIGHT_NOVELS, C.STATUS)))
        assertEquals(setOf(C.TRENDING, C.GENRE, C.POPULAR, C.RATING), ids(C.KITSU, "MANGA"))
        assertEquals(setOf(C.GENRE, C.POPULAR, C.RATING), ids(C.KITSU, "NOVEL"))
        assertEquals(setOf(C.CALENDAR, C.AIRING, C.SEASON, C.RATING), ids(C.SHIKIMORI, "VIDEO"))
        assertEquals(setOf(C.POPULAR, C.RATING, C.GENRE, C.STATUS), ids(C.SHIKIMORI, "NOVEL"))
        assertTrue(ids(C.MANGAUPDATES, "MANGA").containsAll(setOf(C.RELEASES, C.WEEKLY, C.GENRE, C.STATUS, C.FORMAT)))
        assertFalse(C.FORMAT in ids(C.MANGAUPDATES, "NOVEL"))
        assertEquals(setOf(C.TRENDING, C.POPULAR, C.RATING), ids(C.MANGABAKA, "MANGA"))
        assertEquals(setOf(C.TRENDING, C.POPULAR, C.RATING), ids(C.MANGABAKA, "NOVEL"))
        assertTrue(ids(C.MANGABAKA, "VIDEO").isEmpty())
        assertTrue(C.section(C.MANGABAKA, "MANGA", C.TRENDING)!!.canLeadHero)
        assertFalse(C.section(C.MANGABAKA, "MANGA", C.POPULAR)!!.canLeadHero)
        assertEquals(setOf(C.WEEKLY, C.POPULAR), ids(C.COMICK, "MANGA"))
        assertTrue(ids(C.COMICK, "VIDEO").isEmpty())
        assertTrue(ids(C.COMICK, "NOVEL").isEmpty())
        assertTrue(C.section(C.COMICK, "MANGA", C.WEEKLY)!!.canLeadHero)
        assertTrue(C.sections(C.COMICK, "MANGA").none { it.paged })
        assertTrue(ids(C.SIMKL, "VIDEO").containsAll(setOf(C.CALENDAR_TV, C.TRENDING_MOVIES, C.CALENDAR_MOVIES,
            C.CATALOG_MOVIES, C.PREMIERES, C.AIRING_TV, C.BEST)))
        val malStatus = C.section(C.MAL, "MANGA", C.STATUS)
        assertNotNull(malStatus)
        assertTrue(malStatus!!.note!!.contains("人气榜当前页"))
        assertTrue(C.section(C.MANGAUPDATES, "NOVEL", C.RELEASES)!!.title.contains("小说"))
        assertTrue(C.section(C.KITSU, "VIDEO", C.TRENDING)!!.note!!.contains("未说明"))
        assertEquals(
            setOf(
                C.TRENDING, C.TRENDING_MOVIES, C.TRENDING_TV, C.AIRING, C.NOW_PLAYING, C.UPCOMING,
                C.POPULAR, C.RATING, C.AIRING_ANIME, C.ANIME_TV, C.ANIME_MOVIES, C.ANIME_RATING, C.GENRE,
            ),
            ids(C.TMDB, "VIDEO"),
        )
        assertTrue(C.sections(C.TMDB, "MANGA").isEmpty())
        assertTrue(C.sections(C.TMDB, "NOVEL").isEmpty())
        assertTrue(C.section(C.TMDB, "VIDEO", C.TRENDING)!!.canLeadHero)
        assertEquals(setOf(C.NOW_PLAYING, C.WEEKLY, C.TRENDING, C.GLOBAL_TV, C.RATING, C.GENRE), ids(C.DOUBAN, "VIDEO"))
        assertEquals(setOf(C.NEW_RELEASES, C.TRENDING, C.LIGHT_NOVELS, C.POPULAR, C.RATING, C.GENRE), ids(C.DOUBAN, "NOVEL"))
        assertEquals(setOf(C.NEW_RELEASES, C.POPULAR, C.RATING, C.GENRE), ids(C.DOUBAN, "MANGA"))
        assertTrue(C.section(C.DOUBAN, "VIDEO", C.NOW_PLAYING)!!.canLeadHero)
        assertTrue(C.section(C.DOUBAN, "MANGA", C.NEW_RELEASES)!!.canLeadHero)
        assertTrue(C.section(C.DOUBAN, "NOVEL", C.NEW_RELEASES)!!.canLeadHero)
    }
}
