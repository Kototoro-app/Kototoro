package org.skepsun.kototoro.favourites.ui.list

import org.skepsun.kototoro.favourites.domain.FavouriteSelectionChange
import org.skepsun.kototoro.list.ui.ListDisplaySection
import androidx.paging.PagingData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.FavouriteCategory.Companion.NO_ID
import org.skepsun.kototoro.core.util.ext.EventFlow
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.explore.ui.model.SourceTag
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.favourites.domain.FavoritesListQuickFilter
import org.skepsun.kototoro.favourites.domain.forReadingContent
import org.skepsun.kototoro.favourites.domain.forVideoContent
import org.skepsun.kototoro.favourites.domain.isVideoOnlyCategory
import org.skepsun.kototoro.favourites.domain.library.FavouriteCardRow
import org.skepsun.kototoro.favourites.domain.library.FavouritesCardMapper
import org.skepsun.kototoro.favourites.domain.library.FavouritesShelfState
import org.skepsun.kototoro.favourites.domain.library.selectFavouritesShelfRows
import org.skepsun.kototoro.favourites.ui.container.FavouriteLibraryUiState
import org.skepsun.kototoro.favourites.ui.container.FavouritesContainerViewModel
import org.skepsun.kototoro.list.domain.ListFilterOption
import org.skepsun.kototoro.list.domain.QuickFilterListener
import org.skepsun.kototoro.list.ui.ContentActionHostRequest
import org.skepsun.kototoro.list.ui.ContentListHost
import org.skepsun.kototoro.core.ui.model.ContentOverride
import org.skepsun.kototoro.core.ui.util.ReversibleHandle
import org.skepsun.kototoro.favourites.domain.library.FavouriteFolderEntry
import org.skepsun.kototoro.favourites.domain.library.groupFavouriteFolders
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.ui.model.ContentCompactListModel
import org.skepsun.kototoro.list.ui.model.ContentDetailedListModel
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.EmptyState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.parsers.model.Content

/**
 * Adapter of one favourites category page (favourites-komikku-alignment Phase 6).
 *
 * It owns no data: [FavouritesContainerViewModel] is the single state holder of the whole
 * favourites screen — the library snapshot, the derived slices, the quick-filter selection
 * and every list action live there. This class only *slices* the shared state into the
 * cards of [categoryId] and forwards the route's callbacks, which is why the page needs no
 * child ViewModel of its own (and why switching a tab re-slices instead of re-querying).
 *
 * Instances are cached by the container, so a category keeps its mapped cards across
 * recompositions, tab switches and configuration changes.
 */
