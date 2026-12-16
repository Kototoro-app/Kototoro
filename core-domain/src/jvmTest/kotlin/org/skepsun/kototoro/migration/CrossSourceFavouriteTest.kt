package org.skepsun.kototoro.migration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.migration.data.FavouriteTitle
import org.skepsun.kototoro.migration.domain.CrossSourceFavourite

class CrossSourceFavouriteTest {
    private val saved = FavouriteTitle(1, "A", "MANGA", "Frieren", "Sousou no Frieren\n葬送的芙莉莲")
    private val candidate = FavouriteTitle(2, "B", "MANGA", "フリーレン", "葬送的芙莉莲")

    private fun find(vararg selected: FavouriteTitle) = CrossSourceFavourite.find(
        selected.toList(), listOf(saved), { title, alt -> (alt + title).map { it.lowercase() }.toSet() },
        { it.removePrefix("HENTAI_") },
    )

    @Test fun prefersInstalledTitleAndKeepsReadableRestoredNames() {
        assertEquals("MangaDex", CrossSourceFavourite.sourceTitle("MIHON_42", "MangaDex", "Old name"))
        assertEquals("Anime site", CrossSourceFavourite.sourceTitle("ANIYOMI_-123", " ", "Anime site"))
        assertEquals("Team X", CrossSourceFavourite.sourceTitle("MIHON_42", "MIHON_42", "Team X"))
        assertEquals("MANGADEX", CrossSourceFavourite.sourceTitle("MANGADEX", null, null))
    }

    @Test fun missingApkSourcesNeverExposeInternalKeys() {
        assertEquals("Mihon", CrossSourceFavourite.sourceTitle("MIHON_42", null, "MIHON_42"))
        assertEquals("Aniyomi", CrossSourceFavourite.sourceTitle("ANIYOMI_-123", null, null))
        assertEquals("IReader", CrossSourceFavourite.sourceTitle("IREADER_pkg", "IREADER_pkg (broken)", null))
        assertEquals("Tsundoku", CrossSourceFavourite.sourceTitle("TSUNDOKU_pkg", null, " "))
        assertEquals("Cloudstream", CrossSourceFavourite.sourceTitle("CLOUDSTREAM_site", null, null))
    }

    @Test fun matchesBothAlternateTitlesAndExactNormalizedTitles() {
        assertEquals(saved, find(candidate))
        assertEquals(saved, find(candidate.copy(title = "FRIEREN", altTitles = null)))
    }

    @Test fun excludesSelfSameSourceOtherFamilyAndNearTitles() {
        assertNull(find(candidate.copy(id = 1)))
        assertNull(find(candidate.copy(source = "A")))
        assertNull(find(candidate.copy(contentType = "NOVEL")))
        assertNull(find(candidate.copy(contentType = null)))
        assertNull(find(candidate.copy(title = "Frieren 2", altTitles = null)))
    }

    @Test fun batchChecksOnlyUnsavedEntriesAndRetainsSourceAssociation() {
        val unrelated = candidate.copy(title = "Other", altTitles = null)
        assertNull(find(saved, unrelated, candidate.copy(id = 3, source = "A")))
        assertEquals(saved, find(saved, unrelated, candidate.copy(id = 3)))
    }
}
