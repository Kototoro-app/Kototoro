package org.skepsun.kototoro.details.ui.compose


import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.core.ui.compose.CompactTopBarHorizontalPadding
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.chapters.CHAPTER_ENTRANCE_TOTAL_MILLIS
import org.skepsun.kototoro.core.ui.chapters.ChapterDirectoryMotion
import org.skepsun.kototoro.core.ui.chapters.ChapterEdgeBlur
import org.skepsun.kototoro.core.ui.chapters.LocalChapterDirectoryMotion
import org.skepsun.kototoro.core.ui.chapters.LocalChapterDirectoryMeasureHeightFractionProvider
import com.kyant.backdrop.CachedGlassShape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.BottomClippedBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.immersiveEdgeBlurRadius
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassBottomBarContainer
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassSurfaceRoute
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.details.ui.DetailsViewModel
import org.skepsun.kototoro.details.ui.model.ContentBranch
import org.skepsun.kototoro.details.ui.model.DetailsChapterSourceTab
import org.skepsun.kototoro.details.ui.model.HistoryInfo
import org.skepsun.kototoro.details.ui.compose.state.CompactDetailsPaneAnchor
import org.skepsun.kototoro.details.ui.compose.state.DetailsPaneState
import org.skepsun.kototoro.details.ui.pager.bookmarks.BookmarksViewModel
import org.skepsun.kototoro.details.ui.pager.pages.PagesViewModel
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.reader.ui.PageSaveHelper

private val CompactPanelShape = CachedGlassShape(RoundedRectangle(28.dp))

/** The pane beside the page stands in a frame with the same circular corners, which are clipped without a mask. */
private val SidePaneShape = CachedGlassShape(RoundedRectangle(28.dp, RoundedCornerStyle.Circular))

internal const val DETAILS_PANE_PRESS_FEEDBACK_ENABLED = false

internal fun chapterPanelEffectInputScale(qualityScale: Float): Float =
    if (qualityScale == BackdropQuality.QUALITY) 1f else 0.5f

internal fun compactChapterPanelBackdrop(
    base: Backdrop,
    visibleHeightProvider: () -> Float,
): Backdrop = object : Backdrop by base, BottomClippedBackdrop {
    override val visibleHeightPx: Float get() = visibleHeightProvider().coerceAtLeast(0f)
    override val effectInputScale: Float get() = chapterPanelEffectInputScale(BackdropQuality.inputScale)
    override val prefersAutoCompositing: Boolean get() = true
}

internal fun compactChapterPanelReveal(expansionProgress: Float): Float =
    ((easedOpacityProgress(expansionProgress) - 0.04f) / 0.28f).coerceIn(0f, 1f)

internal const val COMPACT_PANEL_STAGE_UNMEASURED = 0
internal const val COMPACT_PANEL_STAGE_SHELL = 1
internal const val COMPACT_PANEL_STAGE_INITIAL_ROWS = 2
internal const val COMPACT_PANEL_STAGE_FULL = 3

internal fun shouldPreMeasureCompactChapterPanel(
    panelExpanding: Boolean,
    stage: Int,
): Boolean = panelExpanding && stage >= COMPACT_PANEL_STAGE_SHELL

internal fun compactChapterPanelMeasureHeightFraction(
    stage: Int,
    panelVisible: Boolean,
): Float = when {
    panelVisible || stage >= COMPACT_PANEL_STAGE_FULL -> 1f
    stage == COMPACT_PANEL_STAGE_INITIAL_ROWS -> 0.34f
    stage == COMPACT_PANEL_STAGE_SHELL -> 0f
    else -> 0f
}

internal fun shouldCacheCompactSummary(
    captureEdge: Boolean,
    bottomBarGlass: Boolean,
    bottomPanelGlass: Boolean,
    modernDock: Boolean,
    expansionProgress: Float,
    toolbarGlass: Boolean,
): Boolean = captureEdge || (toolbarGlass && expansionProgress < 1f) || (modernDock && bottomBarGlass) ||
    (bottomPanelGlass && (!modernDock || compactChapterPanelReveal(expansionProgress) > 0f))

internal fun shouldCacheWideSummary(
    hasContentBackdrop: Boolean,
    showSummaryCards: Boolean,
    glassRoute: GlassSurfaceRoute,
): Boolean = hasContentBackdrop && showSummaryCards && glassRoute == GlassSurfaceRoute.Live

private const val CHAPTER_ENTRANCE_REMAINING_WAY = 0.3f

