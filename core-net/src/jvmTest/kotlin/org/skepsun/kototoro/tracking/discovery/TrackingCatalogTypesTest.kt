package org.skepsun.kototoro.tracking.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackingCatalogTypesTest {
    @Test
    fun allSitesExposeOnlySearchableFormats() {
        for (site in PublicTrackingSite.entries) {
            val expected = when (site) {
                PublicTrackingSite.MANGABAKA, PublicTrackingSite.MANGAUPDATES -> "MANGA NOVEL"
                PublicTrackingSite.SIMKL, PublicTrackingSite.TMDB -> "ANIME FILM_TV"
                PublicTrackingSite.DOUBAN -> "MANGA NOVEL ANIME FILM_TV"
                else -> "MANGA NOVEL ANIME"
            }
            assertEquals(expected, site.catalogTypes.joinToString(" ") { it.name }, site.title)
            assertEquals("MANGA" in expected, site.supports("MANGA"))
            assertEquals("NOVEL" in expected, site.supports("NOVEL"))
            assertEquals("ANIME" in expected, site.supports("VIDEO"))
            assertFalse(site.supports("OTHER"))
        }
    }

    @Test
    fun chartAndProgressAreNotImpliedBySearch() {
        assertTrue(PublicTrackingSite.MANGABAKA.supports("NOVEL"))
        assertFalse(PublicTrackingSite.MANGABAKA.supportsCharts)
        assertFalse(PublicTrackingSite.DOUBAN.supportsAccount)
        assertTrue(PublicTrackingSite.TMDB.supportsAccount)
        assertFalse(PublicTrackingSite.TMDB.supportsProgress)
    }
}
