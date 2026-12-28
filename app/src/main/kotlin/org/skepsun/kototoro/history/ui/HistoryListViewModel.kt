package org.skepsun.kototoro.history.ui

import org.skepsun.kototoro.list.ui.ListDisplaySection
import android.content.Context
import android.text.format.DateFormat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.getTitle
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.prefs.observeAsStateFlow
import org.skepsun.kototoro.core.ui.util.ReversibleAction
import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.core.util.ext.calculateTimeAgo
import org.skepsun.kototoro.core.util.ext.call
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.history.domain.HistoryListQuickFilter
import org.skepsun.kototoro.history.domain.HistoryEmptyStateKind
import org.skepsun.kototoro.history.domain.historyEmptyStateKind
import org.skepsun.kototoro.history.domain.MarkAsReadUseCase
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.list.domain.toCriteria
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.domain.QuickFilterListener
import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.list.ui.ContentListViewModel
import org.skepsun.kototoro.list.ui.model.CollapsibleListHeader
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.InfoModel
import org.skepsun.kototoro.list.ui.model.ListHeader
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.parsers.model.Content
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.skepsun.kototoro.history.domain.HistoryCalendarDate
import org.skepsun.kototoro.history.domain.HistoryPeriodGroup
import org.skepsun.kototoro.history.domain.historyPeriodGroup
import javax.inject.Inject
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.domain.model.LocalContent
import kotlinx.coroutines.flow.SharedFlow
import org.skepsun.kototoro.core.jsonsource.SourceGroupManager
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import org.skepsun.kototoro.space.ui.SpaceBindableViewModel
import org.skepsun.kototoro.space.ui.scopedToSpace
import org.skepsun.kototoro.stats.data.StatsRepository
import org.skepsun.kototoro.stats.domain.StatsDashboard
import org.skepsun.kototoro.stats.domain.StatsPeriod
import org.skepsun.kototoro.search.domain.LibrarySearchQueries
import org.skepsun.kototoro.search.domain.LibrarySearchScope

private const val PAGE_SIZE = 32
private const val KEY_COLLAPSED_GROUPS = "history_collapsed_groups"
private const val KEY_BYPASSED_SOURCE_PRESET = "history_bypassed_source_preset"

internal data class HistorySourcePresetFilter(
    val preset: SourcePreset? = null,
    val bypassedPresetId: Long? = null,
) {
    val sources: Set<String>? get() = preset?.takeUnless { it.id == bypassedPresetId }?.sources
    val isBypassed: Boolean get() = preset != null && preset.id == bypassedPresetId
}

/** The History header's note about the language preset; only exists while the preset hides something. */
data class HistorySourcePresetNotice(
    val presetTitle: String,
    val hiddenCount: Int,
    val isBypassed: Boolean,
)

/**
 * The language preset narrows History like every library page, but it is picked in the overflow menu
 * (or fixed in settings when its filter is hidden), so nothing on the page shows that it hides entries,
 * while "Continue reading" still opens them. Say so only when it hides at least one entry.
 */
internal fun historySourcePresetNotice(
    rows: List<org.skepsun.kototoro.history.domain.library.HistoryCardEntry>,
    filter: HistorySourcePresetFilter,
): HistorySourcePresetNotice? {
    val preset = filter.preset ?: return null
    val hidden = rows.count { it.sourceName !in preset.sources }
    return if (hidden == 0) null else HistorySourcePresetNotice(preset.title, hidden, filter.isBypassed)
}

/**
 * Gate for the history page's secondary header read. [dashboard] is subscribed once, when
 * [listReady] first reports that the list has data — two full-library readers on the cold
 * path only compete for the same SQLite page cache. The gate opens once and stays open, so
 * later list refreshes do not re-run the dashboard: it keeps refreshing off its own table
 * invalidations.
 */
internal fun observeStatsSummary(
    isEnabled: Flow<Boolean>,
    listReady: Flow<Boolean>,
    dashboard: () -> Flow<StatsDashboard>,
): Flow<StatsDashboard?> = isEnabled.flatMapLatest { enabled ->
    if (!enabled) {
        flowOf(null)
    } else {
        listReady
            .filter { it }
            .take(1)
            .flatMapLatest { dashboard() }
    }
}