class FavouritesListHost internal constructor(
    val categoryId: Long,
    private val container: FavouritesContainerViewModel,
    private val cardMapper: FavouritesCardMapper,
    private val quickFilter: FavoritesListQuickFilter,
) : ContentListHost, QuickFilterListener {

    val libraryState: StateFlow<FavouriteLibraryUiState> get() = container.libraryState

    override val listMode: StateFlow<ListMode> = container.listMode
    override val displaySection = ListDisplaySection.FAVORITES
    override val gridScale: StateFlow<Float> = container.gridScale
    override val hasMoreItems = MutableStateFlow(false)
    /** Always null: the slice is a static list. The member only exists for the route's
     * paging-capable contract, which the favourites page never exercises. */
    override val pagingContent: Flow<PagingData<ListModel>>? = null
    override val currentSourceTags: StateFlow<Set<SourceTag>> = container.selectedSourceTags
    override val currentGroupTab: StateFlow<BrowseGroupTab> = container.currentGroupTab
    override val onError: EventFlow<Throwable> get() = container.onError
    override val onContentMessage: EventFlow<String> get() = container.onContentMessage
    override val onContentActionHostRequest: EventFlow<ContentActionHostRequest>
        get() = container.onContentActionHostRequest
    override val isLoading: StateFlow<Boolean> get() = container.isLoading

    val isVideoContent = combine(currentGroupTab, libraryState) { tab, library ->
        tab == BrowseGroupTab.Video || tab == BrowseGroupTab.All && isVideoOnlyCategory(
            categoryId = categoryId,
            membershipsByCategory = library.membershipsByCategory,
            allEntityIds = library.allEntityIds,
            rows = library.rowsByEntityId,
        )
    }.distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(container.listScope, SharingStarted.WhileSubscribed(5_000), container.isVideoScope.value)

    private fun Flow<QuickFilter?>.withContentLabels(): Flow<QuickFilter?> =
        combine(this, isVideoContent, currentGroupTab) { filter, isVideo, tab ->
            filter?.forVideoContent(isVideo)?.forReadingContent(tab)
        }

    /** Quick-filter chips of this category (inline tab bar). */
    val topQuickFilter: StateFlow<QuickFilter?> = quickFilter.appliedOptions
        .withSettings()
        .mapLatest { filters -> quickFilter.filterItem(filters) }
        .withContentLabels()
        .stateIn(container.listScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Like [topQuickFilter] but ignores the "show quick filters" appearance setting, so the
     * top-bar filter panel keeps offering the same options when the inline tab bar
     * (QuickFilterSection) is hidden by the user.
     */
    val popupQuickFilter: StateFlow<QuickFilter?> = quickFilter.appliedOptions
        .withSettings()
        .mapLatest { filters -> quickFilter.filterItem(filters, ignoreVisibilitySetting = true) }
        .withContentLabels()
        .stateIn(container.listScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * The cards of this category: entity ids of the shared slice mapped to the card mode
     * the user picked. Mapping runs on [Dispatchers.Default] because a slice is the whole
     * (filtered) library — a few thousand rows at most.
     */
    override val content: StateFlow<List<ListModel>> = combine(
        libraryState,
        container.observeListModeWithTriggers(),
        container.libraryQuery,
        container.detailsCoverChanges,
    ) { library, mode, query, _ ->
        buildCards(library, mode, cardMapper, foldFolders = query.isBlank())
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = container.listScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = listOf<ListModel>(LoadingState),
        )

    /**
     * The "continue reading" shelf of this category, drawn above the grid. Empty when the
     * user turned the shelf off or nothing in the (filtered) slice qualifies.
     */
    val shelf: StateFlow<FavouritesShelfState> = combine(
        libraryState,
        container.isShelfEnabled,
        container.detailsCoverChanges,
    ) { library, isEnabled, _ ->
        buildShelf(library, isEnabled, cardMapper)
    }.flowOn(Dispatchers.Default)
        .stateIn(
            scope = container.listScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = FavouritesShelfState(),
        )

    /** Nothing to re-query: the snapshot is Room-invalidation driven. */
    override fun onRefresh() = Unit

    override fun onRetry() = Unit

    override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) =
        quickFilter.setFilterOption(option, isApplied)

    override fun toggleFilterOption(option: ListFilterOption) = quickFilter.toggleFilterOption(option)

    override fun clearFilter() = container.resetFilters()

    /**
     * Folders exist inside one category: the "all favourites" page and a library search list works one by one, so
     * a search finds works that sit in a folder.
     */
    val supportsFolders: Boolean get() = categoryId != NO_ID

    /** The works behind the selected cards: a folder card is every visible work of its folder. */
    fun expandFolderSelection(ids: Set<Long>): Set<Long> {
        val folders = folderMembersByCard(libraryState.value)
        if (folders.isEmpty()) return ids
        return ids.flatMapTo(LinkedHashSet()) { id -> folders[id]?.ids ?: listOf(id) }
    }

    /** The folder a card stands for, or null for a single work. */
    fun folderOfCard(cardId: Long): String? = folderMembersByCard(libraryState.value)[cardId]?.name

    fun folderNames(): List<String> = container.folderNames(categoryId)

    fun isInFolder(ids: Collection<Long>): Boolean = container.isInFolder(categoryId, ids)

    fun moveToFolder(ids: Set<Long>, folder: String?, feedback: ((FavouriteSelectionChange) -> Unit)? = null) =
        container.moveToFolder(categoryId, ids, folder, feedback)

    fun renameFolder(oldName: String, newName: String) = container.renameFolder(categoryId, oldName, newName)

    fun dissolveFolder(name: String) = container.renameFolder(categoryId, name, null)

    fun folderSortOrder(name: String): ListSortOrder? = container.folderSortOrder(categoryId, name)

    fun observeFolderSortOrder(name: String): Flow<ListSortOrder?> =
        container.folderSortPrefs.map { it.orderOf(categoryId, name) }

    fun setFolderSortOrder(name: String, order: ListSortOrder?) =
        container.setFolderSortOrder(categoryId, name, order)

    fun folderOrderItems(name: String) = container.folderOrderItems(categoryId, name)

    suspend fun saveFolderOrder(name: String, ids: List<String>) =
        container.saveFolderOrder(categoryId, name, ids)

    /** The grid cards of the works in folder [name], sorted by the folder's own order (or category order). */
    fun observeFolderCards(name: String): Flow<List<ContentGridModel>> = combine(
        libraryState,
        container.folderSortPrefs,
        container.detailsCoverChanges,
    ) { library, folderPrefs, _ ->
        val rawMembers = folderEntries(library).filterIsInstance<FavouriteFolderEntry.Folder>()
            .firstOrNull { it.name == name }?.ids.orEmpty()
        val pinnedIds = library.pinnedIdsByCategory[categoryId].orEmpty()
        val members = org.skepsun.kototoro.favourites.domain.library.sortFavouriteFolderIds(
            ids = rawMembers,
            order = folderPrefs.orderOf(categoryId, name),
            manualOrder = folderPrefs.manualOrderOf(categoryId, name),
            rowsByEntityId = library.rowsByEntityId,
            memberships = library.membershipsByCategory[categoryId].orEmpty(),
            pinnedIds = pinnedIds,
        )
        cardMapper.map(
            rows = members.mapNotNull { library.rowsByEntityId[it] },
            slice = FavouritesCardMapper.Slice(
                mode = ListMode.GRID,
                pinnedEntityIds = pinnedIds,
            ),
        ).filterIsInstance<ContentGridModel>()
    }.flowOn(Dispatchers.Default)

    fun removeFromFavourites(ids: Set<Long>, feedback: ((FavouriteSelectionChange) -> Unit)? = null) =
        container.removeFromFavourites(categoryId, ids, feedback)

    fun resolveSelectionToMangaIds(ids: Set<Long>): Set<Long> = container.resolveSelectionToMangaIds(ids)

    suspend fun resolveSelectedContents(ids: Collection<Long>): List<Content> =
        container.resolveSelectedContents(ids)

    suspend fun isPinned(ids: Set<Long>): Boolean = container.isPinned(ids)

    fun setPinned(ids: Set<Long>, isPinned: Boolean, feedback: ((FavouriteSelectionChange) -> Unit)? = null) =
        container.setPinned(ids, isPinned, feedback)

    fun togglePinned(ids: Set<Long>) = container.togglePinned(ids)

    fun markAsRead(entityIds: Collection<Long>, onChanged: ((Int) -> Unit)? = null) =
        container.markAsRead(entityIds, onChanged)

    fun setNsfw(ids: Set<Long>, isNsfw: Boolean, onChanged: ((Int, ReversibleHandle) -> Unit)? = null) =
        container.setNsfw(ids, isNsfw, onChanged)

    fun checkForUpdates() = container.checkForUpdates()

    fun orderItems() = container.categoryOrderItems(categoryId)

    suspend fun saveOrder(ids: List<String>) = container.saveCategoryOrder(categoryId, ids)

    private fun buildCards(
        library: FavouriteLibraryUiState,
        mode: ListMode,
        cardMapper: FavouritesCardMapper,
        foldFolders: Boolean,
    ): List<ListModel> {
        if (!library.isInitialized) {
            return listOf(LoadingState)
        }
        val ids = library.visibleIdsByCategory[categoryId]
        if (ids.isNullOrEmpty()) {
            return listOf(emptyStateOf(library))
        }
        val byId = library.rowsByEntityId
        val folders = if (foldFolders) folderMembersByCard(library) else emptyMap()
        val cardIds = if (folders.isEmpty()) ids else folderEntries(library).map { entry ->
            when (entry) {
                is FavouriteFolderEntry.Work -> entry.id
                is FavouriteFolderEntry.Folder -> entry.ids.first()
            }
        }
        val rows = ArrayList<FavouriteCardRow>(cardIds.size)
        for (id in cardIds) {
            byId[id]?.let { rows.add(it) }
        }
        val cards = cardMapper.map(
            rows = rows,
            slice = FavouritesCardMapper.Slice(
                mode = mode,
                pinnedEntityIds = library.pinnedIdsByCategory[categoryId].orEmpty(),
            ),
        )
        if (folders.isEmpty()) return cards
        val extraCoverIds = folders.values.flatMap { it.ids.drop(1).take(3) }.distinct()
        val extraCoversById = if (extraCoverIds.isEmpty()) emptyMap() else {
            cardMapper.map(
                rows = extraCoverIds.mapNotNull { byId[it] },
                slice = FavouritesCardMapper.Slice(mode = ListMode.GRID, pinnedEntityIds = emptySet()),
            ).filterIsInstance<ContentListModel>().associateBy { it.id }
        }
        return cards.map { card ->
            val folder = folders[card.id] ?: return@map card
            val coverItems = folder.ids.take(4).mapNotNull { id ->
                if (id == card.id) card.toContentWithOverride() else extraCoversById[id]?.toContentWithOverride()
            }
            card.asFolderCard(folder, folder.ids.mapNotNull { byId[it] }, coverItems)
        }
    }

    /** The category's visible works, folded into folders; one entry per cell. */
    private fun folderEntries(library: FavouriteLibraryUiState): List<FavouriteFolderEntry> {
        val ids = library.visibleIdsByCategory[categoryId].orEmpty()
        if (!supportsFolders || ids.isEmpty()) return ids.map(FavouriteFolderEntry::Work)
        val folderById = library.membershipsByCategory[categoryId].orEmpty()
            .mapNotNull { m -> m.folder?.let { m.entityId to it } }.toMap()
        if (folderById.isEmpty()) return ids.map(FavouriteFolderEntry::Work)
        return groupFavouriteFolders(ids) { folderById[it] }
    }

    /** Folders of the current slice by the id of the card that stands for them (their first work). */
    private fun folderMembersByCard(library: FavouriteLibraryUiState): Map<Long, FavouriteFolderEntry.Folder> =
        folderEntries(library).filterIsInstance<FavouriteFolderEntry.Folder>().associateBy { it.ids.first() }

    /**
     * The first work's card redrawn as its folder: the folder name as title, its works' count as a badge and
     * subtitle, their new chapters summed. Reading progress, status and score belong to single works, so they go.
     */
    private fun ContentListModel.asFolderCard(
        folder: FavouriteFolderEntry.Folder,
        rows: List<FavouriteCardRow>,
        coverItems: List<org.skepsun.kototoro.parsers.model.Content>,
    ): ContentListModel {
        val title = ContentOverride(coverUrl = coverUrl, title = folder.name, contentRating = override?.contentRating)
        val subtitle = container.folderCountText(folder.ids.size)
        val counter = rows.sumOf { it.newChapters.coerceAtLeast(0) }
        val pinned = rows.any { it.isPinned }
        return when (this) {
            is ContentGridModel -> copy(
                override = title, subtitle = subtitle, counter = counter, progress = null, isPinned = pinned,
                metadataTrackingService = null, scoreText = null, readingStatus = null, recommendationReason = null,
                folderSize = folder.ids.size, folderCoverItems = coverItems,
            )
            is ContentCompactListModel -> copy(
                override = title, subtitle = subtitle, supportingText = null, counter = counter, progress = null,
                isPinned = pinned, metadataTrackingService = null, scoreText = null, readingStatus = null,
                folderSize = folder.ids.size, folderCoverItems = coverItems,
            )
            is ContentDetailedListModel -> copy(
                override = title, subtitle = subtitle, supportingText = null, counter = counter, progress = null,
                tags = emptyList(), isPinned = pinned, metadataTrackingService = null, scoreText = null,
                readingStatus = null, folderSize = folder.ids.size, folderCoverItems = coverItems,
            )
        }
    }

    /**
     * An empty slice is either a category with nothing in it, or one whose works the
     * space / filters hide — the latter gets "nothing found" with a reset action, so the
     * page never looks empty while filters (e.g. Downloaded while offline) hide the library.
     */
    private fun emptyStateOf(library: FavouriteLibraryUiState): EmptyState {
        val hasWorks = if (categoryId == NO_ID) {
            library.allEntityIds.isNotEmpty()
        } else {
            library.membershipsByCategory[categoryId].orEmpty().isNotEmpty()
        }
        return if (hasWorks) {
            EmptyState(
                icon = R.drawable.ic_empty_favourites,
                textPrimary = R.string.nothing_found,
                textSecondary = R.string.text_empty_holder_secondary_filtered,
                actionStringRes = R.string.reset_filter,
            )
        } else {
            EmptyState(
                icon = R.drawable.ic_empty_favourites,
                textPrimary = R.string.text_empty_holder_primary,
                textSecondary = R.string.you_have_not_favourites_yet,
                actionStringRes = 0,
            )
        }
    }

    private fun buildShelf(
        library: FavouriteLibraryUiState,
        isEnabled: Boolean,
        cardMapper: FavouritesCardMapper,
    ): FavouritesShelfState {
        if (!isEnabled || !library.isInitialized) {
            return FavouritesShelfState()
        }
        val ids = library.visibleIdsByCategory[categoryId].orEmpty()
        val byId = library.rowsByEntityId
        val rows = ids.mapNotNull { byId[it] }
        val items = cardMapper.map(
            rows = selectFavouritesShelfRows(rows),
            slice = FavouritesCardMapper.Slice(mode = ListMode.GRID),
        ).filterIsInstance<ContentGridModel>()
        return FavouritesShelfState(
            items = items,
            totalCount = rows.size,
            updatedCount = rows.count { it.newChapters > 0 },
        )
    }

    private fun Flow<Set<ListFilterOption>>.withSettings(): Flow<Set<ListFilterOption>> =
        with(container) { this@withSettings.combineWithSettings() }
}
