package org.skepsun.kototoro.ios

import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds
import kotlin.test.*

class IosTrackingDiscoveryTest {
    @Test
    fun sectionsProjectTheSharedCatalogWithLocalizedTextAndOptions() {
        val sections = IosTrackingDiscovery.sections(5, "NOVEL")
        assertEquals(listOf("new_releases", "recent_heat", "rating", "tag"), sections.map { it.id })
        val tag = sections.last()
        assertEquals("GENRE", tag.parameter)
        assertEquals("CATALOG", tag.timeliness)
        assertFalse(tag.loadsByDefault)
        assertTrue(tag.options.isNotEmpty())
        assertTrue(sections.first { it.id == "rating" }.isAllTime)
        assertNotNull(sections.first { it.id == "rating" }.note)
        assertTrue(IosTrackingDiscovery.sections(7, "MANGA").isEmpty())
        assertEquals("movies", IosTrackingDiscovery.section(7, "VIDEO", "calendar_movies")?.simklType)
    }

    @Test
    fun homeSectionsKeepTwoTimelyRailsAndOnlyStatedPeriodsLead() {
        val anilist = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(2, "MANGA"), preferSeries = false)
        assertEquals(listOf("trending", "recent_start"), anilist.map { it.id })
        assertEquals("trending", IosBrowseHome.heroSection(anilist)?.id)
        val simkl = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(7, "VIDEO"), preferSeries = true)
        assertEquals(listOf("calendar_tv", "trending_tv"), simkl.map { it.id })
        val kitsu = IosBrowseHome.homeSections(IosTrackingDiscovery.sections(4, "VIDEO"), preferSeries = false)
        assertNull(IosBrowseHome.heroSection(kitsu))
        assertEquals(2, IosBrowseHome.homeSectionLimit)
    }

    @Test
    fun railsBelowTheLeadMoveUpPastItsSection() {
        val bangumiNovel = IosTrackingDiscovery.sections(5, "NOVEL")
        val novelLead = IosBrowseHome.heroSection(bangumiNovel, preferSeries = false)
        assertEquals("new_releases", novelLead?.id)
        assertEquals(listOf("recent_heat", "rating"),
            IosBrowseHome.homeSections(bangumiNovel, preferSeries = false, excluding = novelLead?.id).map { it.id })
        val anilistNovel = IosTrackingDiscovery.sections(2, "NOVEL")
        assertEquals(listOf("recent_start", "popular"),
            IosBrowseHome.homeSections(anilistNovel, preferSeries = false, excluding = "trending").map { it.id })
        val bangumiVideo = IosTrackingDiscovery.sections(5, "VIDEO")
        assertEquals("calendar", IosBrowseHome.heroSection(bangumiVideo, preferSeries = false)?.id)
        assertEquals(listOf("recent_heat", "rating"),
            IosBrowseHome.homeSections(bangumiVideo, preferSeries = false, excluding = "calendar").map { it.id })
        // Without works in the lead the rails keep their section.
        assertEquals(listOf("calendar", "recent_heat"),
            IosBrowseHome.homeSections(bangumiVideo, preferSeries = false, excluding = null).map { it.id })
        assertEquals("calendar_tv", IosBrowseHome.heroSection(IosTrackingDiscovery.sections(7, "VIDEO"), true)?.id)
        assertEquals(8, IosBrowseHome.heroLimit)
    }

    @Test
    fun queriesAndSeasonsConvertForTheNetworkLayer() {
        val query = IosTrackingQuery("season", 2, "2026-12-05", 0, 0, 0, "2027-winter", " ", null, null).toQuery()
        assertEquals(TrackingSectionIds.SEASON, query.sectionId)
        assertEquals(2027, query.season?.year)
        assertNull(query.genre)
        assertNull(query.day)
        val calendar = IosTrackingQuery("calendar", 1, null, 100, 200, 3, null, null, null, null).toQuery()
        assertEquals(100L, calendar.day?.start)
        assertFailsWith<IllegalArgumentException> {
            IosTrackingQuery("season", 1, null, 0, 0, 0, "2026-monsoon", null, null, null).toQuery()
        }
        assertEquals("2026-fall", IosTrackingDiscovery.season("2026-12-05"))
        assertEquals("2027-winter", IosTrackingDiscovery.nextSeason("2026-fall"))
        assertEquals("2026-summer", IosTrackingDiscovery.previousSeason("2026-fall"))
        assertEquals(2026, IosTrackingDiscovery.seasonYear("2026-fall"))
        assertEquals("FALL", IosTrackingDiscovery.seasonName("2026-fall"))
        assertEquals("2026 秋季", IosTrackingDiscovery.seasonTitle("2026-fall"))
    }
}