internal fun chapterPanelMotionEnabled(
    reducedEffects: Boolean,
    eInk: Boolean,
    animatorScale: Float,
    isTv: Boolean,
): Boolean = !reducedEffects && !eInk && !isTv && animatorScale > 0f

/**
 * Whether the chapter list counts as open for its entrance motion.
 *
 * Expandable compact sheets (both modern and non-modern) start closed while collapsed and stay open while
 * their anchor is already expanded, so returning before layout completes does not replay the entrance.
 * Always-open side panes always return true.
 */
internal fun chapterPanelMotionOpen(
    showCollapsedHandle: Boolean,
    anchor: CompactDetailsPaneAnchor,
    expansionProgress: Float,
): Boolean = !showCollapsedHandle ||
    anchor != CompactDetailsPaneAnchor.Collapsed ||
    compactChapterPanelReveal(expansionProgress) > 0f

/**
 * Whether the chapters of a panel that enters composition are already in place.
 *
 * A panel that is already open, for example after returning from the reader, does not play its entrance again. The side
 * pane is open from the start, so its host remembers whether the chapters of this page have [sidePaneEntered] before.
 */
internal fun chapterEntranceIsOver(panelVisible: Boolean, isSidePane: Boolean, sidePaneEntered: Boolean): Boolean =
    panelVisible && (!isSidePane || sidePaneEntered)

/** Whether the side pane has faded in far enough for its chapters to be seen; null when the page opens without that. */
internal fun sidePaneIsArriving(revealMillis: Float?): Boolean =
    revealMillis == null || RevealGroup.Dock.opacity(revealMillis) >= 0.5f

/** Whether the pane has covered most of its way from the dock to its half open position. */
private fun DetailsPaneState.isArriving(): Boolean =
    translationY - hoveredOffsetPx <= (collapsedOffsetPx - hoveredOffsetPx) * CHAPTER_ENTRANCE_REMAINING_WAY

