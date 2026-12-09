package org.skepsun.kototoro.search.ui.compose

import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.SearchKind

data class SearchNavigationRequest(
    val query: String,
    val kind: SearchKind,
    val sourceTypes: Set<SourceType>,
    val contentKinds: Set<SearchContentKind>,
    val advancedQuery: AdvancedSearchParams?,
    val pinnedOnly: Boolean,
    val hideEmpty: Boolean,
    val requestId: Long,
    /**
     * When true (e.g. tapping a Home recent search chip), the overlay reuses the user's existing
     * saved Extensions search defaults instead of overwriting them with the request's fields.
     */
    val useSavedDefaults: Boolean = false,
)
