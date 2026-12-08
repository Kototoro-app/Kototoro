package org.skepsun.kototoro.search.ui.multi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicLong
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem

private const val METADATA_LIVE_DEBOUNCE_MS = 300L
private const val METADATA_REQUEST_TIMEOUT_MS = 12_000L

enum class MetadataEntityFilter {
    ALL,
    WORK,
    CHARACTER,
    PERSON,
    ;

    fun toEntityTypeOrNull(): EntityType? = when (this) {
        ALL -> null
        WORK -> EntityType.WORK
        CHARACTER -> EntityType.CHARACTER
        PERSON -> EntityType.PERSON
    }
}

data class MetadataSearchUiState(
    val query: String,
    val service: ScrobblerService,
    val availableServices: List<ScrobblerService>,
    val contentType: ContentType?,
    val supportedContentTypes: List<ContentType?>,
    val entityFilter: MetadataEntityFilter = MetadataEntityFilter.ALL,
    val supportedEntityFilters: List<MetadataEntityFilter>,
    val works: List<TrackingSiteItem> = emptyList(),
    val characters: List<TrackingEntitySearchResult> = emptyList(),
    val persons: List<TrackingEntitySearchResult> = emptyList(),
    val isLoading: Boolean = false,
    val worksLoading: Boolean = false,
    val charactersLoading: Boolean = false,
    val personsLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val worksHasMore: Boolean = false,
    val charactersHasMore: Boolean = false,
    val personsHasMore: Boolean = false,
    val error: Throwable? = null,
    val worksError: Throwable? = null,
    val charactersError: Throwable? = null,
    val personsError: Throwable? = null,
    val worksAppendError: Throwable? = null,
    val charactersAppendError: Throwable? = null,
    val personsAppendError: Throwable? = null,
    val browseCategories: List<TrackingSiteCategory> = emptyList(),
    val selectedBrowseCategoryId: String? = null,
    val browseItems: List<TrackingSiteItem> = emptyList(),
    val isBrowseLoading: Boolean = false,
    val browseError: Throwable? = null,
) {
    val hasAnyResults: Boolean
        get() = works.isNotEmpty() || characters.isNotEmpty() || persons.isNotEmpty()

    val hasMore: Boolean
        get() = when (entityFilter) {
            MetadataEntityFilter.ALL -> false
            MetadataEntityFilter.WORK -> worksHasMore
            MetadataEntityFilter.CHARACTER -> charactersHasMore
            MetadataEntityFilter.PERSON -> personsHasMore
        }

    val activeEntities: List<TrackingEntitySearchResult>
        get() = when (entityFilter) {
            MetadataEntityFilter.CHARACTER -> characters
            MetadataEntityFilter.PERSON -> persons
            else -> emptyList()
        }

    val activeItemCount: Int
        get() = when (entityFilter) {
            MetadataEntityFilter.ALL -> works.size + characters.size + persons.size
            MetadataEntityFilter.WORK -> works.size
            MetadataEntityFilter.CHARACTER -> characters.size
            MetadataEntityFilter.PERSON -> persons.size
        }

    val activeEntityError: Throwable?
        get() = when (entityFilter) {
            MetadataEntityFilter.ALL -> error
            MetadataEntityFilter.WORK -> worksError ?: error
            MetadataEntityFilter.CHARACTER -> charactersError ?: error
            MetadataEntityFilter.PERSON -> personsError ?: error
        }

    val activeEntityLoading: Boolean
        get() = when (entityFilter) {
            MetadataEntityFilter.ALL -> isLoading
            MetadataEntityFilter.WORK -> worksLoading || isLoading
            MetadataEntityFilter.CHARACTER -> charactersLoading || isLoading
            MetadataEntityFilter.PERSON -> personsLoading || isLoading
        }

    val appendError: Throwable?
        get() = when (entityFilter) {
            MetadataEntityFilter.ALL -> null
            MetadataEntityFilter.WORK -> worksAppendError
            MetadataEntityFilter.CHARACTER -> charactersAppendError
            MetadataEntityFilter.PERSON -> personsAppendError
        }

    val hasAnyEntityError: Boolean
        get() = error != null || worksError != null || charactersError != null || personsError != null
}

private data class MetadataRequestKey(
    val query: String,
    val service: ScrobblerService,
    val contentType: ContentType?,
)

private data class MetadataBrowseKey(
    val service: ScrobblerService,
    val categoryId: String,
    val contentType: ContentType?,
    val nsfwRestricted: Boolean,
)

