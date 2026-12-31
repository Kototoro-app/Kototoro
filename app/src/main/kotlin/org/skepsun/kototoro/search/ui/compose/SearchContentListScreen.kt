package org.skepsun.kototoro.search.ui.compose


import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.core.edition.EditionProfile
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.focusGroup
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvDownFocusLink
import org.skepsun.kototoro.core.ui.adaptive.TabletLayoutTokens
import org.skepsun.kototoro.core.ui.adaptive.tabletOverlaysFitTogether
import org.skepsun.kototoro.core.ui.adaptive.tabletPreviewCardWidth
import android.app.Activity
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import com.kyant.shapes.RoundedRectangle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.compose.NextFrameOnReturn
import org.skepsun.kototoro.core.exceptions.resolve.ExceptionResolver
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.parsers.network.CloudFlareHelper
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.TabletListPreviewMode
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.util.FoldableUtils
import org.skepsun.kototoro.core.ui.compose.contentCoverSharedKey
import org.skepsun.kototoro.core.ui.compose.clearFailedContentSourceIcon
import org.skepsun.kototoro.core.ui.compose.rememberResolvedSourceTitle
import org.skepsun.kototoro.core.ui.compose.SheetDragHandle
import org.skepsun.kototoro.core.ui.compose.StableAnchoredSheetLayout
import org.skepsun.kototoro.core.ui.compose.LocalArtworkBackdrop
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.model.titleRes
import org.skepsun.kototoro.core.util.ShareHelper
import org.skepsun.kototoro.core.util.ext.mangaSourceExtra
import org.skepsun.kototoro.core.util.ext.getCauseUrl
import org.skepsun.kototoro.core.util.ext.findCloudFlareException
import org.skepsun.kototoro.core.parser.favicon.directFaviconUriOrNull
import org.skepsun.kototoro.core.parser.tvbox.TVBoxActionHostActivity
import org.skepsun.kototoro.list.ui.compose.ContentSelectionOrder
import org.skepsun.kototoro.list.ui.compose.GlassListSelection
import org.skepsun.kototoro.list.ui.compose.GlassSelectionToolbar
import org.skepsun.kototoro.list.ui.compose.LocalSelectionRail
import org.skepsun.kototoro.list.ui.compose.selectionRailPadding
import org.skepsun.kototoro.list.ui.compose.standaloneSelectionRail
import org.skepsun.kototoro.list.ui.compose.rememberGlassSelectionMotion
import org.skepsun.kototoro.list.ui.compose.SelectionFeedbackHost
import org.skepsun.kototoro.list.ui.compose.rememberSelectionFeedback
import org.skepsun.kototoro.list.ui.compose.useGlassSelection
import org.skepsun.kototoro.list.ui.compose.selectionIsRemote
import org.skepsun.kototoro.list.ui.compose.behindSelectionReview
import org.skepsun.kototoro.list.ui.compose.canReconcileSelection
import org.skepsun.kototoro.list.ui.compose.LocalSelectionOverlay
import org.skepsun.kototoro.list.ui.compose.rememberCatalogueOverlay
import org.skepsun.kototoro.list.ui.compose.toggleTitle
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.GlassSelectionChrome
import org.skepsun.kototoro.main.ui.compose.MainSelectionTopChrome
import org.skepsun.kototoro.list.ui.compose.SelectionAction
import org.skepsun.kototoro.list.ui.compose.contentListSharedElementKey
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyleTokens
import org.skepsun.kototoro.reader.ui.ReaderState
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.skepsun.kototoro.list.ui.compose.GridSizeRange

import org.skepsun.kototoro.list.ui.compose.KototoroContentListScreen
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.list.ui.model.ErrorState
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.QuickFilter
import org.skepsun.kototoro.space.domain.SpaceId
import org.skepsun.kototoro.local.ui.LocalListViewModel
import org.skepsun.kototoro.remotelist.ui.RemoteListViewModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable

internal val SearchPinnedChipHeight = 32.dp
internal val SearchPinnedRowTopPadding = 6.dp
internal val SearchPinnedRowBottomPadding = 8.dp
// Reserve the same height as the rendered strip, so the overlay does not cover the first work row.
private val SearchPinnedRowVisualHeight =
    SearchPinnedRowTopPadding + SearchPinnedChipHeight + SearchPinnedRowBottomPadding


private data class SearchContentPreparedItems(
    val quickFilter: QuickFilter?,
    val contentItems: List<ListModel>,
    val contentListItems: List<ContentListModel>,
)

private fun prepareSearchContentItems(items: List<ListModel>): SearchContentPreparedItems {
    var quickFilter: QuickFilter? = null
    val contentItems = ArrayList<ListModel>()
    val contentListItems = ArrayList<ContentListModel>()
    items.forEach { item ->
        if (item is QuickFilter && quickFilter == null) {
            quickFilter = item
        } else {
            contentItems += item
            if (item is ContentListModel) {
                contentListItems += item
            }
        }
    }
    return SearchContentPreparedItems(
        quickFilter = quickFilter,
        contentItems = contentItems,
        contentListItems = contentListItems,
    )
}

internal fun lerpFloat(
    start: Float,
    endInclusive: Float,
    fraction: Float,
): Float = start + (endInclusive - start) * fraction.coerceIn(0f, 1f)

internal fun resolveSearchTopBarCollapseOffset(
    collapseOffsetPx: Float,
    maxCollapsePx: Float,
    isNavBarPinned: Boolean,
): Float {
    if (isNavBarPinned) return 0f
    return collapseOffsetPx.coerceIn(0f, maxCollapsePx.coerceAtLeast(0f))
}

internal fun updateSearchTopBarCollapseOffset(
    currentOffsetPx: Float,
    consumedDeltaY: Float,
    maxCollapsePx: Float,
    isNavBarPinned: Boolean,
    searchMode: Boolean,
): Float {
    if (isNavBarPinned) return 0f
    val safeMax = maxCollapsePx.coerceAtLeast(0f)
    if (searchMode || consumedDeltaY == 0f) {
        return currentOffsetPx.coerceIn(0f, safeMax)
    }
    return (currentOffsetPx - consumedDeltaY).coerceIn(0f, safeMax)
}

