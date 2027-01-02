package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import org.skepsun.kototoro.core.edition.EditionProfile
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.BackHandler
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.FlowCollector
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.main.ui.SearchBarFilterCallback
import org.skepsun.kototoro.list.ui.ContentListHost
import org.skepsun.kototoro.list.ui.RetainedPagingSnapshotHost
import org.skepsun.kototoro.list.ui.ContentListViewModel
import org.skepsun.kototoro.main.ui.LocalMainChromeController
import org.skepsun.kototoro.core.parser.tvbox.TVBoxActionHostActivity
import androidx.compose.runtime.saveable.rememberSaveable
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.ui.compose.resolveSourceTitleForUi
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ErrorState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.main.ui.compose.CompactFilterRailItem
import org.skepsun.kototoro.main.ui.compose.CompactFilterRailOverrideState
import org.skepsun.kototoro.main.ui.compose.selectedFirst
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.TopBarOverrideState
import org.skepsun.kototoro.core.util.ext.getDisplayMessage
import org.skepsun.kototoro.core.util.ext.findInteractiveActionRequiredException
import org.skepsun.kototoro.core.util.ext.findCloudFlareException
import org.skepsun.kototoro.core.util.ext.getCauseUrl
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.core.BaseApp

/**
 * Lets a parent own the multi-select state instead of [AppContentListRoute]'s internal
 * `rememberSaveable` set. Used by top-level routes (e.g. the Updated page) that report
 * their own selection top bar to the main chrome directly, mirroring History/Feed —
 * and by extension it suppresses this route's own chrome reporting so there is exactly
 * one bar.
 */
class ContentSelectionControl(
    val selectedIds: State<Set<Long>>,
    val onSelectionChanged: (Set<Long>) -> Unit,
)

private fun <T> eventCollector(block: suspend (T) -> Unit): FlowCollector<T> = FlowCollector { value ->
    block(value)
}

