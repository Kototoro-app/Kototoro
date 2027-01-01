package org.skepsun.kototoro.search.ui.suggestion

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.SearchSuggestionType
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.ui.widgets.ChipModel
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.favourites.domain.GlobalFavoritesState
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.util.mapToSet
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.search.domain.ContentSearchRepository
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.search.domain.matchLibrarySuggestions
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.suggestions.domain.SuggestionRepository
import org.skepsun.kototoro.suggestions.domain.isAllowedSuggestion
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.search.domain.effectiveContentKinds
import org.skepsun.kototoro.search.domain.effectiveSourceTypes
import org.skepsun.kototoro.search.domain.forSearchEdition
import org.skepsun.kototoro.search.domain.searchContentKinds
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.matches
import org.skepsun.kototoro.search.domain.sourceTypesFromTags
import org.skepsun.kototoro.search.ui.suggestion.model.SearchSuggestionItem
import org.skepsun.kototoro.search.ui.suggestion.model.TrackingEntity
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.PreferredTrackingSiteProvider
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.displayScoreText
import org.skepsun.kototoro.tracking.discovery.domain.displaySecondaryTitle
import org.skepsun.kototoro.tracking.discovery.domain.displaySupportingText
import org.skepsun.kototoro.tracking.discovery.domain.displayTitle
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import org.skepsun.kototoro.space.ui.scopedToSpace
import org.skepsun.kototoro.space.ui.toPrimaryContentType
import org.skepsun.kototoro.tracker.domain.feed.FeedDeriver
import org.skepsun.kototoro.tracker.domain.feed.FeedSnapshotStore
import org.skepsun.kototoro.tracker.domain.feed.toSearchSuggestionContent
import org.skepsun.kototoro.tracker.domain.feed.withoutDismissedEntries
import javax.inject.Inject

private const val DEBOUNCE_TIMEOUT = 300L
private const val REMOTE_SUGGESTIONS_TIMEOUT = 10_000L
private const val MAX_MANGA_ITEMS = 12
private const val MAX_QUERY_ITEMS = 16
private const val MAX_HINTS_ITEMS = 3
private const val MAX_AUTHORS_ITEMS = 2
private const val MAX_TAGS_ITEMS = 12
private const val MAX_SOURCES_ITEMS = 6
private const val MAX_SOURCES_TIPS_ITEMS = 6
private const val MAX_TRACKING_WORK_ITEMS = 8
private const val MAX_TRACKING_ENTITY_ITEMS = 6
private const val MAX_LIBRARY_ITEMS = 24
private const val MAX_LIBRARY_PREVIEW_ITEMS = 12
private const val FALLBACK_PAGE_SIZE = 24
private const val FALLBACK_MAX_HISTORY_PAGES = 3

/** How long a loaded page stays valid for suggestions; the page itself always filters live data. */
private const val LIBRARY_SNAPSHOT_TTL_MILLIS = 60_000L