@Composable
private fun SearchFilterSheetSurface(
    modifier: Modifier = Modifier,
    dragModifier: Modifier,
    contentTopPadding: Dp = 0.dp,
    contentBottomPadding: Dp = 0.dp,
    visibleHeightPxProvider: (() -> Float)? = null,
    content: @Composable () -> Unit,
) {
    SearchFilterDrawerGlassSurface(
        modifier = modifier,
        cornerRadius = 28.dp,
        visibleHeightPxProvider = visibleHeightPxProvider,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = contentTopPadding,
                    bottom = contentBottomPadding,
                )
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(dragModifier)
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                SheetDragHandle()
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(dragModifier),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SearchDialogSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    GlassSurface(
        modifier = modifier,
        shape = RoundedRectangle(24.dp),
        style = GlassDefaults.prominentStyle(),
        dialogSurface = true,
        componentRole = GlassComponentRole.Dialog,
        pressFeedbackEnabled = SEARCH_OVERLAY_PANEL_PRESS_FEEDBACK_ENABLED,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun SearchInputDialogSurface(
    onDismissRequest: () -> Unit,
    title: String,
    content: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.16f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.Center,
        ) {
            SearchDialogSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    content()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actions()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppSearchContentListRoute(
    appRouter: AppRouter,
    onBackClick: () -> Unit,
    onOpenDetails: ((Content, String?) -> Unit)? = null,
    activeSpaceId: SpaceId? = null,
    onSpaceSwitcherClick: () -> Unit = {},
    sharedTransitionEnabled: Boolean = true,
    viewModel: RemoteListViewModel = hiltViewModel(),
) {
    val items by viewModel.content.collectAsStateWithLifecycle()
    val isRandomLoading by viewModel.isRandomLoading.collectAsStateWithLifecycle(false)
    val filterSnapshot by viewModel.filterCoordinator.observe()
        .collectAsStateWithLifecycle(viewModel.filterCoordinator.snapshot())
    val listMode by viewModel.listMode.collectAsStateWithLifecycle(ListMode.GRID)
    val localLibraryViewModel = viewModel as? LocalListViewModel
    val displaySection = if (localLibraryViewModel == null) ListDisplaySection.SEARCH else ListDisplaySection.LOCAL
    val resolvedSourceTitle = if (localLibraryViewModel == null) {
        rememberResolvedSourceTitle(viewModel.source)
    } else {
        stringResource(R.string.local_manga_storage)
    }
    val source = viewModel.source
    val sortOrderProperty by viewModel.filterCoordinator.sortOrder.collectAsStateWithLifecycle()
    val tagsProperty by viewModel.filterCoordinator.tags.collectAsStateWithLifecycle()
    val tagsExcludedProperty by viewModel.filterCoordinator.tagsExcluded.collectAsStateWithLifecycle()
    val contentTypesProperty by viewModel.filterCoordinator.contentTypes.collectAsStateWithLifecycle()
    val statesProperty by viewModel.filterCoordinator.states.collectAsStateWithLifecycle()
    val localeProperty by viewModel.filterCoordinator.locale.collectAsStateWithLifecycle()
    val authorsProperty by viewModel.filterCoordinator.authors.collectAsStateWithLifecycle()
    val savedFiltersProperty by viewModel.filterCoordinator.savedFilters.collectAsStateWithLifecycle()

    val isFilterSaveEnabled = filterSnapshot.listFilter.isNotEmpty() && savedFiltersProperty.selectedItems.isEmpty()

    val context = LocalContext.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val settings = remember(context.applicationContext) { AppSettings(context.applicationContext) }
    val gridSize = settings.observeAsState(
        *AppSettings.gridSizeKeysOf(displaySection).toTypedArray(),
    ) { gridSizeOf(displaySection) }.value
    val gridScale = gridSize / 100f
    val tabletUiMode by settings.observeAsState(AppSettings.KEY_TABLET_UI_MODE) { tabletUiMode }
    val tabletListPreviewMode by settings.observeAsState(AppSettings.KEY_TABLET_LIST_PREVIEW_MODE) {
        tabletListPreviewMode
    }
    val tabletPreviewCardStyle by settings.observeAsState(AppSettings.KEY_TABLET_PREVIEW_CARD_STYLE) {
        tabletPreviewCardStyle
    }
    val isTabletListFilterPanelDefaultOpen by settings.observeAsState(
        AppSettings.KEY_TABLET_LIST_FILTER_PANEL_DEFAULT,
    ) {
        isTabletListFilterPanelDefaultOpen
    }
    val hideInLibrary by viewModel.filterCoordinator.hideInLibrary.collectAsState()
    val globalTagBlacklist by settings.observeAsState(AppSettings.KEY_GLOBAL_TAG_BLACKLIST) {
        this.globalTagBlacklist
    }
    val isNavBarPinned by settings.observeAsState(AppSettings.KEY_NAV_PINNED) {
        isNavBarPinned
    }
    val isWideAdaptiveLayout = remember(context, configuration.orientation, configuration.screenWidthDp, tabletUiMode) {
        FoldableUtils.shouldUseTabletLayout(context, settings, configuration)
    }
    // Side pane and floating both mean the floating preview card now; the grid never reflows.
    val isPreviewAvailable = isWideAdaptiveLayout && tabletListPreviewMode != TabletListPreviewMode.OFF
    val windowWidth = configuration.screenWidthDp.dp

    val preparedItems = remember(items) { prepareSearchContentItems(items) }
    val quickFilter = preparedItems.quickFilter
    val contentItems = preparedItems.contentItems
    val contentListItems = preparedItems.contentListItems
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val exceptionResolver = (context as? org.skepsun.kototoro.core.ui.BaseComposeActivity)?.exceptionResolver
    val openDetailsHandler = remember(appRouter, onOpenDetails) {
        onOpenDetails ?: { content: Content, sharedKey: String? ->
            appRouter.openResolvedDetails(content, sharedElementKey = sharedKey)
        }
    }

    LaunchedEffect(viewModel.source.name) {
        clearFailedContentSourceIcon(viewModel.source.name)
        val faviconUri = viewModel.source.directFaviconUriOrNull() ?: return@LaunchedEffect
        val cacheKey = "${viewModel.source.name}#${R.style.FaviconDrawable_Small}"
        val request = ImageRequest.Builder(context)
            .data(faviconUri)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .mangaSourceExtra(viewModel.source)
            .build()
        if (SingletonImageLoader.get(context).execute(request) is SuccessResult) {
            clearFailedContentSourceIcon(viewModel.source.name)
        }
    }

    var searchMode by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf(filterSnapshot.listFilter.query.orEmpty()) }
    var collapseOffsetPx by rememberSaveable { mutableFloatStateOf(0f) }
    // Tablet panels live in the view model so they survive a trip to details; the phone's filter
    // sheet is local.
    val panels by viewModel.panels.state.collectAsStateWithLifecycle()
    val previewContent = panels.previewContent
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    var isPreviewDetailsLoading by remember { mutableStateOf(false) }
    var hasPreviewDetailsError by remember { mutableStateOf(false) }
    var previewReloadKey by remember { mutableIntStateOf(0) }

    fun setFilterDrawerOpen(open: Boolean) {
        if (open && panels.previewContentId != null && !tabletOverlaysFitTogether(windowWidth)) {
            viewModel.panels.closePreview()
        }
        viewModel.panels.setFilterOpen(open)
    }
    fun openContentOrPreview(item: ContentListModel) {
        val content = item.toContentWithOverride()
        if (viewModel.onContentClick(content)) return

        val sharedElementKey = contentListSharedElementKey(item, null)
        when {
            !isPreviewAvailable -> openDetailsHandler(content, sharedElementKey)
            // A second tap on the previewed work opens its details.
            panels.previewContentId == content.id -> openDetailsHandler(previewContent ?: content, sharedElementKey)
            else -> {
                if (panels.filterOpen && !tabletOverlaysFitTogether(windowWidth)) {
                    viewModel.panels.setFilterOpen(false)
                }
                viewModel.panels.openPreview(content)
            }
        }
    }
    val glass = useGlassSelection()
    val feedback = rememberSelectionFeedback()
    var selectedItemsIds by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.Saver<Set<Long>, LongArray>(
            save = { it.toLongArray() }, restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<Long>()) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    val showSelectionTopBar = selectedItemsIds.isNotEmpty() || glass && selectionMode
    val cards = remember(contentListItems) { contentListItems.associateBy { it.id } }
    val order = remember(contentListItems) { ContentSelectionOrder(cards.keys) }
    fun clearSelection() {
        selectedItemsIds = emptySet()
        selectionMode = false
    }
    val hapticFeedback = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    val isTv = LocalUiPresentationConfig.current.isTv
    val cardFocus = if (isTv) remember { FocusRequester() } else null
    val visibleCards = if (isTv) remember { FocusRequester() } else null
    val selectedItems by lazy(LazyThreadSafetyMode.NONE) {
        contentListItems.asSequence().filter { it.id in selectedItemsIds }.map { it.manga }.toSet()
    }
    val isAllNonLocal = localLibraryViewModel == null && selectionIsRemote(cards, selectedItemsIds)
    var pendingLocalRemove by remember { mutableStateOf<Set<Long>?>(null) }
    pendingLocalRemove?.let { ids ->
        AlertDialog(
            onDismissRequest = { pendingLocalRemove = null },
            title = { Text(stringResource(R.string.delete_manga)) },
            text = { Text(stringResource(R.string.text_delete_local_manga_batch)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingLocalRemove = null
                    localLibraryViewModel?.delete(ids)
                    clearSelection()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingLocalRemove = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    BackHandler(enabled = searchMode) {
        searchMode = false
    }

    LaunchedEffect(filterSnapshot.listFilter.query, searchMode) {
        if (!searchMode) {
            searchQuery = filterSnapshot.listFilter.query.orEmpty()
        }
    }

    var autoApplyDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showFilterSheet, isWideAdaptiveLayout) {
        val shouldAutoApply = (isWideAdaptiveLayout || showFilterSheet) && !autoApplyDone
        if (shouldAutoApply) {
            autoApplyDone = true
            savedFiltersProperty.availableItems
                .filter { it.autoEnabled && it !in savedFiltersProperty.selectedItems }
                .forEach { viewModel.filterCoordinator.toggleSavedFilter(it) }
        }
    }

    LaunchedEffect(viewModel.onOpenContent) {
        viewModel.onOpenContent.collect { event ->
            event?.consume { content ->
                openDetailsHandler(
                    content,
                    contentCoverSharedKey(content, content.coverUrl),
                )
            }
        }
    }

    LaunchedEffect(viewModel.onContentMessage) {
        viewModel.onContentMessage.collect { event ->
            event?.consume { message ->
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(viewModel.onContentActionHostRequest) {
        if (EditionProfile.isPure) return@LaunchedEffect
        viewModel.onContentActionHostRequest.collect { event ->
            event?.consume { request ->
                val hostActivity = activity ?: return@consume
                TVBoxActionHostActivity.start(hostActivity) { host ->
                    request.execute(host::complete)
                }
            }
        }
    }

    LaunchedEffect(isPreviewAvailable) {
        if (!isPreviewAvailable) viewModel.panels.closePreview()
    }

    // Only fills in the content after process death; an empty or loading list never closes the preview.
    LaunchedEffect(contentListItems) {
        viewModel.panels.restorePreviewFrom(contentListItems.map { it.toContentWithOverride() })
    }

    LaunchedEffect(panels.previewContentId, previewReloadKey) {
        val previewId = panels.previewContentId ?: return@LaunchedEffect
        val previewItem = contentListItems.firstOrNull { it.id == previewId } ?: return@LaunchedEffect
        isPreviewDetailsLoading = true
        hasPreviewDetailsError = false
        runCatchingCancellable { viewModel.loadPreviewDetails(previewItem) }
            .onSuccess(viewModel.panels::updatePreviewContent)
            .onFailure { hasPreviewDetailsError = true }
        isPreviewDetailsLoading = false
    }

    val ready = canReconcileSelection(cards.isNotEmpty(), contentItems)
    LaunchedEffect(order, ready) {
        if (ready && selectedItemsIds.isNotEmpty()) {
            selectedItemsIds = order.reconcile(selectedItemsIds)
        }
    }

    val interfaceTokens = LocalInterfaceStyleTokens.current
    val topActionsHeight = interfaceTokens.mainTopBarHeight
    val topActionsHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        topActionsHeight.toPx()
    }
    val statusBarTopPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val maxCollapsePx = topActionsHeightPx
    val extractedPinnedTags = remember(contentListItems, filterSnapshot.listFilter.tags, tagsProperty.availableItems) {
        buildSourcePinnedTags(
            contentItems = contentListItems,
            selectedTags = filterSnapshot.listFilter.tags,
            availableTags = tagsProperty.availableItems.flatMap { it.tags },
        )
    }
    val showPinnedRow = !searchMode && (quickFilter != null || extractedPinnedTags.isNotEmpty() || !filterSnapshot.listFilter.query.isNullOrBlank())
    val showSourcePageControls = viewModel.supportsPageJump && !searchMode && !showSelectionTopBar
    val topOverlayHeight = statusBarTopPadding + topActionsHeight +
        (if (showPinnedRow) SearchPinnedRowVisualHeight else 0.dp) +
        (if (showSourcePageControls || glass && viewModel.supportsPageJump && !searchMode) SourcePageControlsHeight else 0.dp)
    val wideGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val wideListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val wideDetailedListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val pagePosition by viewModel.directPagePosition.collectAsStateWithLifecycle()
    val firstVisibleWorkId by remember(listMode, showSourcePageControls, wideGridState, wideListState, wideDetailedListState) {
        derivedStateOf {
            if (!showSourcePageControls) return@derivedStateOf null
            when (listMode) {
                ListMode.LIST -> wideListState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull {
                    if (it.index >= wideListState.firstVisibleItemIndex) it.key as? Long else null
                }
                ListMode.DETAILED_LIST -> wideDetailedListState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull {
                    if (it.index >= wideDetailedListState.firstVisibleItemIndex) it.key as? Long else null
                }
                else -> wideGridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull {
                    if (it.index >= wideGridState.firstVisibleItemIndex) it.key as? Long else null
                }
            }
        }
    }
    val isAtListStart by remember(listMode, showSourcePageControls, wideGridState, wideListState, wideDetailedListState) {
        derivedStateOf {
            showSourcePageControls && when (listMode) {
                ListMode.LIST -> !wideListState.canScrollBackward
                ListMode.DETAILED_LIST -> !wideDetailedListState.canScrollBackward
                else -> !wideGridState.canScrollBackward
            }
        }
    }
    var showPageJump by rememberSaveable(source.name) { mutableStateOf(false) }
    var pageJumpText by rememberSaveable(source.name) { mutableStateOf("") }
    val isSourceLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel.pageJumpEvent) {
        viewModel.pageJumpEvent.collect { event ->
            event?.consume { succeeded ->
                if (succeeded) {
                    collapseOffsetPx = 0f
                    viewModel.panels.closePreview()
                    wideGridState.requestScrollToItem(0)
                    wideListState.requestScrollToItem(0)
                    wideDetailedListState.requestScrollToItem(0)
                } else {
                    Toast.makeText(context, R.string.source_jump_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    LaunchedEffect(viewModel.previousPageUnavailable) {
        viewModel.previousPageUnavailable.collect { event ->
            event?.consume {
                Toast.makeText(context, R.string.source_previous_page_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (showPageJump && viewModel.supportsPageJump) {
        val target = pageJumpText.toIntOrNull()?.takeIf { it >= 1 }
        AlertDialog(
            onDismissRequest = { showPageJump = false },
            title = { Text(stringResource(R.string.source_jump_to_page)) },
            text = {
                OutlinedTextField(
                    value = pageJumpText,
                    onValueChange = { value ->
                        if (value.length <= 10 && value.all { it in '0'..'9' }) pageJumpText = value
                    },
                    label = { Text(stringResource(R.string.source_jump_page_number)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = target != null && !isSourceLoading,
                    onClick = {
                        target?.let(viewModel::jumpToPage)
                        showPageJump = false
                    },
                ) { Text(stringResource(R.string.source_jump_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showPageJump = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    val providedLayerBackdrop = LocalLiquidGlassLayerBackdrop.current
    val backdropBackground = MaterialTheme.colorScheme.background
    val artworkBackdrop = LocalArtworkBackdrop.current
    val opaqueFallbackBackground = resolveOpaqueFilterBackdropBaseColor(
        background = backdropBackground,
        surface = MaterialTheme.colorScheme.surface,
    )
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val fallbackLayerBackdrop = if (isIosStyle && providedLayerBackdrop == null) {
        rememberLayerBackdrop {
            drawRect(if (artworkBackdrop != null) backdropBackground else opaqueFallbackBackground)
            drawContent()
        }
    } else {
        null
    }
    val listLayerBackdrop = providedLayerBackdrop ?: fallbackLayerBackdrop
    val resolvedGlassBackdrop = when {
        !isIosStyle || listLayerBackdrop == null -> null
        artworkBackdrop != null -> rememberCombinedBackdrop(artworkBackdrop, listLayerBackdrop)
        else -> listLayerBackdrop
    }
    // Like the main shell: iOS blurs the list it already records for glass; Material records the list only while
    // the edge blur is on, and never exposes that layer to glass components.
    val isTopEdgeBlurred = immersiveEdgeBlurRadius() > 0.dp &&
        LocalGlassPrefs.current?.isTopImmersiveEdgeEnabled != false
    val materialEdgeLayer = if (!isIosStyle && isTopEdgeBlurred) {
        rememberLayerBackdrop {
            drawRect(if (artworkBackdrop != null) backdropBackground else opaqueFallbackBackground)
            drawContent()
        }
    } else {
        null
    }
    val topEdgeBackdrop = when {
        isIosStyle -> resolvedGlassBackdrop
        materialEdgeLayer == null -> null
        artworkBackdrop != null -> rememberCombinedBackdrop(artworkBackdrop, materialEdgeLayer)
        else -> materialEdgeLayer
    }
    val liquidGlassSourceModifier = when {
        isIosStyle && listLayerBackdrop != null -> Modifier.layerBackdrop(listLayerBackdrop)
        materialEdgeLayer != null -> Modifier.layerBackdrop(materialEdgeLayer)
        else -> Modifier
    }

    BackHandler(enabled = previewContent != null || (isWideAdaptiveLayout && panels.filterOpen)) {
        if (previewContent != null) viewModel.panels.closePreview() else viewModel.panels.setFilterOpen(false)
    }

    LaunchedEffect(isNavBarPinned) {
        if (isNavBarPinned && collapseOffsetPx != 0f) {
            collapseOffsetPx = 0f
        }
    }

    val nestedScrollConnection = remember(maxCollapsePx, searchMode, isNavBarPinned) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val newOffset = updateSearchTopBarCollapseOffset(
                    currentOffsetPx = collapseOffsetPx,
                    consumedDeltaY = consumed.y,
                    maxCollapsePx = maxCollapsePx,
                    isNavBarPinned = isNavBarPinned,
                    searchMode = searchMode,
                )
                if (newOffset != collapseOffsetPx) {
                    collapseOffsetPx = newOffset
                }
                return Offset.Zero
            }
        }
    }

    fun resolveErrorAndRetry() {
        val error = items
            .filterIsInstance<ErrorState>()
            .firstOrNull { ExceptionResolver.canResolve(it.exception) }
            ?.exception
        Log.i("SearchCfResolver", "retry clicked error=${error?.javaClass?.name} resolver=${exceptionResolver != null}")
        if (error != null && exceptionResolver != null) {
            coroutineScope.launch {
                Log.i("SearchCfResolver", "starting manual resolver")
                val cloudflare = error.findCloudFlareException()
                val resolverError = if (
                    cloudflare is CloudFlareProtectedException && cloudflare.source == UnknownContentSource
                ) {
                    CloudFlareProtectedException(cloudflare.url, viewModel.source, cloudflare.headers)
                } else {
                    error
                }
                if (exceptionResolver.resolve(resolverError, tryAutoResolve = false)) {
                    Log.i(
                        "SearchCfResolver",
                        "manual resolver succeeded, retrying source=${viewModel.source.name} " +
                            "challengeUrl=${cloudflare?.url}",
                    )
                    viewModel.onRetry()
                } else {
                    Log.w("SearchCfResolver", "manual resolver failed or was unavailable")
                }
            }
        } else {
            Log.w("SearchCfResolver", "no resolvable error or resolver, retrying directly")
            viewModel.onRetry()
        }
    }

    fun openErrorInBrowser(error: Throwable) {
        val url = error.findCloudFlareException()?.url ?: error.getCauseUrl() ?: return
        appRouter.openBrowser(
            url = CloudFlareHelper.getChallengeUrl(url),
            source = viewModel.source,
            title = null,
        )
    }

    BackHandler(enabled = showSelectionTopBar) { clearSelection() }
    val selectionBar = if (showSelectionTopBar) {
        ContentSelectionTopBarOverrideState(
            glass = if (glass) GlassSelectionChrome(
                selectedItemsIds, order, cards, resolvedSourceTitle,
            ) else null,
            selectedCount = selectedItemsIds.size,
            loadedSelectionCount = cards.size.takeIf { glass },
            // Remote results need not exist in Room, which migration requires.
            includeContextualActions = false,
            isAllNonLocal = isAllNonLocal,
            isSingleSelection = selectedItemsIds.size == 1,
            showRemoveOption = localLibraryViewModel != null,
            removeActionTitleRes = R.string.delete.takeIf { localLibraryViewModel != null },
            onDeselect = { id ->
                selectionMode = true
                selectedItemsIds = selectedItemsIds - id
            },
            onDeselectAll = {
                selectionMode = true
                selectedItemsIds = emptySet()
            },
            supportedActions = buildSet {
                add(SelectionAction.SHARE)
                add(SelectionAction.FAVOURITE)
                if (isAllNonLocal) add(SelectionAction.SAVE)
                if (localLibraryViewModel != null) add(SelectionAction.REMOVE)
            },
            onClearSelection = ::clearSelection,
            onActionClick = { action ->
                when (action) {
                    SelectionAction.SELECT_ALL -> {
                        if (glass) hapticFeedback.performSelectionHapticFeedback()
                        selectionMode = true
                        selectedItemsIds = cards.keys
                    }
                    SelectionAction.SHARE -> {
                        if (localLibraryViewModel == null) {
                            ShareHelper(context).shareContentLinks(selectedItems)
                        } else {
                            // Same local file sharing path as the existing On device library.
                            val files = selectedItems.mapNotNull { content ->
                                val uri = android.net.Uri.parse(content.url)
                                uri.path?.takeIf { uri.scheme == "file" }?.let { path ->
                                    java.io.File(path).takeIf { it.isFile }
                                }
                            }
                            if (files.size != selectedItems.size || runCatching {
                                    ShareHelper(context).shareCbz(files)
                                }.isFailure
                            ) {
                                Toast.makeText(context, R.string.operation_not_supported, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    SelectionAction.REMOVE -> if (localLibraryViewModel != null) pendingLocalRemove = selectedItemsIds.toSet()
                    SelectionAction.FAVOURITE -> appRouter.showSelectionCategories(selectedItems, feedback.takeIf { glass })
                    SelectionAction.SAVE -> if (isAllNonLocal) appRouter.showDownloadDialog(selectedItems)
                    else -> Unit
                }
                if (!glass && action in setOf(SelectionAction.SHARE, SelectionAction.FAVOURITE, SelectionAction.SAVE)) {
                    clearSelection()
                }
            },
        )
    } else null
    val motion = rememberGlassSelectionMotion(selectionBar)
    val toolbar = motion.toolbar ?: selectionBar
    val selectingGlass = toolbar?.glass != null
    LaunchedEffect(selectingGlass) {
        if (selectingGlass) {
            viewModel.panels.closePreview()
            viewModel.panels.setFilterOpen(false)
            showFilterSheet = false
        }
    }
    val topBarContent: @Composable () -> Unit = {
        if (toolbar != null) {
            MainSelectionTopChrome(toolbar, motion.headerModifier())
        } else {
                SearchContentTopBar(
                    searchMode = searchMode,
                    searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onSearchOpen = { searchMode = true },
                    onSearchClose = { searchMode = false },
                    onSearchSubmit = {
                        viewModel.filterCoordinator.setQuery(searchQuery.takeIf { it.isNotBlank() })
                        searchMode = false
                    },
                    focusRequester = focusRequester,
                    // The pinned row overlays the full-height list. Prefer the last card, then let
                    // the visible group pick a child if the original card was recycled.
                    pinnedRowModifier = if (isTv && contentListItems.isNotEmpty()) {
                        Modifier.tvDownFocusLink(cardFocus).tvDownFocusLink(visibleCards)
                    } else {
                        Modifier
                    },
                    sourceTitle = resolvedSourceTitle,
                activeQuery = filterSnapshot.listFilter.query,
                currentSortLabel = stringResource(filterSnapshot.sortOrder.titleRes),
                isFilterApplied = viewModel.filterCoordinator.isFilterApplied,
                quickFilter = quickFilter,
                pinnedTags = extractedPinnedTags,
                selectedTags = filterSnapshot.listFilter.tags,
                listMode = listMode,
                gridSize = gridSize,
                topActionsHeight = topActionsHeight,
                collapseOffsetPx = resolveSearchTopBarCollapseOffset(
                    collapseOffsetPx = collapseOffsetPx,
                    maxCollapsePx = maxCollapsePx,
                    isNavBarPinned = isNavBarPinned,
                ),
                isRandomLoading = isRandomLoading,
                activeSpaceId = activeSpaceId,
                onBackClick = onBackClick,
                onSpaceSwitcherClick = onSpaceSwitcherClick,
                onRandomClick = viewModel::openRandom,
                currentPage = if (showSourcePageControls) {
                    firstVisibleWorkId?.let(pagePosition.pageByContentId::get) ?: pagePosition.firstPage
                } else null,
                pageControlsEnabled = !isSourceLoading,
                showPreviousPage = isAtListStart && pagePosition.previousPage != null,
                onLoadPreviousPage = viewModel::loadPreviousPage,
                onJumpToPage = {
                    pageJumpText = ""
                    showPageJump = true
                },
                onFilterClick = {
                    if (isWideAdaptiveLayout) {
                        setFilterDrawerOpen(!panels.filterOpen)
                    } else {
                        showFilterSheet = !showFilterSheet
                    }
                },
                onResetFilterClick = viewModel.filterCoordinator::reset,
                onSettingsClick = { appRouter.openSourceSettings(viewModel.source) },
                onListModeChange = { settings.setListModeOf(displaySection, it) },
                onGridSizeChange = { size ->
                    settings.setGridSizeOf(displaySection, size.coerceIn(GridSizeRange))
                },
                onClearActiveQuery = {
                    searchQuery = ""
                    viewModel.filterCoordinator.setQuery(null)
                },
                onQuickFilterOptionClick = { option ->
                    (viewModel as? org.skepsun.kototoro.list.domain.QuickFilterListener)?.toggleFilterOption(option)
                },
                onToggleTag = { tag, selected -> viewModel.filterCoordinator.toggleTag(tag, selected) },
                edgeBackdrop = topEdgeBackdrop,
                displaySection = displaySection,
                localActions = localLibraryViewModel?.let {
                    LocalLibraryTopActions(
                        onImport = appRouter::showImportDialog,
                        onDirectories = appRouter::openDirectoriesSettings,
                        onDownloads = appRouter::openDownloads,
                    )
                },
            )
        }
    }

    val rail = standaloneSelectionRail(settings)
    CompositionLocalProvider(
        LocalSelectionRail provides rail,
        LocalSelectionOverlay provides rememberCatalogueOverlay(selectingGlass),
        LocalLiquidGlassBackdrop provides resolvedGlassBackdrop,
        LocalLiquidGlassLayerBackdrop provides listLayerBackdrop,
    ) {
        androidx.compose.material3.Scaffold(contentWindowInsets = WindowInsets.navigationBars) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .behindSelectionReview()
                        .then(liquidGlassSourceModifier),
                ) {
                    KototoroContentListScreen(
                        displaySection = displaySection,
                        items = contentItems,
                        gridScale = gridScale,
                        listMode = listMode,
                        isRefreshing = false,
                        contentPadding = PaddingValues(
                            top = topOverlayHeight,
                            bottom = paddingValues.calculateBottomPadding(),
                        ),
                        sharedTransitionEnabled = sharedTransitionEnabled,
                        tvContentFocusRequester = cardFocus,
                        modifier = Modifier
                            .selectionRailPadding(if (toolbar?.glass != null) rail else null)
                            .nestedScroll(nestedScrollConnection)
                            .then(
                                if (visibleCards != null) Modifier.focusRequester(visibleCards).focusGroup() else Modifier,
                            ),
                        onPrepareItemTransition = { _, _ -> },
                        onItemClick = itemClick@{ item ->
                            if (showSelectionTopBar) {
                                hapticFeedback.performSelectionHapticFeedback()
                                selectedItemsIds = selectedItemsIds.toggleTitle(item.id, glass)
                            } else {
                                openContentOrPreview(item)
                            }
                        },
                        onItemLongClick = { item ->
                            if (glass) selectionMode = true
                            selectedItemsIds = selectedItemsIds.toggleTitle(item.id, glass)
                        },
                        onLoadMore = { viewModel.loadNextPage() },
                        onRefresh = { viewModel.onRefresh() },
                        onClearSelection = ::clearSelection,
                        onSelectionAction = { selectionBar?.onActionClick?.invoke(it) },
                        rangeSelection = if (glass) {
                            GlassListSelection(order, selectedItemsIds, selectionMode) { ids, active ->
                                selectedItemsIds = ids
                                selectionMode = active
                            }
                        } else null,
                        selectedItemsIds = selectedItemsIds,
                        showInlineSelectionTopBar = false,
                        onEmptyActionClick = {
                            if (localLibraryViewModel != null && !viewModel.filterCoordinator.isFilterApplied) {
                                appRouter.showImportDialog()
                            } else {
                                viewModel.filterCoordinator.reset()
                            }
                        },
                        onRetry = ::resolveErrorAndRetry,
                        onSecondaryAction = ::openErrorInBrowser,
                        highlightedItemId = panels.previewContentId,
                        gridState = wideGridState,
                        listState = wideListState,
                        detailedListState = wideDetailedListState,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart),
                ) {
                    NextFrameOnReturn(topBarContent)
                }
                if (toolbar?.glass != null) {
                    GlassSelectionToolbar(toolbar, motion)
                }
                SelectionFeedbackHost(feedback, paddingValues, selectingGlass)
                if (isWideAdaptiveLayout && !selectingGlass) {
                    val navigationBottomPadding = paddingValues.calculateBottomPadding()
                    AnimatedVisibility(
                        visible = panels.filterOpen,
                        enter = slideInHorizontally { -it } + fadeIn(),
                        exit = slideOutHorizontally { -it } + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = TabletLayoutTokens.OverlayMargin,
                                top = statusBarTopPadding + topActionsHeight + 4.dp,
                                bottom = navigationBottomPadding + TabletLayoutTokens.OverlayMargin,
                            )
                            .width(TabletLayoutTokens.FilterDrawerWidth)
                            .fillMaxHeight(),
                    ) {
                        SearchFilterDrawerSurface(modifier = Modifier.fillMaxSize()) {
                                SearchFilterPanel(
                                    sourceName = viewModel.source.name,
                                    sortOrders = sortOrderProperty.availableItems,
                                    selectedSortOrder = sortOrderProperty.selectedItems.firstOrNull(),
                                    tagGroups = tagsProperty.availableItems,
                                    excludedTagGroups = tagsExcludedProperty.availableItems,
                                    contentTypes = contentTypesProperty.availableItems,
                                    selectedContentTypes = contentTypesProperty.selectedItems,
                                    states = statesProperty.availableItems,
                                    selectedStates = statesProperty.selectedItems,
                                    locales = localeProperty.availableItems,
                                    selectedLocale = localeProperty.selectedItems.firstOrNull(),
                                    authors = authorsProperty.availableItems,
                                    selectedAuthor = authorsProperty.selectedItems.firstOrNull(),
                                    blacklistedTagCount = globalTagBlacklist.size,
                                    showHideInLibrary = !viewModel.source.isLocal,
                                    hideInLibrary = hideInLibrary,
                                    onHideInLibraryChange = viewModel.filterCoordinator::setHideInLibrary,
                                    onOpenGlobalTagBlacklist = appRouter::openGlobalTagBlacklist,
                                    onRefreshFilters = viewModel.filterCoordinator::refreshFilters,
                                    onSortOrderChange = viewModel.filterCoordinator::setSortOrder,
                                    onToggleTag = { tag, selected, excludeMode ->
                                        if (excludeMode) {
                                            viewModel.filterCoordinator.toggleTagExclude(tag, selected)
                                        } else {
                                            viewModel.filterCoordinator.toggleTag(tag, selected)
                                        }
                                    },
                                    onToggleContentType = { type, selected -> viewModel.filterCoordinator.toggleContentType(type, selected) },
                                    onToggleState = { state, selected -> viewModel.filterCoordinator.toggleState(state, selected) },
                                    onLocaleChange = viewModel.filterCoordinator::setLocale,
                                    onAuthorChange = viewModel.filterCoordinator::setAuthor,
                                    onReset = viewModel.filterCoordinator::reset,
                                    isTextInputTag = viewModel.filterCoordinator::isTextInputTag,
                                    textInputValue = viewModel.filterCoordinator::getTextInputValue,
                                    textInputLabel = viewModel.filterCoordinator::getTextInputLabel,
                                    onSetTextInputValue = viewModel.filterCoordinator::setTextInputValue,
                                    modifier = Modifier.fillMaxHeight(),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                    onClose = { viewModel.panels.setFilterOpen(false) },
                                    savedFilters = savedFiltersProperty,
                                    isSaveEnabled = isFilterSaveEnabled,
                                    onToggleSavedFilter = viewModel.filterCoordinator::toggleSavedFilter,
                                    onSaveFilter = viewModel.filterCoordinator::saveCurrentFilter,
                                    onRenameSavedFilter = viewModel.filterCoordinator::renameSavedFilter,
                                    onDeleteSavedFilter = viewModel.filterCoordinator::deleteSavedFilter,
                                    onSetSavedFilterAutoEnabled = viewModel.filterCoordinator::setSavedFilterAutoEnabled,
                                )
                        }
                    }
                    SearchPreviewHost(
                        visible = previewContent != null,
                        onDismiss = viewModel.panels::closePreview,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                end = TabletLayoutTokens.OverlayMargin,
                                top = statusBarTopPadding + topActionsHeight + 4.dp,
                                bottom = navigationBottomPadding + TabletLayoutTokens.OverlayMargin,
                            )
                            .width(tabletPreviewCardWidth(windowWidth))
                            .fillMaxHeight(),
                    ) {
                        // Keeps the last card on screen while it slides out.
                        var lastPreview by remember { mutableStateOf(previewContent) }
                        if (previewContent != null) lastPreview = previewContent
                        val shownPreview = lastPreview ?: return@SearchPreviewHost
                        SearchPreviewTransition(shownPreview) { content ->
                            SearchPreviewCard(
                                content = content,
                                isLoading = isPreviewDetailsLoading,
                                hasLoadError = hasPreviewDetailsError,
                                onClose = viewModel.panels::closePreview,
                                onRetry = { previewReloadKey++ },
                                onRead = {
                                    if (viewModel.panels.consumePreviewForReader(content.id)) {
                                        appRouter.openReader(content)
                                    }
                                },
                                onOpenDetails = {
                                    openDetailsHandler(content, contentCoverSharedKey(content, content.coverUrl))
                                },
                                onAddToFavorites = { appRouter.showFavoriteDialog(content) },
                                onOpenChapter = { chapter ->
                                    if (viewModel.panels.consumePreviewForReader(content.id)) {
                                        appRouter.openReader(
                                            manga = content,
                                            state = ReaderState(chapterId = chapter.id, page = 0, scroll = 0),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                                style = tabletPreviewCardStyle,
                                onShare = { ShareHelper(context).shareContentLink(content) },
                            )
                        }
                    }
                }
                if (!isWideAdaptiveLayout && showFilterSheet) {
                    val density = LocalDensity.current
                    val filterSheetUseFrosted = shouldUseFrostedFilterDrawerBackdrop(
                        interfaceStyle = LocalInterfaceStyle.current,
                        prefs = rememberGlassPrefsOrFallback(),
                        hasBackdrop = LocalLiquidGlassBackdrop.current != null,
                        tuning = LocalGlassTuning.current ?: remember { emptyGlassTuningState() },
                    )
                    var sheetHostHeightPx by remember { mutableFloatStateOf(0f) }
                    val sheetVisibleHeightPx = remember { mutableFloatStateOf(0f) }
                    val visibleHeightPxProvider = remember(sheetVisibleHeightPx) {
                        { sheetVisibleHeightPx.floatValue }
                    }
                    // Hoisted outside StableAnchoredSheetLayout's per-frame `sheet(scope)` lambda
                    // with `fillAvailableHeight = false` so dragging the sheet never recomposes
                    // or re-measures the panel's tag/library FlowRows.
                    val compactFilterPanelContent: @Composable () -> Unit = {
                        SearchFilterPanel(
                            sourceName = viewModel.source.name,
                            sortOrders = sortOrderProperty.availableItems,
                            selectedSortOrder = sortOrderProperty.selectedItems.firstOrNull(),
                            tagGroups = tagsProperty.availableItems,
                            excludedTagGroups = tagsExcludedProperty.availableItems,
                            contentTypes = contentTypesProperty.availableItems,
                            selectedContentTypes = contentTypesProperty.selectedItems,
                            states = statesProperty.availableItems,
                            selectedStates = statesProperty.selectedItems,
                            locales = localeProperty.availableItems,
                            selectedLocale = localeProperty.selectedItems.firstOrNull(),
                            authors = authorsProperty.availableItems,
                            selectedAuthor = authorsProperty.selectedItems.firstOrNull(),
                            blacklistedTagCount = globalTagBlacklist.size,
                            showHideInLibrary = !viewModel.source.isLocal,
                            hideInLibrary = hideInLibrary,
                            onHideInLibraryChange = viewModel.filterCoordinator::setHideInLibrary,
                            onOpenGlobalTagBlacklist = appRouter::openGlobalTagBlacklist,
                            onRefreshFilters = viewModel.filterCoordinator::refreshFilters,
                            onSortOrderChange = viewModel.filterCoordinator::setSortOrder,
                            onToggleTag = { tag, selected, excludeMode ->
                                if (excludeMode) {
                                    viewModel.filterCoordinator.toggleTagExclude(tag, selected)
                                } else {
                                    viewModel.filterCoordinator.toggleTag(tag, selected)
                                }
                            },
                            onToggleContentType = { type, selected -> viewModel.filterCoordinator.toggleContentType(type, selected) },
                            onToggleState = { state, selected -> viewModel.filterCoordinator.toggleState(state, selected) },
                            onLocaleChange = viewModel.filterCoordinator::setLocale,
                            onAuthorChange = viewModel.filterCoordinator::setAuthor,
                            onReset = viewModel.filterCoordinator::reset,
                            isTextInputTag = viewModel.filterCoordinator::isTextInputTag,
                            textInputValue = viewModel.filterCoordinator::getTextInputValue,
                            textInputLabel = viewModel.filterCoordinator::getTextInputLabel,
                            onSetTextInputValue = viewModel.filterCoordinator::setTextInputValue,
                            modifier = Modifier.fillMaxWidth(),
                            fillAvailableHeight = false,
                            savedFilters = savedFiltersProperty,
                            isSaveEnabled = isFilterSaveEnabled,
                            onToggleSavedFilter = viewModel.filterCoordinator::toggleSavedFilter,
                            onSaveFilter = viewModel.filterCoordinator::saveCurrentFilter,
                            onRenameSavedFilter = viewModel.filterCoordinator::renameSavedFilter,
                            onDeleteSavedFilter = viewModel.filterCoordinator::deleteSavedFilter,
                            onSetSavedFilterAutoEnabled = viewModel.filterCoordinator::setSavedFilterAutoEnabled,
                        )
                    }
                    StableAnchoredSheetLayout(
                        onDismissRequest = { showFilterSheet = false },
                        scrimColor = Color.Black.copy(
                            alpha = resolveFilterSheetScrimAlpha(filterSheetUseFrosted),
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { sheetHostHeightPx = it.height.toFloat() },
                    ) { scope ->
                        sheetVisibleHeightPx.floatValue =
                            (sheetHostHeightPx - with(density) { scope.contentBottomPadding.toPx() })
                                .coerceAtLeast(0f)
                        SearchFilterSheetSurface(
                            modifier = Modifier
                                .padding(start = 12.dp, end = 12.dp, top = 8.dp)
                                .fillMaxSize(),
                            dragModifier = scope.dragModifier,
                            contentTopPadding = (statusBarTopPadding - scope.contentBottomPadding)
                                .coerceAtLeast(0.dp),
                            contentBottomPadding = scope.contentBottomPadding,
                            visibleHeightPxProvider = visibleHeightPxProvider,
                            content = compactFilterPanelContent,
                        )
                    }
                }
            }
        }

    }
}

/** The tablet filter drawer's surface: frosted Favourites-style glass under iOS style, solid card otherwise. */
@Composable
private fun SearchFilterDrawerSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    SearchFilterDrawerGlassSurface(
        modifier = modifier,
        content = content,
    )
}

/**
 * A TV remote needs a separate focus owner: an overlay drawn in the same window otherwise
 * leaves D-pad events on the grid underneath. Closing the window returns to the same card.
 * Touch layouts intentionally keep the non-modal preview and its slide animation.
 */
@Composable
internal fun BoxScope.SearchPreviewHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (!LocalUiPresentationConfig.current.isTv) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = modifier,
        ) { content() }
    } else if (visible) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val previewFocus = remember { FocusRequester() }
            Box(Modifier.fillMaxSize()) {
                Box(modifier.focusRequester(previewFocus).focusGroup()) { content() }
            }
            LaunchedEffect(previewFocus) {
                withFrameNanos { }
                previewFocus.requestFocus()
            }
        }
    }
}

/** A same-work metadata refresh must not dispose the remote's currently focused action. */
@Composable
private fun SearchPreviewTransition(target: Content, content: @Composable (Content) -> Unit) {
    if (LocalUiPresentationConfig.current.isTv) {
        content(target)
    } else {
        Crossfade(targetState = target, label = "search-preview-card", content = content)
    }
}