@HiltViewModel(assistedFactory = MetadataSearchViewModel.Factory::class)
class MetadataSearchViewModel @AssistedInject constructor(
    @Assisted initialQuery: String,
    @Assisted initialService: ScrobblerService,
    @Assisted initialContentType: ContentType?,
    private val trackingSiteDiscoveryService: TrackingSiteDiscoveryService,
    private val cacheRepository: TrackingSiteCacheRepository,
    private val appSettings: AppSettings,
) : ViewModel() {

    internal var ioDispatcher: CoroutineDispatcher = defaultIoDispatcher

    private val allSearchableServices: List<ScrobblerService> =
        TrackingDiscoveryScopeResolver.resolveSearchableServices(
            tab = BrowseGroupTab.All,
            capabilitiesOf = trackingSiteDiscoveryService::getCapabilities,
        ).ifEmpty { listOf(initialService) }

    private val resolvedInitialService: ScrobblerService =
        if (initialService in allSearchableServices) initialService else allSearchableServices.first()

    private val initialSupportedContentTypes = supportedContentTypesFor(resolvedInitialService)
    private val resolvedInitialContentType = coerceContentType(initialContentType, initialSupportedContentTypes)
    private val initialSupportedEntityFilters = supportedEntityFiltersFor(resolvedInitialService)
    private val initialBrowseCategories = browseCategoriesFor(resolvedInitialService, resolvedInitialContentType)

    private val _uiState = MutableStateFlow(
        MetadataSearchUiState(
            query = initialQuery.trim(),
            service = resolvedInitialService,
            availableServices = allSearchableServices,
            contentType = resolvedInitialContentType,
            supportedContentTypes = initialSupportedContentTypes,
            entityFilter = initialSupportedEntityFilters.first(),
            supportedEntityFilters = initialSupportedEntityFilters,
            browseCategories = initialBrowseCategories,
            selectedBrowseCategoryId = initialBrowseCategories.firstOrNull()?.id,
        ),
    )
    val uiState: StateFlow<MetadataSearchUiState> = _uiState.asStateFlow()

    private val stateLock = Any()
    private val requestGeneration = AtomicLong(0L)
    private val browseGeneration = AtomicLong(0L)

    private var worksPage: Int = 0
    private var charactersPage: Int = 0
    private var personsPage: Int = 0
    private var worksSectionVersion: Long = 0L
    private var charactersSectionVersion: Long = 0L
    private var personsSectionVersion: Long = 0L
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var browseJob: Job? = null
    private val entityRetryJobs = EnumMap<MetadataEntityFilter, Job>(MetadataEntityFilter::class.java)

    @Volatile
    private var activeRequestKey: MetadataRequestKey? = null

    @Volatile
    private var settledRequestKey: MetadataRequestKey? = null

    @Volatile
    private var activeBrowseKey: MetadataBrowseKey? = null

    @Volatile
    private var settledBrowseKey: MetadataBrowseKey? = null

    @Volatile
    private var isWaitingDebounce: Boolean = false

    init {
        if (_uiState.value.query.isNotEmpty()) {
            loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = false)
        }
    }

    /**
     * Aligns the initial site and Space media filter when the search overlay opens, without
     * firing a network call if the query is blank.
     */
    fun syncContext(
        service: ScrobblerService,
        contentType: ContentType?,
    ) {
        val resolvedService = if (service in allSearchableServices) service else allSearchableServices.first()
        val contentTypes = supportedContentTypesFor(resolvedService)
        val entityFilters = supportedEntityFiltersFor(resolvedService)
        val resolvedContentType = coerceContentType(contentType, contentTypes)
        val categories = browseCategoriesFor(resolvedService, resolvedContentType)
        val current = _uiState.value
        val keyChanged = current.service != resolvedService || current.contentType != resolvedContentType
        if (!keyChanged) return
        cancelSearchJobsAndBumpGeneration()
        cancelBrowseJobAndBumpGeneration()
        _uiState.update {
            it.copy(
                service = resolvedService,
                contentType = resolvedContentType,
                supportedContentTypes = contentTypes,
                entityFilter = entityFilters.first(),
                supportedEntityFilters = entityFilters,
                works = emptyList(),
                characters = emptyList(),
                persons = emptyList(),
                isLoading = false,
                worksLoading = false,
                charactersLoading = false,
                personsLoading = false,
                isLoadingMore = false,
                worksHasMore = false,
                charactersHasMore = false,
                personsHasMore = false,
                error = null,
                worksError = null,
                charactersError = null,
                personsError = null,
                worksAppendError = null,
                charactersAppendError = null,
                personsAppendError = null,
                browseCategories = categories,
                selectedBrowseCategoryId = categories.firstOrNull()?.id,
                browseItems = emptyList(),
                isBrowseLoading = false,
                browseError = null,
            )
        }
        if (_uiState.value.query.isNotEmpty()) {
            loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = false)
        }
    }

    /**
     * Drives live typing inside the unified search overlay with debouncing. Preserves settled
     * results on-screen while fetching the updated query so typing never flashes blank frames.
     */
    fun onLiveQueryChanged(
        rawQuery: String,
        debounceMs: Long = METADATA_LIVE_DEBOUNCE_MS,
    ) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            clearQueryResults()
            return
        }
        val current = _uiState.value
        val targetKey = MetadataRequestKey(trimmed, current.service, current.contentType)
        if (tryReuseSettledQuery(targetKey, trimmed, current)) {
            return
        }
        if (activeRequestKey == targetKey && searchJob?.isActive == true) {
            if (current.query != trimmed) {
                _uiState.update { it.copy(query = trimmed) }
            }
            return
        }
        _uiState.update { it.copy(query = trimmed, error = null) }
        loadInitialAll(debounceMs = debounceMs, preserveExistingOnRefresh = true)
    }

    /**
     * Submits a query explicitly (keyboard Search / Recent Query tap). Reuses an already-settled
     * or already-in-flight network request for the same `(query, service, contentType)` so no
     * duplicate API call fires; if a debounced live query is still sleeping, fires immediately.
     */
    fun submitQuery(newQuery: String) {
        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) return
        val current = _uiState.value
        val targetKey = MetadataRequestKey(trimmed, current.service, current.contentType)
        if (tryReuseSettledQuery(targetKey, trimmed, current)) {
            return
        }
        if (activeRequestKey == targetKey && searchJob?.isActive == true && !isWaitingDebounce) {
            if (current.query != trimmed) {
                _uiState.update { it.copy(query = trimmed) }
            }
            return
        }
        _uiState.update { it.copy(query = trimmed, error = null) }
        loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = current.query == trimmed)
    }

    /**
     * Reuses settled results for [targetKey] while cancelling any in-flight request belonging to
     * another key (e.g. typing `one -> oner -> one`), guaranteeing the late `oner` completion can
     * never overwrite `one`'s visible rows or loading state.
     */
    private fun tryReuseSettledQuery(
        targetKey: MetadataRequestKey,
        trimmed: String,
        current: MetadataSearchUiState,
    ): Boolean = synchronized(stateLock) {
        if (settledRequestKey != targetKey || current.hasAnyEntityError) {
            return@synchronized false
        }
        if (activeRequestKey != targetKey || searchJob?.isActive == true) {
            searchJob?.cancel()
            searchJob = null
            loadMoreJob?.cancel()
            loadMoreJob = null
            cancelEntityRetryJobsLocked()
            requestGeneration.incrementAndGet()
            worksSectionVersion++
            charactersSectionVersion++
            personsSectionVersion++
            activeRequestKey = targetKey
            isWaitingDebounce = false
        }
        _uiState.update { state ->
            state.copy(
                query = trimmed,
                isLoading = false,
                worksLoading = false,
                charactersLoading = false,
                personsLoading = false,
                isLoadingMore = false,
                error = null,
            )
        }
        true
    }

    fun selectService(newService: ScrobblerService) {
        val current = _uiState.value
        if (newService == current.service) return
        val contentTypes = supportedContentTypesFor(newService)
        val entityFilters = supportedEntityFiltersFor(newService)
        val coercedContentType = coerceContentType(current.contentType, contentTypes)
        val coercedFilter = if (current.entityFilter in entityFilters) current.entityFilter else entityFilters.first()
        val categories = browseCategoriesFor(newService, coercedContentType)
        cancelSearchJobsAndBumpGeneration()
        cancelBrowseJobAndBumpGeneration()
        _uiState.update {
            it.copy(
                service = newService,
                contentType = coercedContentType,
                supportedContentTypes = contentTypes,
                entityFilter = coercedFilter,
                supportedEntityFilters = entityFilters,
                works = emptyList(),
                characters = emptyList(),
                persons = emptyList(),
                isLoading = false,
                worksLoading = false,
                charactersLoading = false,
                personsLoading = false,
                isLoadingMore = false,
                worksHasMore = false,
                charactersHasMore = false,
                personsHasMore = false,
                error = null,
                worksError = null,
                charactersError = null,
                personsError = null,
                worksAppendError = null,
                charactersAppendError = null,
                personsAppendError = null,
                browseCategories = categories,
                selectedBrowseCategoryId = categories.firstOrNull()?.id,
                browseItems = emptyList(),
                isBrowseLoading = false,
                browseError = null,
            )
        }
        if (_uiState.value.query.isNotEmpty()) {
            loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = false)
        } else {
            loadBrowseIfNeeded()
        }
    }

    fun selectContentType(newContentType: ContentType?) {
        val current = _uiState.value
        val coerced = coerceContentType(newContentType, current.supportedContentTypes)
        if (coerced == current.contentType) return
        val categories = browseCategoriesFor(current.service, coerced)
        cancelSearchJobsAndBumpGeneration()
        cancelBrowseJobAndBumpGeneration()
        _uiState.update {
            it.copy(
                contentType = coerced,
                works = emptyList(),
                worksHasMore = false,
                worksError = null,
                worksAppendError = null,
                error = null,
                browseCategories = categories,
                selectedBrowseCategoryId = categories.firstOrNull()?.id,
                browseItems = emptyList(),
                isBrowseLoading = false,
                browseError = null,
            )
        }
        if (_uiState.value.query.isNotEmpty()) {
            loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = false)
        } else {
            loadBrowseIfNeeded()
        }
    }

    fun selectBrowseCategory(categoryId: String) {
        val current = _uiState.value
        if (categoryId == current.selectedBrowseCategoryId && current.browseItems.isNotEmpty()) return
        if (current.browseCategories.none { it.id == categoryId }) return
        cancelBrowseJobAndBumpGeneration()
        // Clear previous category's rows immediately so a failed or slow fetch never displays
        // stale posters/ranks under the newly selected category heading.
        _uiState.update {
            it.copy(
                selectedBrowseCategoryId = categoryId,
                browseItems = emptyList(),
                isBrowseLoading = true,
                browseError = null,
            )
        }
        loadBrowseIfNeeded()
    }

    fun retryBrowse() {
        cancelBrowseJobAndBumpGeneration()
        loadBrowseIfNeeded(forceRefresh = true)
    }

    /**
     * Populates the blank-state Metadata discovery showcase using an instant in-memory cache hit
     * first, falling back off the main thread to persisted [TrackingSiteCacheRepository] JSON
     * cache and then [TrackingSiteDiscoveryService.getTrending] on miss.
     */
    fun loadBrowseIfNeeded(forceRefresh: Boolean = false) {
        val state = _uiState.value
        val caps = trackingSiteDiscoveryService.getCapabilities(state.service)
        if (!caps.supportsTrending || state.browseCategories.isEmpty()) {
            cancelBrowseJobAndBumpGeneration()
            _uiState.update {
                it.copy(
                    selectedBrowseCategoryId = null,
                    browseItems = emptyList(),
                    isBrowseLoading = false,
                    browseError = null,
                )
            }
            return
        }
        val categoryId = state.selectedBrowseCategoryId
            ?: state.browseCategories.firstOrNull()?.id
            ?: ""
        val nsfwRestricted = appSettings.isNsfwContentDisabled
        val key = MetadataBrowseKey(state.service, categoryId, state.contentType, nsfwRestricted)
        if (!forceRefresh && settledBrowseKey == key && state.browseItems.isNotEmpty()) {
            return
        }
        if (!forceRefresh && activeBrowseKey == key && browseJob?.isActive == true) {
            return
        }
        if (!forceRefresh && categoryId.isNotEmpty()) {
            val memCached = runCatching {
                cacheRepository.readCategoryCacheInMemory(state.service, categoryId, nsfwRestricted = nsfwRestricted)
            }.getOrNull()
            if (!memCached.isNullOrEmpty()) {
                browseJob?.cancel()
                browseJob = null
                activeBrowseKey = null
                settledBrowseKey = key
                _uiState.update {
                    it.copy(
                        selectedBrowseCategoryId = categoryId,
                        browseItems = memCached.take(18),
                        isBrowseLoading = false,
                        browseError = null,
                    )
                }
                return
            }
        }
        browseJob?.cancel()
        val generation = browseGeneration.incrementAndGet()
        activeBrowseKey = key
        _uiState.update {
            it.copy(
                selectedBrowseCategoryId = categoryId.ifEmpty { it.selectedBrowseCategoryId },
                isBrowseLoading = true,
                browseError = null,
            )
        }
        browseJob = viewModelScope.launch(ioDispatcher) {
            try {
                if (!forceRefresh && categoryId.isNotEmpty()) {
                    val persisted = runCatching {
                        cacheRepository.readCategoryCache(state.service, categoryId, nsfwRestricted = nsfwRestricted)
                    }.getOrNull()
                    if (!persisted.isNullOrEmpty()) {
                        synchronized(stateLock) {
                            if (browseGeneration.get() != generation) return@launch
                            settledBrowseKey = key
                            activeBrowseKey = null
                            _uiState.update { current ->
                                if (current.service != state.service ||
                                    current.contentType != state.contentType ||
                                    (categoryId.isNotEmpty() && current.selectedBrowseCategoryId != categoryId)
                                ) {
                                    current
                                } else {
                                    current.copy(
                                        browseItems = persisted.take(18),
                                        isBrowseLoading = false,
                                        browseError = null,
                                    )
                                }
                            }
                        }
                        return@launch
                    }
                }
                val items = timedRequest {
                    trackingSiteDiscoveryService.getTrending(
                        TrackingSiteCatalog(
                            service = state.service,
                            contentType = state.contentType,
                            category = categoryId.ifEmpty { null },
                            page = 0,
                        ),
                    )
                }.distinctBy { it.remoteId }
                if (categoryId.isNotEmpty() && items.isNotEmpty()) {
                    runCatching {
                        cacheRepository.saveCategoryCache(state.service, categoryId, items, nsfwRestricted = nsfwRestricted)
                    }
                }
                synchronized(stateLock) {
                    if (browseGeneration.get() != generation) return@launch
                    settledBrowseKey = key
                    activeBrowseKey = null
                    _uiState.update { current ->
                        if (current.service != state.service ||
                            current.contentType != state.contentType ||
                            (categoryId.isNotEmpty() && current.selectedBrowseCategoryId != categoryId)
                        ) {
                            current
                        } else {
                            current.copy(
                                browseItems = items.take(18),
                                isBrowseLoading = false,
                                browseError = null,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                synchronized(stateLock) {
                    if (browseGeneration.get() != generation) return@launch
                    activeBrowseKey = null
                    _uiState.update { current ->
                        if (current.service != state.service ||
                            current.contentType != state.contentType ||
                            (categoryId.isNotEmpty() && current.selectedBrowseCategoryId != categoryId)
                        ) {
                            current
                        } else {
                            current.copy(
                                isBrowseLoading = false,
                                browseError = e,
                            )
                        }
                    }
                }
            }
        }
    }

    fun selectEntityFilter(newFilter: MetadataEntityFilter) {
        val current = _uiState.value
        if (newFilter == current.entityFilter || newFilter !in current.supportedEntityFilters) return
        loadMoreJob?.cancel()
        _uiState.update { it.copy(entityFilter = newFilter, isLoadingMore = false) }
    }

    fun loadNextPage() {
        loadNextPageInternal(allowRetryAfterError = false)
    }

    fun retryNextPage() {
        loadNextPageInternal(allowRetryAfterError = true)
    }

    private fun loadNextPageInternal(allowRetryAfterError: Boolean) {
        val state = _uiState.value
        if (state.isLoading || state.isLoadingMore || !state.hasMore || state.query.isEmpty()) return
        if (!allowRetryAfterError && state.appendError != null) return
        val targetFilter = state.entityFilter
        if (targetFilter == MetadataEntityFilter.ALL) return
        val targetPage = when (targetFilter) {
            MetadataEntityFilter.WORK -> worksPage + 1
            MetadataEntityFilter.CHARACTER -> charactersPage + 1
            MetadataEntityFilter.PERSON -> personsPage + 1
            MetadataEntityFilter.ALL -> return
        }
        val query = state.query
        val service = state.service
        val contentType = state.contentType
        val expectedKey = MetadataRequestKey(query, service, contentType)
        val expectedGeneration = requestGeneration.get()
        loadMoreJob?.cancel()
        _uiState.update { current ->
            when (targetFilter) {
                MetadataEntityFilter.WORK -> current.copy(isLoadingMore = true, worksAppendError = null)
                MetadataEntityFilter.CHARACTER -> current.copy(isLoadingMore = true, charactersAppendError = null)
                MetadataEntityFilter.PERSON -> current.copy(isLoadingMore = true, personsAppendError = null)
                MetadataEntityFilter.ALL -> current
            }
        }
        loadMoreJob = viewModelScope.launch(ioDispatcher) {
            try {
                when (targetFilter) {
                    MetadataEntityFilter.WORK -> {
                        val fetched = timedRequest {
                            trackingSiteDiscoveryService.search(
                                TrackingSiteCatalog(
                                    service = service,
                                    query = query,
                                    contentType = contentType,
                                    page = targetPage,
                                ),
                            )
                        }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration || activeRequestKey != expectedKey) {
                                return@launch
                            }
                            worksPage = targetPage
                            _uiState.update { current ->
                                val existingIds = current.works.mapTo(HashSet(current.works.size)) { it.remoteId }
                                val novel = fetched.filter { existingIds.add(it.remoteId) }
                                current.copy(
                                    works = current.works + novel,
                                    isLoadingMore = false,
                                    worksHasMore = novel.isNotEmpty(),
                                    worksAppendError = null,
                                )
                            }
                        }
                    }

                    MetadataEntityFilter.CHARACTER -> {
                        val fetched = timedRequest {
                            trackingSiteDiscoveryService.searchEntities(
                                service = service,
                                entityType = EntityType.CHARACTER,
                                query = query,
                                page = targetPage,
                            )
                        }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration || activeRequestKey != expectedKey) {
                                return@launch
                            }
                            charactersPage = targetPage
                            _uiState.update { current ->
                                val existingIds = current.characters.mapTo(HashSet(current.characters.size)) { it.remoteId }
                                val novel = fetched.filter { existingIds.add(it.remoteId) }
                                current.copy(
                                    characters = current.characters + novel,
                                    isLoadingMore = false,
                                    charactersHasMore = novel.isNotEmpty(),
                                    charactersAppendError = null,
                                )
                            }
                        }
                    }

                    MetadataEntityFilter.PERSON -> {
                        val fetched = timedRequest {
                            trackingSiteDiscoveryService.searchEntities(
                                service = service,
                                entityType = EntityType.PERSON,
                                query = query,
                                page = targetPage,
                            )
                        }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration || activeRequestKey != expectedKey) {
                                return@launch
                            }
                            personsPage = targetPage
                            _uiState.update { current ->
                                val existingIds = current.persons.mapTo(HashSet(current.persons.size)) { it.remoteId }
                                val novel = fetched.filter { existingIds.add(it.remoteId) }
                                current.copy(
                                    persons = current.persons + novel,
                                    isLoadingMore = false,
                                    personsHasMore = novel.isNotEmpty(),
                                    personsAppendError = null,
                                )
                            }
                        }
                    }

                    MetadataEntityFilter.ALL -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                synchronized(stateLock) {
                    if (requestGeneration.get() != expectedGeneration || activeRequestKey != expectedKey) {
                        return@launch
                    }
                    _uiState.update { current ->
                        when (targetFilter) {
                            MetadataEntityFilter.WORK -> current.copy(isLoadingMore = false, worksAppendError = e)
                            MetadataEntityFilter.CHARACTER -> current.copy(isLoadingMore = false, charactersAppendError = e)
                            MetadataEntityFilter.PERSON -> current.copy(isLoadingMore = false, personsAppendError = e)
                            MetadataEntityFilter.ALL -> current.copy(isLoadingMore = false)
                        }
                    }
                }
            }
        }
    }

    /**
     * Retries a single failed entity bucket (Works, Characters, or People) without discarding
     * already-loaded results in the other buckets.
     */
    fun retryEntity(target: MetadataEntityFilter) {
        val state = _uiState.value
        if (state.query.isEmpty() || target == MetadataEntityFilter.ALL) {
            retry()
            return
        }
        val query = state.query
        val service = state.service
        val contentType = state.contentType
        val expectedKey = MetadataRequestKey(query, service, contentType)
        val expectedGeneration = requestGeneration.get()
        val expectedSectionVersion = synchronized(stateLock) {
            entityRetryJobs.remove(target)?.cancel()
            settledRequestKey = null
            bumpSectionVersionLocked(target)
        }
        _uiState.update { current ->
            when (target) {
                MetadataEntityFilter.WORK -> current.copy(worksLoading = true, worksError = null, error = null)
                MetadataEntityFilter.CHARACTER -> current.copy(charactersLoading = true, charactersError = null, error = null)
                MetadataEntityFilter.PERSON -> current.copy(personsLoading = true, personsError = null, error = null)
                MetadataEntityFilter.ALL -> current
            }
        }
        val job = viewModelScope.launch(ioDispatcher) {
            try {
                when (target) {
                    MetadataEntityFilter.WORK -> {
                        val works = timedRequest {
                            trackingSiteDiscoveryService.search(
                                TrackingSiteCatalog(
                                    service = service,
                                    query = query,
                                    contentType = contentType,
                                    page = 0,
                                ),
                            )
                        }.distinctBy { it.remoteId }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration ||
                                activeRequestKey != expectedKey ||
                                sectionVersionLocked(target) != expectedSectionVersion
                            ) {
                                return@launch
                            }
                            worksPage = 0
                            _uiState.update { current ->
                                current.copy(
                                    works = works,
                                    worksLoading = false,
                                    worksHasMore = works.isNotEmpty(),
                                    worksError = null,
                                    error = null,
                                )
                            }
                            updateSettledKeyIfCompleteLocked(expectedKey)
                        }
                    }

                    MetadataEntityFilter.CHARACTER -> {
                        val characters = timedRequest {
                            trackingSiteDiscoveryService.searchEntities(
                                service = service,
                                entityType = EntityType.CHARACTER,
                                query = query,
                                page = 0,
                            )
                        }.distinctBy { it.remoteId }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration ||
                                activeRequestKey != expectedKey ||
                                sectionVersionLocked(target) != expectedSectionVersion
                            ) {
                                return@launch
                            }
                            charactersPage = 0
                            _uiState.update { current ->
                                current.copy(
                                    characters = characters,
                                    charactersLoading = false,
                                    charactersHasMore = characters.isNotEmpty() && service != ScrobblerService.MAL,
                                    charactersError = null,
                                    error = null,
                                )
                            }
                            updateSettledKeyIfCompleteLocked(expectedKey)
                        }
                    }

                    MetadataEntityFilter.PERSON -> {
                        val persons = timedRequest {
                            trackingSiteDiscoveryService.searchEntities(
                                service = service,
                                entityType = EntityType.PERSON,
                                query = query,
                                page = 0,
                            )
                        }.distinctBy { it.remoteId }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != expectedGeneration ||
                                activeRequestKey != expectedKey ||
                                sectionVersionLocked(target) != expectedSectionVersion
                            ) {
                                return@launch
                            }
                            personsPage = 0
                            _uiState.update { current ->
                                current.copy(
                                    persons = persons,
                                    personsLoading = false,
                                    personsHasMore = persons.isNotEmpty() && service != ScrobblerService.MAL,
                                    personsError = null,
                                    error = null,
                                )
                            }
                            updateSettledKeyIfCompleteLocked(expectedKey)
                        }
                    }

                    MetadataEntityFilter.ALL -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                synchronized(stateLock) {
                    if (requestGeneration.get() != expectedGeneration ||
                        activeRequestKey != expectedKey ||
                        sectionVersionLocked(target) != expectedSectionVersion
                    ) {
                        return@launch
                    }
                    _uiState.update { current ->
                        when (target) {
                            MetadataEntityFilter.WORK -> current.copy(worksLoading = false, worksError = e)
                            MetadataEntityFilter.CHARACTER -> current.copy(charactersLoading = false, charactersError = e)
                            MetadataEntityFilter.PERSON -> current.copy(personsLoading = false, personsError = e)
                            MetadataEntityFilter.ALL -> current
                        }
                    }
                }
            }
        }
        synchronized(stateLock) {
            if (requestGeneration.get() == expectedGeneration &&
                activeRequestKey == expectedKey &&
                sectionVersionLocked(target) == expectedSectionVersion
            ) {
                entityRetryJobs[target] = job
            }
        }
    }

    fun retry() {
        val state = _uiState.value
        if (state.query.isEmpty()) return
        if (state.entityFilter != MetadataEntityFilter.ALL && state.appendError != null) {
            retryNextPage()
        } else if (state.entityFilter != MetadataEntityFilter.ALL && state.activeEntityError != null && state.hasAnyResults) {
            retryEntity(state.entityFilter)
        } else if (state.entityFilter != MetadataEntityFilter.ALL && state.activeItemCount > 0) {
            loadNextPageInternal(allowRetryAfterError = true)
        } else {
            cancelSearchJobsAndBumpGeneration()
            loadInitialAll(debounceMs = 0L, preserveExistingOnRefresh = false)
        }
    }

    fun clearSession() {
        cancelSearchJobsAndBumpGeneration()
        cancelBrowseJobAndBumpGeneration()
        _uiState.update {
            it.copy(
                query = "",
                entityFilter = it.supportedEntityFilters.first(),
                works = emptyList(),
                characters = emptyList(),
                persons = emptyList(),
                isLoading = false,
                worksLoading = false,
                charactersLoading = false,
                personsLoading = false,
                isLoadingMore = false,
                worksHasMore = false,
                charactersHasMore = false,
                personsHasMore = false,
                error = null,
                worksError = null,
                charactersError = null,
                personsError = null,
                worksAppendError = null,
                charactersAppendError = null,
                personsAppendError = null,
                isBrowseLoading = false,
                browseError = null,
            )
        }
    }

    private fun clearQueryResults() {
        cancelSearchJobsAndBumpGeneration()
        _uiState.update {
            it.copy(
                query = "",
                entityFilter = it.supportedEntityFilters.first(),
                works = emptyList(),
                characters = emptyList(),
                persons = emptyList(),
                isLoading = false,
                worksLoading = false,
                charactersLoading = false,
                personsLoading = false,
                isLoadingMore = false,
                worksHasMore = false,
                charactersHasMore = false,
                personsHasMore = false,
                error = null,
                worksError = null,
                charactersError = null,
                personsError = null,
                worksAppendError = null,
                charactersAppendError = null,
                personsAppendError = null,
            )
        }
    }

    private fun cancelEntityRetryJobsLocked() {
        entityRetryJobs.values.forEach { it.cancel() }
        entityRetryJobs.clear()
    }

    private fun bumpSectionVersionLocked(target: MetadataEntityFilter): Long = when (target) {
        MetadataEntityFilter.WORK -> ++worksSectionVersion
        MetadataEntityFilter.CHARACTER -> ++charactersSectionVersion
        MetadataEntityFilter.PERSON -> ++personsSectionVersion
        MetadataEntityFilter.ALL -> 0L
    }

    private fun sectionVersionLocked(target: MetadataEntityFilter): Long = when (target) {
        MetadataEntityFilter.WORK -> worksSectionVersion
        MetadataEntityFilter.CHARACTER -> charactersSectionVersion
        MetadataEntityFilter.PERSON -> personsSectionVersion
        MetadataEntityFilter.ALL -> 0L
    }

    private fun cancelSearchJobsAndBumpGeneration() = synchronized(stateLock) {
        requestGeneration.incrementAndGet()
        worksSectionVersion++
        charactersSectionVersion++
        personsSectionVersion++
        searchJob?.cancel()
        searchJob = null
        loadMoreJob?.cancel()
        loadMoreJob = null
        cancelEntityRetryJobsLocked()
        activeRequestKey = null
        settledRequestKey = null
        isWaitingDebounce = false
        worksPage = 0
        charactersPage = 0
        personsPage = 0
    }

    private fun cancelBrowseJobAndBumpGeneration() = synchronized(stateLock) {
        browseGeneration.incrementAndGet()
        browseJob?.cancel()
        browseJob = null
        activeBrowseKey = null
        settledBrowseKey = null
    }

    private fun updateSettledKeyIfCompleteLocked(key: MetadataRequestKey) {
        val current = _uiState.value
        val allFinished = !current.isLoading &&
            !current.worksLoading &&
            !current.charactersLoading &&
            !current.personsLoading
        if (allFinished && !current.hasAnyEntityError) {
            settledRequestKey = key
        }
    }

    private fun loadInitialAll(
        debounceMs: Long,
        preserveExistingOnRefresh: Boolean,
    ) {
        val snapshot = _uiState.value
        val query = snapshot.query
        if (query.isEmpty()) return
        val service = snapshot.service
        val contentType = snapshot.contentType
        val requestKey = MetadataRequestKey(query, service, contentType)
        val supportedTypes = supportedEntityTypesFor(service)
        val fetchCharacters = EntityType.CHARACTER in supportedTypes
        val fetchPersons = EntityType.PERSON in supportedTypes

        var initialWorksVersion = 0L
        var initialCharsVersion = 0L
        var initialPersonsVersion = 0L
        val generation = synchronized(stateLock) {
            searchJob?.cancel()
            loadMoreJob?.cancel()
            cancelEntityRetryJobsLocked()
            val gen = requestGeneration.incrementAndGet()
            initialWorksVersion = ++worksSectionVersion
            initialCharsVersion = ++charactersSectionVersion
            initialPersonsVersion = ++personsSectionVersion
            activeRequestKey = requestKey
            if (!preserveExistingOnRefresh) {
                settledRequestKey = null
                worksPage = 0
                charactersPage = 0
                personsPage = 0
            }
            isWaitingDebounce = debounceMs > 0L
            _uiState.update { current ->
                if (preserveExistingOnRefresh) {
                    current.copy(
                        isLoading = true,
                        worksLoading = true,
                        charactersLoading = fetchCharacters,
                        personsLoading = fetchPersons,
                        isLoadingMore = false,
                        error = null,
                        worksError = null,
                        charactersError = null,
                        personsError = null,
                        worksAppendError = null,
                        charactersAppendError = null,
                        personsAppendError = null,
                    )
                } else {
                    current.copy(
                        works = emptyList(),
                        characters = emptyList(),
                        persons = emptyList(),
                        isLoading = true,
                        worksLoading = true,
                        charactersLoading = fetchCharacters,
                        personsLoading = fetchPersons,
                        isLoadingMore = false,
                        worksHasMore = false,
                        charactersHasMore = false,
                        personsHasMore = false,
                        error = null,
                        worksError = null,
                        charactersError = null,
                        personsError = null,
                        worksAppendError = null,
                        charactersAppendError = null,
                        personsAppendError = null,
                    )
                }
            }
            gen
        }

        searchJob = viewModelScope.launch(ioDispatcher) {
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                }
                synchronized(stateLock) {
                    if (requestGeneration.get() != generation) return@launch
                    isWaitingDebounce = false
                }
                coroutineScope {
                    val worksDeferred = async {
                        val result = runCatchingCancellable {
                            timedRequest {
                                trackingSiteDiscoveryService.search(
                                    TrackingSiteCatalog(
                                        service = service,
                                        query = query,
                                        contentType = contentType,
                                        page = 0,
                                    ),
                                )
                            }
                        }
                        synchronized(stateLock) {
                            if (requestGeneration.get() != generation || worksSectionVersion != initialWorksVersion) {
                                return@async result
                            }
                            settledRequestKey = null
                            worksPage = 0
                            val works = result.getOrDefault(emptyList()).distinctBy { it.remoteId }
                            _uiState.update { state ->
                                state.copy(
                                    works = works,
                                    worksLoading = false,
                                    worksHasMore = works.isNotEmpty(),
                                    worksError = result.exceptionOrNull(),
                                )
                            }
                        }
                        result
                    }
                    val charactersDeferred = if (fetchCharacters) {
                        async {
                            val result = runCatchingCancellable {
                                timedRequest {
                                    trackingSiteDiscoveryService.searchEntities(
                                        service = service,
                                        entityType = EntityType.CHARACTER,
                                        query = query,
                                        page = 0,
                                    )
                                }
                            }
                            synchronized(stateLock) {
                                if (requestGeneration.get() != generation || charactersSectionVersion != initialCharsVersion) {
                                    return@async result
                                }
                                settledRequestKey = null
                                charactersPage = 0
                                val characters = result.getOrDefault(emptyList()).distinctBy { it.remoteId }
                                _uiState.update { state ->
                                    state.copy(
                                        characters = characters,
                                        charactersLoading = false,
                                        charactersHasMore = characters.isNotEmpty() && service != ScrobblerService.MAL,
                                        charactersError = result.exceptionOrNull(),
                                    )
                                }
                            }
                            result
                        }
                    } else {
                        null
                    }
                    val personsDeferred = if (fetchPersons) {
                        async {
                            val result = runCatchingCancellable {
                                timedRequest {
                                    trackingSiteDiscoveryService.searchEntities(
                                        service = service,
                                        entityType = EntityType.PERSON,
                                        query = query,
                                        page = 0,
                                    )
                                }
                            }
                            synchronized(stateLock) {
                                if (requestGeneration.get() != generation || personsSectionVersion != initialPersonsVersion) {
                                    return@async result
                                }
                                settledRequestKey = null
                                personsPage = 0
                                val persons = result.getOrDefault(emptyList()).distinctBy { it.remoteId }
                                _uiState.update { state ->
                                    state.copy(
                                        persons = persons,
                                        personsLoading = false,
                                        personsHasMore = persons.isNotEmpty() && service != ScrobblerService.MAL,
                                        personsError = result.exceptionOrNull(),
                                    )
                                }
                            }
                            result
                        }
                    } else {
                        null
                    }

                    worksDeferred.await()
                    charactersDeferred?.await()
                    personsDeferred?.await()

                    synchronized(stateLock) {
                        if (requestGeneration.get() != generation) return@coroutineScope
                        // Each entity bucket already published under its section version; never
                        // overwrite a bucket whose retry succeeded or is still in flight.
                        _uiState.update { state ->
                            val effectiveWorksLoading = if (worksSectionVersion == initialWorksVersion) false else state.worksLoading
                            val effectiveCharsLoading = if (charactersSectionVersion == initialCharsVersion) false else state.charactersLoading
                            val effectivePersonsLoading = if (personsSectionVersion == initialPersonsVersion) false else state.personsLoading
                            val anyBucketLoading = effectiveWorksLoading || effectiveCharsLoading || effectivePersonsLoading
                            val hasAny = state.works.isNotEmpty() || state.characters.isNotEmpty() || state.persons.isNotEmpty()
                            val topLevelError = if (hasAny || anyBucketLoading) {
                                null
                            } else {
                                listOfNotNull(state.worksError, state.charactersError, state.personsError).firstOrNull()
                            }
                            state.copy(
                                isLoading = false,
                                worksLoading = effectiveWorksLoading,
                                charactersLoading = effectiveCharsLoading,
                                personsLoading = effectivePersonsLoading,
                                isLoadingMore = false,
                                error = topLevelError,
                            )
                        }
                        updateSettledKeyIfCompleteLocked(requestKey)
                    }
                }
            } catch (e: CancellationException) {
                synchronized(stateLock) {
                    if (requestGeneration.get() == generation) {
                        isWaitingDebounce = false
                    }
                }
                throw e
            } catch (e: Throwable) {
                synchronized(stateLock) {
                    if (requestGeneration.get() != generation) return@launch
                    isWaitingDebounce = false
                    settledRequestKey = null
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            worksLoading = false,
                            charactersLoading = false,
                            personsLoading = false,
                            isLoadingMore = false,
                            worksHasMore = false,
                            charactersHasMore = false,
                            personsHasMore = false,
                            error = e,
                        )
                    }
                }
            }
        }
    }

    private suspend fun <T> timedRequest(block: suspend () -> List<T>): List<T> =
        withTimeoutOrNull(METADATA_REQUEST_TIMEOUT_MS) { block() } ?: throw SocketTimeoutException()

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    private fun supportedContentTypesFor(service: ScrobblerService): List<ContentType?> {
        val specific = buildList {
            if (TrackingDiscoveryScopeResolver.supportsSearchTab(service, BrowseGroupTab.Content)) {
                add(ContentType.MANGA)
            }
            if (TrackingDiscoveryScopeResolver.supportsSearchTab(service, BrowseGroupTab.Novel)) {
                add(ContentType.NOVEL)
            }
            if (TrackingDiscoveryScopeResolver.supportsSearchTab(service, BrowseGroupTab.Video)) {
                add(ContentType.VIDEO)
            }
        }
        return when {
            specific.size <= 1 -> specific.ifEmpty { listOf(null) }
            else -> listOf<ContentType?>(null) + specific
        }
    }

    private fun browseCategoriesFor(
        service: ScrobblerService,
        contentType: ContentType?,
    ): List<TrackingSiteCategory> {
        val caps = trackingSiteDiscoveryService.getCapabilities(service)
        if (!caps.supportsTrending) return emptyList()
        val tab = when (contentType) {
            ContentType.VIDEO, ContentType.HENTAI_VIDEO -> BrowseGroupTab.Video
            ContentType.NOVEL, ContentType.HENTAI_NOVEL -> BrowseGroupTab.Novel
            ContentType.MANGA, ContentType.HENTAI_MANGA,
            ContentType.MANHWA, ContentType.MANHUA, ContentType.COMICS, ContentType.ONE_SHOT, ContentType.DOUJINSHI -> BrowseGroupTab.Content
            null -> BrowseGroupTab.All
            else -> BrowseGroupTab.All
        }
        return caps.discoveryCategories.filter {
            TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(it.id, service, tab)
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(
            initialQuery: String,
            initialService: ScrobblerService,
            initialContentType: ContentType?,
        ): MetadataSearchViewModel
    }

    companion object {
        @Volatile
        internal var defaultIoDispatcher: CoroutineDispatcher = Dispatchers.IO

        internal fun supportedEntityTypesFor(service: ScrobblerService): List<EntityType> = when (service) {
            ScrobblerService.ANILIST,
            ScrobblerService.BANGUMI,
            ScrobblerService.KITSU,
            ScrobblerService.MAL,
            ScrobblerService.SHIKIMORI,
            -> listOf(EntityType.WORK, EntityType.CHARACTER, EntityType.PERSON)

            ScrobblerService.MANGAUPDATES -> listOf(EntityType.WORK, EntityType.PERSON)

            ScrobblerService.TMDB,
            ScrobblerService.SIMKL,
            ScrobblerService.MANGABAKA,
            -> listOf(EntityType.WORK)
        }

        internal fun supportedEntityFiltersFor(service: ScrobblerService): List<MetadataEntityFilter> {
            val types = supportedEntityTypesFor(service)
            if (types.size <= 1) return listOf(MetadataEntityFilter.WORK)
            return buildList {
                add(MetadataEntityFilter.ALL)
                if (EntityType.WORK in types) add(MetadataEntityFilter.WORK)
                if (EntityType.CHARACTER in types) add(MetadataEntityFilter.CHARACTER)
                if (EntityType.PERSON in types) add(MetadataEntityFilter.PERSON)
            }
        }

        internal fun coerceContentType(
            requested: ContentType?,
            supported: List<ContentType?>,
        ): ContentType? {
            if (requested in supported) return requested
            val normalized = when (requested) {
                ContentType.HENTAI_MANGA -> ContentType.MANGA
                ContentType.HENTAI_NOVEL -> ContentType.NOVEL
                ContentType.HENTAI_VIDEO -> ContentType.VIDEO
                else -> requested
            }
            if (normalized in supported) return normalized
            return supported.firstOrNull()
        }
    }
}