@Composable
fun AppContentListRoute(
    viewModel: ContentListHost,
    contentPadding: PaddingValues,
    appRouter: AppRouter,
    onTopBarOverrideChanged: (TopBarOverrideState?) -> Unit = {},
    showRemoveOption: Boolean = false,
    showInlineSelectionTopBar: Boolean = false,
    inlineSelectionBarAnimated: Boolean = true,
    inlineSelectionSupportedActions: Set<SelectionAction>? = null,
    inlineSelectionIncludeContextualActions: Boolean = true,
    selectionControl: ContentSelectionControl? = null,
    allowGlassSelection: Boolean = false,
    selectionMode: MutableState<Boolean>? = null,
    selectionCategory: String? = null,
    activePage: Boolean = true,
    sharedTransitionEnabled: Boolean = true,
    sharedElementInstanceKey: String? = null,
    isContentTypeFilterVisible: Boolean = true,
    isSourceTagFilterVisible: Boolean = true,
    registerFilterCallback: Boolean = true,
    onRemoveSelection: ((Set<Long>) -> Unit)? = null,
    onShareSelection: ((Set<Long>) -> Unit)? = null,
    onPinSelection: ((Set<Long>, Boolean) -> Unit)? = null,
    onMarkAsCompletedSelection: ((List<ContentListModel>) -> Unit)? = null,
    /** Offers marking the selected works as adult (`true`) or safe (`false`). */
    onMarkNsfwSelection: ((Set<Long>, Boolean) -> Unit)? = null,
    /**
     * Resolves the stored contents behind the selected cards before an action needs a
     * real [org.skepsun.kototoro.parsers.model.Content] (share, download, category dialog,
     * override editor). The favourites library maps its cards from a narrow snapshot whose
     * content is display-only, so that page resolves by entity id on demand instead of
     * handing the stub to these actions.
     */
    onResolveSelectionContents: (suspend (Set<Long>) -> List<Content>)? = null,
    /** Favourites: the selected cards' works, a folder card standing for every work in it. */
    expandSelectionIds: ((Set<Long>) -> Set<Long>)? = null,
    /** Favourites: offers "move to folder" for the selection. */
    onMoveToFolderSelection: ((Set<Long>) -> Unit)? = null,
    onBindTrackingSelection: ((Set<Long>) -> Unit)? = null,
    preferredSelectionInlineActions: List<SelectionAction>? = null,
    removeSelectionActionIconRes: Int? = null,
    removeSelectionActionTitleRes: Int? = null,
    fixSelectionActionTitleRes: Int? = null,
    onEmptyActionClick: (() -> Unit)? = null,
    onFilterRailOverrideChanged: (CompactFilterRailOverrideState?) -> Unit = {},
    emitFilterRailOverride: Boolean = true,
    pullRefreshEnabled: Boolean = true,
    showScrollbar: Boolean = true,
    /**
     * Optional override for the pull-to-refresh action. By default paging lists call
     * `LazyPagingItems.refresh()` and static lists call [ContentListViewModel.onRefresh].
     * Some pages (e.g. favourites) want extra work on pull — like kicking off an update
     * check — so they provide their own callback.
     */
    pullRefreshAction: (() -> Unit)? = null,
    onLoadMore: () -> Unit = {},
    loadMoreVisibleThreshold: Int = 4,
    onNavigateToDetails: ((ContentListModel, org.skepsun.kototoro.parsers.model.Content, String?) -> Unit)? = null,
    onAddMenuProvider: ((androidx.activity.ComponentActivity, ContentListHost, androidx.lifecycle.LifecycleOwner) -> androidx.core.view.MenuProvider?)? = null,
    listHeader: (@Composable () -> Unit)? = null,
    showQuickFilterInline: Boolean = true,
    quickFilterLeadingContent: (@Composable () -> Unit)? = null,
    quickFilterOverride: QuickFilter? = null,
    enableItemAnimations: Boolean = true,
    retainPagingSnapshotOnDetailsNavigation: Boolean = false,
    gridStateOverride: androidx.compose.foundation.lazy.grid.LazyGridState? = null,
) {
    val pagingFlow = viewModel.pagingContent
    val lazyPagingItems = pagingFlow?.collectAsLazyPagingItems()
    val sourceItems by if (pagingFlow == null) {
        viewModel.content.collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList()) }
    }
    val routeItems = remember(sourceItems, quickFilterOverride) {
        if (quickFilterOverride == null) {
            sourceItems
        } else {
            buildList(sourceItems.size + 1) {
                var replaced = false
                sourceItems.forEach { item ->
                    if (item is QuickFilter) {
                        if (!replaced) {
                            add(quickFilterOverride)
                            replaced = true
                        }
                    } else {
                        add(item)
                    }
                }
                if (!replaced) {
                    add(0, quickFilterOverride)
                }
            }
        }
    }
    // A rail the host draws in its own header stays out of the list: an empty item would still take
    // the grid's row spacing and open a gap under the header.
    val items = remember(routeItems, showQuickFilterInline) {
        if (showQuickFilterInline) routeItems else routeItems.filterNot { it is QuickFilter }
    }
    val listMode by viewModel.listMode.collectAsStateWithLifecycle()
    val gridScale by viewModel.gridScale.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isLoading.collectAsStateWithLifecycle()
    val pagingIsRefreshing = lazyPagingItems?.loadState?.refresh is LoadState.Loading
    val hasMoreItems by viewModel.hasMoreItems.collectAsStateWithLifecycle()

    val glass = allowGlassSelection && useGlassSelection()
    val feedback = LocalSelectionFeedback.current.takeIf { glass }
    val internalMode = rememberSaveable { mutableStateOf(false) }
    val mode = selectionMode ?: internalMode
    var composeSelectionIds by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.Saver<Set<Long>, LongArray>(
            save = { it.toLongArray() }, restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<Long>()) }
    val hapticFeedback = LocalHapticFeedback.current
    var pendingMarkAsCompletedItems by remember { mutableStateOf<List<ContentListModel>?>(null) }

    // When the parent supplies [selectionControl], the parent owns selection state and this
    // route's own chrome reporting is suppressed (exactly one selection bar in the app).
    val usesExternalSelection = selectionControl != null
    val currentSelectionIds = selectionControl?.selectedIds?.value ?: composeSelectionIds
    fun updateSelection(ids: Set<Long>, active: Boolean = ids.isNotEmpty()) {
        if (glass) mode.value = active
        if (selectionControl != null) {
            selectionControl.onSelectionChanged(ids)
        } else {
            composeSelectionIds = ids
        }
    }

    val activity = LocalContext.current as? androidx.activity.ComponentActivity
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val entryPoint = remember(context.applicationContext) {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                BaseApp.BaseAppEntryPoint::class.java,
            )
        }.getOrNull()
    }
    val coroutineScope = rememberCoroutineScope()
    val exceptionResolver = (activity as? BaseComposeActivity)?.exceptionResolver
    val loadedPagingItems = lazyPagingItems?.itemSnapshotList?.items.orEmpty()
    val quickFilter = remember(routeItems) { routeItems.firstOrNull { it is QuickFilter } as? QuickFilter }
    // 返回列表时先用"保留快照"渲染（displayedItems = items + snapshot.items），初始滚动
    // 位置取快照内记录的 firstVisibleItemIndex：详情页刷新会让分页源失效重载，新旧数据
    // 内容/排序错位时，若用【新加载数据】里 anchor 的 index 换算成布局位置去定位旧快照，
    // 会先显示错误页面、之后再被 requestScrollToItem 兜底拉回（可见闪跳）。待切到真实
    // 新数据时，共享控制器会用 anchor item 在新数据里重新对齐到目标位置。
    val retainedPagingState = rememberRetainedPagingSnapshotState(
        // Only paging view models retain a snapshot across details navigation; pages
        // driven by a plain host (the favourites library) pass retainEnabled = false.
        host = viewModel as? RetainedPagingSnapshotHost,
        retainEnabled = retainPagingSnapshotOnDetailsNavigation,
        leadingItems = items,
        lazyPagingItems = lazyPagingItems,
        listMode = listMode,
    )
    val gridState = gridStateOverride ?: retainedPagingState.gridState
    val listState = retainedPagingState.listState
    val detailedListState = retainedPagingState.detailedListState
    val displayed = if (retainedPagingState.displayedPagingItems == null) {
        retainedPagingState.displayedItems
    } else loadedPagingItems
    val cards = remember(displayed) {
        displayed.filterIsInstance<ContentListModel>().associateBy { it.id }
    }
    val order = remember(displayed) { ContentSelectionOrder(cards.keys) }
    // Gesture snapshots are already made of valid keys. Only reconcile against a new dataset,
    // not against every endpoint of a drag.
    val actionableSelectionIds = if (!glass && lazyPagingItems != null) {
        order.reconcile(currentSelectionIds)
    } else currentSelectionIds
    val selecting = actionableSelectionIds.isNotEmpty() || glass && mode.value
    val ready = canReconcileSelection(cards.isNotEmpty(), displayed, lazyPagingItems?.loadState?.refresh)
    LaunchedEffect(order, activePage, glass, ready) {
        if (glass && !activePage) updateSelection(emptySet())
        else if (glass && ready) {
            val valid = order.reconcile(currentSelectionIds)
            if (valid !== currentSelectionIds) updateSelection(valid, mode.value)
        }
    }
    val remoteSelection = selectionIsRemote(cards, actionableSelectionIds)
    val selectedModels by lazy(LazyThreadSafetyMode.NONE) {
        // Preserve display order for dialogs, but materialize only when an action requests it.
        cards.values.filter { it.id in actionableSelectionIds }
    }
    val chrome = if (glass && selecting) {
        org.skepsun.kototoro.main.ui.compose.GlassSelectionChrome(
            actionableSelectionIds, order, cards, selectionCategory,
        )
    } else null
    val quickFilterRailOverride = remember(quickFilter, context) {
        quickFilter?.let { filter ->
            CompactFilterRailOverrideState(
                items = filter.items.mapIndexedNotNull { index, chip ->
                    val option = chip.data as? org.skepsun.kototoro.list.domain.ListFilterOption ?: return@mapIndexedNotNull null
                    val sourceOption = option as? org.skepsun.kototoro.list.domain.ListFilterOption.Source
                    val title = when {
                        sourceOption != null -> resolveSourceTitleForUi(
                            context = context,
                            source = sourceOption.mangaSource,
                            entryPoint = entryPoint,
                        )
                        chip.titleResId != 0 -> context.getString(chip.titleResId)
                        !chip.title.isNullOrBlank() -> chip.title.toString()
                        else -> return@mapIndexedNotNull null
                    }
                    CompactFilterRailItem(
                        id = "${option::class.qualifiedName}:${option.hashCode()}:$index",
                        title = title,
                        isSelected = chip.isChecked,
                        source = sourceOption?.mangaSource,
                        onClick = { (viewModel as? org.skepsun.kototoro.list.domain.QuickFilterListener)?.toggleFilterOption(option) },
                    )
                }.selectedFirst(),
            )
        }
    }

    BackHandler(enabled = activePage && selecting) {
        updateSelection(emptySet())
    }

    if (!usesExternalSelection) {
        if (selecting && activePage) {
            SideEffect {
                val supportedActions = buildSet {
                    add(SelectionAction.SELECT_ALL)
                    add(SelectionAction.PIN)
                    add(SelectionAction.SHARE)
                    add(SelectionAction.SAVE)
                    if (showRemoveOption || onRemoveSelection != null) {
                        add(SelectionAction.REMOVE)
                    }
                    if (onPinSelection == null) {
                        remove(SelectionAction.PIN)
                    }
                    if (onMarkAsCompletedSelection != null) {
                        add(SelectionAction.MARK_AS_COMPLETED)
                    }
                    if (onMarkNsfwSelection != null) {
                        addAll(nsfwSelectionActions(actionableSelectionIds, cards))
                    }
                    if (onMoveToFolderSelection != null) {
                        add(SelectionAction.MOVE_TO_FOLDER)
                    }
                    if (onBindTrackingSelection != null) {
                        add(SelectionAction.BIND_TRACKING)
                    }
                    add(SelectionAction.FAVOURITE)
                }
                val allPinned = onPinSelection != null && actionableSelectionIds.isNotEmpty() &&
                    actionableSelectionIds.all { cards[it]?.isPinned == true }
                onTopBarOverrideChanged(
                    ContentSelectionTopBarOverrideState(
                        glass = chrome,
                        onDeselectAll = { updateSelection(emptySet(), true) },
                        onDeselect = { id -> updateSelection(actionableSelectionIds - id, true) },
                        selectedCount = actionableSelectionIds.size,
                        loadedSelectionCount = cards.keys.size.takeIf { lazyPagingItems != null },
                        isAllNonLocal = remoteSelection,
                        isSingleSelection = actionableSelectionIds.size == 1 &&
                            (!glass || cards[actionableSelectionIds.first()]?.folderSize == 0),
                        showRemoveOption = showRemoveOption,
                        supportedActions = inlineSelectionSupportedActions ?: supportedActions,
                        includeContextualActions = inlineSelectionIncludeContextualActions,
                        allPinned = allPinned,
                        preferredInlineActions = preferredSelectionInlineActions,
                        removeActionIconRes = removeSelectionActionIconRes,
                        removeActionTitleRes = removeSelectionActionTitleRes,
                        fixActionTitleRes = fixSelectionActionTitleRes,
                        onClearSelection = { updateSelection(emptySet()) },
                        onActionClick = { action ->
                            // Actions that need the full content: a page whose cards are
                            // display-only (the favourites library) resolves the stored
                            // contents by id on demand, every other page already
                            // carries the full Content on the card itself.
                            val resolveContents: suspend (Set<Long>) -> List<Content> = { ids ->
                                onResolveSelectionContents?.invoke(ids) ?: selectedModels.map { it.manga }
                            }
                            // Every action works on the works behind the cards (a folder card is all of its works).
                            val selectionWorkIds by lazy(LazyThreadSafetyMode.NONE) {
                                expandSelectionIds?.invoke(actionableSelectionIds) ?: actionableSelectionIds
                            }
                            when (action) {
                                SelectionAction.SELECT_ALL -> {
                                    hapticFeedback.performSelectionHapticFeedback()
                                    updateSelection(cards.keys)
                                }

                                SelectionAction.REMOVE -> {
                                    onRemoveSelection?.invoke(selectionWorkIds)
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.SHARE -> {
                                    val ids = selectionWorkIds
                                    if (onShareSelection != null) {
                                        onShareSelection(ids)
                                    } else {
                                        coroutineScope.launch {
                                            ShareHelper(context).shareContentLinks(resolveContents(ids))
                                        }
                                    }
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.FAVOURITE -> {
                                    val ids = selectionWorkIds
                                    coroutineScope.launch {
                                        appRouter.showSelectionCategories(resolveContents(ids), feedback)
                                    }
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.SAVE -> {
                                    val ids = selectionWorkIds
                                    coroutineScope.launch {
                                        appRouter.showDownloadDialog(resolveContents(ids))
                                    }
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.EDIT_OVERRIDE -> {
                                    val ids = selectionWorkIds
                                    coroutineScope.launch {
                                        val content = resolveContents(ids).singleOrNull()
                                        if (composeSelectionIds != ids) return@launch
                                        if (content != null) {
                                            appRouter.openContentOverrideConfig(content)
                                            if (!glass) updateSelection(emptySet())
                                        } else {
                                            Toast.makeText(
                                                context,
                                                org.skepsun.kototoro.R.string.not_found_404,
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                }

                                SelectionAction.MIGRATE -> {
                                    // Favourites selects work and folder keys. Migration looks up stored manga.
                                    val ids = selectionWorkIds
                                    coroutineScope.launch {
                                        val targets = resolveContents(ids).mapTo(linkedSetOf()) { it.id }
                                        if (targets.isNotEmpty()) appRouter.openMigration(targets.toLongArray())
                                    }
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.PIN -> {
                                    onPinSelection?.invoke(selectionWorkIds, !allPinned)
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.MARK_AS_COMPLETED -> {
                                    pendingMarkAsCompletedItems = selectedModels
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.MARK_AS_NSFW, SelectionAction.MARK_AS_SAFE -> {
                                    onMarkNsfwSelection?.invoke(
                                        selectionWorkIds,
                                        action == SelectionAction.MARK_AS_NSFW,
                                    )
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.MOVE_TO_FOLDER -> {
                                    onMoveToFolderSelection?.invoke(selectionWorkIds)
                                    if (!glass) updateSelection(emptySet())
                                }

                                SelectionAction.BIND_TRACKING -> {
                                    onBindTrackingSelection?.invoke(selectionWorkIds)
                                    if (!glass) updateSelection(emptySet())
                                }
                            }
                        },
                    ),
                )
            }
        } else {
            LaunchedEffect(Unit) {
                onTopBarOverrideChanged(null)
            }
        }
    }

    if (emitFilterRailOverride) {
        SideEffect {
            onFilterRailOverrideChanged(
                if (!selecting) {
                    quickFilterRailOverride
                } else {
                    null
                },
            )
        }
    }

    pendingMarkAsCompletedItems?.let { itemsToMark ->
        ContentActionConfirmationDialog(
            title = stringResource(org.skepsun.kototoro.R.string.mark_as_completed),
            message = stringResource(org.skepsun.kototoro.R.string.mark_as_completed_prompt),
            confirmLabel = stringResource(android.R.string.ok),
            cancelLabel = stringResource(android.R.string.cancel),
            onConfirm = {
                onMarkAsCompletedSelection?.invoke(itemsToMark)
                pendingMarkAsCompletedItems = null
            },
            onDismiss = { pendingMarkAsCompletedItems = null },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            onTopBarOverrideChanged(null)
            if (emitFilterRailOverride) {
                onFilterRailOverrideChanged(null)
            }
        }
    }

    // Error observation
    LaunchedEffect(viewModel.onError) {
        viewModel.onError.collect { event ->
            event?.consume(eventCollector { error ->
                Toast.makeText(context, error.getDisplayMessage(context.resources), Toast.LENGTH_SHORT).show()
                val resolver = (activity as? BaseComposeActivity)?.exceptionResolver
                if (resolver != null && org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver.canResolve(error)) {
                    coroutineScope.launch {
                        if (resolver.resolve(error)) {
                            viewModel.onRetry()
                        }
                    }
                }
            })
        }
    }

    LaunchedEffect(viewModel.onContentMessage) {
        viewModel.onContentMessage.collect { event ->
            event?.consume(eventCollector { message ->
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            })
        }
    }

    LaunchedEffect(viewModel.onContentActionHostRequest) {
        if (EditionProfile.isPure) return@LaunchedEffect
        viewModel.onContentActionHostRequest.collect { event ->
            event?.consume(eventCollector { request ->
                val hostActivity = activity ?: return@eventCollector
                TVBoxActionHostActivity.start(hostActivity) { host ->
                    request.execute(host::complete)
                }
            })
        }
    }

    // Menu Provider
    if (onAddMenuProvider != null) {
        DisposableEffect(viewModel, activity, lifecycleOwner) {
            val menuProvider = onAddMenuProvider(activity ?: return@DisposableEffect onDispose {}, viewModel, lifecycleOwner)
            if (menuProvider != null) {
                activity.addMenuProvider(menuProvider, lifecycleOwner, androidx.lifecycle.Lifecycle.State.RESUMED)
            }
            onDispose {
                if (menuProvider != null) {
                    activity?.removeMenuProvider(menuProvider)
                }
            }
        }
    }

    // Filter Coordinator integration via MainActivity callback
    // When registerFilterCallback is false, the parent composable manages the callback
    // (e.g. FavoritesHostScreen centralizes it to avoid HorizontalPager contention)
    if (registerFilterCallback) {
        val mainChromeController = LocalMainChromeController.current
        val selectedGroupTab by viewModel.currentGroupTab.collectAsStateWithLifecycle()
        val selectedSourceTags by viewModel.currentSourceTags.collectAsStateWithLifecycle()

        DisposableEffect(mainChromeController, viewModel) {
            val callback = object : SearchBarFilterCallback {
                override fun isContentTypeFilterVisible(): Boolean = isContentTypeFilterVisible
                override fun isSourceTagFilterVisible(): Boolean = isSourceTagFilterVisible

                override fun getSelectedContentType(): org.skepsun.kototoro.explore.ui.model.BrowseGroupTab {
                    return viewModel.currentGroupTab.value ?: org.skepsun.kototoro.explore.ui.model.BrowseGroupTab.All
                }

                override fun onContentTypeSelected(tab: org.skepsun.kototoro.explore.ui.model.BrowseGroupTab) {
                    viewModel.setSelectedGroupTab(if (viewModel.currentGroupTab.value == tab) org.skepsun.kototoro.explore.ui.model.BrowseGroupTab.All else tab)
                }

                override fun getSelectedSourceTags(): Set<org.skepsun.kototoro.explore.ui.model.SourceTag> {
                    return viewModel.currentSourceTags.value ?: emptySet()
                }

                override fun onSourceTagSelected(tag: org.skepsun.kototoro.explore.ui.model.SourceTag?) {
                    val current = viewModel.currentSourceTags.value ?: emptySet()
                    viewModel.setSelectedSourceTags(
                        org.skepsun.kototoro.explore.ui.model.SourceTag.toggle(current, tag),
                    )
                }

                override fun getSourceTagEntries(): List<org.skepsun.kototoro.explore.ui.model.SourceTag> {
                    return org.skepsun.kototoro.explore.ui.model.SourceTag.quickFilterEntries
                }
            }

            mainChromeController?.setActiveFilterCallback(callback)
            onDispose {
                mainChromeController?.clearActiveFilterCallback(callback)
            }
        }

        // 每次过滤状态变化时刷新胶囊栏的选中状态
        SideEffect {
            mainChromeController?.refreshFilters()
        }
    }

    fun resolveCloudflareAndRetry() {
        val refreshError = retainedPagingState.displayedPagingItems?.takeIf { it.itemCount == 0 }
            ?.let { (it.loadState.refresh as? LoadState.Error)?.error }
        val error = refreshError ?: items.filterIsInstance<ErrorState>().firstOrNull { item ->
            item.exception.findCloudFlareException() is CloudFlareProtectedException ||
                item.exception.findInteractiveActionRequiredException() != null
        }?.exception
        val actionableError = error?.takeIf {
            it.findCloudFlareException() is CloudFlareProtectedException ||
                it.findInteractiveActionRequiredException() != null
        }
        val retry = {
            if (lazyPagingItems == null) viewModel.onRetry() else lazyPagingItems.retry()
        }
        if (actionableError != null && exceptionResolver != null) {
            coroutineScope.launch {
                if (exceptionResolver.resolve(actionableError, tryAutoResolve = false)) {
                    retry()
                }
            }
        } else {
            retry()
        }
    }

    KototoroContentListScreen(
        displaySection = viewModel.displaySection,
        contentPadding = contentPadding,
        items = retainedPagingState.displayedItems,
        pagingItems = retainedPagingState.displayedPagingItems,
        listMode = listMode,
        isRefreshing = isRefreshing || (retainedPagingState.pagingIsRefreshing && !retainedPagingState.useRetainedPagingSnapshot),
        pullRefreshEnabled = pullRefreshEnabled,
        showScrollbar = showScrollbar,
        showRemoveOption = showRemoveOption,
        sharedTransitionEnabled = sharedTransitionEnabled,
        sharedElementInstanceKey = sharedElementInstanceKey,
        onRefresh = pullRefreshAction ?: {
            if (lazyPagingItems == null) {
                viewModel.onRefresh()
            } else {
                lazyPagingItems.refresh()
            }
        },
        onLoadMore = onLoadMore,
        hasMoreItems = hasMoreItems,
        loadMoreVisibleThreshold = loadMoreVisibleThreshold,
        gridScale = gridScale,
        selectedItemsIds = actionableSelectionIds,
        rangeSelection = if (glass && activePage) {
            GlassListSelection(order, actionableSelectionIds, selecting, ::updateSelection)
        } else null,
        onPrepareItemTransition = { item, coverBounds ->
        },
        onItemClick = itemClick@{ item ->
            if (selecting) {
                hapticFeedback.performSelectionHapticFeedback()
                updateSelection(actionableSelectionIds.toggleTitle(item.id, glass), true)
            } else {
                val content = item.toContentWithOverride()
                if (viewModel.onContentClick(content)) return@itemClick
                if (retainPagingSnapshotOnDetailsNavigation && lazyPagingItems != null) {
                    val snapshotItems = retainedPagingState.currentRetainedSnapshot
                        ?.takeIf { retainedPagingState.useRetainedPagingSnapshot }
                        ?.items
                        ?: loadedPagingItems
                    val (firstVisibleIndex, firstVisibleScrollOffset) = when (listMode) {
                        ListMode.GRID,
                        ListMode.COMPACT_GRID,
                        ListMode.MOVIE_GRID,
                        ListMode.COMPACT_MOVIE_GRID ->
                            retainedPagingState.gridState.firstVisibleItemIndex to
                                retainedPagingState.gridState.firstVisibleItemScrollOffset
                        ListMode.LIST ->
                            retainedPagingState.listState.firstVisibleItemIndex to
                                retainedPagingState.listState.firstVisibleItemScrollOffset
                        ListMode.DETAILED_LIST ->
                            retainedPagingState.detailedListState.firstVisibleItemIndex to
                                retainedPagingState.detailedListState.firstVisibleItemScrollOffset
                    }
                    val firstVisiblePagingIndex = (firstVisibleIndex - items.size).coerceAtLeast(0)
                    retainedPagingState.captureOnNavigate(
                        item,
                        snapshotItems,
                        firstVisibleIndex,
                        firstVisibleScrollOffset,
                        listMode,
                        firstVisiblePagingIndex,
                    )
                }
                val sharedElementKey = contentListSharedElementKey(item, sharedElementInstanceKey)
                if (onNavigateToDetails != null) {
                    onNavigateToDetails(item, content, sharedElementKey)
                } else {
                    appRouter.openResolvedDetails(content, sharedElementKey = sharedElementKey)
                }
            }
        },
        onItemLongClick = { item ->
            if (glass) hapticFeedback.performSelectionHapticFeedback()
            if (actionableSelectionIds.isEmpty()) {
                updateSelection(setOf(item.id))
            } else {
                updateSelection(actionableSelectionIds.toggleTitle(item.id, glass), true)
            }
        },
        onClearSelection = { updateSelection(emptySet()) },
        onSelectionAction = { action ->
            when (action) {
                SelectionAction.SELECT_ALL -> {
                    hapticFeedback.performSelectionHapticFeedback()
                    updateSelection(cards.keys)
                }
                SelectionAction.REMOVE -> {
                    onRemoveSelection?.invoke(expandSelectionIds?.invoke(actionableSelectionIds) ?: actionableSelectionIds)
                    updateSelection(emptySet())
                }
                SelectionAction.SHARE -> {
                    onShareSelection?.invoke(expandSelectionIds?.invoke(actionableSelectionIds) ?: actionableSelectionIds)
                    updateSelection(emptySet())
                }
                else -> {}
            }
        },
        onQuickFilterOptionClick = { option ->
            (viewModel as? org.skepsun.kototoro.list.domain.QuickFilterListener)?.toggleFilterOption(option)
        },
        onEmptyActionClick = {
            if (onEmptyActionClick != null) {
                onEmptyActionClick.invoke()
            } else {
                val quickFilterListener = viewModel as? org.skepsun.kototoro.list.domain.QuickFilterListener
                if (quickFilterListener != null) {
                    quickFilterListener.clearFilter()
                } else {
                    resolveCloudflareAndRetry()
                }
            }
        },
        onRetry = { resolveCloudflareAndRetry() },
        onSecondaryAction = { error ->
            error.getCauseUrl()?.let { url ->
                appRouter.openBrowser(url, null, null)
            }
        },
        showInlineSelectionTopBar = showInlineSelectionTopBar,
        loadedSelectionCount = cards.keys.size.takeIf { lazyPagingItems != null },
        inlineSelectionBarAnimated = inlineSelectionBarAnimated,
        inlineSelectionSupportedActions = inlineSelectionSupportedActions,
        inlineSelectionIncludeContextualActions = inlineSelectionIncludeContextualActions,
        listHeader = listHeader?.let { header ->
            {
                val inactive = glass && selecting
                androidx.compose.foundation.layout.Box(Modifier.suppressTransitionInput(inactive)
                    .then(if (inactive) Modifier.alpha(.56f) else Modifier)) {
                    header()
                }
            }
        },
        showQuickFilterInline = showQuickFilterInline,
        quickFilterLeadingContent = quickFilterLeadingContent,
        enableItemAnimations = enableItemAnimations,
        gridState = gridState,
        listState = listState,
        detailedListState = detailedListState,
    )
}
