package org.skepsun.kototoro.favourites.ui.compose

import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.composeunstyled.Thumb
import com.composeunstyled.ThumbVisibility
import com.composeunstyled.UnstyledVerticalScrollbar
import com.composeunstyled.rememberScrollbarState
import kotlin.time.Duration.Companion.milliseconds
import org.skepsun.kototoro.core.ui.compose.ReorderDialog
import org.skepsun.kototoro.core.ui.compose.ReorderItem
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.favourites.ui.list.FavouritesListHost
import org.skepsun.kototoro.list.ui.compose.AppContentListRoute
import org.skepsun.kototoro.list.ui.compose.QuickFilterSection
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.list.ui.compose.SortOrderControl
import org.skepsun.kototoro.list.ui.compose.nsfwSelectionMessage
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.main.ui.compose.CompactFilterRailOverrideState
import org.skepsun.kototoro.main.ui.compose.TopBarOverrideState
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.details.ui.model.DetailsOrigin
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.search.ui.compose.LibrarySearchBanner
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig

@Composable
fun KototoroFavoritesListScreen(
    categoryId: Long,
    listHost: FavouritesListHost,
    appRouter: AppRouter,
    contentPadding: PaddingValues,
    onNavigateToDetails: ((Content, String?) -> Unit)? = null,
    onNavigateToDetailsOrigin: ((DetailsOrigin, String?) -> Unit)? = null,
    sharedTransitionEnabled: Boolean = true,
    isActivePage: Boolean = true,
    categoryTitle: String? = null,
    sortOrders: List<ListSortOrder> = emptyList(),
    selectedSortOrder: ListSortOrder? = null,
    onSortOrderSelected: (ListSortOrder) -> Unit = {},
    onTopBarOverrideChanged: (TopBarOverrideState?) -> Unit = {},
    onFilterRailOverrideChanged: (CompactFilterRailOverrideState?) -> Unit = {},
    libraryQuery: String = "",
    onClearLibraryQuery: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** TV only: anchor for DOWN from the category tabs (the sort control heads the quick-filter row). */
    quickFilterFocusRequester: FocusRequester? = null,
    /** Video scope (the anime space): the shelf reads "continue watching". */
    isVideoScope: Boolean = false,
    onBulkTrackingLinkSelection: ((Set<Long>) -> Unit)? = null,
    topCategoryHeader: (@Composable () -> Unit)? = null,
) {
    // The state holder is the favourites container, handed in as a per-category slice:
    // there is no page-level ViewModel and no space binding to do here (Phase 6).
    val quickFilter by listHost.topQuickFilter.collectAsStateWithLifecycle()
    val videoSortLabels by listHost.isVideoContent.collectAsStateWithLifecycle()
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val shelf by listHost.shelf.collectAsStateWithLifecycle()
    val gridScale by listHost.gridScale.collectAsStateWithLifecycle()
    val listMode by listHost.listMode.collectAsStateWithLifecycle()
    val shelfInstanceKey = "main_favorites_shelf_$categoryId"
    var orderItems by remember(categoryId) { mutableStateOf<List<ReorderItem>?>(null) }
    orderItems?.let { items ->
        ReorderDialog(items, onDismissRequest = { orderItems = null }, onSave = listHost::saveOrder)
    }
    val canReorder = categoryId != org.skepsun.kototoro.core.model.FavouriteCategory.NO_ID
    // Folders: the open folder window, and the works waiting for a "move to folder" choice.
    var openFolder by rememberSaveable(categoryId) { mutableStateOf<String?>(null) }
    var pendingFolderMove by remember(categoryId) { mutableStateOf<Set<Long>?>(null) }
    val openDetails: (Content, String?) -> Unit = { content, sharedKey ->
        if (onNavigateToDetails != null) {
            onNavigateToDetails(content, sharedKey)
        } else {
            appRouter.openResolvedDetails(content, sharedElementKey = sharedKey)
        }
    }
    openFolder?.let { folder ->
        FavoritesFolderWindow(
            listHost = listHost,
            folder = folder,
            onOpenDetails = { content -> openFolder = null; openDetails(content, null) },
            onDismiss = { openFolder = null },
        )
    }
    val glass = org.skepsun.kototoro.list.ui.compose.useGlassSelection()
    val canSelect = if (glass) {
        val items by listHost.content.collectAsStateWithLifecycle()
        remember(items) { items.any { it is ContentListModel } }
    } else false
    val messages = org.skepsun.kototoro.list.ui.compose.LocalSelectionFeedback.current.takeIf { glass }
    val feedback = messages?.let { it::show }
    pendingFolderMove?.let { ids ->
        FavouriteFolderPickerDialog(
            folders = remember(ids) { listHost.folderNames() },
            canRemove = remember(ids) { listHost.isInFolder(ids) },
            onConfirm = { folder ->
                listHost.moveToFolder(ids, folder, feedback)
                pendingFolderMove = null
            },
            onDismiss = { pendingFolderMove = null },
        )
    }
    val mode = rememberSaveable(categoryId) { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val sortControl: (@Composable () -> Unit)? = if (sortOrders.isNotEmpty()) {
        {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (glass) {
                    androidx.compose.material3.TextButton(
                        enabled = canSelect && !mode.value,
                        onClick = {
                            mode.value = true
                            haptic.performSelectionHapticFeedback()
                        },
                    ) { androidx.compose.material3.Text(stringResource(R.string.selection_start)) }
                }
                SortOrderControl(
                    sortOrders = sortOrders,
                    videoSortLabels = videoSortLabels,
                    selectedSortOrder = selectedSortOrder,
                    onSortOrderSelected = onSortOrderSelected,
                    compact = true,
                    onReorderClick = if (canReorder) { { orderItems = listHost.orderItems() } } else null,
                    focusRequester = quickFilterFocusRequester,
                )
            }
        }
    } else {
        null
    }

    val isPureEdition = LocalUiEditionPolicy.current.isPureEdition
    // Pure's own scrollbar follows the grid; the list layouts use the shared list with the shared scrollbar.
    val pureGridState = if (isPureEdition) rememberLazyGridState() else null
    val showPureGridScrollbar = pureGridState != null && listMode.isGrid

    Box(modifier = modifier.fillMaxSize()) {
        AppContentListRoute(
            viewModel = listHost,
            allowGlassSelection = true,
            selectionMode = mode,
            selectionCategory = categoryTitle,
            activePage = isActivePage,
            contentPadding = contentPadding,
            appRouter = appRouter,
            gridStateOverride = pureGridState,
            // The quick filters narrow the shelf as well as the grid, so they sit above both
            // (right under the category tabs) instead of being rendered as the first list item,
            // which put them between the shelf and the grid.
            listHeader = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    topCategoryHeader?.invoke()
                    if (libraryQuery.isNotEmpty()) {
                        LibrarySearchBanner(
                            query = libraryQuery,
                            onClear = onClearLibraryQuery,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    // Without a quick-filter rail (setting off) the rail would be just the sort button. It then
                    // joins the grid's heading instead of holding an otherwise empty row above the shelf.
                    val sortInSummary = sortControl != null && !isTvPresentation && shelf.items.isNotEmpty() &&
                        quickFilter == null
                    if (sortInSummary) {
                        // Drawn by the shelf below.
                    } else if (quickFilter != null) {
                        QuickFilterSection(
                            quickFilter = quickFilter!!,
                            onQuickFilterOptionClick = listHost::toggleFilterOption,
                            leadingContent = sortControl,
                        )
                    } else if (sortControl != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            sortControl()
                        }
                    }
                    FavoritesShelf(
                        state = shelf,
                        gridScale = gridScale,
                        listMode = listMode,
                        sharedElementInstanceKey = shelfInstanceKey,
                        summaryTrailing = sortControl.takeIf { sortInSummary },
                        isVideoScope = isVideoScope,
                        onItemClick = { item, _, sharedKey ->
                            if (onNavigateToDetails != null) {
                                onNavigateToDetails(item.manga, sharedKey)
                            } else {
                                appRouter.openResolvedDetails(item.manga, sharedElementKey = sharedKey)
                            }
                        },
                    )
                }
            },
            showRemoveOption = true,
            // Keep batch binding in the labelled menu, even when an extra icon would fit.
            preferredSelectionInlineActions = listOf(SelectionAction.PIN, SelectionAction.REMOVE, SelectionAction.SAVE),
            removeSelectionActionTitleRes = R.string.remove_from_favourites,
            onTopBarOverrideChanged = onTopBarOverrideChanged,
            onFilterRailOverrideChanged = {},
            emitFilterRailOverride = false,
            sharedTransitionEnabled = sharedTransitionEnabled,
            sharedElementInstanceKey = "main_favorites_$categoryId",
            registerFilterCallback = false,
            pullRefreshEnabled = true,
            showScrollbar = !showPureGridScrollbar,
            pullRefreshAction = { listHost.checkForUpdates() },
            onNavigateToDetails = { item, content, sharedKey ->
                val folder = if (item.folderSize > 0) listHost.folderOfCard(item.id) else null
                if (folder != null) {
                    openFolder = folder
                } else {
                    openDetails(content, sharedKey)
                }
            },
            expandSelectionIds = listHost::expandFolderSelection,
            onMoveToFolderSelection = if (listHost.supportsFolders) {
                { ids -> pendingFolderMove = ids }
            } else {
                null
            },
            onBindTrackingSelection = onBulkTrackingLinkSelection?.let { open ->
                { entityIds -> open(listHost.resolveSelectionToMangaIds(entityIds)) }
            },
            onRemoveSelection = { ids -> listHost.removeFromFavourites(ids, feedback) },
            onPinSelection = { ids, pin ->
                if (glass) listHost.setPinned(ids, pin, feedback) else listHost.togglePinned(ids)
            },
            onMarkAsCompletedSelection = { items ->
                val ids = items.mapTo(linkedSetOf()) { it.id }
                listHost.markAsRead(if (glass) listHost.expandFolderSelection(ids) else ids,
                    messages?.let { host -> { count -> host.report(R.plurals.selection_completed, count) } })
            },
            onMarkNsfwSelection = { ids, isNsfw ->
                listHost.setNsfw(ids, isNsfw, messages?.let { host ->
                    { count, undo -> host.report(nsfwSelectionMessage(isNsfw), count, undo) }
                })
            },
            onResolveSelectionContents = { ids -> listHost.resolveSelectedContents(ids) },
            showQuickFilterInline = false,
            enableItemAnimations = false,
        )

        if (pureGridState != null && showPureGridScrollbar) {
            val scrollbarState = rememberScrollbarState(pureGridState)
            UnstyledVerticalScrollbar(
                scrollbarState = scrollbarState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(
                        top = contentPadding.calculateTopPadding() + 8.dp,
                        bottom = contentPadding.calculateBottomPadding() + 8.dp,
                        end = 4.dp,
                    )
                    .width(8.dp),
            ) {
                Thumb(
                    modifier = Modifier
                        .width(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.70f)),
                    thumbVisibility = ThumbVisibility.HideWhileIdle(
                        enter = fadeIn(),
                        exit = fadeOut(),
                        hideDelay = 1200.milliseconds,
                    ),
                )
            }
        }
    }
}
