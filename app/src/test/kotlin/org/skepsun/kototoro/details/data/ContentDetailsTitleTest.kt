package org.skepsun.kototoro.details.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.parsers.model.Content

class ContentDetailsTitleTest {
    private val source = ContentDetails(
        Content(
            id = 1L,
            title = "Attack on Titan",
            altTitles = emptySet(),
            url = "/1",
            publicUrl = "https://example.org/1",
            rating = 0f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = TestContentSource,
        ),
    )

    @Test
    fun sameDisplayTitleDoesNotShareSearchTermsAcrossMetadataSources() {
        val first = source.copy(trackerCanonicalTitle = "Shingeki no Kyojin")
        val second = source.copy(trackerCanonicalTitle = "進撃の巨人")
        assertEquals("Shingeki no Kyojin", first.searchTitle)
        assertEquals("進撃の巨人", second.searchTitle)
        assertEquals("Attack on Titan", source.searchTitle)
    }

    @Test
    fun explicitTitleStillWinsEvenWhenItEqualsTheTranslation() {
        val details = source.copy(
            trackerCanonicalTitle = "Shingeki no Kyojin",
            override = ContentOverride(null, "Attack on Titan", null),
        )
        assertEquals("Attack on Titan", details.searchTitle)
    }
}
