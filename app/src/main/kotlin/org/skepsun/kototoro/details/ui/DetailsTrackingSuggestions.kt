package org.skepsun.kototoro.details.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult

internal fun suggestionServices(
    preferred: ScrobblerService,
    type: ContentType,
    searchable: List<ScrobblerService>,
): List<ScrobblerService> {
    val tab = when (type) {
        ContentType.VIDEO, ContentType.HENTAI_VIDEO -> BrowseGroupTab.Video
        ContentType.NOVEL, ContentType.HENTAI_NOVEL -> BrowseGroupTab.Novel
        ContentType.OTHER -> return emptyList()
        else -> BrowseGroupTab.Content
    }
    // Same preference and bounded fan-out as the iOS source details page.
    return (listOf(preferred, ScrobblerService.BANGUMI, ScrobblerService.ANILIST,
        ScrobblerService.TMDB, ScrobblerService.MANGAUPDATES, ScrobblerService.MAL,
        ScrobblerService.KITSU) + searchable).distinct()
        .filter { it in searchable && TrackingDiscoveryScopeResolver.supportsSearchTab(it, tab) }
        .take(3)
}

enum class SuggestionDismissal { MATCH, SOURCE, ALL }

internal data class DetailsSuggestionResults(
    val best: TrackingSiteMatchResult? = null,
    val sections: List<MetadataSearchSectionUiState> = emptyList(),
)

internal fun TrackingSiteMatchResult.asCatalogItem() = catalogItem
    ?: org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem(service, remoteId, title, url = url)

internal fun allowDetailsSuggestions(
    enabled: Boolean,
    excluded: Set<String>,
    sourceKey: String,
    sourceType: ContentType,
    allowImageCollections: Boolean,
    included: Set<String> = emptySet(),
): Boolean = enabled && sourceKey !in excluded && (sourceKey in included || allowImageCollections || when (sourceType) {
    ContentType.IMAGE_SET, ContentType.ARTIST_CG, ContentType.GAME_CG -> false
    else -> true
})

internal suspend fun searchDetailsSuggestions(
    services: List<ScrobblerService>,
    ignored: Pair<Int, Long>?,
    search: suspend (ScrobblerService) -> List<TrackingSiteMatchResult>,
): DetailsSuggestionResults = coroutineScope {
    // Await in preference order, not completion order. A timeout affects only its provider.
    val matches = services.map { site ->
        async {
            runCatchingCancellable { withTimeoutOrNull(8_000) { search(site) } }.getOrNull().orEmpty()
        }
    }.awaitAll()
    if (matches.any { results -> results.any { it.isLinked } }) return@coroutineScope DetailsSuggestionResults()
    // Keep the complete first-page results independent of the more conservative one-card ranking.
    val sections = matches.filter { it.isNotEmpty() }.map { results ->
        MetadataSearchSectionUiState(
            service = results.first().service,
            items = results.distinctBy { it.remoteId }.map { it.asCatalogItem() },
        )
    }
    val recommendation = matches.mapNotNull { results ->
        // Two providers listing the same work are not competing editions on one provider.
        val ranked = results.sortedByDescending { it.confidence }.distinctBy { it.remoteId }
        val best = ranked.firstOrNull() ?: return@mapNotNull null
        if (best.confidence < 0.90f || ignored == (best.service.id to best.remoteId)) return@mapNotNull null
        val second = ranked.getOrNull(1)
        best.takeIf { second == null || best.confidence - second.confidence >= 0.03f }
    }.maxByOrNull { it.confidence }
    return@coroutineScope DetailsSuggestionResults(recommendation, sections)
}
