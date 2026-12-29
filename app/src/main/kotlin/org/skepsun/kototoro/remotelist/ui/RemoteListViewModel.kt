package org.skepsun.kototoro.remotelist.ui

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.list.ui.ListDisplaySection
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.exceptions.resolve.CaptchaAutoResolveCoordinator
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.nav.resolveContentListSourceName
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource
import org.skepsun.kototoro.core.model.distinctById
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.withOverride
import org.skepsun.kototoro.core.nav.ContentIntent
import org.skepsun.kototoro.core.parser.ContentActionRepository
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.core.util.ext.MutableEventFlow
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.core.util.ext.findCloudFlareException
import org.skepsun.kototoro.core.util.ext.getCauseUrl
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourceAvailabilityRepository
import org.skepsun.kototoro.explore.data.classifyAvailability
import org.skepsun.kototoro.explore.domain.ExploreRepository
import org.skepsun.kototoro.filter.ui.FilterCoordinator
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.ui.ContentListViewModel
import org.skepsun.kototoro.list.ui.ContentActionHostRequest
import org.skepsun.kototoro.list.ui.model.ButtonFooter
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingFooter
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.toErrorFooter
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.sourcescore.SourceProbeGate
import org.skepsun.kototoro.sourcescore.SourceProbeSubject
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.details.domain.DetailsLoadUseCase
import org.skepsun.kototoro.details.domain.DetailsRequest
import org.skepsun.kototoro.parsers.model.Content

import org.skepsun.kototoro.parsers.util.sizeOrZero
import javax.inject.Inject

private const val FILTER_MIN_INTERVAL = 250L
private const val RemoteListPaginationLogTag = "RemoteListPagination"

