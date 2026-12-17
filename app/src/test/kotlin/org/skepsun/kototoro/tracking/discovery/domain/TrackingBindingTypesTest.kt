package org.skepsun.kototoro.tracking.discovery.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

class TrackingBindingTypesTest {
    @Test
    fun mixedSelectionsCountOnlyEligibleWorksWithoutTreatingAnimationAsAllFilms() {
        val counts = eligibleBindingCounts(listOf(
            ContentTypeFamily.NOVEL, ContentTypeFamily.MANGA, ContentTypeFamily.VIDEO, ContentTypeFamily.OTHER,
        ))
        assertEquals(2, counts[ScrobblerService.MANGABAKA])
        assertEquals(1, counts[ScrobblerService.TMDB])
        assertEquals(3, counts[ScrobblerService.MAL])
        assertEquals(3, counts[ScrobblerService.ANILIST])
        assertTrue(eligibleBindingCounts(emptyList()).isEmpty())
        assertTrue(eligibleBindingCounts(listOf(ContentTypeFamily.OTHER)).isEmpty())
    }

    @Test
    fun detailAndBatchUseTheSameFamilyForVariants() {
        assertTrue(ScrobblerService.MANGABAKA.supportsBinding(ContentType.MANHUA))
        assertTrue(ScrobblerService.MANGAUPDATES.supportsBinding(ContentType.HENTAI_NOVEL))
        assertFalse(ScrobblerService.SIMKL.supportsBinding(ContentType.NOVEL))
        assertTrue(ScrobblerService.TMDB.supportsBinding(ContentType.HENTAI_VIDEO))
        assertFalse(ScrobblerService.MANGAUPDATES.supportsBinding(ContentType.VIDEO))
        assertFalse(ScrobblerService.TMDB in eligibleBindingCounts(listOf(ContentTypeFamily.NOVEL)))
        assertFalse(ScrobblerService.MANGABAKA in eligibleBindingCounts(listOf(ContentTypeFamily.VIDEO)))
    }

    @Test
    fun mangaEndpointDoesNotOverrideNovelFormatAndMissingSubtypesRemainSelectable() {
        val entry = TrackingSiteItem(ScrobblerService.MAL, 1, "Book", url = "/manga/1", mediaType = "light_novel")
        assertTrue(entry.matchesBindingType(ContentType.NOVEL))
        assertFalse(entry.matchesBindingType(ContentType.MANGA))
        assertFalse(entry.copy(mediaType = "manga").matchesBindingType(ContentType.NOVEL))
        assertTrue(entry.copy(mediaType = null).matchesBindingType(ContentType.NOVEL))
        assertTrue(entry.copy(mediaType = "book").matchesBindingType(ContentType.MANGA))
        assertFalse(entry.copy(service = ScrobblerService.TMDB, mediaType = null).matchesBindingType(ContentType.NOVEL))
    }
}