/** [paneState] is null for the side pane, which is always open and ends where its list ends. */
@Composable
private fun rememberChapterPanelMotion(
    enabled: Boolean,
    panelVisible: Boolean,
    paneState: DetailsPaneState?,
    sidePaneEntered: Boolean,
    onSidePaneEntered: () -> Unit,
): ChapterDirectoryMotion? {
    val entrance = remember {
        val isOver = chapterEntranceIsOver(panelVisible, isSidePane = paneState == null, sidePaneEntered)
        Animatable(if (isOver) CHAPTER_ENTRANCE_TOTAL_MILLIS.toFloat() else 0f)
    }
    // Read through state, so that a replaced clock cannot leave the chapters waiting for the old one.
    val reveal by rememberUpdatedState(LocalDetailsReveal.current)
    val prefs = LocalGlassPrefs.current
    val disableBlur = LocalUiEditionPolicy.current.disableLiquidGlassBackdrop
    val blurRadius = if (disableBlur) 0.dp else immersiveEdgeBlurRadius()
    // The same radius and switches as the main tabs' immersive edges.
    val edgeBlur = ChapterEdgeBlur(
        top = if (!disableBlur && (prefs?.isTopImmersiveEdgeEnabled ?: true)) blurRadius else 0.dp,
        bottom = if (!disableBlur && (prefs?.isBottomImmersiveEdgeEnabled ?: false)) blurRadius else 0.dp,
    )
    val motion = remember(enabled, paneState, edgeBlur) {
        if (!enabled) return@remember null
        ChapterDirectoryMotion(
            // Measured from the open position, because the host caps a pane that asks for more than its own height.
            hiddenBottomPx = { paneState?.let { it.translationY - it.fullOffsetPx } ?: 0f },
            entranceMillis = { entrance.value },
            edgeBlur = edgeBlur,
        )
    }
    LaunchedEffect(panelVisible, motion) {
        val end = CHAPTER_ENTRANCE_TOTAL_MILLIS.toFloat()
        when {
            !panelVisible -> entrance.snapTo(0f)
            motion == null -> {
                entrance.snapTo(end)
                if (paneState == null) onSidePaneEntered()
            }
            entrance.value < end -> {
                // Chapters set off while the panel is arriving. On its way up the two movements would compete, and the
                // first opening may not even have composed its chapters by then.
                snapshotFlow {
                    motion.hasChapters && (paneState?.isArriving() ?: sidePaneIsArriving(reveal?.millis?.value))
                }.first { it }
                entrance.animateTo(end, tween(CHAPTER_ENTRANCE_TOTAL_MILLIS, easing = LinearEasing))
                // Recomposes the pane, so it waits until nothing moves.
                if (paneState == null) onSidePaneEntered()
            }
        }
    }
    return motion
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailsPaneContent(
    detailsPaneState: DetailsPaneState,
    contentType: ContentType?,
    historyInfo: HistoryInfo,
    branches: List<ContentBranch>,
    isLoading: Boolean,
    viewModel: DetailsViewModel,
    pagesViewModel: PagesViewModel,
    bookmarksViewModel: BookmarksViewModel,
    settings: AppSettings,
    appRouter: AppRouter,
    pageSaveHelper: PageSaveHelper,
    metadataChapterTabs: List<DetailsChapterSourceTab>,
    readingChapterTabs: List<DetailsChapterSourceTab>,
    onSelectMetadataChapterTab: (DetailsChapterSourceTab) -> Unit,
    onSelectReadingChapterTab: (DetailsChapterSourceTab) -> Unit,
    onChooseReadingSource: (() -> Unit)?,
    selectedTabId: Int,
    availableTabIds: List<Int>,
    isSheetFullyExpanded: Boolean,
    sheetExpansionProgressProvider: () -> Float,
    isChapterSearchAvailable: Boolean,
    isChaptersReversed: Boolean,
    isChaptersInGridView: Boolean,
    isHideReadChapters: Boolean,
    isKeepReadChaptersDimmed: Boolean,
    isMergeRepeatedChapters: Boolean,
    showMergeRepeatedChapters: Boolean,
    isDownloadedOnly: Boolean,
    isDownloadedFilterVisible: Boolean,
    pageGridSizeValue: Float,
    chapterGridSizeValue: Float,
    pageThumbnailAspectRatio: Float,
    isPageThumbnailsFitPreview: Boolean,
    onChapterQueryChange: (String) -> Unit,
    onChapterSearchToggle: () -> Unit,
    onToggleChaptersReversed: () -> Unit,
    onToggleChaptersGrid: () -> Unit,
    onToggleHideReadChapters: () -> Unit,
    onToggleKeepReadChaptersDimmed: () -> Unit,
    onToggleMergeRepeatedChapters: () -> Unit,
    onToggleDownloadedOnly: () -> Unit,
    onPageGridSizeChange: (Float) -> Unit,
    onChapterGridSizeChange: (Float) -> Unit,
    onPageThumbnailAspectRatioChange: (Float) -> Unit,
    onTogglePageThumbnailsFitPreview: () -> Unit,
    showCollapsedHandle: Boolean,
    isModernDetailsDockEnabled: Boolean,
    isModernDockCompact: Boolean,
    hidePrimaryReadDock: Boolean = false,
    onSelectedTabIdChange: (Int) -> Unit,
    onActionClick: (DetailsAction) -> Unit,
    modifier: Modifier = Modifier,
    isSidePaneEntered: Boolean = true,
    onSidePaneEntered: () -> Unit = {},
) {
    val chapterQuery = detailsPaneState.chapterQuery
    val isChapterSearchVisible = detailsPaneState.isChapterSearchVisible
    val sheetExpansionProgress = if (showCollapsedHandle) {
        if (detailsPaneState.anchor == CompactDetailsPaneAnchor.Collapsed) 0f else 1f
    } else {
        sheetExpansionProgressProvider()
    }
    val paneOpacityProgress = easedOpacityProgress(sheetExpansionProgress)
    val density = LocalDensity.current
    val actionsExpansionProgress = sheetExpansionProgress
    val statusBarTopPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val modernDragHandleRevealProgress = modernDockDragHandleRevealProgress(
        isModernDockEnabled = isModernDetailsDockEnabled,
        paneOpacityProgress = paneOpacityProgress,
    )
    val modernPanelTopPadding = if (showCollapsedHandle) {
        modernDockActionsTopPadding(
            handleTopInset = statusBarTopPadding,
            handleRevealProgress = modernDragHandleRevealProgress,
        ) + modernDockDragHandleHeight(modernDragHandleRevealProgress) +
            modernDockDragHandleGap(modernDragHandleRevealProgress) +
            (if (detailsPaneState.isGridSizeControlsVisible) {
                GridSizeControlsHeight
            } else {
                ModernDetailsDockChromeHeight
            }) +
            ModernDetailsDockExpandedPanelGap
    } else {
        76.dp
    }
    val useCompactPaneSurfaceTint = showCollapsedHandle
    // The compact glass panel is almost screen-sized even when only its top edge is visible.
    // Reuse the continuous corner coverage across manga visits without caching the live panel.
    val paneShape = when {
        !showCollapsedHandle -> SidePaneShape
        isModernDetailsDockEnabled -> CompactPanelShape
        else -> RoundedRectangle(28.dp)
    }
    val paneGlassStyle = if (useCompactPaneSurfaceTint || !showCollapsedHandle) {
        GlassDefaults.prominentStyle()
    } else {
        GlassDefaults.regularStyle()
    }
    val bottomBarGlassPrefs = rememberDetailsBottomBarGlassPrefs()
    val dockBackdrop = LocalLiquidGlassBackdrop.current
    val panelTopPaddingPx = if (isModernDetailsDockEnabled) with(density) { modernPanelTopPadding.roundToPx() } else 0
    val panelBackdrop = remember(dockBackdrop, showCollapsedHandle, detailsPaneState, panelTopPaddingPx) {
        if (showCollapsedHandle && dockBackdrop != null) {
            // Read quality while resolving the effect so an open sheet follows preference changes.
            compactChapterPanelBackdrop(dockBackdrop) {
                detailsPaneState.visibleHeightPx - panelTopPaddingPx
            }
        } else if (!showCollapsedHandle) {
            dockBackdrop?.let(::summaryCardBackdrop)
        } else {
            dockBackdrop
        }
    }
    val panelVisibleState = remember(showCollapsedHandle, isModernDetailsDockEnabled, sheetExpansionProgressProvider) {
        derivedStateOf {
            !showCollapsedHandle || !isModernDetailsDockEnabled ||
                compactChapterPanelReveal(sheetExpansionProgressProvider()) > 0f
        }
    }
    val panelVisible by panelVisibleState
    val panelExpandingState = remember(showCollapsedHandle, isModernDetailsDockEnabled, sheetExpansionProgressProvider) {
        derivedStateOf {
            !showCollapsedHandle || !isModernDetailsDockEnabled ||
                sheetExpansionProgressProvider() > 0f
        }
    }
    val panelExpanding by panelExpandingState
    val revealStageState = remember(showCollapsedHandle, isModernDetailsDockEnabled) {
        mutableIntStateOf(
            if (showCollapsedHandle && isModernDetailsDockEnabled) {
                COMPACT_PANEL_STAGE_UNMEASURED
            } else {
                COMPACT_PANEL_STAGE_FULL
            },
        )
    }
    LaunchedEffect(panelVisible) {
        if (panelVisible && revealStageState.intValue < COMPACT_PANEL_STAGE_FULL) {
            revealStageState.intValue = COMPACT_PANEL_STAGE_FULL
        }
    }
    LaunchedEffect(panelExpanding) {
        if (!panelExpanding || revealStageState.intValue >= COMPACT_PANEL_STAGE_FULL) return@LaunchedEffect
        // Step through shell -> initial rows -> full grid during the ~50 ms pre-reveal spring
        // frames (while the panel is still invisible and unplaced), keeping manga entry untouched.
        withFrameNanos { }
        if (revealStageState.intValue < COMPACT_PANEL_STAGE_SHELL) {
            revealStageState.intValue = COMPACT_PANEL_STAGE_SHELL
        }
        withFrameNanos { }
        if (revealStageState.intValue < COMPACT_PANEL_STAGE_INITIAL_ROWS) {
            revealStageState.intValue = COMPACT_PANEL_STAGE_INITIAL_ROWS
        }
        withFrameNanos { }
        if (revealStageState.intValue < COMPACT_PANEL_STAGE_FULL) {
            revealStageState.intValue = COMPACT_PANEL_STAGE_FULL
        }
    }
    val sidePaneBuild = rememberSidePaneBuild(isSidePane = !showCollapsedHandle)
    val measureHeightFractionProvider = remember(panelVisibleState, revealStageState, sidePaneBuild) {
        {
            sidePaneBuild?.rowsFraction
                ?: compactChapterPanelMeasureHeightFraction(revealStageState.intValue, panelVisibleState.value)
        }
    }
    val isTv = LocalUiPresentationConfig.current.isTv
    val isMotionEnabled = chapterPanelMotionEnabled(
        reducedEffects = bottomBarGlassPrefs.isReducedVisualEffectsEnabled,
        eInk = settings.isEInkModeEnabled,
        animatorScale = currentAnimatorScale(),
        isTv = isTv,
    )
    val chapterPanelOpenState = remember(showCollapsedHandle, detailsPaneState, sheetExpansionProgressProvider) {
        derivedStateOf {
            chapterPanelMotionOpen(
                showCollapsedHandle = showCollapsedHandle,
                anchor = detailsPaneState.anchor,
                expansionProgress = sheetExpansionProgressProvider(),
            )
        }
    }
    val chapterPanelOpen by chapterPanelOpenState
    val chapterMotion = rememberChapterPanelMotion(
        enabled = isMotionEnabled,
        panelVisible = chapterPanelOpen,
        paneState = detailsPaneState.takeIf { showCollapsedHandle },
        sidePaneEntered = isSidePaneEntered,
        onSidePaneEntered = onSidePaneEntered,
    )
    val actionsRow: @Composable (Modifier) -> Unit = { actionsModifier ->
        DetailsPaneActionsRow(
            modifier = actionsModifier,
            detailsPaneState = detailsPaneState,
            isModernDockEnabled = isModernDetailsDockEnabled,
            isModernDockCompact = isModernDockCompact,
            selectedTabId = resolveDetailsTabSelection(selectedTabId, availableTabIds),
            isSheetFullyExpanded = isSheetFullyExpanded,
            sheetExpansionProgress = actionsExpansionProgress,
            isChapterSearchAvailable = isChapterSearchAvailable,
            isChaptersReversed = isChaptersReversed,
            isChaptersInGridView = isChaptersInGridView,
            isHideReadChapters = isHideReadChapters,
            isKeepReadChaptersDimmed = isKeepReadChaptersDimmed,
            isMergeRepeatedChapters = isMergeRepeatedChapters,
            showMergeRepeatedChapters = showMergeRepeatedChapters,
            isDownloadedOnly = isDownloadedOnly,
            isDownloadedFilterVisible = isDownloadedFilterVisible,
            pageGridSizeValue = pageGridSizeValue,
            chapterGridSizeValue = chapterGridSizeValue,
            pageThumbnailAspectRatio = pageThumbnailAspectRatio,
            isPageThumbnailsFitPreview = isPageThumbnailsFitPreview,
            chapterQuery = chapterQuery,
            isChapterSearchAnimated = isMotionEnabled,
            onChapterQueryChange = onChapterQueryChange,
            onChapterSearchToggle = onChapterSearchToggle,
            onToggleChaptersReversed = onToggleChaptersReversed,
            onToggleChaptersGrid = onToggleChaptersGrid,
            onToggleHideReadChapters = onToggleHideReadChapters,
            onToggleKeepReadChaptersDimmed = onToggleKeepReadChaptersDimmed,
            onToggleMergeRepeatedChapters = onToggleMergeRepeatedChapters,
            onToggleDownloadedOnly = onToggleDownloadedOnly,
            onPageGridSizeChange = onPageGridSizeChange,
            onChapterGridSizeChange = onChapterGridSizeChange,
            onPageThumbnailAspectRatioChange = onPageThumbnailAspectRatioChange,
            onTogglePageThumbnailsFitPreview = onTogglePageThumbnailsFitPreview,
            showCollapsedHandle = showCollapsedHandle,
            handleTopInset = statusBarTopPadding,
            contentType = contentType,
            historyInfo = historyInfo,
            branches = branches,
            isLoading = isLoading,
            hidePrimaryReadDock = hidePrimaryReadDock,
            onActionClick = onActionClick,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        CompositionLocalProvider(LocalGlassPrefs provides bottomBarGlassPrefs) {
            GlassSurface(
                modifier = Modifier
                    .fillMaxSize()
                    .layout { measurable, constraints ->
                        // Keep the pager's composition and scroll state across collapse. Stay
                        // unmeasured while collapsed at rest, pre-measure progressively during the
                        // invisible pre-reveal frames, and place only once reveal opacity is > 0.
                        if (panelVisibleState.value) {
                            val panel = measurable.measure(constraints)
                            layout(panel.width, panel.height) { panel.place(0, 0) }
                        } else if (
                            shouldPreMeasureCompactChapterPanel(
                                panelExpanding = panelExpandingState.value,
                                stage = revealStageState.intValue,
                            )
                        ) {
                            measurable.measure(constraints)
                            layout(constraints.maxWidth, constraints.maxHeight) {}
                        } else {
                            layout(constraints.maxWidth, constraints.maxHeight) {}
                        }
                    }
                    .then(
                        if (isModernDetailsDockEnabled) {
                            Modifier
                                .padding(top = modernPanelTopPadding)
                                .detailsReveal(RevealGroup.Dock)
                                .graphicsLayer {
                                    val modernPanelRevealProgress = if (!showCollapsedHandle) {
                                        1f
                                    } else {
                                        compactChapterPanelReveal(sheetExpansionProgressProvider())
                                    }
                                    alpha = modernPanelRevealProgress
                                    translationY = with(density) {
                                        (18.dp * (1f - modernPanelRevealProgress)).toPx()
                                    }
                                    if (showCollapsedHandle) {
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    }
                                }
                        } else {
                            Modifier
                        },
                    ),
                shape = paneShape,
                style = paneGlassStyle,
                dialogSurface = LocalInterfaceStyle.current != InterfaceStyle.IOS,
                componentRole = GlassComponentRole.BottomPanel,
                backdropOverride = panelBackdrop,
                pressFeedbackEnabled = DETAILS_PANE_PRESS_FEEDBACK_ENABLED,
            ) {
                // The collapsed panel is unplaced. Keep its pager and collectors
                // out of the entry composition, then retain them across collapses.
                if (LocalDetailsReveal.current != null && !panelVisible &&
                    LocalNavAnimatedVisibilityScope.current?.transition?.currentState == EnterExitState.PreEnter
                ) return@GlassSurface
                CompositionLocalProvider(
                    LocalChapterDirectoryMeasureHeightFractionProvider provides measureHeightFractionProvider,
                    LocalChapterDirectoryMotion provides chapterMotion,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                        ) {
                            if (!isModernDetailsDockEnabled) {
                                actionsRow(Modifier)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                if (sidePaneBuild?.hasList != false) ChaptersPagesTabsContent(
                                    viewModel = viewModel,
                                    pagesViewModel = pagesViewModel,
                                    bookmarksViewModel = bookmarksViewModel,
                                    settings = settings,
                                    appRouter = appRouter,
                                    pageSaveHelper = pageSaveHelper,
                                    metadataChapterTabs = metadataChapterTabs,
                                    readingChapterTabs = readingChapterTabs,
                                    onSelectMetadataChapterTab = onSelectMetadataChapterTab,
                                    onSelectReadingChapterTab = onSelectReadingChapterTab,
                                    onChooseReadingSource = onChooseReadingSource,
                                    isMergeRepeatedChapters = isMergeRepeatedChapters,
                                    selectedTabId = resolveDetailsTabSelection(selectedTabId, availableTabIds),
                                    showTabStrip = false,
                                    // The wide pane's ReadDock owns initial TV focus.
                                    requestInitialFocus = showCollapsedHandle,
                                    isSheetFullyExpanded = isSheetFullyExpanded,
                                    isChapterListScrollEnabled = true,
                                    handleSelectionBackPressInternally = !showCollapsedHandle,
                                    detailsPaneState = if (showCollapsedHandle) detailsPaneState else null,
                                    pageThumbnailAspectRatio = pageThumbnailAspectRatio,
                                    chapterQuery = chapterQuery,
                                    // Everywhere else the search bar opens in the row above the panel.
                                    isChapterSearchVisible = isChapterSearchVisible && isTv,
                                    onChapterQueryChange = onChapterQueryChange,
                                    onChapterSelectionStateChange = detailsPaneState::onChapterSelectionStateChanged,
                                    onSelectedTabIdChange = { tabId ->
                                        val resolvedTab = resolveDetailsTabSelection(tabId, availableTabIds)
                                        onSelectedTabIdChange(resolvedTab)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (isModernDetailsDockEnabled) {
                // Fade only the row while collapsed. An alpha layer around the
                // entire translated pane would allocate a screen-sized buffer.
                actionsRow(
                    Modifier
                        .fillMaxWidth()
                        .detailsReveal(RevealGroup.Dock)
                        .padding(
                            horizontal = CompactTopBarHorizontalPadding - DetailsDockContentHorizontalPadding,
                        )
                        .graphicsLayer {
                            scaleY = 0.98f + (
                                0.02f * easedOpacityProgress(sheetExpansionProgressProvider())
                            )
                        }
                        .zIndex(1f),
                )
            }
        }
    }
}

@Composable
internal fun DetailsDockContainer(
    modernStyle: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (modernStyle) {
        if (LocalInterfaceStyle.current == InterfaceStyle.IOS) {
            GlassBottomBarContainer(modifier = modifier) {
                content()
            }
        } else {
            Surface(
                modifier = modifier,
                shape = RoundedCornerShape(32.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 0.dp,
                shadowElevation = 6.dp,
            ) {
                content()
            }
        }
    } else {
        Box(modifier = modifier) {
            content()
        }
    }
}
