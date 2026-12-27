package org.skepsun.kototoro.suggestions.ui

import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.search.domain.LibrarySearchQueries
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.matchLibraryText
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsFlow
import org.skepsun.kototoro.core.util.ext.onFirst
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.domain.QuickFilterListener
import org.skepsun.kototoro.list.ui.ContentListViewModel
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.suggestions.domain.SuggestionRepository
import org.skepsun.kototoro.suggestions.domain.SuggestionsListQuickFilter
import javax.inject.Inject
import org.skepsun.kototoro.local.data.LocalStorageChanges
import org.skepsun.kototoro.local.domain.model.LocalContent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.skepsun.kototoro.core.jsonsource.SourceGroupManager
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import java.util.concurrent.atomic.AtomicBoolean
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import org.skepsun.kototoro.space.ui.SpaceBindableViewModel
import org.skepsun.kototoro.space.ui.scopedToSpace

private const val PAGE_SIZE = 32

@HiltViewModel
class SuggestionsViewModel @Inject constructor(
    repository: SuggestionRepository,
    settings: AppSettings,
    private val mangaListMapper: ContentListMapper,
    private val quickFilter: SuggestionsListQuickFilter,
    private val suggestionsScheduler: SuggestionsWorker.Scheduler,
    private val sourceGroupManager: SourceGroupManager,
    private val sourcePresetsRepository: SourcePresetsRepository,
    private val dataRepository: ContentDataRepository,
    @LocalStorageChanges localStorageChanges: SharedFlow<LocalContent?>,
    private val globalFavoritesState: org.skepsun.kototoro.favourites.domain.GlobalFavoritesState,
    private val favouritesRepository: FavouritesRepository,
    private val librarySearchQueries: LibrarySearchQueries,
    spaceBrowseScope: SpaceBrowseScope,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ContentListViewModel(settings, dataRepository, localStorageChanges), QuickFilterListener by quickFilter,
    SpaceBindableViewModel {
    private val spaceBinding = spaceBrowseScope.createBinding(viewModelScope + Dispatchers.Default)
    private val reasonStrings = org.skepsun.kototoro.core.ui.text.AndroidUiStrings(context)

    override val isFilterBarVisible = MutableStateFlow(true)

    @Volatile
    private var groupedSuggestionIds: Map<Long, Set<Long>> = emptyMap()

    private val limit = MutableStateFlow(PAGE_SIZE)
    private val isPaginationReady = AtomicBoolean(false)

    override val hasMoreItems: StateFlow<Boolean> = limit
        .map { it < Int.MAX_VALUE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    override fun displaySection() = ListDisplaySection.SUGGESTIONS

    override val listMode = settings.observeAsFlow(AppSettings.listModeKeysOf(ListDisplaySection.SUGGESTIONS)) {
        listModeOf(ListDisplaySection.SUGGESTIONS)
    }.stateIn(
        viewModelScope + Dispatchers.Default,
        SharingStarted.Eagerly,
        settings.listModeOf(ListDisplaySection.SUGGESTIONS),
    )

    override val currentGroupTab = globalFavoritesState.selectedGroupTab.scopedToSpace(
        spaceGroupTab = spaceBinding.groupTab,
        coroutineScope = viewModelScope + Dispatchers.Default,
    )
    override fun bindSpace(spaceId: org.skepsun.kototoro.space.domain.SpaceId?) = spaceBinding.bindSpace(spaceId)
    override val currentSourceTags = globalFavoritesState.selectedSourceTags

    override fun setSelectedGroupTab(tab: BrowseGroupTab) {
        globalFavoritesState.setSelectedGroupTab(tab)
    }

    override fun setSelectedSourceTags(tags: Set<SourceTag>) {
        globalFavoritesState.setSelectedSourceTags(tags)
    }

    private val loadParams = quickFilter.appliedOptions.combineWithSettings()

    private val requestedDirection = MutableStateFlow<org.skepsun.kototoro.suggestions.domain.SuggestionDirection?>(null)

    /** The community tab is offered whenever the community is on; it explains itself while it has no picks yet. */
    val hasCommunity = settings.observeAsFlow(AppSettings.KEY_COMMUNITY_ENABLED) { isCommunityEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), settings.isCommunityEnabled)

    val direction = combine(requestedDirection, hasCommunity) { selected, available ->
        selected.takeUnless { !available && it == org.skepsun.kototoro.suggestions.domain.SuggestionDirection.COMMUNITY }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val language = settings.observeAsFlow(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.PREFERENCE_KEY) {
        suggestionsLanguage
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), settings.suggestionsLanguage)

    val languageOnly = settings.observeAsFlow(org.skepsun.kototoro.suggestions.domain.SuggestionLanguage.ONLY_PREFERENCE_KEY) {
        suggestionsLanguageOnly
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), settings.suggestionsLanguageOnly)

    fun selectDirection(value: org.skepsun.kototoro.suggestions.domain.SuggestionDirection?) {
        requestedDirection.value = value
    }

    /** Text typed in the overlay's "Suggestions" tab; narrows the loaded suggestions in memory. */
    val libraryQuery: StateFlow<String> = librarySearchQueries.query(LibrarySearchScope.SUGGESTIONS)

    fun clearLibraryQuery() = librarySearchQueries.clear(LibrarySearchScope.SUGGESTIONS)

    private val pureFavouriteIdsFlow: kotlinx.coroutines.flow.Flow<Set<Long>> = if (EditionProfile.isPure) {
        favouritesRepository
            .observeAll(ListSortOrder.UPDATED, emptySet(), Int.MAX_VALUE)
            .map { list -> list.mapTo(HashSet(list.size)) { it.id } as Set<Long> }
            .onStart { emit(emptySet<Long>()) }
    } else {
        kotlinx.coroutines.flow.flowOf(emptySet<Long>())
    }

    override val content = combine(
        combine(loadParams, direction) { filters, direction -> filters to direction }.flatMapLatest { (filters, direction) ->
            repository.observeAll(2000, filters, direction = direction)
        },
        quickFilter.appliedOptions,
        observeListModeWithTriggers(),
        currentGroupTab,
        currentSourceTags,
        mangaListMapper.observeDisplayChanges().onStart { emit(Unit) },
        settings.observeAsFlow(AppSettings.KEY_ACTIVE_SOURCE_PRESET_ID) { activeSourcePresetId }
            .flatMapLatest { id ->
                if (id == -1L) kotlinx.coroutines.flow.flowOf(null)
                else sourcePresetsRepository.observe(id)
            },
        libraryQuery,
        repository.observeReasons(),
        pureFavouriteIdsFlow,
    ) { values: Array<Any?> ->
        val list = values[0] as List<Content>
        val libraryQuery = values[7] as String
        val filters = values[1] as Set<ListFilterOption>
        val mode = values[2] as ListMode
        val groupTab = values[3] as BrowseGroupTab
        val sourceTags = values[4] as Set<SourceTag>
        val preset = values[6] as? SourcePreset
        quickFilter.useScope(groupTab to preset?.id) { source ->
            (!EditionProfile.isPure || PureBrowseHomePolicy.isAllowedPureSuggestionSource(source)) &&
                preset.matches(source) &&
                groupTab.matchesContentGroup(sourceGroupManager.getContentGroup(source)) &&
                groupTab.matchesOriginGroup(sourceGroupManager.getOriginGroup(source))
        }
        @Suppress("UNCHECKED_CAST")
        val reasons = values[8] as Map<Long, Pair<org.skepsun.kototoro.suggestions.domain.SuggestionDirection, String?>>
        @Suppress("UNCHECKED_CAST")
        val pureFavouriteIds = values[9] as Set<Long>
        val filteredList = list.filter { manga ->
            val source = manga.source
            if (EditionProfile.isPure) {
                if (manga.id in pureFavouriteIds || !PureBrowseHomePolicy.isAllowedPureSuggestion(manga)) {
                    return@filter false
                }
            }
            if (!preset.matches(source)) {
                return@filter false
            }
            val contentGroup = sourceGroupManager.getContentGroup(source)
            val originGroup = sourceGroupManager.getOriginGroup(source)

            val groupMatches = groupTab.matchesContentGroup(contentGroup) && groupTab.matchesOriginGroup(originGroup)
            val originMatches = if (sourceTags.isEmpty()) {
                true
            } else {
                sourceTags.any { it.matches(contentGroup, originGroup) }
            }

            groupMatches && originMatches
        }

        val hideAdult = settings.isSuggestionsExcludeNsfw || settings.isNsfwContentDisabled
        val adultFilteredList = if (hideAdult) filteredList.filterNot { it.isNsfw() } else filteredList
        val visibleList = GlobalTagBlacklist(settings.globalTagBlacklist).filter(adultFilteredList)
            .let { if (libraryQuery.isEmpty()) it else it.matchLibraryText(libraryQuery, Int.MAX_VALUE) }

        val resultList = ArrayList<ListModel>()

        if (visibleList.isEmpty()) {
            groupedSuggestionIds = emptyMap()
            val unfiltered = filters.isEmpty() && groupTab == BrowseGroupTab.All && sourceTags.isEmpty() && libraryQuery.isEmpty()
            if (unfiltered && direction.value == org.skepsun.kototoro.suggestions.domain.SuggestionDirection.COMMUNITY) {
                resultList.add(
                    EmptyState(
                        icon = R.drawable.ic_empty_common,
                        textPrimary = R.string.community_picks_empty_title,
                        textSecondary = R.string.community_picks_empty_summary,
                        actionStringRes = 0,
                    )
                )
            } else if (unfiltered) {
                resultList.add(
                    EmptyState(
                        icon = R.drawable.ic_empty_common,
                        textPrimary = R.string.nothing_found,
                        textSecondary = R.string.text_suggestion_holder,
                        actionStringRes = 0,
                    )
                )
            } else {
                quickFilter.filterItem(filters)?.let { resultList.add(it) }
                resultList.add(
                    EmptyState(
                        icon = R.drawable.ic_empty_common,
                        textPrimary = R.string.nothing_found,
                        textSecondary = R.string.text_empty_holder_secondary_filtered,
                        actionStringRes = 0,
                    )
                )
            }
        } else {
            val groupedList = visibleList.aggregateByEntity()
            groupedSuggestionIds = groupedList.associate { it.uiId to it.mangaIds }
            quickFilter.filterItem(filters)?.let { resultList.add(it) }
            for (group in groupedList) {
                val model = mangaListMapper.toListModel(group.representative, mode)
                val reason = reasons[group.representative.id]?.let { (direction, key) ->
                    org.skepsun.kototoro.core.ui.suggestions.suggestionReasonText(
                        reasonStrings, direction, key,
                        context.resources.configuration.locales[0].language,
                    )
                }
                resultList += when (val grouped = model.toGroupedListModel(group)) {
                    is ContentGridModel -> grouped.copy(recommendationReason = reason)
                    is ContentCompactListModel -> grouped.copy(subtitle = reason ?: grouped.subtitle)
                    is ContentDetailedListModel -> grouped.copy(subtitle = reason ?: grouped.subtitle)
                    else -> grouped
                }
            }
        }
        resultList as List<ListModel>
    }.onStart {
        loadingCounter.increment()
    }.map {
        isPaginationReady.set(true)
        it
    }.onFirst {
        loadingCounter.decrement()
    }.catch {
        emit(listOf<ListModel>(it.toErrorState(canRetry = false)))
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState))

    override fun onRefresh() {
        updateSuggestions()
    }

    val visibleCount = content.map { items -> items.count { it is org.skepsun.kototoro.list.ui.model.ContentListModel } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    override fun onRetry() = Unit

    fun updateSuggestions() {
        launchJob(Dispatchers.Default) {
            suggestionsScheduler.startNow()
        }
    }

    fun requestMoreItems() {
        if (isPaginationReady.compareAndSet(true, false)) {
            limit.value += PAGE_SIZE
            // Everything stored is on screen: fetch the next pages of the sources.
            launchJob(Dispatchers.Default) {
                suggestionsScheduler.startMore()
            }
        }
    }

    /**
     * 每条 content 自成一个分组，不解析跨来源实体身份，因此 entityId 恒为 null。
     */
    private suspend fun List<Content>.aggregateByEntity(): List<SuggestionGroup> {
        if (isEmpty()) {
            return emptyList()
        }
        return map { item ->
            SuggestionGroup(
                uiId = item.id,
                representative = item,
                mangaIds = setOf(item.id),
                entityId = null,
                preferredLocalMangaId = item.id,
            )
        }
    }

    private fun org.skepsun.kototoro.list.ui.model.ContentListModel.toGroupedListModel(group: SuggestionGroup): ListModel {
        return when (this) {
            is ContentCompactListModel -> copy(id = group.uiId)
            is ContentDetailedListModel -> copy(id = group.uiId)
            is ContentGridModel -> copy(
                id = group.uiId,
            )
        }
    }

    private fun SourcePreset?.matches(source: org.skepsun.kototoro.parsers.model.ContentSource): Boolean {
        this ?: return true
        if (sources.isNotEmpty() && source.name !in sources) {
            return false
        }
        if (languages.isNotEmpty()) {
            val localeLanguage = source.getLocale()?.language
            if (localeLanguage !in languages) {
                return false
            }
        }
        return true
    }

    private data class SuggestionGroup(
        val uiId: Long,
        val representative: Content,
        val mangaIds: Set<Long>,
        val entityId: Long?,
        val preferredLocalMangaId: Long?,
    )
}