@HiltViewModel
class SearchSuggestionViewModel @Inject constructor(
    private val repository: ContentSearchRepository,
    private val settings: AppSettings,
    private val sourcesRepository: ContentSourcesRepository,
    private val sourcePresetsRepository: SourcePresetsRepository,
    private val sourceTypeIdentifier: SourceTypeIdentifier,
    private val globalFavoritesState: GlobalFavoritesState,
    private val trackingSiteDiscoveryService: TrackingSiteDiscoveryService,
    private val preferredTrackingSiteProvider: PreferredTrackingSiteProvider,
    private val historyRepository: HistoryRepository,
    private val favouritesRepository: FavouritesRepository,
    private val localMangaRepository: LocalMangaRepository,
    private val suggestionRepository: SuggestionRepository,
    private val feedSnapshotStore: FeedSnapshotStore,
    private val spaceBrowseScope: SpaceBrowseScope,
) : BaseViewModel() {

    private val query = MutableStateFlow("")

    /** Active overlay scope (`Library`, `Metadata`, or `Extensions`). */
    private val overlayScope = MutableStateFlow<SearchOverlayScope>(SearchOverlayScope.Extensions)
    private val remoteMetadataSuggestionsEnabled = MutableStateFlow(true)
    private val invalidationTrigger = MutableStateFlow(0)
    private val sourceTypes = MutableStateFlow(
        effectiveSourceTypes(sourceTypesFromTags(globalFavoritesState.selectedSourceTags.value)),
    )
    private val contentKinds = MutableStateFlow(searchContentKinds)

    private val currentBrowseTab = if (EditionProfile.uiPolicy.mangaOnly) {
        MutableStateFlow(BrowseGroupTab.Content)
    } else {
        globalFavoritesState.selectedGroupTab.scopedToSpace(
            spaceBrowseScope = spaceBrowseScope,
            coroutineScope = viewModelScope + Dispatchers.Default,
        )
    }

    val availableMetadataServices: StateFlow<List<ScrobblerService>> = currentBrowseTab
        .map { tab ->
            TrackingDiscoveryScopeResolver.resolveSearchableServices(
                tab = tab,
                capabilitiesOf = trackingSiteDiscoveryService::getCapabilities,
            )
        }
        .stateIn(
            scope = viewModelScope + Dispatchers.Default,
            started = SharingStarted.Eagerly,
            initialValue = TrackingDiscoveryScopeResolver.resolveSearchableServices(
                tab = currentBrowseTab.value,
                capabilitiesOf = trackingSiteDiscoveryService::getCapabilities,
            ),
        )

    val activeMetadataService: StateFlow<ScrobblerService> = combine(
        preferredTrackingSiteProvider.preferredSite,
        currentBrowseTab,
    ) { preferred, tab ->
        val available = TrackingDiscoveryScopeResolver.resolveAvailableServices(
            preferred = preferred,
            tab = tab,
            capabilitiesOf = trackingSiteDiscoveryService::getCapabilities,
        )
        TrackingDiscoveryScopeResolver.resolveActiveService(
            preferred = preferred,
            availableServices = available,
            selected = null,
            query = "",
            tab = tab,
            capabilitiesOf = trackingSiteDiscoveryService::getCapabilities,
        )
    }.stateIn(
        scope = viewModelScope + Dispatchers.Default,
        started = SharingStarted.Eagerly,
        initialValue = preferredTrackingSiteProvider.getPreferredSite().forSearchEdition(),
    )

    val activeSpaceContentType: StateFlow<ContentType?> = currentBrowseTab
        .map { it.toPrimaryContentType() }
        .stateIn(
            scope = viewModelScope + Dispatchers.Default,
            started = SharingStarted.Eagerly,
            initialValue = currentBrowseTab.value.toPrimaryContentType(),
        )

    private val activeSourcePreset: Flow<SourcePreset?> = settings.observeAsFlow(
        AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID,
    ) {
        activeSourcePresetId
    }.mapLatest { presetId ->
        if (presetId > 0L) {
            sourcePresetsRepository.getById(presetId)
        } else {
            null
        }
    }

    private val enabledSourcesSnapshot: Flow<EnabledSourcesSnapshot> = combine(
        sourcesRepository.observeEnabledSources(),
        activeSourcePreset,
    ) { infos, preset ->
        infos.toEnabledSourcesSnapshot().filterByPreset(preset)
    }
        .distinctUntilChanged()

    val isIncognitoModeEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_INCOGNITO_MODE,
        valueProducer = { isIncognitoModeEnabled },
    )

    private val feedVisibilityState: Flow<FeedVisibilityState> = combine(
        combine(
            currentBrowseTab,
            globalFavoritesState.selectedSourceTags,
            activeSourcePreset,
        ) { tab, tags, preset -> Triple(tab, tags, preset?.sources) },
        combine(
            settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled },
            settings.observeAsFlow(AppSettings.KEY_FEED_EXCLUDE_NSFW) { isFeedExcludeNsfw },
            settings.observeAsFlow(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist },
            settings.observeAsFlow(AppSettings.KEY_DISMISSED_FEED_ENTRIES) { dismissedFeedEntries },
        ) { disableNsfw, feedExcludeNsfw, tagBlacklist, dismissed ->
            FeedSettingsSnapshot(
                excludedNsfw = disableNsfw || feedExcludeNsfw,
                tagBlacklist = tagBlacklist,
                dismissedEntries = dismissed,
            )
        },
    ) { (tab, tags, presetSources), feedSettings ->
        FeedVisibilityState(
            groupTab = tab,
            sourceTags = tags,
            presetSourceNames = presetSources,
            excludedNsfw = feedSettings.excludedNsfw,
            tagBlacklist = feedSettings.tagBlacklist,
            dismissedEntries = feedSettings.dismissedEntries,
        )
    }.distinctUntilChanged()

    private val suggestionParams = combine(
        combine(
            query,
            enabledSourcesSnapshot,
            settings.observeAsFlow(AppSettings.KEY_SEARCH_SUGGESTION_TYPES) { searchSuggestionTypes },
            currentBrowseTab,
        ) { searchQuery, enabledSources, types, browseTab ->
            SuggestionParamsPartial(
                searchQuery = searchQuery,
                enabledSources = enabledSources,
                types = types,
                browseTab = browseTab,
            )
        },
        sourceTypes,
        contentKinds,
    ) { partial, activeSourceTypes, activeContentKinds ->
        SuggestionParams(
            searchQuery = partial.searchQuery,
            enabledSources = partial.enabledSources,
            types = partial.types,
            metadataContentType = TrackingDiscoveryScopeResolver.resolveContentTypeForSearch(
                spaceTab = partial.browseTab,
                selectedContentKinds = activeContentKinds,
            ),
            activeSourceTypes = activeSourceTypes,
            activeContentKinds = activeContentKinds,
        )
    }

    val suggestionState: Flow<SearchSuggestionState> = combine(
        suggestionParams,
        invalidationTrigger,
        overlayScope,
        remoteMetadataSuggestionsEnabled,
    ) { params, _, scope, remoteMetadataEnabled ->
        Triple(params, scope, remoteMetadataEnabled)
    }.flatMapLatest { (params, scope, remoteMetadataEnabled) ->
        when (scope) {
            is SearchOverlayScope.Library ->
                if (scope.scope == LibrarySearchScope.FEED) {
                    feedVisibilityState.flatMapLatest { visibility ->
                        librarySuggestions(params.searchQuery, scope.scope, params.types, visibility)
                    }
                } else {
                    librarySuggestions(params.searchQuery, scope.scope, params.types, feedVisibility = null)
                }

            is SearchOverlayScope.Metadata -> flow {
                emit(
                    SearchSuggestionState(
                        query = params.searchQuery,
                        isLoading = true,
                        overlayScope = scope,
                    ),
                )
                if (params.searchQuery.isNotEmpty()) delay(DEBOUNCE_TIMEOUT)
                emitAll(
                    progressiveSearchSuggestions(
                        local = {
                            if (SearchSuggestionType.QUERIES_RECENT in params.types) {
                                getRecentQueries(params.searchQuery)
                            } else {
                                emptyList()
                            }
                        },
                        remote = if (params.searchQuery.isEmpty() || !remoteMetadataEnabled) null else {
                            {
                                getTrackingEntities(
                                    searchQuery = params.searchQuery,
                                    service = scope.service.forSearchEdition(),
                                    contentType = params.metadataContentType,
                                )
                            }
                        },
                    ).map { it.copy(query = params.searchQuery, overlayScope = scope, libraryScope = null) },
                )
            }

            SearchOverlayScope.Extensions -> {
                val filteredSources = params.enabledSources.filterByTypes(
                    sourceTypes = params.activeSourceTypes,
                    contentKinds = params.activeContentKinds,
                    identifier = sourceTypeIdentifier,
                )
                val sourceScope = SourceScope(
                    presetNames = params.enabledSources.presetNames,
                    sourceTypes = params.activeSourceTypes,
                    contentKinds = params.activeContentKinds,
                    identifier = sourceTypeIdentifier,
                )
                flow {
                    emit(
                        SearchSuggestionState(
                            query = params.searchQuery,
                            isLoading = true,
                            overlayScope = SearchOverlayScope.Extensions,
                        ),
                    )
                    if (params.searchQuery.isNotEmpty()) delay(DEBOUNCE_TIMEOUT)
                    val items = buildLocalSuggestions(
                        searchQuery = params.searchQuery,
                        enabledSources = filteredSources,
                        sourceScope = sourceScope,
                        types = params.types,
                    )
                    emit(
                        SearchSuggestionState(
                            query = params.searchQuery,
                            items = items,
                            overlayScope = SearchOverlayScope.Extensions,
                        ),
                    )
                }
            }
        }
    }.distinctUntilChanged()
        .withErrorHandling()
        .flowOn(Dispatchers.Default)

    val suggestion: Flow<List<SearchSuggestionItem>> = suggestionState
        .filter { !it.isLoading }
        .map { it.items }
        .distinctUntilChanged()

    fun onQueryChanged(newQuery: String) {
        query.value = newQuery.trim()
    }

    fun retrySuggestions() {
        synchronized(this) { librarySnapshot = null }
        invalidationTrigger.value++
    }

    fun setSourceTypes(types: Set<SourceType>) {
        val resolved = effectiveSourceTypes(types)
        if (sourceTypes.value != resolved) {
            sourceTypes.value = resolved
        }
    }

    fun getSourceTypes(): Set<SourceType> = sourceTypes.value

    fun setContentKinds(kinds: Set<SearchContentKind>) {
        val resolved = effectiveContentKinds(kinds)
        if (contentKinds.value != resolved) {
            contentKinds.value = resolved
        }
    }

    fun getContentKinds(): Set<SearchContentKind> = contentKinds.value

    fun setOverlayScope(scope: SearchOverlayScope) {
        if (overlayScope.value != scope) {
            overlayScope.value = scope
        }
        if (scope is SearchOverlayScope.Library && scope.scope.matchesInMemory && scope.scope != LibrarySearchScope.FEED) {
            libraryContents(scope.scope, feedVisibility = null)
        }
    }

    /**
     * When the unified overlay delegates live & paginated metadata search to
     * [org.skepsun.kototoro.search.ui.multi.MetadataSearchViewModel], disabling remote metadata
     * fetches here avoids duplicate API calls while keeping local Recent Queries instant.
     */
    fun setRemoteMetadataSuggestionsEnabled(enabled: Boolean) {
        if (remoteMetadataSuggestionsEnabled.value != enabled) {
            remoteMetadataSuggestionsEnabled.value = enabled
        }
    }

    fun setLibraryScope(scope: LibrarySearchScope?) {
        setOverlayScope(scope?.let(SearchOverlayScope::Library) ?: SearchOverlayScope.Extensions)
    }

    /**
     * One loaded page, so each keystroke filters it in memory instead of reading the whole history
     * again. Reading thousands of history rows with their tags took seconds on a large library.
     */
    private data class FeedSettingsSnapshot(
        val excludedNsfw: Boolean,
        val tagBlacklist: Set<String>,
        val dismissedEntries: Set<String>,
    )

    private data class FeedVisibilityState(
        val groupTab: BrowseGroupTab,
        val sourceTags: Set<SourceTag>,
        val presetSourceNames: Set<String>?,
        val excludedNsfw: Boolean,
        val tagBlacklist: Set<String>,
        val dismissedEntries: Set<String>,
    )

    private class LibrarySnapshot(
        val scope: LibrarySearchScope,
        val visibilityKey: FeedVisibilityState?,
        val loadedAtMillis: Long,
        val contents: Deferred<List<Content>>,
    )

    private var librarySnapshot: LibrarySnapshot? = null

    private fun libraryContents(
        scope: LibrarySearchScope,
        feedVisibility: FeedVisibilityState?,
    ): Deferred<List<Content>> = synchronized(this) {
        val now = System.currentTimeMillis()
        val current = librarySnapshot
        if (current != null &&
            current.scope == scope &&
            current.visibilityKey == feedVisibility &&
            !current.contents.isCancelled &&
            now - current.loadedAtMillis < LIBRARY_SNAPSHOT_TTL_MILLIS
        ) {
            return@synchronized current.contents
        }
        // Failed loads count as cancelled, so the next keystroke tries again.
        val contents = viewModelScope.async(Dispatchers.Default) { loadLibrary(scope, feedVisibility) }
        librarySnapshot = LibrarySnapshot(scope, feedVisibility, now, contents)
        contents
    }

    private suspend fun loadLibrary(
        scope: LibrarySearchScope,
        feedVisibility: FeedVisibilityState?,
    ): List<Content> = when (scope) {
        LibrarySearchScope.HISTORY -> historyRepository.getAllForLibrarySearch()
        LibrarySearchScope.FAVOURITES -> favouritesRepository.getAllContent()
        LibrarySearchScope.FEED -> {
            val visibility = feedVisibility ?: FeedVisibilityState(
                groupTab = currentBrowseTab.value,
                sourceTags = globalFavoritesState.selectedSourceTags.value,
                presetSourceNames = activeSourcePreset.first()?.sources,
                excludedNsfw = settings.isNsfwContentDisabled || settings.isFeedExcludeNsfw,
                tagBlacklist = settings.globalTagBlacklist,
                dismissedEntries = settings.dismissedFeedEntries,
            )
            val snapshot = feedSnapshotStore.observe().first()
                .withoutDismissedEntries(visibility.dismissedEntries)
            FeedDeriver.derive(
                FeedDeriver.Input(
                    snapshot = snapshot,
                    excludedNsfw = visibility.excludedNsfw,
                    tagBlacklist = GlobalTagBlacklist(visibility.tagBlacklist),
                    groupTab = visibility.groupTab,
                    sourceTags = visibility.sourceTags,
                    presetSourceNames = visibility.presetSourceNames,
                ),
            ).visibleRows.map { it.toSearchSuggestionContent() }
        }
        LibrarySearchScope.SUGGESTIONS,
        LibrarySearchScope.LOCAL,
        LibrarySearchScope.UPDATES,
        LibrarySearchScope.BOOKMARKS -> emptyList()
    }

    /** The adult and tag blacklist rules of the page being searched, so suggestions never show what it hides. */
    private fun List<Content>.visibleIn(scope: LibrarySearchScope): List<Content> {
        // Feed rows are already filtered by FeedDeriver.
        if (scope == LibrarySearchScope.FEED) return this
        val excludeNsfw = settings.isNsfwContentDisabled || when (scope) {
            LibrarySearchScope.HISTORY -> settings.isHistoryExcludeNsfw
            LibrarySearchScope.FAVOURITES -> settings.isFavouritesExcludeNsfw
            LibrarySearchScope.SUGGESTIONS -> settings.isSuggestionsExcludeNsfw
            else -> false
        }
        val blacklist = GlobalTagBlacklist(settings.globalTagBlacklist)
        return filterNot { (excludeNsfw && it.isNsfw()) || it in blacklist }
    }

    /** Pages whose suggestions are matched against a loaded list (the others query their own source). */
    private val LibrarySearchScope.matchesInMemory: Boolean
        get() = this == LibrarySearchScope.HISTORY ||
            this == LibrarySearchScope.FAVOURITES ||
            this == LibrarySearchScope.FEED

    fun saveQuery(query: String) {
        if (!settings.isIncognitoModeEnabled) {
            repository.saveSearchQuery(query)
            invalidationTrigger.value++
        }
    }

    fun clearSearchHistory() {
        launchJob(Dispatchers.Default) {
            repository.clearSearchHistory()
            invalidationTrigger.value++
        }
    }

    fun onSourceToggle(source: ContentSource, isEnabled: Boolean) {
        launchJob(Dispatchers.Default) {
            sourcesRepository.setSourcesEnabled(setOf(source), isEnabled)
        }
    }

    fun deleteQuery(query: String) {
        launchJob(Dispatchers.Default) {
            repository.deleteSearchQuery(query)
            invalidationTrigger.value++
        }
    }

    private suspend fun buildLocalSuggestions(
        searchQuery: String,
        enabledSources: EnabledSourcesSnapshot,
        sourceScope: SourceScope,
        types: Set<SearchSuggestionType>,
    ): List<SearchSuggestionItem> = coroutineScope {
        listOfNotNull(
            if (SearchSuggestionType.GENRES in types) {
                async { getTags(searchQuery) }
            } else {
                null
            },
            if (SearchSuggestionType.MANGA in types) {
                async { getContent(searchQuery) }
            } else {
                null
            },
            if (SearchSuggestionType.SOURCES in types) {
                async { getSources(searchQuery, enabledSources) }
            } else {
                null
            },
            if (SearchSuggestionType.QUERIES_RECENT in types) {
                async { getRecentQueries(searchQuery) }
            } else {
                null
            },
            if (SearchSuggestionType.QUERIES_SUGGEST in types) {
                async { getQueryHints(searchQuery) }
            } else {
                null
            },
            if (SearchSuggestionType.RECENT_SOURCES in types) {
                async { getRecentSources(searchQuery, enabledSources, sourceScope) }
            } else {
                null
            },
            if (SearchSuggestionType.AUTHORS in types) {
                async {
                    getAuthors(searchQuery)
                }
            } else {
                null
            },
        ).flatMap { it.await() }
    }

    private suspend fun getTrackingEntities(
        searchQuery: String,
        service: ScrobblerService,
        contentType: ContentType?,
    ): List<SearchSuggestionItem> {
        val trimmedQuery = searchQuery.trim()
        if (trimmedQuery.isEmpty()) {
            return emptyList()
        }
        return runCatchingCancellable {
            coroutineScope {
                val worksDeferred = async {
                    trackingRequest {
                        trackingSiteDiscoveryService.search(
                            TrackingSiteCatalog(
                                service = service,
                                query = trimmedQuery,
                                contentType = contentType,
                            ),
                        ).asSequence()
                            .take(MAX_TRACKING_WORK_ITEMS)
                            .map { item ->
                                TrackingEntity(
                                    service = item.service,
                                    entityType = EntityType.WORK,
                                    remoteId = item.remoteId,
                                    name = item.displayTitle(),
                                    altName = item.displaySecondaryTitle(),
                                    coverUrl = item.coverUrl,
                                    url = item.url,
                                    subtitle = item.displaySupportingText(),
                                    scoreText = item.displayScoreText(),
                                )
                            }
                            .toList()
                    }
                }
                val personsDeferred = async {
                    trackingRequest {
                        trackingSiteDiscoveryService.searchEntities(
                            service = service,
                            entityType = EntityType.PERSON,
                            query = trimmedQuery,
                        ).take(MAX_TRACKING_ENTITY_ITEMS / 2)
                    }
                }
                val charactersDeferred = async {
                    trackingRequest {
                        trackingSiteDiscoveryService.searchEntities(
                            service = service,
                            entityType = EntityType.CHARACTER,
                            query = trimmedQuery,
                        ).take(MAX_TRACKING_ENTITY_ITEMS / 2)
                    }
                }
                val works = worksDeferred.await()
                val persons = personsDeferred.await()
                val characters = charactersDeferred.await()
                val entities = (persons.getOrDefault(emptyList()) + characters.getOrDefault(emptyList()))
                    .asSequence()
                    .distinctBy { "${it.entityType.name}:${it.remoteId}" }
                    .take(MAX_TRACKING_ENTITY_ITEMS)
                    .map { item ->
                        TrackingEntity(
                            service = item.service,
                            entityType = item.entityType,
                            remoteId = item.remoteId,
                            name = item.name,
                            altName = item.altName,
                            coverUrl = item.coverUrl,
                            url = item.url,
                        )
                    }
                    .toList()
                val items = works.getOrDefault(emptyList()) + entities
                if (items.isEmpty()) {
                    listOfNotNull(works.exceptionOrNull(), persons.exceptionOrNull(), characters.exceptionOrNull())
                        .firstOrNull()?.let { throw it }
                    emptyList()
                } else {
                    listOf(SearchSuggestionItem.TrackingEntityList(service, items))
                }
            }
        }.getOrElse { e ->
            e.printStackTraceDebug()
            throw e
        }
    }

    private suspend fun <T> trackingRequest(block: suspend () -> List<T>): Result<List<T>> =
        runCatchingCancellable {
            withTimeoutOrNull(REMOTE_SUGGESTIONS_TIMEOUT) { block() } ?: throw SocketTimeoutException()
        }

    private fun librarySuggestions(
        searchQuery: String,
        scope: LibrarySearchScope,
        types: Set<SearchSuggestionType>,
        feedVisibility: FeedVisibilityState?,
    ): Flow<SearchSuggestionState> = flow {
        val overlay = SearchOverlayScope.Library(scope)
        emit(SearchSuggestionState(query = searchQuery, isLoading = true, overlayScope = overlay, libraryScope = scope))
        if (searchQuery.isNotEmpty()) delay(DEBOUNCE_TIMEOUT)
        if (scope == LibrarySearchScope.SUGGESTIONS && searchQuery.isNotEmpty()) {
            val recent = if (SearchSuggestionType.QUERIES_RECENT in types) getRecentQueries(searchQuery) else emptyList()
            emitAll(suggestionRepository.observeAll().map { recommendations ->
                val matches = recommendations.visibleIn(scope).matchLibrarySuggestions(searchQuery, MAX_LIBRARY_ITEMS)
                    .map { SearchSuggestionItem.LibraryMatch(scope, it) }
                SearchSuggestionState(query = searchQuery, items = matches + recent, overlayScope = overlay, libraryScope = scope)
            })
            return@flow
        }
        val items = coroutineScope {
            val matches = async { getLibraryMatches(searchQuery, scope, feedVisibility) }
            val recent = async {
                if (SearchSuggestionType.QUERIES_RECENT in types) getRecentQueries(searchQuery) else emptyList()
            }
            matches.await() + recent.await()
        }
        emit(SearchSuggestionState(query = searchQuery, items = items, overlayScope = overlay, libraryScope = scope))
    }

    private suspend fun getLibraryMatches(
        searchQuery: String,
        scope: LibrarySearchScope,
        feedVisibility: FeedVisibilityState?,
    ): List<SearchSuggestionItem> = runCatchingCancellable {
        if (searchQuery.isEmpty()) {
            val previewItems = when (scope) {
                LibrarySearchScope.HISTORY,
                LibrarySearchScope.FAVOURITES,
                LibrarySearchScope.FEED -> libraryContents(scope, feedVisibility).await()
                    .visibleIn(scope)
                    .distinctBy { it.id }
                    .take(MAX_LIBRARY_PREVIEW_ITEMS)

                LibrarySearchScope.LOCAL -> localMangaRepository.getAll(filter = ContentListFilter())
                    .visibleIn(scope)
                    .distinctBy { it.id }
                    .take(MAX_LIBRARY_PREVIEW_ITEMS)

                LibrarySearchScope.SUGGESTIONS -> suggestionRepository.observeAll().first()
                    .visibleIn(scope)
                    .distinctBy { it.id }
                    .take(MAX_LIBRARY_PREVIEW_ITEMS)

                LibrarySearchScope.UPDATES,
                LibrarySearchScope.BOOKMARKS -> emptyList()
            }
            return@runCatchingCancellable if (previewItems.isEmpty()) {
                emptyList()
            } else {
                listOf(SearchSuggestionItem.LibraryPreview(scope, previewItems))
            }
        }
        when (scope) {
            LibrarySearchScope.HISTORY,
            LibrarySearchScope.FAVOURITES,
            LibrarySearchScope.FEED -> libraryContents(scope, feedVisibility).await()
                .visibleIn(scope)
                .matchLibrarySuggestions(searchQuery, MAX_LIBRARY_ITEMS)
            // The local page filters through the repository's own query, so preview the same way.
            LibrarySearchScope.LOCAL -> localMangaRepository.getAll(filter = ContentListFilter(query = searchQuery))
                .visibleIn(scope)
                .take(MAX_LIBRARY_ITEMS)
            LibrarySearchScope.SUGGESTIONS,
            LibrarySearchScope.UPDATES,
            LibrarySearchScope.BOOKMARKS -> emptyList()
        }.map { SearchSuggestionItem.LibraryMatch(scope, it) }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun getAuthors(searchQuery: String): List<SearchSuggestionItem> = runCatchingCancellable {
        repository.getAuthorsSuggestion(searchQuery, MAX_AUTHORS_ITEMS)
            .map { SearchSuggestionItem.Author(it) }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun getQueryHints(searchQuery: String): List<SearchSuggestionItem> = runCatchingCancellable {
        repository.getQueryHintSuggestion(searchQuery, MAX_HINTS_ITEMS)
            .map { SearchSuggestionItem.Hint(it) }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun getRecentQueries(searchQuery: String): List<SearchSuggestionItem> = runCatchingCancellable {
        repository.getQuerySuggestion(searchQuery, MAX_QUERY_ITEMS)
            .map { SearchSuggestionItem.RecentQuery(it) }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun getTags(searchQuery: String): List<SearchSuggestionItem> = runCatchingCancellable {
        val tags = repository.getTagsSuggestion(searchQuery, MAX_TAGS_ITEMS, null)
        if (tags.isEmpty()) {
            emptyList()
        } else {
            listOf(SearchSuggestionItem.Tags(mapTags(tags)))
        }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun getContent(searchQuery: String): List<SearchSuggestionItem> = runCatchingCancellable {
        val kinds = contentKinds.value
        val rawEntities = repository.getContentSuggestion(searchQuery, MAX_MANGA_ITEMS, null)
            .filter { item -> kinds.any { kind -> kind.matches(item.representative) } }
        val entities = if (rawEntities.isEmpty() && searchQuery.isEmpty()) {
            collectBoundedVisibleLibraryFallback(kinds)
        } else {
            rawEntities
        }
        if (entities.isEmpty()) {
            emptyList()
        } else {
            listOf(SearchSuggestionItem.LocalEntityList(entities))
        }
    }.getOrElse { e ->
        e.printStackTraceDebug()
        listOf(SearchSuggestionItem.Text(0, e))
    }

    private suspend fun collectBoundedVisibleLibraryFallback(
        kinds: Set<SearchContentKind>,
    ): List<org.skepsun.kototoro.search.domain.LocalEntitySuggestion> {
        val excludeNsfw = settings.isNsfwContentDisabled || settings.isSuggestionsExcludeNsfw
        val globalBlacklist = GlobalTagBlacklist(settings.globalTagBlacklist)
        val excludedSources = settings.suggestionsExcludedSources
        val seenIds = HashSet<Long>(MAX_MANGA_ITEMS * 2)
        val collected = ArrayList<org.skepsun.kototoro.search.domain.LocalEntitySuggestion>(MAX_MANGA_ITEMS)

        fun accept(content: Content): Boolean {
            if (!seenIds.add(content.id)) return false
            if (kinds.none { kind -> kind.matches(content) }) return false
            if (!content.isAllowedSuggestion(excludedSources, excludeNsfw)) return false
            if (content in globalBlacklist) return false
            collected.add(
                org.skepsun.kototoro.search.domain.LocalEntitySuggestion(
                    entityId = null,
                    representative = content,
                ),
            )
            return collected.size >= MAX_MANGA_ITEMS
        }

        for (page in 0 until FALLBACK_MAX_HISTORY_PAGES) {
            val batch = runCatchingCancellable {
                historyRepository.getList(page * FALLBACK_PAGE_SIZE, FALLBACK_PAGE_SIZE)
            }.getOrDefault(emptyList())
            if (batch.isEmpty()) break
            for (content in batch) {
                if (accept(content)) return collected
            }
            if (batch.size < FALLBACK_PAGE_SIZE) break
        }

        if (collected.size < MAX_MANGA_ITEMS) {
            val favBatch = runCatchingCancellable {
                favouritesRepository.getLastContent(FALLBACK_PAGE_SIZE)
            }.getOrDefault(emptyList())
            for (content in favBatch) {
                if (accept(content)) return collected
            }
        }
        return collected
    }

    private fun getSources(searchQuery: String, enabledSources: EnabledSourcesSnapshot): List<SearchSuggestionItem> =
        runCatchingCancellable {
            repository.getSourcesSuggestion(searchQuery, MAX_SOURCES_ITEMS, enabledSources.sources)
                .map { SearchSuggestionItem.Source(it, it.name in enabledSources.names) }
        }.getOrElse { e ->
            e.printStackTraceDebug()
            listOf(SearchSuggestionItem.Text(0, e))
        }

    private suspend fun getRecentSources(
        searchQuery: String,
        enabledSources: EnabledSourcesSnapshot,
        sourceScope: SourceScope,
    ): List<SearchSuggestionItem> = if (searchQuery.isEmpty()) {
        runCatchingCancellable {
            // Disabled sources stay listed so the quick toggle can turn them back on.
            val top = repository.getSourcesSuggestion(MAX_SOURCES_TIPS_ITEMS)
                .filter { sourceScope.contains(it) }
            val merged = LinkedHashMap<String, ContentSource>(MAX_SOURCES_TIPS_ITEMS)
            top.forEach { merged.putIfAbsent(it.name, it) }
            if (merged.size < MAX_SOURCES_TIPS_ITEMS) {
                enabledSources.sources.forEach { source ->
                    if (merged.size < MAX_SOURCES_TIPS_ITEMS && sourceScope.contains(source)) {
                        merged.putIfAbsent(source.name, source)
                    }
                }
            }
            merged.values.map { SearchSuggestionItem.SourceTip(it, it.name in enabledSources.names) }
        }.getOrElse { e ->
            e.printStackTraceDebug()
            listOf(SearchSuggestionItem.Text(0, e))
        }
    } else {
        emptyList()
    }

    private fun mapTags(tags: List<ContentTag>): List<ChipModel> = tags.map { tag ->
        ChipModel(
            title = tag.title,
            data = tag,
        )
    }
}

private data class EnabledSourcesSnapshot(
    val sources: List<ContentSource>,
    val names: Set<String>,
    val presetNames: Set<String>? = null,
)

private class SourceScope(
    private val presetNames: Set<String>?,
    private val sourceTypes: Set<SourceType>,
    private val contentKinds: Set<SearchContentKind>,
    private val identifier: SourceTypeIdentifier,
) {

    fun contains(source: ContentSource): Boolean =
        (presetNames == null || source.name in presetNames) &&
            identifier.getSourceType(source.name) in sourceTypes &&
            contentKinds.any { kind -> kind.matches(source) }
}

private data class SuggestionParams(
    val searchQuery: String,
    val enabledSources: EnabledSourcesSnapshot,
    val types: Set<SearchSuggestionType>,
    val metadataContentType: ContentType?,
    val activeSourceTypes: Set<SourceType>,
    val activeContentKinds: Set<SearchContentKind>,
)

private data class SuggestionParamsPartial(
    val searchQuery: String,
    val enabledSources: EnabledSourcesSnapshot,
    val types: Set<SearchSuggestionType>,
    val browseTab: org.skepsun.kototoro.explore.ui.model.BrowseGroupTab,
)

private fun EnabledSourcesSnapshot.filterByTypes(
    sourceTypes: Set<SourceType>,
    contentKinds: Set<SearchContentKind>,
    identifier: SourceTypeIdentifier,
): EnabledSourcesSnapshot {
    val filtered = sources.filter { source ->
        identifier.getSourceType(source.name) in sourceTypes &&
            contentKinds.any { kind -> kind.matches(source) }
    }
    return EnabledSourcesSnapshot(
        sources = filtered,
        names = filtered.mapToSet { it.name },
        presetNames = presetNames,
    )
}

private fun EnabledSourcesSnapshot.filterByPreset(
    preset: SourcePreset?,
): EnabledSourcesSnapshot {
    if (preset == null) {
        return this
    }
    val filtered = sources.filter { source -> source.name in preset.sources }
    return EnabledSourcesSnapshot(
        sources = filtered,
        names = filtered.mapToSet { it.name },
        presetNames = preset.sources,
    )
}

private fun List<ContentSourceInfo>.toEnabledSourcesSnapshot(): EnabledSourcesSnapshot {
    val sources = this.map { it.mangaSource }
    return EnabledSourcesSnapshot(
        sources = sources,
        names = sources.mapToSet { it.name },
    )
}
