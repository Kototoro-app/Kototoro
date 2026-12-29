package org.skepsun.kototoro.search.ui.multi

import android.util.Log
import androidx.collection.LongSet
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.favourites.domain.GlobalFavoritesState
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.search.domain.ALL_SEARCH_CONTENT_KINDS
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.SearchFilters
import org.skepsun.kototoro.search.domain.SearchV2Helper
import org.skepsun.kototoro.search.domain.searchSourcesInParallel
import org.skepsun.kototoro.search.domain.matches
import org.skepsun.kototoro.search.domain.searchContentKindsFromNames
import org.skepsun.kototoro.search.domain.sourceTypesFromNames
import org.skepsun.kototoro.search.domain.sourceTypesFromTags
import org.skepsun.kototoro.sourcescore.SourceProbeGate
import org.skepsun.kototoro.sourcescore.SourceProbeSubject
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import java.util.Locale

private const val MAX_PARALLELISM = 4
private const val TAG = "SearchViewModel"

@HiltViewModel(assistedFactory = SearchViewModel.Factory::class)
class SearchViewModel @AssistedInject constructor(
    @Assisted("query") query: String,
    @Assisted("kind") kind: SearchKind,
    @Assisted("advancedTitle") advancedTitle: String,
    @Assisted("advancedTags") advancedTags: String,
    @Assisted("advancedAuthor") advancedAuthor: String,
    @Assisted("pinnedOnly") initialPinnedOnly: Boolean,
    @Assisted("hideEmpty") initialHideEmpty: Boolean,
    @Assisted("sourceTypeNames") sourceTypeNames: Collection<String>?,
    @Assisted("contentKindNames") contentKindNames: Collection<String>?,
    private val mangaListMapper: ContentListMapper,
    private val searchHelperFactory: SearchV2Helper.Factory,
    private val sourcesRepository: ContentSourcesRepository,
    private val sourceTypeIdentifier: SourceTypeIdentifier,
    private val appSettings: AppSettings,
    private val sourcePresetsRepository: SourcePresetsRepository,
    private val globalFavoritesState: GlobalFavoritesState,
    private val historyRepository: HistoryRepository,
    private val favouritesRepository: FavouritesRepository,
    private val probeTracker: SourceProbeTracker,
) : BaseViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("query") query: String,
            @Assisted("kind") kind: SearchKind,
            @Assisted("advancedTitle") advancedTitle: String,
            @Assisted("advancedTags") advancedTags: String,
            @Assisted("advancedAuthor") advancedAuthor: String,
            @Assisted("pinnedOnly") pinnedOnly: Boolean,
            @Assisted("hideEmpty") hideEmpty: Boolean,
            @Assisted("sourceTypeNames") sourceTypeNames: Collection<String>?,
            @Assisted("contentKindNames") contentKindNames: Collection<String>?,
        ): SearchViewModel
    }

    @Volatile
    private var currentQuery: String = query

    @Volatile
    private var currentKind: SearchKind = kind

    @Volatile
    private var currentAdvancedQuery: AdvancedSearchParams? = if (kind == SearchKind.ADVANCED) {
        AdvancedSearchParams(
            query = query,
            title = advancedTitle,
            tags = advancedTags,
            author = advancedAuthor,
        )
    } else null

    val query: String get() = currentQuery
    val kind: SearchKind get() = currentKind
    val advancedQuery: AdvancedSearchParams? get() = currentAdvancedQuery

    // Tier 2: the search scope is persisted separately from the global browsing preset, so applying filters here
    // never reassigns AppSettings.activeSourcePresetId (which Explore, Home, the top bar and Space switching own).
    private val storedSearchScope: SearchFilters? = appSettings.searchScopePrefs.loadOrNull()

    private val _filters = MutableStateFlow(
        SearchFilters(
            sourceTypes = sourceTypesFromNames(sourceTypeNames)
                ?: storedSearchScope?.sourceTypes
                ?: sourceTypesFromTags(globalFavoritesState.selectedSourceTags.value),
            contentKinds = searchContentKindsFromNames(contentKindNames)
                ?: storedSearchScope?.contentKinds
                ?: ALL_SEARCH_CONTENT_KINDS,
            allTvBoxRepositories = storedSearchScope?.allTvBoxRepositories == true,
            pinnedOnly = initialPinnedOnly || (storedSearchScope?.pinnedOnly == true),
            hideEmpty = initialHideEmpty || (storedSearchScope?.hideEmpty == true),
            languagePresetId = storedSearchScope?.languagePresetId ?: SearchFilters.PRESET_FOLLOW_GLOBAL,
        ).normalized(),
    )
    val filters = _filters.asStateFlow()
    val languagePresets: StateFlow<List<SourcePreset>> = sourcePresetsRepository.observeAll()
        .stateIn(viewModelScope + Dispatchers.IO, SharingStarted.Eagerly, emptyList())
    val activeLanguagePresetId: StateFlow<Long> = appSettings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.IO,
        key = AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID,
        valueProducer = { appSettings.activeSourcePresetId },
    )
    val globalTagBlacklist: StateFlow<Set<String>> = appSettings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.IO,
        key = AppSettings.KEY_GLOBAL_TAG_BLACKLIST,
        valueProducer = { appSettings.globalTagBlacklist },
    )
    private val _searchState = MutableStateFlow(
        SearchResultsState(hasSearched = currentQuery.isNotBlank() || currentAdvancedQuery != null),
    )
    val searchState = _searchState.asStateFlow()

    private var searchJob: Job? = null
    @Volatile
    private var searchGeneration = 0L

    val list: StateFlow<List<ListModel>> = combine(
        searchState,
        filters,
    ) { state, filters ->
        state.asListModels(filters.hideEmpty)
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        if (currentQuery.isNotBlank() || currentAdvancedQuery != null) listOf(LoadingState) else emptyList(),
    )

    init {
        runCatching { sourcesRepository.onPageOpened() }
        if (currentQuery.isNotBlank() || currentAdvancedQuery != null) {
            doSearch()
        }
    }

    /**
     * Runs a new extension search in-place on this ViewModel session (used by the unified frosted
     * search overlay so submitting a query never navigates away to a separate page).
     */
    fun submitSearch(
        query: String,
        kind: SearchKind = SearchKind.SIMPLE,
        advancedQuery: AdvancedSearchParams? = null,
        filters: SearchFilters = _filters.value,
        persistScope: Boolean = true,
    ) {
        val trimmed = query.trim()
        val hasAdvanced = advancedQuery != null && (
            !advancedQuery.title.isNullOrBlank() ||
                !advancedQuery.tags.isNullOrBlank() ||
                !advancedQuery.author.isNullOrBlank()
            )
        if (trimmed.isEmpty() && !hasAdvanced) return
        val normalizedFilters = filters.normalized()
        currentQuery = trimmed
        currentKind = if (hasAdvanced) SearchKind.ADVANCED else kind
        currentAdvancedQuery = if (hasAdvanced) advancedQuery else null
        _filters.value = normalizedFilters
        if (persistScope) {
            appSettings.searchScopePrefs.save(normalizedFilters)
        }
        doSearch()
    }

    /**
     * Atomically applies updated [filters] and optional [advancedQuery] in a single operation so
     * changing both scope and advanced fields triggers at most one search generation.
     */
    fun applyFiltersAndAdvanced(
        filters: SearchFilters,
        query: String,
        advancedQuery: AdvancedSearchParams?,
    ) {
        val trimmed = query.trim()
        val normalized = filters.normalized()
        val hasAdvanced = advancedQuery != null && (
            !advancedQuery.title.isNullOrBlank() ||
                !advancedQuery.tags.isNullOrBlank() ||
                !advancedQuery.author.isNullOrBlank()
            )
        val normalizedAdvanced = if (hasAdvanced) advancedQuery else null
        val previousFilters = _filters.value
        val scopeChanged = !previousFilters.hasSameSearchScope(normalized)
        val queryChanged = currentQuery != trimmed || currentAdvancedQuery != normalizedAdvanced

        _filters.value = normalized
        appSettings.searchScopePrefs.save(normalized)

        if (trimmed.isEmpty() && normalizedAdvanced == null) {
            // Removing the last advanced criterion with blank text returns to idle suggestions.
            if (currentQuery.isNotEmpty() || currentAdvancedQuery != null) {
                cancelAndReset()
            }
            return
        }
        val preservedKind = if (currentKind == SearchKind.ADVANCED) SearchKind.SIMPLE else currentKind
        val nextKind = if (normalizedAdvanced != null) SearchKind.ADVANCED else preservedKind
        val kindChanged = currentKind != nextKind
        currentQuery = trimmed
        currentKind = nextKind
        currentAdvancedQuery = normalizedAdvanced
        if (scopeChanged || queryChanged || kindChanged) {
            doSearch()
        }
    }

    /** Cancels any in-flight source requests and returns this ViewModel to its idle state. */
    fun cancelAndReset() {
        searchJob?.cancel()
        searchJob = null
        searchGeneration++
        currentQuery = ""
        currentKind = SearchKind.SIMPLE
        currentAdvancedQuery = null
        _searchState.value = SearchResultsState(hasSearched = false)
    }

    fun getItems(ids: LongSet): Set<Content> {
        val snapshot = searchState.value.sections
        val result = LinkedHashSet<Content>(ids.size)
        snapshot.forEach { x ->
            for (item in x.list) {
                if (item.id in ids) {
                    result.add(item.manga)
                }
            }
        }
        return result
    }

    fun getItems(ids: Set<Long>): Set<Content> {
        val snapshot = searchState.value.sections
        val result = LinkedHashSet<Content>(ids.size)
        snapshot.forEach { x ->
            for (item in x.list) {
                if (item.id in ids) {
                    result.add(item.manga)
                }
            }
        }
        return result
    }

    fun retry() {
        doSearch()
    }

    private val _favouriteMatches = MutableStateFlow<List<org.skepsun.kototoro.favourites.domain.FavouriteSearchMatch>?>(null)
    val favouriteMatches = _favouriteMatches.asStateFlow()

    fun showFavouriteCategories(ids: List<Long>) {
        launchJob(Dispatchers.IO) {
            _favouriteMatches.value = favouritesRepository.findSearchCategories(ids)
        }
    }

    fun dismissFavouriteCategories() {
        _favouriteMatches.value = null
    }

    fun applyFilters(filters: SearchFilters) {
        val normalized = filters.normalized()
        val previous = _filters.value
        val scopeChanged = !previous.hasSameSearchScope(normalized)
        _filters.value = normalized
        // Persist to the search scope only: the global browsing preset stays untouched.
        appSettings.searchScopePrefs.save(normalized)
        if (scopeChanged && (currentQuery.isNotBlank() || currentAdvancedQuery != null)) doSearch()
    }

    fun continueSearch() {
        if (searchState.value.isSearching || !searchState.value.canSearchDisabledSources) return
        val filters = currentFilters()
        val generation = ++searchGeneration
        val prevJob = searchJob
        _searchState.update { it.copy(isSearching = true, canSearchDisabledSources = false) }
        searchJob = launchLoadingJob(Dispatchers.Default) {
            try {
                prevJob?.join()
                val sources = resolveSources(filters, includeDisabled = true)
                updateSearchState(generation) { it.copy(totalSources = it.totalSources + sources.size) }
                searchSources(sources, generation)
            } finally {
                updateSearchState(generation) { it.finished() }
            }
        }
    }

    private fun doSearch() {
        val filters = currentFilters()
        val generation = ++searchGeneration
        val prevJob = searchJob
        prevJob?.cancel()
        _searchState.update {
            it.copy(
                isSearching = true,
                isRefreshing = true,
                hasSearched = true,
                completedSources = 0,
                totalSources = 0,
                canSearchDisabledSources = !filters.pinnedOnly,
                retryingSectionKeys = emptySet(),
                retryTotal = 0,
            )
        }
        searchJob = launchLoadingJob(Dispatchers.Default) {
            try {
                prevJob?.join()
                appendResult(searchHistory(filters), generation)
                appendResult(searchFavorites(filters), generation)
                appendResult(searchLocal(filters), generation)
                val sources = resolveSources(filters, includeDisabled = false)
                updateSearchState(generation) { it.copy(totalSources = sources.size) }
                searchSources(sources, generation)
            } finally {
                updateSearchState(generation) { it.finished() }
            }
        }
    }

    fun retrySource(section: SearchResultsListModel) {
        retrySections(listOf(section))
    }

    fun retryFailedSources() {
        retrySections(searchState.value.sections.filter { it.error != null })
    }

    private fun retrySections(sections: List<SearchResultsListModel>) {
        if (searchState.value.isSearching || sections.isEmpty()) return
        val filters = currentFilters()
        val generation = ++searchGeneration
        val prevJob = searchJob
        _searchState.update {
            it.copy(
                isSearching = true,
                retryTotal = sections.size,
                retryingSectionKeys = sections.mapTo(mutableSetOf()) { section -> section.sectionKey },
            )
        }
        searchJob = launchLoadingJob(Dispatchers.Default) {
            try {
                prevJob?.join()
                val semaphore = Semaphore(MAX_PARALLELISM)
                sections.map { section ->
                    launch {
                        semaphore.withPermit {
                            val result = when {
                                section.titleResId == R.string.history -> searchHistory(filters)
                                section.titleResId == R.string.favourites -> searchFavorites(filters)
                                section.source == LocalMangaSource -> searchLocal(filters)
                                else -> searchSource(section.source)
                            }
                            updateSearchState(generation) {
                                it.withResult(result, section).copy(
                                    retryingSectionKeys = it.retryingSectionKeys - section.sectionKey,
                                )
                            }
                        }
                    }
                }.joinAll()
            } finally {
                updateSearchState(generation) { it.finished() }
            }
        }
    }

    private suspend fun searchSources(sources: List<ContentSource>, generation: Long) =
        searchSourcesInParallel(
            sources = sources,
            search = { source -> searchSource(source) },
            onResult = { _, result ->
                appendResult(result, generation)
                updateSearchState(generation) { it.copy(completedSources = it.completedSources + 1) }
            },
        )

    /**
     * The filters to search with. A pinned search preset (an explicit "All" or a concrete preset) wins over the global
     * browsing preset; [SearchFilters.PRESET_FOLLOW_GLOBAL] resolves to it on every call.
     */
    private fun currentFilters(): SearchFilters = filters.value.copy(
        languagePresetId = filters.value.resolveLanguagePresetId(appSettings.activeSourcePresetId),
    ).normalized()

    private suspend fun resolveSources(filters: SearchFilters, includeDisabled: Boolean): List<ContentSource> {
        val sources = when {
            includeDisabled && filters.pinnedOnly -> emptyList()
            includeDisabled -> sourcesRepository.getDisabledSources().sortedByDescending { it.priority() }
            filters.pinnedOnly && filters.searchesAllTvBoxRepositories -> sourcesRepository.getPinnedEnabledSourcesAcrossTvBoxRepositories()
            filters.pinnedOnly -> sourcesRepository.getPinnedSources().toList()
            filters.searchesAllTvBoxRepositories -> sourcesRepository.getEnabledSourcesAcrossTvBoxRepositories()
            else -> sourcesRepository.getEnabledSources()
        }
        val preset = if (filters.languagePresetId > 0L) {
            sourcePresetsRepository.getById(filters.languagePresetId)
        } else {
            null
        }
        val filtered = filterSourcesByType(sources, filters).filter { preset == null || it.name in preset.sources }
        return sourcesRepository.sortSearchSources(filtered)
    }

    private inline fun updateSearchState(generation: Long, transform: (SearchResultsState) -> SearchResultsState) {
        _searchState.update { if (generation == searchGeneration) transform(it) else it }
    }

    // impl

    private suspend fun searchSource(source: ContentSource): SearchResultsListModel? = runCatchingCancellable {
        val origin = if (SourceProbeGate.canMarkUserRequest(appSettings, source.isNsfw())) ProbeOrigin.User else null
        searchHelperFactory.create(source).invoke(query, kind, advancedQuery) { repository, load ->
            probeTracker.measure(
                subject = repository as? SourceProbeSubject,
                op = SourceOp.SEARCH,
                origin = origin,
                // No match is a good answer to a search.
                success = { SourceProbeOutcome.OK },
                block = load,
            )
        }
    }.fold(
        onSuccess = { result ->
            if (result == null || result.manga.isEmpty()) {
                null
            } else {
                val list = mangaListMapper.toListModelList(
                    manga = result.manga,
                    mode = ListMode.GRID,
                )
                Log.d(
                    TAG,
                    "searchSource result source=${source.name} rawCount=${result.manga.size} mappedCount=${list.size} rawCovers=${
                        result.manga.joinToString(limit = 5) { "${it.title}=>${it.coverUrl ?: "<null>"}" }
                    } mappedCovers=${
                        list.joinToString(limit = 5) { "${it.title}=>${it.coverUrl ?: "<null>"}" }
                    }",
                )
                SearchResultsListModel(
                    titleResId = 0,
                    source = source,
                    list = list,
                    error = null,
                    listFilter = result.listFilter,
                    sortOrder = result.sortOrder,
                )
            }
        },
        onFailure = { error ->
            error.printStackTraceDebug()
            SearchResultsListModel(0, source, null, null, emptyList(), error)
        },
    )

    private suspend fun searchHistory(filters: SearchFilters): SearchResultsListModel? = runCatchingCancellable {
        historyRepository.search(query, kind, Int.MAX_VALUE, advancedQuery)
    }.fold(
        onSuccess = { result ->
            val filtered = filterContentBySourceType(result, filters)
            if (filtered.isNotEmpty()) {
                SearchResultsListModel(
                    titleResId = R.string.history,
                    source = UnknownContentSource,
                    list = mangaListMapper.toListModelList(manga = filtered, mode = ListMode.GRID),
                    error = null,
                    listFilter = null,
                    sortOrder = null,
                )
            } else {
                null
            }
        },
        onFailure = { error ->
            SearchResultsListModel(
                titleResId = R.string.history,
                source = UnknownContentSource,
                list = emptyList(),
                error = error,
                listFilter = null,
                sortOrder = null,
            )
        },
    )

    private suspend fun searchFavorites(filters: SearchFilters): SearchResultsListModel? = runCatchingCancellable {
        favouritesRepository.search(query, kind, Int.MAX_VALUE, advancedQuery)
    }.fold(
        onSuccess = { result ->
            val filtered = filterContentBySourceType(result, filters)
            if (filtered.isNotEmpty()) {
                SearchResultsListModel(
                    titleResId = R.string.favourites,
                    source = UnknownContentSource,
                    list = mangaListMapper.toListModelList(
                        manga = filtered,
                        mode = ListMode.GRID,
                        flags = ContentListMapper.NO_FAVORITE,
                    ),
                    error = null,
                    listFilter = null,
                    sortOrder = null,
                )
            } else {
                null
            }
        },
        onFailure = { error ->
            SearchResultsListModel(
                titleResId = R.string.favourites,
                source = UnknownContentSource,
                list = emptyList(),
                error = error,
                listFilter = null,
                sortOrder = null,
            )
        },
    )

    private suspend fun searchLocal(filters: SearchFilters): SearchResultsListModel? = runCatchingCancellable {
        if (isSourceTypeAllowed(LocalMangaSource, filters)) {
            searchHelperFactory.create(LocalMangaSource).invoke(query, kind, advancedQuery)
        } else {
            null
        }
    }.fold(
        onSuccess = { result ->
            if (!result?.manga.isNullOrEmpty()) {
                SearchResultsListModel(
                    titleResId = 0,
                    source = LocalMangaSource,
                    list = mangaListMapper.toListModelList(
                        manga = result.manga,
                        mode = ListMode.GRID,
                        flags = ContentListMapper.NO_SAVED,
                    ),
                    error = null,
                    listFilter = result.listFilter,
                    sortOrder = result.sortOrder,
                )
            } else {
                null
            }
        },
        onFailure = { error ->
            SearchResultsListModel(
                titleResId = 0,
                source = LocalMangaSource,
                list = emptyList(),
                error = error,
                listFilter = null,
                sortOrder = null,
            )
        },
    )

    private fun appendResult(item: SearchResultsListModel?, generation: Long) {
        updateSearchState(generation) { it.withResult(item) }
    }

    private fun filterSourcesByType(sources: Collection<ContentSource>, filters: SearchFilters): List<ContentSource> {
        return sources.filter { isSourceTypeAllowed(it, filters) }
    }

    private fun filterContentBySourceType(manga: List<Content>, filters: SearchFilters): List<Content> {
        return manga.filter { item ->
            sourceTypeIdentifier.getSourceType(item.source.name) in filters.sourceTypes &&
                filters.contentKinds.any { it.matches(item) }
        }
    }

    private fun isSourceTypeAllowed(source: ContentSource, filters: SearchFilters): Boolean {
        return sourceTypeIdentifier.getSourceType(source.name) in filters.sourceTypes &&
            filters.contentKinds.any { it.matches(source) }
    }

    private fun ContentSource.priority(): Int {
        var res = 0
        if (this.getLocale() == Locale.getDefault()) res += 2
        return res
    }

}