@HiltViewModel
open class RemoteListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    mangaRepositoryFactory: ContentRepository.Factory,
    final override val filterCoordinator: FilterCoordinator,
    settings: AppSettings,
    protected val mangaListMapper: ContentListMapper,
    private val exploreRepository: ExploreRepository,
    sourcesRepository: ContentSourcesRepository,
    private val sourceAvailabilityRepository: SourceAvailabilityRepository,
    mangaDataRepository: ContentDataRepository,
    private val captchaAutoResolveCoordinator: CaptchaAutoResolveCoordinator,
    private val detailsLoadUseCase: DetailsLoadUseCase,
    @LocalStorageChanges localStorageChanges: SharedFlow<LocalContent?>,
    private val favouritesRepository: FavouritesRepository,
    private val probeTracker: SourceProbeTracker,
) : ContentListViewModel(settings, mangaDataRepository, localStorageChanges), FilterCoordinator.Owner {

    override fun displaySection() = ListDisplaySection.SEARCH

    private val initialSource = resolveInitialSource(savedStateHandle)

    /** Tablet filter drawer and preview card; kept here so they survive opening details. */
    val panels = org.skepsun.kototoro.search.ui.SearchPanelsController(
        savedStateHandle,
        settings.isTabletListFilterPanelDefaultOpen,
    )
    val isRandomLoading = MutableStateFlow(false)
    val onOpenContent = MutableEventFlow<Content>()
    val onSourceBroken = MutableEventFlow<Unit>()

    protected val repository = mangaRepositoryFactory.create(initialSource)
    val source: org.skepsun.kototoro.parsers.model.ContentSource = repository.source
    private val mangaList = MutableStateFlow<List<Content>?>(null)
    private val hasNextPage = MutableStateFlow(false)
    private val listError = MutableStateFlow<Throwable?>(null)
    private var loadingJob: Job? = null
    private var randomJob: Job? = null
    private var contentActionJob: Job? = null
    private var lastLoadedPageIndex: Int = -1
    private val directPageRepository = (repository as? ParserContentRepository)?.takeIf {
        it.supportsDirectListPages
    }
    val supportsPageJump: Boolean get() = directPageRepository != null
    private val directPageWindow = DirectPageWindow()
    private var directPageFilter: FilterCoordinator.Snapshot? = null
    private val _directPagePosition = MutableStateFlow(DirectPagePosition())
    internal val directPagePosition = _directPagePosition.asStateFlow()
    private val _previousPageUnavailable = MutableEventFlow<Unit>()
    internal val previousPageUnavailable = _previousPageUnavailable
    private val _pageJumpEvent = MutableEventFlow<Boolean>()
    val pageJumpEvent = _pageJumpEvent

    fun jumpToPage(page: Int) {
        if (!supportsPageJump || page <= 0 || loadingJob?.isActive == true) return
        loadList(filterCoordinator.snapshot(), append = false, jumpPage = page)
    }

    fun loadPreviousPage() {
        val page = directPageWindow.previousPage ?: return
        val filter = filterCoordinator.snapshot()
        if (directPageFilter != filter || mangaList.value.isNullOrEmpty()) return
        loadList(filter, append = false, previousPage = page)
    }

    override val content = combine(
        combine(
            mangaList,
            settings.observeAsFlow(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) { globalTagBlacklist },
        ) { list, blacklistedTags ->
            list?.skipNsfwIfNeeded()?.let(GlobalTagBlacklist(blacklistedTags)::filter)
        },
        observeListModeWithTriggers(),
        listError,
        hasNextPage,
        selectedGroupTab, // Adding these to match the base class requirement if creating a new combine
        selectedSourceTags, // but RemoteListViewModel might not use them.
        settings.observeAsFlow(AppSettings.KEY_BROWSE_HIDE_IN_LIBRARY) { isBrowseHideInLibrary },
        // Favouriting or un-favouriting a title re-evaluates the hidden set without reloading the page.
        favouritesRepository.observeFavouriteBadgeChanges().onStart { emit(Unit) },
        // Wait, RemoteListViewModel overrides `content`. The error was:
        // Cannot infer type for this parameter. Specify it explicitly.
    ) { values: Array<Any?> ->
        val loaded = values[0] as List<Content>?
        val mode = values[1] as ListMode
        val error = values[2] as Throwable?
        val hasNext = values[3] as Boolean
        val hideInLibrary = values[6] as Boolean && !source.isLocal
        val list = if (hideInLibrary) loaded?.withoutLibraryTitles() else loaded

        buildList(list?.size?.plus(2) ?: 2) {
            when {
                list.isNullOrEmpty() && error != null -> add(
                    error.toErrorState(
                        canRetry = true,
                        secondaryAction = if (error.getCauseUrl().isNullOrEmpty()) 0 else R.string.open_in_browser,
                    ),
                )

                list == null -> add(LoadingState)
                // Everything loaded so far is already in the library: keep paging instead of showing "nothing here".
                list.isEmpty() && !loaded.isNullOrEmpty() && hasNext -> add(LoadingFooter())
                list.isEmpty() -> add(createEmptyState(canResetFilter = filterCoordinator.isFilterApplied))
                else -> {
                    mapContentList(this, list, mode)
                    when {
                        error != null -> add(error.toErrorFooter())
                        hasNext -> add(LoadingFooter())
                        else -> getFooter()?.let(::add)
                    }
                }
            }
            onBuildList(this)
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, listOf(LoadingState))

    init {
        filterCoordinator.observe()
            .debounce(FILTER_MIN_INTERVAL)
            .onEach { filterState ->
                Log.d(
                    RemoteListPaginationLogTag,
                    "filterChanged source=${source.name} cancelActive=${loadingJob?.isActive == true}",
                )
                loadingJob?.cancelAndJoin()
                mangaList.value = null
                lastLoadedPageIndex = -1
                directPageWindow.reset()
                directPageFilter = null
                _directPagePosition.value = directPageWindow.position()
                loadList(filterState, false)
            }.catch { error ->
                listError.value = error
            }.launchIn(viewModelScope)

        launchJob(Dispatchers.Default) {
            sourcesRepository.trackUsage(source)
        }

    }

    override fun onRefresh() {
        Log.d(
            RemoteListPaginationLogTag,
            "refresh source=${source.name} current=${mangaList.value.sizeOrZero()} hasNext=${hasNextPage.value}",
        )
        loadingJob?.cancel()
        lastLoadedPageIndex = -1
        loadList(filterCoordinator.snapshot(), append = false)
    }

    override fun onRetry() {
        Log.d(
            RemoteListPaginationLogTag,
            "retry source=${source.name} append=${!mangaList.value.isNullOrEmpty()} " +
                "current=${mangaList.value.sizeOrZero()} hasNext=${hasNextPage.value} error=${listError.value != null}",
        )
        loadList(filterCoordinator.snapshot(), append = !mangaList.value.isNullOrEmpty())
    }

    override fun onContentClick(content: Content): Boolean {
        val actionRepository = repository as? ContentActionRepository
        val isAction = actionRepository?.isAction(content) == true
        Log.d(
            RemoteListPaginationLogTag,
            "contentClick source=${source.name} repository=${repository::class.simpleName} " +
                "sourceDataLength=${content.sourceData?.length ?: 0} isAction=$isAction",
        )
        if (actionRepository == null || !isAction) return false
        val requiresActivityHost = actionRepository.requiresActivityHost(content)
        Log.d(
            RemoteListPaginationLogTag,
            "contentClick source=${source.name} requiresActivityHost=$requiresActivityHost",
        )
        if (requiresActivityHost) {
            onContentActionHostRequest.call(
                ContentActionHostRequest { onComplete ->
                    executeContentAction(actionRepository, content, onComplete)
                },
            )
            return true
        }
        executeContentAction(actionRepository, content)
        return true
    }

    suspend fun loadPreviewDetails(item: ContentListModel): Content {
        return kotlinx.coroutines.withContext(Dispatchers.Default) {
            detailsLoadUseCase(ContentIntent.of(item.manga), force = false, request = DetailsRequest.Details)
                .first { it.isLoaded }
                .toContent()
                .withOverride(item.override)
        }
    }

    private fun executeContentAction(
        actionRepository: ContentActionRepository,
        content: Content,
        onComplete: () -> Unit = {},
    ) {
        if (contentActionJob?.isActive == true) return
        contentActionJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { actionRepository.executeAction(content) }
                .onSuccess { result ->
                    val message = result?.message?.takeIf { it.isNotBlank() }
                    if (message != null) onContentMessage.call(message)
                    if (result != null) onRefresh()
                }
                .onFailure(errorEvent::call)
            onComplete()
        }
    }

    fun loadNextPage() {
        val hasNext = hasNextPage.value
        val error = listError.value
        Log.d(
            RemoteListPaginationLogTag,
            "loadNextPage source=${source.name} hasNext=$hasNext error=${error?.javaClass?.simpleName} " +
                "current=${mangaList.value.sizeOrZero()} loadingActive=${loadingJob?.isActive == true}",
        )
        if (hasNext && error == null) {
            loadList(filterCoordinator.snapshot(), append = true)
        }
    }

    // A committed data change must trigger a fresh query even when an older load is still active.
    protected suspend fun reloadListAfterCurrentLoad() {
        loadingJob?.join()
        loadList(filterCoordinator.snapshot(), append = false).join()
    }

    protected fun loadList(
        filterState: FilterCoordinator.Snapshot,
        append: Boolean,
        jumpPage: Int? = null,
        previousPage: Int? = null,
    ): Job {
        loadingJob?.let {
            if (it.isActive) {
                Log.d(
                    RemoteListPaginationLogTag,
                    "loadList skipActive source=${source.name} append=$append current=${mangaList.value.sizeOrZero()}",
                )
                return it
            }
        }
        val direct = directPageRepository
        // Direct-page window and filter updates are committed on the same dispatcher.
        return launchLoadingJob(if (direct == null) Dispatchers.Default else Dispatchers.Main) {
            val pagingMode = if (direct != null) ContentRepository.ListPagingMode.PAGE_INDEX else repository.listPagingMode
            val updatesAvailability = jumpPage == null && previousPage == null && shouldUpdateSourceAvailability(append) &&
                (direct == null || directPageWindow.requestedPage(append = false, jumpPage = null) == 1)
            var autoResolveAttempted = false
            while (true) {
                try {
                    if (direct != null && append && directPageFilter != filterState) return@launchLoadingJob
                    if (jumpPage == null && previousPage == null) listError.value = null
                    val offsetOrPageIndex = when (pagingMode) {
                        ContentRepository.ListPagingMode.OFFSET -> if (append) mangaList.value.sizeOrZero() else 0
                        ContentRepository.ListPagingMode.PAGE_INDEX -> {
                            if (direct != null) (previousPage ?: directPageWindow.requestedPage(append, jumpPage)) - 1
                            else if (append) lastLoadedPageIndex + 1 else 0
                        }
                    }
                    Log.d(
                        RemoteListPaginationLogTag,
                        "loadList start source=${source.name} append=$append mode=${repository.listPagingMode} " +
                            "offsetOrPage=$offsetOrPageIndex current=${mangaList.value.sizeOrZero()} " +
                            "lastLoadedPage=$lastLoadedPageIndex",
                    )
                    val filter = adjustListFilter(filterState.listFilter)
                    val firstUnfilteredBatch = !append && jumpPage == null && previousPage == null &&
                        !filterCoordinator.isFilterApplied && !source.isLocal
                    val fetchList: suspend () -> List<Content> = {
                        if (direct != null) {
                            withContext(Dispatchers.Default) {
                                direct.getDirectListPage(offsetOrPageIndex + 1, filterState.sortOrder, filter)
                            }
                        } else {
                            repository.getList(offsetOrPageIndex, filterState.sortOrder, filter)
                        }
                    }
                    val list = if (firstUnfilteredBatch) {
                        val origin = if (SourceProbeGate.canMarkUserRequest(settings, source.isNsfw())) {
                            ProbeOrigin.User
                        } else {
                            null
                        }
                        probeTracker.measure(
                            subject = repository as? SourceProbeSubject,
                            op = SourceOp.SEARCH,
                            origin = origin,
                            success = { result: List<Content> ->
                                if (result.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
                            },
                        ) { fetchList() }
                    } else {
                        fetchList()
                    }
                    if (direct != null) {
                        ensureActive()
                        if (filterState != filterCoordinator.snapshot()) return@launchLoadingJob
                    }
                    if (previousPage != null) {
                        val current = mangaList.value.orEmpty()
                        val added = newDirectPageItems(current, list, Content::id)
                        directPageWindow.acceptPrevious(previousPage, added.map(Content::id))
                        _directPagePosition.value = directPageWindow.position()
                        if (added.isNotEmpty()) {
                            // The collection uses work IDs as lazy item keys, keeping the currently
                            // visible card anchored when earlier results are inserted above it.
                            mangaList.value = added + current
                        } else {
                            _previousPageUnavailable.call(Unit)
                        }
                        return@launchLoadingJob
                    }
                    if (jumpPage != null && list.isEmpty()) {
                        _pageJumpEvent.call(false)
                        return@launchLoadingJob
                    }
                    listError.value = null
                    if (list.isNotEmpty()) {
                        // Any successful non-empty page (filtered or appended too) proves the source works.
                        if (!source.isLocal) sourceAvailabilityRepository.markAvailable(source)
                    } else if (updatesAvailability) {
                        // An empty page only counts against the source for an unfiltered first page.
                        sourceAvailabilityRepository.markEmpty(source)
                    }
                    val prevList = mangaList.value.orEmpty()
                    Log.d(
                        RemoteListPaginationLogTag,
                        "loadList result source=${source.name} append=$append fetched=${list.size} prev=${prevList.size}",
                    )
                    if (!append) {
                        mangaList.value = list.distinctById()
                        if (pagingMode == ContentRepository.ListPagingMode.PAGE_INDEX && list.isNotEmpty()) {
                            lastLoadedPageIndex = offsetOrPageIndex
                        }
                    } else if (list.isNotEmpty()) {
                        mangaList.value = (prevList + list).distinctById()
                        if (pagingMode == ContentRepository.ListPagingMode.PAGE_INDEX) {
                            lastLoadedPageIndex = offsetOrPageIndex
                        }
                    }
                    if (direct != null && (list.isNotEmpty() || !append)) {
                        val addedIds = if (append) {
                            val existingIds = prevList.mapTo(HashSet(), Content::id)
                            mangaList.value.orEmpty().mapNotNull { it.id.takeUnless(existingIds::contains) }
                        } else {
                            mangaList.value.orEmpty().map(Content::id)
                        }
                        directPageWindow.accept(offsetOrPageIndex + 1, append, addedIds)
                        directPageFilter = filterState
                        _directPagePosition.value = directPageWindow.position()
                    }
                    hasNextPage.value = when (pagingMode) {
                        ContentRepository.ListPagingMode.OFFSET -> if (append) {
                            prevList != mangaList.value
                        } else {
                            list.size > prevList.size || hasNextPage.value
                        }
                        ContentRepository.ListPagingMode.PAGE_INDEX -> list.isNotEmpty() &&
                            (direct == null || directPageWindow.canContinue(offsetOrPageIndex + 1, !append || prevList != mangaList.value))
                    }
                    Log.d(
                        RemoteListPaginationLogTag,
                        "loadList applied source=${source.name} append=$append total=${mangaList.value.sizeOrZero()} " +
                            "hasNext=${hasNextPage.value} lastLoadedPage=$lastLoadedPageIndex",
                    )
                    if (jumpPage != null) _pageJumpEvent.call(true)
                    return@launchLoadingJob
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (jumpPage != null || previousPage != null) {
                        ensureActive()
                        if (filterState == filterCoordinator.snapshot()) {
                            if (previousPage != null) _previousPageUnavailable.call(Unit) else _pageJumpEvent.call(false)
                        }
                        return@launchLoadingJob
                    }
                    Log.d(
                        RemoteListPaginationLogTag,
                        "loadList error source=${source.name} append=$append current=${mangaList.value.sizeOrZero()} " +
                            "error=${e.javaClass.simpleName}: ${e.message}",
                    )
                    val cloudFlareException = e.findCloudFlareException() as? CloudFlareProtectedException
                    if (!autoResolveAttempted && !append && cloudFlareException != null) {
                        autoResolveAttempted = true
                        Log.i(
                            RemoteListPaginationLogTag,
                            "loadList auto-resolve source=${source.name}",
                        )
                        if (captchaAutoResolveCoordinator.resolveInBackground(
                                cloudFlareException.source,
                                cloudFlareException,
                            )) {
                            continue
                        }
                    }
                    e.printStackTraceDebug()
                    listError.value = e
                    if (updatesAvailability) {
                        sourceAvailabilityRepository.setAvailability(source, classifyAvailability(e))
                    }
                    if (!mangaList.value.isNullOrEmpty()) {
                        errorEvent.call(e)
                    }
                    hasNextPage.value = false
                    return@launchLoadingJob
                }
            }
        }.also { loadingJob = it }
    }

    private fun shouldUpdateSourceAvailability(append: Boolean): Boolean {
        return !append && !filterCoordinator.isFilterApplied && !source.isLocal
    }

    protected open fun createEmptyState(canResetFilter: Boolean) = EmptyState(
        icon = R.drawable.ic_empty_common,
        textPrimary = R.string.nothing_found,
        textSecondary = 0,
        actionStringRes = if (canResetFilter) R.string.reset_filter else 0,
    )

    protected open fun resolveInitialSource(savedStateHandle: SavedStateHandle): ParserContentSource {
        // consumePending: this is the LAST consumer on the creation path (the gate and the
        // filter coordinator peek first), so it must clear the process-wide hand-off.
        val sourceName = resolveContentListSourceName(savedStateHandle, consumePending = true)
        return ContentSource(sourceName)
    }

    private suspend fun List<Content>.withoutLibraryTitles(): List<Content> {
        val categories = favouritesRepository.getCategoriesIds(map { it.id })
        return filter { categories[it.id].isNullOrEmpty() }
    }

    protected open suspend fun onBuildList(list: MutableList<ListModel>) = Unit

    /** Narrows the filter sent to the repository without changing what the user selected. */
    protected open fun adjustListFilter(filter: ContentListFilter): ContentListFilter = filter

    protected open suspend fun mapContentList(
        destination: MutableCollection<in ListModel>,
        manga: Collection<Content>,
        mode: ListMode
    ) = mangaListMapper.toListModelList(destination, manga, mode)

    protected open fun getFooter(): ButtonFooter? {
        val filter = filterCoordinator.snapshot().listFilter
        val hasQuery = !filter.query.isNullOrEmpty()
        val hasAuthor = !filter.author.isNullOrEmpty()
        val isOneTag = filter.tags.size == 1
        return if ((hasQuery xor isOneTag xor hasAuthor) && !(hasQuery && isOneTag && hasAuthor)) {
            ButtonFooter(R.string.global_search)
        } else {
            null
        }
    }

    fun openRandom() {
        if (randomJob?.isActive == true) {
            return
        }
        randomJob = launchLoadingJob(Dispatchers.Default) {
            isRandomLoading.value = true
            val manga = exploreRepository.findRandomContent(source, 16)
            onOpenContent.call(manga)
            isRandomLoading.value = false
        }
    }
}
