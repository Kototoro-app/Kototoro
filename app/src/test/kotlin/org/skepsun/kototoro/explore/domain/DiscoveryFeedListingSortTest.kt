package org.skepsun.kototoro.explore.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.SortOrder

class DiscoveryFeedListingSortTest {

    private val supported = setOf(SortOrder.POPULARITY, SortOrder.UPDATED)

    @Test
    fun coldPreviewRestoresLatestFromSourceSettings() {
        assertEquals(
            SortOrder.UPDATED,
            resolveDiscoveryListingSort(null, SortOrder.UPDATED, supported, SortOrder.POPULARITY),
        )
    }

    @Test
    fun explicitRowOrderWinsOverSourceSettings() {
        assertEquals(
            SortOrder.POPULARITY,
            resolveDiscoveryListingSort(SortOrder.POPULARITY, SortOrder.UPDATED, supported, SortOrder.POPULARITY),
        )
    }

    @Test
    fun unavailableSortsFallBackToCurrentSourceCapabilities() {
        assertEquals(
            SortOrder.UPDATED,
            resolveDiscoveryListingSort(SortOrder.RELEVANCE, SortOrder.UPDATED, supported, SortOrder.POPULARITY),
        )
        assertEquals(
            SortOrder.POPULARITY,
            resolveDiscoveryListingSort(
                SortOrder.UPDATED,
                SortOrder.RELEVANCE,
                setOf(SortOrder.POPULARITY),
                SortOrder.POPULARITY,
            ),
        )
    }
}
