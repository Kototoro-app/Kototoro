package org.skepsun.kototoro.search.ui.suggestion

import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.search.ui.suggestion.model.SearchSuggestionItem

data class SearchSuggestionState(
    val query: String = "",
    val items: List<SearchSuggestionItem> = emptyList(),
    val isLoading: Boolean = false,
    val isRemoteLoading: Boolean = false,
    val remoteError: Throwable? = null,
    /** Active search overlay target (`Library`, `Metadata`, or `Extensions`). */
    val overlayScope: SearchOverlayScope = SearchOverlayScope.Extensions,
    /** The library page these suggestions were narrowed to, `null` outside a library scope. */
    val libraryScope: LibrarySearchScope? = (overlayScope as? SearchOverlayScope.Library)?.scope,
)
