package org.skepsun.kototoro.search.domain

import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.ui.edition.UiEditionPolicy
import org.skepsun.kototoro.core.edition.PureContentPolicy
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

internal fun ScrobblerService.forSearchEdition(
    edition: UiEditionPolicy = EditionProfile.uiPolicy,
): ScrobblerService =
    if (edition.mangaOnly && !PureContentPolicy.isSupportedScrobbler(id)) ScrobblerService.BANGUMI else this

/**
 * The active target inside the main search overlay. Each scope strictly determines both what
 * live suggestions appear while typing and where pressing the keyboard Search button submits.
 */
sealed interface SearchOverlayScope {
    data class Library(val scope: LibrarySearchScope) : SearchOverlayScope
    data class Metadata(val service: ScrobblerService) : SearchOverlayScope
    data object Extensions : SearchOverlayScope
}

/**
 * Resolves the initial scope when opening the search overlay from any main tab:
 * - Library tabs (Favourites, History, Feed, etc.) default to filtering that tab unless the user
 *   explicitly switched out for the session and has no active page filter.
 * - Explore defaults to the active metadata source (e.g. AniList) when tracking recommendations
 *   are enabled, falling back to Extensions otherwise.
 * - Home defaults to Extensions.
 */
fun resolveInitialSearchOverlayScope(
    libraryScope: LibrarySearchScope?,
    prefersLibraryScope: Boolean,
    isExploreRoute: Boolean,
    trackingRecommendationsEnabled: Boolean,
    activeMetadataService: ScrobblerService?,
): SearchOverlayScope = when {
    libraryScope != null && prefersLibraryScope -> SearchOverlayScope.Library(libraryScope)
    isExploreRoute && trackingRecommendationsEnabled && activeMetadataService != null ->
        SearchOverlayScope.Metadata(activeMetadataService.forSearchEdition())
    else -> SearchOverlayScope.Extensions
}
