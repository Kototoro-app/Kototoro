package org.skepsun.kototoro.discover.ui

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.yield
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.BaseViewModel
import org.skepsun.kototoro.discover.ui.model.DiscoverCarouselRow
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.discover.ui.model.DiscoverItem
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.favourites.domain.GlobalFavoritesState
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.PreferredTrackingSiteProvider
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.displayScoreText
import org.skepsun.kototoro.tracking.discovery.domain.displaySecondaryTitle
import org.skepsun.kototoro.tracking.discovery.domain.displaySupportingText
import org.skepsun.kototoro.tracking.discovery.domain.displaySubtitle
import org.skepsun.kototoro.tracking.discovery.domain.displayTitle
import org.skepsun.kototoro.tracking.discovery.domain.resolveCardContentType
import javax.inject.Inject
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import org.skepsun.kototoro.space.ui.SpaceBindableViewModel
import org.skepsun.kototoro.space.ui.scopedToSpace
import org.skepsun.kototoro.space.ui.toPrimaryContentType

@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val preferredTrackingSiteProvider: PreferredTrackingSiteProvider,
    private val discoveryService: TrackingSiteDiscoveryService,
    private val cacheRepository: TrackingSiteCacheRepository,
    private val contentListMapper: ContentListMapper,
    private val globalFavoritesState: GlobalFavoritesState,
    val settings: AppSettings,
    spaceBrowseScope: SpaceBrowseScope,
) : BaseViewModel(), SpaceBindableViewModel {
    private val spaceBinding = spaceBrowseScope.createBinding(viewModelScope + Dispatchers.Default)

    private val refreshTrigger = MutableStateFlow(0)
    private val searchQuery = MutableStateFlow("")
    private val selectedServiceOverride = MutableStateFlow<ScrobblerService?>(null)
    private val selectedCategoryOverride = MutableStateFlow<String?>(null)
    private val forceLoadRecommendations = MutableStateFlow(false)
    private val rawGroupTab = globalFavoritesState.selectedGroupTab.scopedToSpace(
        spaceGroupTab = spaceBinding.groupTab,
        coroutineScope = viewModelScope + Dispatchers.Default,
    )
    private val currentGroupTab: StateFlow<BrowseGroupTab> = if (EditionProfile.isPure) {
        MutableStateFlow(BrowseGroupTab.Content)
    } else {
        rawGroupTab
    }
    override fun bindSpace(spaceId: org.skepsun.kototoro.space.domain.SpaceId?) = spaceBinding.bindSpace(spaceId)

    private val preferredService = preferredTrackingSiteProvider.preferredSite
        .stateIn(
            viewModelScope + Dispatchers.Default,
            SharingStarted.Eagerly,
            ScrobblerService.BANGUMI,
        )

    private val isBrowseTrackingRecommendationsEnabled = settings.observe(
        AppSettings.KEY_BROWSE_TRACKING_RECOMMENDATIONS,
    ).mapLatest {
        settings.isBrowseTrackingRecommendationsEnabled
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        settings.isBrowseTrackingRecommendationsEnabled,
    )

    private val isBrowseMoreTrackingRecommendationsEnabled = settings.observe(
        AppSettings.KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS,
    ).mapLatest {
        settings.isBrowseMoreTrackingRecommendationsEnabled
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        settings.isBrowseMoreTrackingRecommendationsEnabled,
    )

    private val browseRecommendationPrefs = combine(
        isBrowseTrackingRecommendationsEnabled,
        isBrowseMoreTrackingRecommendationsEnabled,
        forceLoadRecommendations,
    ) { isEnabled, isMoreEnabled, forceLoad ->
        BrowseRecommendationPrefs(
            isEnabled = isEnabled || forceLoad,
            isMoreEnabled = isMoreEnabled || forceLoad,
        )
    }

    val availableServices = combine(preferredService, currentGroupTab, ::resolveAvailableServices)
        .stateIn(
            viewModelScope + Dispatchers.Default,
            SharingStarted.Eagerly,
            resolveAvailableServices(
                ScrobblerService.BANGUMI,
                if (EditionProfile.isPure) BrowseGroupTab.Content else BrowseGroupTab.All,
            ),
        )

    val query: StateFlow<String> = searchQuery.asStateFlow()

    val activeService = combine(
        preferredService,
        availableServices,
        selectedServiceOverride,
        searchQuery,
        currentGroupTab,
    ) { preferredService, availableServices, selectedService, query, tab ->
        resolveActiveService(preferredService, availableServices, selectedService, query, tab)
    }
        .stateIn(
            viewModelScope + Dispatchers.Default,
            SharingStarted.Eagerly,
            ScrobblerService.BANGUMI,
        )

    val activeCategory = combine(activeService, selectedCategoryOverride, currentGroupTab) { service, category, tab ->
        val caps = discoveryService.getCapabilities(service)
        val visibleCategories = resolveVisibleCategoriesForTab(service, caps.discoveryCategories, tab)
        if (visibleCategories.isNotEmpty()) {
            category?.takeIf { id -> visibleCategories.any { it.id == id } } ?: visibleCategories.first().id
        } else {
            null
        }
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        null,
    )

    val trackingSiteCategories = combine(activeService, currentGroupTab) { service, tab ->
        resolveVisibleCategoriesForTab(
            service = service,
            categories = discoveryService.getCapabilities(service).discoveryCategories,
            currentTab = tab,
        )
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        emptyList(),
    )

    private val _items = MutableStateFlow<List<TrackingSiteItem>>(emptyList())
    private val _page = MutableStateFlow(0)
    private val _contentState = MutableStateFlow<List<ListModel>>(listOf(LoadingState))
    private val _bangumiRecommendationLoadFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val inMemoryRowsByService = ConcurrentHashMap<ScrobblerService, List<DiscoverCarouselRow>>()
    private val isPageLoading = AtomicBoolean(false)
    private var lastHandledRefreshVersion = 0

    val content: StateFlow<List<ListModel>> = _contentState.asStateFlow()

    /**
     * The title artwork of the items the browse hero shows (the first row's first [HERO_LOGO_ITEMS]), by item id.
     * Only sites that have such artwork (TMDB) fill it; an item without one keeps its plain title.
     */
    val heroLogos: StateFlow<Map<Long, String>> = combine(_contentState, activeService) { state, service ->
        service to state.firstNotNullOfOrNull { row ->
            (row as? DiscoverCarouselRow)?.items?.filterIsInstance<ContentListModel>()?.takeIf { it.isNotEmpty() }
        }.orEmpty().take(HERO_LOGO_ITEMS).map { it.id }
    }
        .distinctUntilChanged()
        .mapLatest { (service, ids) ->
            val language = java.util.Locale.getDefault().language
            kotlinx.coroutines.coroutineScope {
                ids.map { id ->
                    async {
                        runCatchingCancellable { discoveryService.getTitleLogoUrl(service, id, language) }
                            .getOrNull()?.let { id to it }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, emptyMap())
    val bangumiRecommendationLoadFailures = _bangumiRecommendationLoadFailures.asSharedFlow()

    private var loadJob: kotlinx.coroutines.Job? = null
    private var loadNextPageJob: kotlinx.coroutines.Job? = null
    private val loadGeneration = AtomicLong(0L)

    init {
        viewModelScope.launch {
            combine(
                activeService,
                activeCategory,
                refreshTrigger,
                searchQuery,
                browseRecommendationPrefs,
                currentGroupTab,
            ) { values: Array<Any?> ->
                val browsePrefs = values[4] as BrowseRecommendationPrefs
                DiscoverRequest(
                    service = values[0] as ScrobblerService,
                    category = values[1] as? String,
                    query = (values[3] as String).trim(),
                    refreshVersion = values[2] as Int,
                    isEnabled = browsePrefs.isEnabled,
                    isMoreEnabled = browsePrefs.isMoreEnabled,
                    groupTab = values[5] as BrowseGroupTab,
                )
            }
                .debounce(200) // Wait for all StateFlows to settle
                .distinctUntilChanged()
                .collect { request ->
                    if (!request.shouldLoad()) {
                        loadGeneration.incrementAndGet()
                        loadJob?.cancel()
                        loadNextPageJob?.cancel()
                        _items.value = emptyList()
                        _page.value = 0
                        _contentState.value = emptyList()
                        return@collect
                    }
                    val service = request.service
                    val category = request.category
                    val query = request.query
                    val forceRefresh = request.refreshVersion != lastHandledRefreshVersion
                    lastHandledRefreshVersion = request.refreshVersion

                    val generation = loadGeneration.incrementAndGet()
                    loadJob?.cancel()
                    loadNextPageJob?.cancel()
                    _items.value = emptyList()
                    _page.value = 0
                    var hasPartialCache = false
                    if (query.isBlank() && !forceRefresh) {
                        val expectedCount = resolveVisibleCategoriesForTab(
                            service = service,
                            categories = discoveryService.getCapabilities(service).discoveryCategories,
                            currentTab = request.groupTab,
                        ).let { categories ->
                            if (EditionProfile.isPure || request.isMoreEnabled) categories else categories.take(1)
                        }.size
                        inMemoryRowsByService[service]?.takeIf {
                            it.isNotEmpty() && (expectedCount <= 0 || it.size >= expectedCount)
                        }?.let { instantRows ->
                            _contentState.value = instantRows
                            return@collect
                        }
                        when (tryShowCachedDiscoverContent(service, request.isMoreEnabled)) {
                            CacheRestoreResult.COMPLETE -> return@collect
                            CacheRestoreResult.PARTIAL -> hasPartialCache = true
                            CacheRestoreResult.EMPTY -> Unit
                        }
                    }
                    loadJob = viewModelScope.launch {
                        loadData(
                            service = service,
                            category = category,
                            query = query,
                            pageRequested = 0,
                            isMoreEnabled = request.isMoreEnabled,
                            expectedGeneration = generation,
                            forceRefresh = forceRefresh,
                            showLoadingPlaceholder = !hasPartialCache,
                        )
                    }
                }
        }

        viewModelScope.launch {
            preferredService.drop(1).collect {
                selectedServiceOverride.value = null
                selectedCategoryOverride.value = null
            }
        }

        viewModelScope.launch {
            currentGroupTab.drop(1).collect {
                selectedCategoryOverride.value = null
            }
        }

        viewModelScope.launch {
            combine(
                settings.observe(AppSettings.KEY_LIST_MODE),
                currentGroupTab,
                settings.observe(AppSettings.KEY_BROWSE_MORE_TRACKING_RECOMMENDATIONS),
            ) { _, _, _ -> }.drop(1).collect {
                remapContentState()
            }
        }
    }

    private suspend fun remapContentState() {
        val service = activeService.value
        val query = searchQuery.value.trim()
        if (!shouldLoadBrowseRecommendations(query)) {
            _contentState.value = emptyList()
            return
        }
        val currentTab = getCurrentBrowseGroupTab()

        if (query.isNotBlank()) {
            val models = _items.value.toDiscoverModels()
            val hasLoading = _contentState.value.lastOrNull() is LoadingState
            _contentState.value = if (hasLoading) models + listOf(LoadingState) else models
        } else {
            val caps = discoveryService.getCapabilities(service)
            if (caps.discoveryCategories.isEmpty()) {
                val cached = cacheRepository.readCategoryCache(service, "root_trending", nsfwRestricted = settings.isNsfwContentDisabled) ?: return
                val flat = cached.toRecommendationModels()
                _contentState.value = flat.ifEmpty { listOf(org.skepsun.kototoro.list.ui.model.EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_empty_title, textSecondary = R.string.discover_empty_text, actionStringRes = 0)) }
            } else {
                val visibleCategories = resolveVisibleCategoriesForTab(
                    service = service,
                    categories = caps.discoveryCategories,
                    currentTab = currentTab,
                ).let { categories ->
                    if (EditionProfile.isPure || isBrowseMoreTrackingRecommendationsEnabled.value) {
                        categories
                    } else {
                        categories.take(1)
                    }
                }
                val rows = visibleCategories.mapNotNull { cat ->
                    val cached = cacheRepository.readCategoryCache(service, cat.id, nsfwRestricted = settings.isNsfwContentDisabled)
                    if (cached != null && cached.isNotEmpty()) {
                        cached.toRecommendationRow(cat)
                    } else null
                }
                if (rows.isNotEmpty()) {
                    _contentState.value = rows
                } else {
                    _contentState.value = listOf(org.skepsun.kototoro.list.ui.model.EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_empty_title, textSecondary = R.string.discover_empty_text, actionStringRes = 0))
                }
            }
        }
    }

    private suspend fun tryShowCachedDiscoverContent(
        service: ScrobblerService,
        isMoreEnabled: Boolean,
    ): CacheRestoreResult {
        val currentTab = getCurrentBrowseGroupTab()
        val nsfwRestricted = settings.isNsfwContentDisabled
        val caps = discoveryService.getCapabilities(service)
        if (caps.discoveryCategories.isEmpty()) {
            val cached = cacheRepository.readCategoryCache(service, "root_trending", nsfwRestricted = nsfwRestricted)
                ?: return CacheRestoreResult.EMPTY
            val flat = cached.toRecommendationModels()
            _contentState.value = flat.ifEmpty {
                listOf(
                    EmptyState(
                        icon = R.drawable.ic_bangumi_outline,
                        textPrimary = R.string.discover_empty_title,
                        textSecondary = R.string.discover_empty_text,
                        actionStringRes = 0,
                    ),
                )
            }
            return CacheRestoreResult.COMPLETE
        }

        val visibleCategories = resolveVisibleCategoriesForTab(
            service = service,
            categories = caps.discoveryCategories,
            currentTab = currentTab,
        ).let { categories ->
            if (EditionProfile.isPure || isMoreEnabled) categories else categories.take(1)
        }
        val scheduleCategoryId = getScheduleCategory(service)?.id
        if (scheduleCategoryId != null &&
            visibleCategories.firstOrNull()?.id == scheduleCategoryId &&
            cacheRepository.readCategoryCache(service, scheduleCategoryId, nsfwRestricted = nsfwRestricted).isNullOrEmpty()
        ) {
            return CacheRestoreResult.EMPTY
        }
        val rows = visibleCategories.mapNotNull { cat ->
            val cached = cacheRepository.readCategoryCache(service, cat.id, nsfwRestricted = nsfwRestricted)
            if (cached.isNullOrEmpty()) {
                return@mapNotNull null
            }
            cached.toRecommendationRow(cat)
        }
        if (rows.isEmpty()) {
            return CacheRestoreResult.EMPTY
        }
        _contentState.value = rows
        return if (rows.size >= visibleCategories.size) {
            inMemoryRowsByService[service] = rows
            CacheRestoreResult.COMPLETE
        } else {
            // Keep showing already-cached rails immediately, while letting loadData fill any
            // newly-added or previously uncached rails (e.g. expanded Bangumi manga shelves).
            CacheRestoreResult.PARTIAL
        }
    }

    private fun isCategoryVisibleInTab(
        categoryId: String,
        service: ScrobblerService,
        currentTab: BrowseGroupTab,
    ): Boolean = TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(categoryId, service, currentTab)

    fun loadNextPage() {
        if (isPageLoading.get()) return
        val query = searchQuery.value.trim()
        if (!shouldLoadBrowseRecommendations(query)) return
        val nextPage = _page.value + 1
        val service = activeService.value
        val category = activeCategory.value
        val generation = loadGeneration.get()
        if (!isPageLoading.compareAndSet(false, true)) return
        loadNextPageJob?.cancel()
        loadNextPageJob = viewModelScope.launch {
            try {
                loadData(service, category, query, nextPage, expectedGeneration = generation)
            } finally {
                isPageLoading.set(false)
            }
        }
    }

    private suspend fun loadData(
        service: ScrobblerService,
        category: String?,
        query: String,
        pageRequested: Int,
        isMoreEnabled: Boolean = isBrowseMoreTrackingRecommendationsEnabled.value,
        expectedGeneration: Long = loadGeneration.get(),
        forceRefresh: Boolean = false,
        showLoadingPlaceholder: Boolean = true,
    ) {
        if (loadGeneration.get() != expectedGeneration) return
        if (!shouldLoadBrowseRecommendations(query)) {
            _contentState.value = emptyList()
            return
        }
        val isFirstPage = pageRequested == 0

        if (isFirstPage && showLoadingPlaceholder) {
            _contentState.value = listOf(LoadingState)
        }

        if (query.isBlank()) {
            val nsfwRestricted = settings.isNsfwContentDisabled
            // Multi-carousel layout for base UI!
            val caps = discoveryService.getCapabilities(service)
            if (caps.discoveryCategories.isEmpty()) {
                val cached = if (forceRefresh) null else cacheRepository.readCategoryCache(service, "root_trending", nsfwRestricted = nsfwRestricted)
                if (cached != null) {
                    if (loadGeneration.get() != expectedGeneration) return
                    val flat = cached.toRecommendationModels()
                    _contentState.value = flat.ifEmpty { listOf(EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_empty_title, textSecondary = R.string.discover_empty_text, actionStringRes = 0)) }
                    return
                }

                val result = runCatchingCancellable {
                    discoveryService.getTrending(
                        TrackingSiteCatalog(
                            service = service,
                            contentType = getCurrentBrowseGroupTab().toPrimaryContentType(),
                            page = 0,
                        ),
                    )
                }
                if (loadGeneration.get() != expectedGeneration) return
                if (result.isFailure && service == ScrobblerService.BANGUMI) {
                    _bangumiRecommendationLoadFailures.tryEmit(Unit)
                }
                val items = result.getOrNull() ?: emptyList()
                if (items.isNotEmpty()) {
                    cacheRepository.saveCategoryCache(service, "root_trending", items, nsfwRestricted = nsfwRestricted)
                }
                val flat = items.toRecommendationModels()
                _contentState.value = flat.ifEmpty { listOf(EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_empty_title, textSecondary = R.string.discover_empty_text, actionStringRes = 0)) }
                return
            }

            // Parallel fetch top 10 for every category (with retry)
            val visibleCategories = resolveVisibleCategoriesForTab(
                service = service,
                categories = caps.discoveryCategories,
                currentTab = getCurrentBrowseGroupTab(),
            ).let { categories ->
                if (EditionProfile.isPure || isMoreEnabled) categories else categories.take(1)
            }
            val categoryResults = coroutineScope {
                visibleCategories.mapIndexed { index, cat ->
                    async(Dispatchers.IO) {
                        val cached = if (forceRefresh) null else cacheRepository.readCategoryCache(service, cat.id, nsfwRestricted = nsfwRestricted)
                        if (cached != null && cached.isNotEmpty()) {
                            return@async cached.toRecommendationRow(cat) to false
                        }
                        if (service == ScrobblerService.BANGUMI && index > 0) {
                            kotlinx.coroutines.delay(index * 75L)
                        }

                        var items = emptyList<TrackingSiteItem>()
                        var requestFailed = false
                        for (attempt in 1..3) {
                            items = runCatchingCancellable {
                                discoveryService.getTrending(
                                    TrackingSiteCatalog(
                                        service = service,
                                        contentType = getCurrentBrowseGroupTab().toPrimaryContentType(),
                                        category = cat.id,
                                        page = 0,
                                    ),
                                )
                            }.getOrElse {
                                requestFailed = true
                                emptyList()
                            }
                            if (items.isNotEmpty()) break
                            if (attempt < 3) kotlinx.coroutines.delay(800L * attempt)
                        }

                        val row = if (items.isNotEmpty()) {
                            cacheRepository.saveCategoryCache(service, cat.id, items, nsfwRestricted = nsfwRestricted)
                            items.toRecommendationRow(cat)
                        } else null
                        row to requestFailed
                    }
                }.awaitAll()
            }
            if (loadGeneration.get() != expectedGeneration) return
            if (service == ScrobblerService.BANGUMI && categoryResults.any { it.second }) {
                _bangumiRecommendationLoadFailures.tryEmit(Unit)
            }
            val rows = categoryResults.mapNotNull { it.first }
            if (rows.isNotEmpty()) {
                inMemoryRowsByService[service] = rows
            } else {
                inMemoryRowsByService.remove(service)
            }

            _contentState.value = rows.ifEmpty { listOf(EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_empty_title, textSecondary = R.string.discover_empty_text, actionStringRes = 0)) }
        } else {
            // Search Query layout (flat list pagination)
            val result = runCatchingCancellable {
                val catalog = TrackingSiteCatalog(
                    service = service,
                    query = query.ifEmpty { null },
                    contentType = getCurrentBrowseGroupTab().toPrimaryContentType(),
                    category = category,
                    page = pageRequested,
                )
                discoveryService.search(catalog)
            }
            if (loadGeneration.get() != expectedGeneration) return

            val loadedItems = result.getOrElse { error ->
                if (_items.value.isEmpty()) {
                    _contentState.value = listOf(error.toErrorState(canRetry = true))
                }
                return
            }

            if (loadedItems.isEmpty() && isFirstPage) {
                _contentState.value = listOf(EmptyState(icon = R.drawable.ic_bangumi_outline, textPrimary = R.string.discover_search_empty_title, textSecondary = R.string.discover_search_empty_text, actionStringRes = 0))
                return
            }

            val accumulated = if (isFirstPage) loadedItems else _items.value + loadedItems
            _items.value = accumulated.distinctBy { it.remoteId }
            val hasMore = loadedItems.isNotEmpty()
            val models = _items.value.toDiscoverModels()
            _contentState.value = if (hasMore) models + listOf(LoadingState) else models

            _page.value = pageRequested
        }
    }

    private fun getCurrentBrowseGroupTab(): BrowseGroupTab {
        return currentGroupTab.value
    }

    private fun resolveVisibleCategoriesForTab(
        service: ScrobblerService,
        categories: List<TrackingSiteCategory>,
        currentTab: BrowseGroupTab,
    ): List<TrackingSiteCategory> {
        val uniqueCategories = categories.distinctBy { it.id }
        if (EditionProfile.isPure) {
            val pureCurated = when (service) {
                ScrobblerService.BANGUMI -> listOf(
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.BANGUMI_MANGA_RECENT,
                        R.string.pure_browse_category_bangumi_manga_recent,
                    ),
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.BANGUMI_MANGA_HEAT,
                        R.string.pure_browse_category_recent_hot,
                    ),
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.BANGUMI_MANGA_COMPLETED,
                        R.string.pure_browse_category_bangumi_manga_completed,
                    ),
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.BANGUMI_MANGA_RANK,
                        R.string.pure_browse_category_bangumi_manga_top_rated,
                    ),
                )
                ScrobblerService.KITSU -> listOf(
                    TrackingSiteCategory("trending_manga", R.string.pure_browse_category_recent_hot),
                    TrackingSiteCategory("kitsu_manga_popular", R.string.pure_browse_category_kitsu_manga_popular),
                    TrackingSiteCategory("kitsu_manga_rating", R.string.pure_browse_category_kitsu_manga_rating),
                )
                ScrobblerService.SHIKIMORI -> listOf(
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.SHIKIMORI_MANGA_TRENDING,
                        R.string.pure_browse_category_recent_hot,
                    ),
                    TrackingSiteCategory("shiki_manga_popular", R.string.shiki_category_manga_popular),
                    TrackingSiteCategory("shiki_manga_ranked", R.string.shiki_category_manga_ranked),
                )
                ScrobblerService.MANGAUPDATES -> listOf(
                    TrackingSiteCategory("mu_updated", R.string.mu_category_recently_updated),
                    TrackingSiteCategory(
                        PureBrowseHomePolicy.MU_MANGA_WEEKLY,
                        R.string.pure_browse_category_recent_hot,
                    ),
                    TrackingSiteCategory("mu_score", R.string.mu_category_top_rated),
                    TrackingSiteCategory("mu_year", R.string.mu_category_by_year),
                )
                else -> uniqueCategories
            }
            val allowed = pureCurated.filter { category ->
                PureBrowseHomePolicy.isAllowedTrackingCategory(service, category.id)
            }
            return PureBrowseHomePolicy.orderPureTrackingCategories(service, allowed) { it.id }
        }
        if (currentTab == BrowseGroupTab.All) {
            return uniqueCategories.withScheduleCategoryFirst(service)
        }
        val filtered = uniqueCategories.filter { category ->
            isCategoryVisibleInTab(category.id, service, currentTab)
        }
        return filtered.withScheduleCategoryFirst(service)
    }

    private fun List<TrackingSiteCategory>.withScheduleCategoryFirst(
        service: ScrobblerService,
    ): List<TrackingSiteCategory> {
        val scheduleCategory = getScheduleCategory(service) ?: return this
        val index = indexOfFirst { it.id == scheduleCategory.id }
        if (index <= 0) {
            return this
        }
        return listOf(this[index]) + filterIndexed { itemIndex, _ -> itemIndex != index }
    }

    fun refresh() {
        if (!shouldLoadBrowseRecommendations()) return
        inMemoryRowsByService.remove(activeService.value)
        refreshTrigger.value += 1
    }

    fun submitQuery(query: String) {
        searchQuery.value = query.trim()
    }

    fun clearQuery() {
        searchQuery.value = ""
    }

    fun selectService(service: ScrobblerService) {
        if (!isServiceSelectable(service)) {
            return
        }
        selectedServiceOverride.value = service
        selectedCategoryOverride.value = null // reset category
        if (!EditionProfile.isPure) {
            globalFavoritesState.clearSelectedGroupTab()
        }
        preferredTrackingSiteProvider.setPreferredSite(service)
    }

    fun setForceLoad(forceLoad: Boolean) {
        forceLoadRecommendations.value = forceLoad
    }

    fun selectCategory(categoryId: String) {
        selectedCategoryOverride.value = categoryId
    }

    fun isServiceSelectable(service: ScrobblerService): Boolean {
        return if (searchQuery.value.isBlank()) {
            supportsTrending(service) && servesTab(service, getCurrentBrowseGroupTab())
        } else {
            supportsSearch(service)
        }
    }

    fun supportsTrending(service: ScrobblerService): Boolean {
        return discoveryService.getCapabilities(service).supportsTrending
    }

    fun supportsSearch(service: ScrobblerService): Boolean {
        return discoveryService.getCapabilities(service).supportsSearch
    }

    fun supportsDetails(service: ScrobblerService): Boolean {
        return discoveryService.getCapabilities(service).supportsDetails
    }

    fun getScheduleCategory(service: ScrobblerService): TrackingSiteCategory? {
        if (EditionProfile.isPure) {
            return null
        }
        val categories = discoveryService.getCapabilities(service).discoveryCategories
        val priority = listOf(
            "calendar",
            "al_anime_airing",
            "simkl_anime_airing",
            "seasonal",
            "shiki_seasonal",
            "anime_airing",
            "simkl_tv_airing",
            "tmdb_anime_airing",
            "anime_upcoming",
            "al_anime_upcoming",
        )
        return priority.firstNotNullOfOrNull { targetId ->
            categories.firstOrNull { it.id == targetId }
        }
    }

    private fun shouldLoadBrowseRecommendations(query: String = searchQuery.value.trim()): Boolean {
        return forceLoadRecommendations.value || isBrowseTrackingRecommendationsEnabled.value || query.isNotBlank()
    }

    private fun servesTab(service: ScrobblerService, tab: BrowseGroupTab): Boolean =
        TrackingDiscoveryScopeResolver.servesTab(service, discoveryService.getCapabilities(service), tab)

    private fun resolveAvailableServices(preferred: ScrobblerService, tab: BrowseGroupTab): List<ScrobblerService> {
        val resolved = TrackingDiscoveryScopeResolver.resolveAvailableServices(preferred, tab, discoveryService::getCapabilities)
        return if (EditionProfile.isPure) {
            PureBrowseHomePolicy.resolveMangaTrackingServices(resolved)
        } else {
            resolved
        }
    }

    private fun resolveActiveService(
        preferred: ScrobblerService,
        availableServices: List<ScrobblerService>,
        selected: ScrobblerService?,
        query: String,
        tab: BrowseGroupTab,
    ): ScrobblerService = TrackingDiscoveryScopeResolver.resolveActiveService(
        preferred = preferred,
        availableServices = availableServices,
        selected = selected,
        query = query,
        tab = tab,
        capabilitiesOf = discoveryService::getCapabilities,
    )

    private suspend fun List<TrackingSiteItem>.toRecommendationModels(): List<ListModel> {
        val scoped = TrackingDiscoveryScopeResolver.visibleRecommendations(this, getCurrentBrowseGroupTab())
        val filtered = if (EditionProfile.isPure) {
            scoped.filter(PureBrowseHomePolicy::isAllowedTrackingItem)
        } else {
            scoped
        }
        return filtered.toDiscoverModels()
    }

    private suspend fun List<TrackingSiteItem>.toRecommendationRow(
        category: TrackingSiteCategory,
    ): DiscoverCarouselRow? = toRecommendationModels().takeIf { it.isNotEmpty() }?.let { DiscoverCarouselRow(category, it) }

    private suspend fun List<TrackingSiteItem>.toDiscoverModels(): List<ListModel> {
        val itemById = associateBy { it.remoteId }
        val proxyContents = this.map { item ->
            Content(
                id = item.remoteId,
                title = item.displayTitle(),
                altTitles = setOfNotNull(item.displaySecondaryTitle()),
                url = item.url ?: "",
                publicUrl = item.url ?: "",
                rating = ((item.score ?: 0f) / (item.scoreMax ?: 10f)).coerceIn(0f, 1f),
                contentRating = null,
                coverUrl = item.coverUrl,
                tags = emptySet(),
                state = org.skepsun.kototoro.parsers.model.ContentState.ONGOING,
                authors = emptySet(),
                source = ContentSource("TRACKING_${item.service.name}", item.resolveCardContentType()),
                chapters = item.totalEpisodes?.let { count -> List(count) { org.skepsun.kototoro.parsers.model.ContentChapter(0L, null, 0f, 0, "", null, 0L, null, ContentSource("TRACKING_${item.service.name}")) } },
            )
        }
        val mode = settings.listMode
        return contentListMapper.toListModelList(proxyContents, mode).map { model ->
            val contentModel = model as? org.skepsun.kototoro.list.ui.model.ContentListModel ?: return@map model
            val item = itemById[contentModel.id] ?: return@map model
            val secondaryTitle = item.displaySecondaryTitle()
            val supportingText = item.displaySupportingText()
            val scoreText = item.displayScoreText()
            when (contentModel) {
                is ContentCompactListModel -> contentModel.copy(
                    subtitle = secondaryTitle,
                    supportingText = supportingText,
                    metadataTrackingService = item.service,
                    scoreText = scoreText,
                )
                is ContentDetailedListModel -> contentModel.copy(
                    subtitle = secondaryTitle,
                    supportingText = supportingText,
                    metadataTrackingService = item.service,
                    scoreText = scoreText,
                )
                is ContentGridModel -> contentModel.copy(
                    subtitle = secondaryTitle,
                    metadataTrackingService = item.service,
                    scoreText = scoreText,
                )
                else -> model
            }
        }
    }
}

/** How many of the first row the browse hero shows (`prepareBrowseDiscoverItems`). */
private const val HERO_LOGO_ITEMS = 6

private enum class CacheRestoreResult {
    EMPTY,
    PARTIAL,
    COMPLETE,
}

private data class DiscoverRequest(
    val service: ScrobblerService,
    val category: String?,
    val query: String,
    val refreshVersion: Int,
    val isEnabled: Boolean,
    val isMoreEnabled: Boolean,
    val groupTab: BrowseGroupTab,
) {
    fun shouldLoad(): Boolean = isEnabled || query.isNotBlank()
}

private data class BrowseRecommendationPrefs(
    val isEnabled: Boolean,
    val isMoreEnabled: Boolean,
)