private data class HistoryUiParams(
    val order: ListSortOrder,
    val filters: Set<ListFilterOption>,
    val effectiveFilters: Set<ListFilterOption>,
    val grouped: Boolean,
    val mode: ListMode,
    val incognito: Boolean,
    val groupTab: BrowseGroupTab,
    val sourceTags: Set<SourceTag>,
    val presetSources: Set<String>?,
    val spaceId: SpaceId?,
    val query: String,
)

@HiltViewModel
class HistoryListViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: HistoryRepository,
    settings: AppSettings,
    private val mangaListMapper: ContentListMapper,
    private val favouritesRepository: FavouritesRepository,
    private val markAsReadUseCase: MarkAsReadUseCase,
    private val quickFilter: HistoryListQuickFilter,
    private val globalFavoritesState: org.skepsun.kototoro.favourites.domain.GlobalFavoritesState,
    private val dataRepository: ContentDataRepository,
    @LocalStorageChanges localStorageChanges: SharedFlow<LocalContent?>,
    private val sourcePresetsRepository: org.skepsun.kototoro.explore.data.SourcePresetsRepository,
    private val statsRepository: StatsRepository,
    private val historyLibrarySnapshotStore: org.skepsun.kototoro.history.domain.library.HistoryLibrarySnapshotStore,
    private val historyCardMapper: org.skepsun.kototoro.history.domain.library.HistoryCardMapper,
    private val spaceContentPolicy: org.skepsun.kototoro.space.domain.SpaceContentPolicy,
    private val librarySearchQueries: LibrarySearchQueries,
    private val savedStateHandle: SavedStateHandle,
    spaceBrowseScope: SpaceBrowseScope,
) : ContentListViewModel(settings, dataRepository, localStorageChanges), QuickFilterListener, SpaceBindableViewModel {
    private val spaceBinding = spaceBrowseScope.createBinding(viewModelScope + Dispatchers.Default)

    override val isFilterBarVisible = MutableStateFlow(true)
    private val activeSpaceScope = spaceBinding.spaceId

    override val currentGroupTab = globalFavoritesState.selectedGroupTab.scopedToSpace(
        spaceGroupTab = spaceBinding.groupTab,
        coroutineScope = viewModelScope + Dispatchers.Default,
    )
    override fun bindSpace(spaceId: SpaceId?) = spaceBinding.bindSpace(spaceId)
    override val currentSourceTags = globalFavoritesState.selectedSourceTags

    override fun setSelectedGroupTab(tab: BrowseGroupTab) {
        globalFavoritesState.setSelectedGroupTab(tab)
    }

    override fun setSelectedSourceTags(tags: Set<SourceTag>) {
        globalFavoritesState.setSelectedSourceTags(tags)
    }

    private val sortOrder: StateFlow<ListSortOrder> = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.IO,
        key = AppSettings.KEY_HISTORY_ORDER,
        valueProducer = { historySortOrder },
    )

    override fun displaySection() = ListDisplaySection.HISTORY

    override val listMode = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        keys = AppSettings.listModeKeysOf(ListDisplaySection.HISTORY),
        valueProducer = { listModeOf(ListDisplaySection.HISTORY) },
    )

    private val isGroupingEnabled = settings.observeAsFlow(
        key = AppSettings.KEY_HISTORY_GROUPING,
        valueProducer = { isHistoryGroupingEnabled },
    ).combine(sortOrder) { g, s ->
        g && s.isGroupingSupported()
    }

    val isStatsEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_STATS_ENABLED,
        valueProducer = { isStatsEnabled },
    )

    /** One cold-start read shared by list derivation and quick-filter metadata. */
    private val historySnapshot = historyLibrarySnapshotStore.observe()
        .onEach(quickFilter::acceptSnapshot)
        .shareIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, replay = 1)

    /**
     * Whether the history snapshot holds anything at all, before filters narrow it. Feeds the empty
     * state: "nothing matches your filters" is only true when there was history to hide.
     */
    private val hasAnyHistory: StateFlow<Boolean> = historySnapshot
        .map { it.rows.isNotEmpty() }
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

    val headerQuickFilter: StateFlow<QuickFilter?> = combine(
        quickFilter.appliedOptions,
        // Re-emit when the quick-filter visibility toggle changes so the flatMapLatest
        // below re-evaluates against the fresh setting (hides/shows the inline bar).
        settings.observeAsFlow(AppSettings.KEY_QUICK_FILTER) { isQuickFilterEnabled },
    ) { filters, _ -> filters }
        .flatMapLatest { selectedOptions ->
            flow {
                if (!settings.isQuickFilterEnabled) {
                    emit(null)
                    return@flow
                }
                emit(quickFilter.filterItem(selectedOptions))
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    /** Text typed in the overlay's "History" tab; narrows the derived rows in memory. */
    val libraryQuery: StateFlow<String> = librarySearchQueries.query(LibrarySearchScope.HISTORY)

    fun clearLibraryQuery() = librarySearchQueries.clear(LibrarySearchScope.HISTORY)

    private val bypassedPresetId = savedStateHandle.getStateFlow<Long?>(KEY_BYPASSED_SOURCE_PRESET, null)

    internal val sourcePresetFilter = combine(
        settings.observeAsFlow(AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID) { activeSourcePresetId }
            .flatMapLatest { id ->
                if (id == -1L) flowOf(null)
                else sourcePresetsRepository.observe(id)
            },
        bypassedPresetId,
        ::HistorySourcePresetFilter,
    ).stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, HistorySourcePresetFilter())

    internal val sourcePresetNotice: StateFlow<HistorySourcePresetNotice?> =
        combine(historySnapshot, sourcePresetFilter) { snapshot, filter ->
            historySourcePresetNotice(snapshot.rows, filter)
        }.distinctUntilChanged()
            .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    fun toggleSourcePresetForHistory() {
        val filter = sourcePresetFilter.value
        savedStateHandle[KEY_BYPASSED_SOURCE_PRESET] = if (filter.isBypassed) null else filter.preset?.id
    }

    private val uiParams = combine(
        sortOrder,
        quickFilter.appliedOptions,
        isGroupingEnabled,
        observeListModeWithTriggers(),
        settings.observeAsFlow(AppSettings.KEY_INCOGNITO_MODE) { isIncognitoModeEnabled },
        this.currentGroupTab,
        this.currentSourceTags,
        sourcePresetFilter.map { it.sources }.distinctUntilChanged(),
        settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled },
        activeSpaceScope,
        libraryQuery,
    ) { values: Array<Any?> ->
        val order = values[0] as ListSortOrder
        val filters = values[1] as Set<ListFilterOption>
        val grouped = values[2] as Boolean
        val mode = values[3] as ListMode
        val incognito = values[4] as Boolean
        val groupTab = values[5] as BrowseGroupTab
        val sourceTags = values[6] as Set<SourceTag>
        @Suppress("UNCHECKED_CAST")
        val presetSources = values[7] as Set<String>?
        val skipNsfw = values[8] as Boolean
        val spaceId = values[9] as? SpaceId
        HistoryUiParams(
            order = order,
            filters = filters,
            effectiveFilters = if (skipNsfw) filters + ListFilterOption.SFW else filters,
            grouped = grouped,
            mode = mode,
            incognito = incognito,
            groupTab = groupTab,
            sourceTags = sourceTags,
            presetSources = presetSources,
            spaceId = spaceId,
            query = values[10] as String,
        )
    }.distinctUntilChanged()

    /**
     * The derived rows (history-updates-feed komikku-alignment Phase H4):
     * snapshot -> in-memory derivation. Derived once here and re-used by the
     * content builder and the removal/navigation index, so switching the sort
     * order, a filter, the tab or the space never re-queries the database.
     */
    private val derivedRows: StateFlow<List<org.skepsun.kototoro.history.domain.library.HistoryCardEntry>?> =
        combine(
            historySnapshot,
            uiParams,
        ) { snapshot, params ->
            val space = params.spaceId?.let { spaceId ->
                org.skepsun.kototoro.history.domain.library.HistoryLibraryDeriver.SpaceScope(
                    allowedTypes = spaceContentPolicy.allowedTypes(spaceId),
                    classifiedTypes = org.skepsun.kototoro.space.domain.BuiltInSpaces.contexts
                        .flatMapTo(LinkedHashSet()) { context -> context.allowedContentTypes },
                    allowedSources = spaceContentPolicy.allowedSourceNames(spaceId),
                )
            }
            org.skepsun.kototoro.history.domain.library.HistoryLibraryDeriver.derive(
                org.skepsun.kototoro.history.domain.library.HistoryLibraryDeriver.Input(
                    snapshot = snapshot,
                    order = params.order,
                    filters = params.effectiveFilters.toCriteria(),
                    excludedNsfw = settings.isHistoryExcludeNsfw || params.effectiveFilters != params.filters,
                    groupTab = params.groupTab,
                    sourceTags = params.sourceTags,
                    presetSources = params.presetSources,
                    space = space,
                    query = params.query,
                ),
            )
        }.mapLatest { derived ->
            derived.visibleRows
        }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    private val rowsByUiId: Map<Long, org.skepsun.kototoro.history.domain.library.HistoryCardEntry>
        get() = derivedRows.value.orEmpty().associateBy(
            org.skepsun.kototoro.history.domain.library.HistoryCardEntry::uiId,
        )

    /** What the date labels depend on besides the data; refreshed when the page resumes. */
    private val dateEnvironment = MutableStateFlow(currentDateEnvironment())

    private val collapsedGroups: StateFlow<ArrayList<String>> =
        savedStateHandle.getStateFlow(KEY_COLLAPSED_GROUPS, ArrayList())

    private val listing: StateFlow<HistoryListing?> = combine(
        derivedRows,
        uiParams,
        settings.observeAsFlow(AppSettings.KEY_PROGRESS_INDICATORS) { progressIndicatorMode },
        hasAnyHistory,
        dateEnvironment,
    ) { rows, params, progressMode, hasAnyHistory, _ ->
        // A real empty snapshot clears obsolete selections. The initial load must not.
        rows?.let { buildListing(it, params, progressMode, hasAnyHistory) }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    /**
     * The one and only history list: derived rows mapped to cards, with the
     * order-aware date headers (grouping on) and the incognito banner. The
     * paging chain (Pager + per-page aggregate resolution + insertSeparators)
     * is gone; the snapshot store is Room-invalidation driven, so refreshes
     * are implicit.
     */
    override val content: StateFlow<List<ListModel>> = combine(listing, collapsedGroups) { listing, collapsed ->
        listing?.toListModels(collapsed.toSet()) ?: listOf(LoadingState)
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState))

    /** Every card of the current result, including those inside folded groups. */
    val allCards: StateFlow<List<ContentListModel>?> = listing
        .map { it?.cards }
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    fun toggleGroup(groupId: String) {
        val current = collapsedGroups.value
        savedStateHandle[KEY_COLLAPSED_GROUPS] = ArrayList(
            if (groupId in current) current - groupId else current + groupId,
        )
    }

    /** Picks up a new day, time zone, locale or 12/24 h setting. */
    fun refreshDateEnvironment() {
        dateEnvironment.value = currentDateEnvironment()
    }

    private fun currentDateEnvironment() = listOf(
        LocalDate.now(),
        ZoneId.systemDefault(),
        DateFormat.is24HourFormat(appContext),
        appContext.resources.configuration.locales,
    )

    /**
     * Reading statistics summary shown at the top of the history page. Secondary to the
     * list, so it starts once the cards exist: the dashboard walks every reading session of
     * the week and resolves each work in it, which on a cold page would otherwise compete
     * with the history snapshot for the same SQLite page cache and cores.
     */
    val statsSummary: StateFlow<StatsDashboard?> = observeStatsSummary(
        isEnabled = isStatsEnabled,
        listReady = content.map { it.firstOrNull() !is LoadingState },
        dashboard = { statsRepository.observeDashboard(StatsPeriod.WEEK) },
    ).stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

    /** Nothing to re-query: the snapshot is Room-invalidation driven. */
    override fun onRefresh() = Unit

    override fun onRetry() = Unit

    override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) {
        quickFilter.setFilterOption(option, isApplied)
    }

    override fun toggleFilterOption(option: ListFilterOption) {
        quickFilter.toggleFilterOption(option)
    }

    override fun clearFilter() {
        clearLibraryQuery()
        quickFilter.clearFilter()
    }

    /**
     * The empty state's "reset filter": clears everything that can make the
     * list empty (quick-filter options, the typed query, source tags, and the
     * group tab unless the current space scopes it), like the favourites page.
     */
    fun resetFilters() {
        clearFilter()
        sourcePresetFilter.value.preset?.let { savedStateHandle[KEY_BYPASSED_SOURCE_PRESET] = it.id }
        // Not GlobalFavoritesState.resetFilters: that also drops the favourites
        // page's own quick filter.
        globalFavoritesState.clearSourceTags()
        if (activeSpaceScope.value == null) {
            globalFavoritesState.clearSelectedGroupTab()
        }
    }

    fun clearHistory(minDate: Instant?) {
        launchJob(Dispatchers.Default) {
            val stringRes = if (minDate == null) {
                repository.clear()
                R.string.history_cleared
            } else {
                repository.deleteAfter(minDate.toEpochMilli())
                R.string.removed_from_history
            }
            onActionDone.call(ReversibleAction(stringRes, null))
        }
    }

    fun removeNotFavorite() {
        launchJob(Dispatchers.Default) {
            repository.deleteNotFavorite()
            onActionDone.call(ReversibleAction(R.string.removed_from_history, null))
        }
    }

    fun removeFromHistory(
        ids: Set<Long>,
        onRemoved: ((Int, ReversibleHandle) -> Unit)? = null,
    ) {
        if (ids.isEmpty()) {
            return
        }
        launchJob(Dispatchers.Default) {
            // the ui id is the derived row id; the delete path resolves the
            // owning work_history entity from the display manga id
            val mangaIds = ids.flatMapTo(LinkedHashSet()) { uiId ->
                val row = rowsByUiId[uiId]
                listOfNotNull(row?.displayMangaId ?: row?.anchorMangaId ?: uiId)
            }
            if (onRemoved != null) {
                val (count, undo) = repository.deleteSelection(mangaIds)
                onRemoved(count, undo)
                return@launchJob
            }
            val handle = repository.delete(mangaIds)
            onActionDone.call(ReversibleAction(R.string.removed_from_history, handle))
        }
    }

    fun markAsRead(items: Set<Content>, onChanged: ((Int) -> Unit)? = null) {
        launchLoadingJob(Dispatchers.Default) {
            if (onChanged == null) markAsReadUseCase(items)
            else markAsReadUseCase.markSelection(items, onChanged)
        }
    }

    fun setNsfw(mangaIds: Set<Long>, isNsfw: Boolean, onChanged: ((Int, ReversibleHandle) -> Unit)? = null) {
        if (mangaIds.isEmpty()) return
        launchJob(Dispatchers.Default) {
            val (count, undo) = dataRepository.setNsfw(mangaIds, isNsfw)
            onChanged?.invoke(count, undo)
        }
    }

    fun requestMoreItems() {
        // The static list has no prefetch: the whole snapshot is already loaded.
    }

    /**
     * Builds the static history list: quick-filter chip, incognito banner, the
     * order-aware groups (grouping on) with their cards, and the empty states.
     */
    private suspend fun buildListing(
        rows: List<org.skepsun.kototoro.history.domain.library.HistoryCardEntry>,
        params: HistoryUiParams,
        progressMode: org.skepsun.kototoro.core.prefs.ProgressIndicatorMode,
        hasAnyHistory: Boolean,
    ): HistoryListing {
        if (rows.isEmpty()) {
            val isNarrowed = params.filters.isNotEmpty() || params.groupTab != BrowseGroupTab.All ||
                params.sourceTags.isNotEmpty() || params.query.isNotEmpty() || params.presetSources != null
            val kind = historyEmptyStateKind(hasAnyHistory = hasAnyHistory, isNarrowed = isNarrowed)
            return HistoryListing(
                listOfNotNull(
                    quickFilter.filterItem(params.filters),
                    getEmptyState(kind),
                ),
            )
        }
        val cards = historyCardMapper.map(
            rows,
            org.skepsun.kototoro.history.domain.library.HistoryCardMapper.Slice(
                mode = params.mode,
                progressMode = progressMode,
            ),
        )
        val leading = ArrayList<ListModel>(2)
        quickFilter.filterItem(params.filters)?.let(leading::add)
        if (params.incognito) {
            leading += InfoModel(
                key = AppSettings.KEY_INCOGNITO_MODE,
                title = R.string.incognito_mode,
                text = R.string.incognito_mode_hint,
                icon = R.drawable.ic_incognito,
            )
        }
        val sections = when {
            !params.grouped -> listOf(HistorySection(header = null, cards = cards))
            params.order == ListSortOrder.LAST_READ ||
                params.order == ListSortOrder.LONG_AGO_READ -> periodSections(rows, cards, params.query.isEmpty())

            else -> headerSections(rows, cards, params.order)
        }
        return HistoryListing(leading, sections)
    }

    /** Foldable periods of the reading time. A text search keeps them open so that no match stays hidden. */
    private fun periodSections(
        rows: List<org.skepsun.kototoro.history.domain.library.HistoryCardEntry>,
        cards: List<ContentListModel>,
        isCollapsible: Boolean,
    ): List<HistorySection> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone).toCalendarDate()
        val updatedAt = rows.associate { it.uiId to it.updatedAt }
        return cards.groupBy { card ->
            val date = updatedAt[card.id]?.takeIf { it > 0L }
                ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toCalendarDate() }
            historyPeriodGroup(date, today)
        }.map { (group, groupCards) ->
            HistorySection(
                header = CollapsibleListHeader(
                    text = periodTitle(group),
                    isCollapsible = isCollapsible,
                    groupId = group.id,
                ),
                cards = groupCards,
            )
        }
    }

    private fun periodTitle(group: HistoryPeriodGroup): String = when (group) {
        HistoryPeriodGroup.LastSevenDays -> appContext.getString(R.string.history_group_last_7_days)
        is HistoryPeriodGroup.ThisMonth -> appContext.getString(R.string.this_month)
        is HistoryPeriodGroup.Month -> formatPeriod(LocalDate.of(group.year, group.month, 1), "LLLL")
        is HistoryPeriodGroup.Year -> formatPeriod(LocalDate.of(group.year, 1, 1), "y")
        HistoryPeriodGroup.Unknown -> appContext.getString(R.string.unknown)
    }

    private fun formatPeriod(date: LocalDate, skeleton: String): String {
        val locale = appContext.resources.configuration.locales[0]
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
    }

    private fun LocalDate.toCalendarDate() = HistoryCalendarDate(toEpochDay(), year, monthValue)

    /** The other orders keep their fixed headers. */
    private fun headerSections(
        rows: List<org.skepsun.kototoro.history.domain.library.HistoryCardEntry>,
        cards: List<ContentListModel>,
        order: ListSortOrder,
    ): List<HistorySection> {
        val headers = rows.associate { it.uiId to headerFor(it, order) }
        val sections = ArrayList<HistorySection>()
        var start = 0
        for (index in 1..cards.size) {
            if (index == cards.size || headers[cards[index].id] != headers[cards[start].id]) {
                sections += HistorySection(headers[cards[start].id], cards.subList(start, index))
                start = index
            }
        }
        return sections
    }

    /** The order-aware group header of one row (null when the order has none). */
    private fun headerFor(
        row: org.skepsun.kototoro.history.domain.library.HistoryCardEntry,
        order: ListSortOrder,
    ): ListHeader? = when (order) {
        // Grouped into foldable periods instead.
        ListSortOrder.LAST_READ,
        ListSortOrder.LONG_AGO_READ -> null

        ListSortOrder.OLDEST,
        ListSortOrder.NEWEST -> calculateTimeAgo(java.time.Instant.ofEpochMilli(row.createdAt))?.let {
            ListHeader(it)
        } ?: ListHeader(R.string.unknown)

        ListSortOrder.UNREAD,
        ListSortOrder.PROGRESS -> ListHeader(
            when {
                ReadingProgress.isCompleted(row.percent) -> R.string.status_completed
                row.percent in 0f..0.01f -> R.string.status_planned
                row.percent in 0f..1f -> R.string.status_reading
                else -> R.string.unknown
            },
        )

        ListSortOrder.ALPHABETIC,
        ListSortOrder.ALPHABETIC_REVERSE,
        ListSortOrder.RELEVANCE,
        ListSortOrder.NEW_CHAPTERS,
        ListSortOrder.UNREAD_CHAPTERS,
        ListSortOrder.UNREAD_CHAPTERS_ASC,
        ListSortOrder.UPDATED,
        ListSortOrder.RATING,
        ListSortOrder.MANUAL -> null
    }

    private fun getEmptyState(kind: HistoryEmptyStateKind) = if (kind == HistoryEmptyStateKind.HIDDEN_BY_FILTERS) {
        EmptyState(
            icon = R.drawable.ic_empty_history,
            textPrimary = R.string.nothing_found,
            textSecondary = R.string.text_empty_holder_secondary_filtered,
            actionStringRes = R.string.reset_filter,
        )
    } else {
        EmptyState(
            icon = R.drawable.ic_empty_history,
            textPrimary = R.string.text_history_holder_primary,
            textSecondary = R.string.text_history_holder_secondary,
            actionStringRes = 0,
        )
    }
}
