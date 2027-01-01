package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.prefs.ReaderAnimation
import org.skepsun.kototoro.core.prefs.ReaderBackground
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderOcrMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvHorizontalEdgeGuard
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.core.ui.buttons.TextButton
import org.skepsun.kototoro.reader.core.ZoomMode
import org.skepsun.kototoro.reader.domain.ReaderColorFilter
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderColorCorrectionControls
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderColorCorrectionLabels
import org.skepsun.kototoro.reader.ui.colorfilter.ReaderComparisonMode
import org.skepsun.kototoro.reader.ui.colorfilter.resolveEffectiveComparisonMode
import org.skepsun.kototoro.reader.ui.colorfilter.shouldUseTwoPaneDisplayLayout
import org.skepsun.kototoro.reader.ui.scaling.ReaderDownsamplingMode
import org.skepsun.kototoro.reader.ui.scaling.ReaderUpsamplingMode
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChoiceChips
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionDivider
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionGroup
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSection
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionSwitchRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderOptionValueRow
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelTabBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderSliderRow
import org.skepsun.kototoro.reader.ui.compose.design.currentReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.panel.LocalReaderSheetActions
import org.skepsun.kototoro.reader.ui.compose.panel.LocalTvFocusRequest
import org.skepsun.kototoro.reader.ui.config.ImageServerOptions

@Immutable
data class ComposeReaderOptionsState(
    val visible: Boolean = false,
    val mode: ReaderMode = ReaderMode.STANDARD,
    val continuousHorizontalReversed: Boolean = false,
    /** This title's chapters are read in reverse list order (sources that list newest first). */
    val chaptersReversed: Boolean = false,
    /**
     * Whether the open chapter can be downloaded. False when it already comes from a local file, where
     * a download would have nothing to fetch; the host's quick actions hide the cell in that case.
     */
    val canDownloadChapter: Boolean = true,
    /** Scene renderer for the webtoon mode; off by default. */
    val webtoonSceneReader: Boolean = false,
    /** Scene renderer for single/double page; off by default, matching the released behaviour. */
    val pagedSceneReader: Boolean = false,
    val animation: ReaderAnimation = ReaderAnimation.DEFAULT,
    val zoomMode: ZoomMode = ZoomMode.FIT_CENTER,
    val panBeforePageTurn: Boolean = true,
    val doublePage: Boolean = false,
    val doublePageFoldable: Boolean = false,
    val smartZoom: Boolean = false,
    val bubbleDictionary: Boolean? = null,
    val doublePageCover: Boolean = false,
    val splitPages: Boolean = false,
    val fullscreen: Boolean = true,
    val pageNumbers: Boolean = false,
    val cropPages: Boolean = false,
    val optimization: Boolean = false,
    val preloadReduction: Boolean = false,
    val chapterTitleAtBottom: Boolean = false,
    val hideMenuBlur: Boolean = false,
    /** Keeps the floating column on screen while the rest of the chrome hides (issue #683). */
    val floatingControlsPinned: Boolean = false,
    val superResolution: Boolean = false,
    val appearancePreviewOriginalUri: String? = null,
    val appearancePreviewProcessedUri: String? = null,
    val appearancePreviewLoading: Boolean = false,
    val colorFilter: ReaderColorFilter? = null,
    val comparisonMode: ReaderComparisonMode = ReaderComparisonMode.AUTO,
    val upsamplingMode: ReaderUpsamplingMode = ReaderUpsamplingMode.DEFAULT,
    val downsamplingMode: ReaderDownsamplingMode = ReaderDownsamplingMode.DEFAULT,
    val pageResolution: ReaderPageResolutionInfo? = null,
    val initialDestination: ReaderMenuDestination = ReaderMenuDestination.PAGE,
    val initialSettingsTab: ReaderSettingsTab = ReaderSettingsTab.LAYOUT,
    val isBookmarked: Boolean = false,
    val background: ReaderBackground = ReaderBackground.DEFAULT,
    val imageServer: ImageServerOptions? = null,
    val translationEnabled: Boolean = false,
    /** How many names found in the text wait to be confirmed. */
    val glossaryWaitingNames: Int = 0,
    val translationShowTranslated: Boolean = true,
    val translationSourceLanguage: String = "auto",
    val translationTargetLanguage: String = "zh",
    val translationOcrMode: ReaderOcrMode = ReaderOcrMode.BASIC,
)

data class ComposeReaderOptionsCallbacks(
    val onDismiss: () -> Unit = {},
    val onModeChanged: (ReaderMode) -> Unit = {},
    val onContinuousHorizontalReversedChanged: (Boolean) -> Unit = {},
    val onChaptersReversedChanged: (Boolean) -> Unit = {},
    val onWebtoonSceneReaderChanged: (Boolean) -> Unit = {},
    val onPagedSceneReaderChanged: (Boolean) -> Unit = {},
    val onAnimationChanged: (ReaderAnimation) -> Unit = {},
    val onZoomModeChanged: (ZoomMode) -> Unit = {},
    val onPanBeforePageTurnChanged: (Boolean) -> Unit = {},
    val onDoublePageChanged: (Boolean) -> Unit = {},
    val onDoublePageFoldableChanged: (Boolean) -> Unit = {},
    val onBubbleDictionaryChanged: (Boolean) -> Unit = {},
    val onSmartZoomChanged: (Boolean) -> Unit = {},
    val onDoublePageCoverChanged: (Boolean) -> Unit = {},
    val onSplitPagesChanged: (Boolean) -> Unit = {},
    val onFullscreenChanged: (Boolean) -> Unit = {},
    val onPageNumbersChanged: (Boolean) -> Unit = {},
    val onCropPagesChanged: (Boolean) -> Unit = {},
    val onOptimizationChanged: (Boolean) -> Unit = {},
    val onPreloadReductionChanged: (Boolean) -> Unit = {},
    val onChapterTitleAtBottomChanged: (Boolean) -> Unit = {},
    val onHideMenuBlurChanged: (Boolean) -> Unit = {},
    val onSuperResolutionChanged: (Boolean) -> Unit = {},
    val onBackgroundChanged: (ReaderBackground) -> Unit = {},
    val onImageServerChanged: (String?) -> Unit = {},
    val onSavePage: () -> Unit = {},
    val onPreviousChapter: () -> Unit = {},
    val onNextChapter: () -> Unit = {},
    val onPages: () -> Unit = {},
    val onBookmark: () -> Unit = {},
    val onCropNote: () -> Unit = {},
    val onDownload: () -> Unit = {},
    val onRotate: () -> Unit = {},
    val onAutoScroll: () -> Unit = {},
    val onTranslation: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onColorFilterChanged: (ReaderColorFilter?) -> Unit = {},
    val onComparisonModeChanged: (ReaderComparisonMode) -> Unit = {},
    val onUpsamplingModeChanged: (ReaderUpsamplingMode) -> Unit = {},
    val onDownsamplingModeChanged: (ReaderDownsamplingMode) -> Unit = {},
    val onSaveColorFilterForManga: (ReaderColorFilter?) -> Unit = {},
    val onSaveColorFilterGlobally: (ReaderColorFilter?) -> Unit = {},
    val onOpenBrowser: () -> Unit = {},
    val onTranslationSettings: () -> Unit = {},
    val onTranslationShowTranslatedChanged: (Boolean) -> Unit = {},
    val onTranslationOcrModeChanged: (ReaderOcrMode) -> Unit = {},
    val onTranslationLanguageActions: () -> Unit = {},
    val onTranslationGlossary: () -> Unit = {},
    val onRetranslatePage: () -> Unit = {},
    val onRetryFailedTranslations: () -> Unit = {},
    val onRetranslateChapter: () -> Unit = {},
)

/**
 * Which of Android's reader options a host offers. Android offers all of them; another host leaves out the ones it
 * has no engine for, and the panel hides those rows.
 */
@Immutable
data class ReaderOptionsFeatures(
    val modes: List<ReaderMode> = ReaderMode.entries,
    val doublePageFoldable: Boolean = true,
    val splitPages: Boolean = true,
    val fullscreen: Boolean = true,
    /** Off on hosts whose reader draws no number over the page; Android shows progress in its info bar instead. */
    val pageNumbers: Boolean = true,
    val chapterTitleAtBottom: Boolean = true,
    val sceneRenderers: Boolean = true,
    /** Android's "limit image memory cache": a host whose image pipeline has no such cache leaves the row out. */
    val optimization: Boolean = true,
    /** Android's "reduce page preloading": a host that keeps no offscreen pages either can leave the row out. */
    val preloadReduction: Boolean = true,
    /** Hosts that apply colour correction permanently right away have no save row. */
    val saveColorFilter: Boolean = true,
    val saveColorFilterForManga: Boolean = true,
    val superResolution: Boolean = true,
    /** Model-free upsampling/downsampling filter selectors (off/Default unless opted in). */
    val imageScaling: Boolean = false,
    /** Per-title chapter order override; off until a host persists it. */
    val chaptersReversed: Boolean = false,
)

/** The reader options' text, named after Android's string resources (the Windows host reads the same resources). */
@Immutable
data class ReaderOptionsStrings(
    val modeStandard: String,
    val modeRightToLeft: String,
    val modeVertical: String,
    val modeWebtoon: String,
    val modeContinuousHorizontal: String,
    val tabLayout: String,
    val tabDisplay: String,
    val settings: String,
    val continuousHorizontalReversed: String,
    val pagesAnimation: String,
    val animations: List<String>,
    val scaleMode: String,
    val zoomModes: List<String>,
    val panBeforePageTurn: String = "",
    val sectionTwoPages: String,
    val doublePageLandscape: String,
    val doublePageFoldable: String,
    val smartZoom: String,
    val smartZoomHint: String,
    val doublePageCoverPage: String,
    val cropPages: String,
    val splitDoublePages: String,
    val fullscreenMode: String,
    val showPagesNumbers: String,
    val chapterTitleAtBottom: String,
    val hideMenuBlur: String,
    val sectionRenderer: String,
    val sceneRendererWebtoon: String,
    val sceneRendererPaged: String,
    val sectionPerformance: String,
    val optimize: String,
    val reducePagePreloading: String,
    val background: String,
    val backgrounds: List<String>,
    val save: String,
    val globally: String,
    val thisManga: String,
    val superResolution: String,
    val imageServer: String,
    val automatic: String,
    val colorCorrection: ReaderColorCorrectionLabels,
    val chaptersReversed: String = "",
    val scopeThisTitle: String = "",
    val scopeDefault: String = "",
    val pageInfoTitle: String = "",
    val pageInfoOriginal: String = "",
    val pageInfoDisplayed: String = "",
    val pageInfoCroppedRegion: String = "",
    val pageInfoSplitRegion: String = "",
    val pageInfoPending: String = "",
    val pageInfoUnavailable: String = "",
    val pageInfoLeft: String = "",
    val pageInfoRight: String = "",
    val sectionScaling: String = "",
    val upsamplingLabel: String = "",
    val upsamplingOptions: List<String> = emptyList(),
    val downsamplingLabel: String = "",
    val downsamplingOptions: List<String> = emptyList(),
) {
    fun mode(mode: ReaderMode): String = when (mode) {
        ReaderMode.STANDARD -> modeStandard
        ReaderMode.REVERSED -> modeRightToLeft
        ReaderMode.VERTICAL -> modeVertical
        ReaderMode.WEBTOON -> modeWebtoon
        ReaderMode.CONTINUOUS_HORIZONTAL -> modeContinuousHorizontal
    }
}

/** One page of the detail tabs. */
@Immutable
class ReaderOptionsTab(val label: String, val content: @Composable () -> Unit)

/** The detail tabs under the quick layer, with an optional host settings button. */
@Composable
fun ReaderOptionsDetailTabs(
    tabs: List<ReaderOptionsTab>,
    settingsDescription: String,
    onOpenSettings: (() -> Unit)?,
    dragModifier: Modifier,
    /**
     * One line saying what the panel's adjustments change: which of them are remembered per title and which are
     * written back as the default experience. Blank on hosts that have no such split.
     */
    scopeNote: String = "",
) {
    val pagerState = rememberPagerState(pageCount = { tabs.size })
    val scope = rememberCoroutineScope()
    // A remote cannot drag the sheet open, so choosing a tab has to reveal the page it switches to.
    // The provider leaves this empty off TV, where the drag handle is the way up.
    val sheetActions = LocalReaderSheetActions.current
    val isTv = LocalUiPresentationConfig.current.isTv
    // At the peek this row sits below the fold and is clipped to a sliver at the screen edge, so a
    // remote that steps into it lights nothing up. Two ways out: a press that arrives while the row is
    // already focused reveals the sheet, and the reveal the host starts from the quick layer asks this
    // row for the ring by name, because the header that held it stops being focusable on the way up.
    val expandOnPeekDown = if (isTv) {
        Modifier.onPreviewKeyEvent { event ->
            val peeking = event.type == KeyEventType.KeyDown &&
                event.key == Key.DirectionDown &&
                !sheetActions.isExpanded()
            if (peeking) sheetActions.expand()
            peeking
        }
    } else {
        Modifier
    }
    val tabBarFocusRequester = remember { FocusRequester() }
    val requestFocus = LocalTvFocusRequest.current
    SideEffect {
        sheetActions.focusDetailRow = {
            isTv && requestFocus(tabBarFocusRequester)
        }
    }
    val settingsButton: (@Composable () -> Unit)? = if (onOpenSettings == null) null else {
        {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .testTag("reader-options-settings")
                    // Last stop of the header row: it draws its own ring and keeps the right press.
                    .tvFocusable(shape = CircleShape, addFocusTarget = false)
                    .tvHorizontalEdgeGuard(blockRight = true),
            ) {
                Icon(imageVector = ReaderPanelIcons.Settings, contentDescription = settingsDescription)
            }
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        ReaderPanelTabBar(
            labels = tabs.map { it.label },
            selectedIndex = pagerState.currentPage,
            onSelected = {
                scope.launch { pagerState.animateScrollToPage(it) }
                sheetActions.expand()
            },
            modifier = dragModifier
                .then(expandOnPeekDown)
                .focusRequester(tabBarFocusRequester),
            trailing = settingsButton,
        )
        HorizontalPager(
            state = pagerState,
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { page ->
            tabs[page].content()
        }
        if (scopeNote.isNotBlank()) {
            Text(
                text = scopeNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reader-options-scope-note")
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
fun ReaderLayoutOptionsPage(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    features: ReaderOptionsFeatures = ReaderOptionsFeatures(),
) {
    ReaderOptionsPageList {
        if (features.chaptersReversed) {
            item {
                ReaderOptionGroup {
                    ReaderOptionSwitchRow(
                        label = strings.chaptersReversed,
                        subtitle = strings.scopeThisTitle.takeIf { it.isNotBlank() },
                        checked = state.chaptersReversed,
                        onCheckedChange = callbacks.onChaptersReversedChanged,
                        modifier = Modifier.testTag("reader-options-chapters-reversed"),
                    )
                }
            }
        }
        if (state.mode == ReaderMode.CONTINUOUS_HORIZONTAL) {
            // Direction is a preference of its own rather than another mode entry: the mode says
            // how pages are laid out, this says which way they are read.
            item {
                ReaderOptionGroup {
                    ReaderOptionSwitchRow(
                        label = strings.continuousHorizontalReversed,
                        checked = state.continuousHorizontalReversed,
                        onCheckedChange = callbacks.onContinuousHorizontalReversedChanged,
                        modifier = Modifier.testTag("reader-options-horizontal-reversed"),
                    )
                }
            }
        }
        item {
            ReaderOptionSection(strings.pagesAnimation) {
                ReaderChoiceChips(
                    options = ReaderAnimation.entries.mapIndexed { index, animation ->
                        strings.animations.getOrElse(index) { animation.name }
                    },
                    selectedIndex = ReaderAnimation.entries.indexOf(state.animation),
                    onSelected = { callbacks.onAnimationChanged(ReaderAnimation.entries[it]) },
                    icon = { ReaderAnimationIcon(ReaderAnimation.entries[it]) },
                    modifier = Modifier.testTag("reader-options-animation"),
                )
            }
        }
        item {
            ReaderOptionSection(strings.scaleMode) {
                ReaderChoiceChips(
                    options = ZoomMode.entries.mapIndexed { index, mode -> strings.zoomModes.getOrElse(index) { mode.name } },
                    selectedIndex = ZoomMode.entries.indexOf(state.zoomMode),
                    onSelected = { callbacks.onZoomModeChanged(ZoomMode.entries[it]) },
                    icon = { index ->
                        Icon(
                            imageVector = ZoomMode.entries[index].icon(),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    modifier = Modifier.testTag("reader-options-zoom"),
                )
            }
        }
        if (!state.mode.isContinuous && strings.panBeforePageTurn.isNotBlank()) {
            item {
                ReaderOptionGroup {
                    ReaderOptionSwitchRow(
                        label = strings.panBeforePageTurn,
                        checked = state.panBeforePageTurn,
                        onCheckedChange = callbacks.onPanBeforePageTurnChanged,
                        modifier = Modifier.testTag("reader-options-pan-before-turn"),
                    )
                }
            }
        }
        item {
            ReaderOptionGroup(title = strings.sectionTwoPages) {
                ReaderOptionSwitchRow(
                    label = strings.doublePageLandscape,
                    checked = state.doublePage,
                    enabled = state.mode == ReaderMode.STANDARD || state.mode == ReaderMode.REVERSED,
                    onCheckedChange = callbacks.onDoublePageChanged,
                    modifier = Modifier.testTag("reader-options-double-page"),
                )
                if (features.doublePageFoldable) {
                    ReaderOptionDivider()
                    ReaderOptionSwitchRow(
                        label = strings.doublePageFoldable,
                        checked = state.doublePageFoldable,
                        enabled = state.doublePage,
                        onCheckedChange = callbacks.onDoublePageFoldableChanged,
                    )
                }
                ReaderOptionDivider()
                ReaderOptionSwitchRow(
                    label = strings.doublePageCoverPage,
                    checked = state.doublePageCover,
                    enabled = state.doublePage,
                    onCheckedChange = callbacks.onDoublePageCoverChanged,
                    modifier = Modifier.testTag("reader-options-double-cover"),
                )
            }
        }
        item {
            ReaderOptionGroup {
                ReaderOptionSwitchRow(
                    label = strings.cropPages,
                    checked = state.cropPages,
                    onCheckedChange = callbacks.onCropPagesChanged,
                    modifier = Modifier.testTag("reader-options-crop"),
                )
                if (features.splitPages) {
                    ReaderOptionDivider()
                    ReaderOptionSwitchRow(
                        label = strings.splitDoublePages,
                        checked = state.splitPages,
                        onCheckedChange = callbacks.onSplitPagesChanged,
                    )
                }
            }
        }
        item {
            ReaderOptionGroup {
                if (features.fullscreen) {
                    ReaderOptionSwitchRow(
                        label = strings.fullscreenMode,
                        checked = state.fullscreen,
                        onCheckedChange = callbacks.onFullscreenChanged,
                        modifier = Modifier.testTag("reader-options-fullscreen"),
                    )
                    ReaderOptionDivider()
                }
                if (features.pageNumbers) {
                    ReaderOptionSwitchRow(
                        label = strings.showPagesNumbers,
                        checked = state.pageNumbers,
                        onCheckedChange = callbacks.onPageNumbersChanged,
                        modifier = Modifier.testTag("reader-options-page-numbers"),
                    )
                    ReaderOptionDivider()
                }
                if (features.chapterTitleAtBottom) {
                    ReaderOptionSwitchRow(
                        label = strings.chapterTitleAtBottom,
                        checked = state.chapterTitleAtBottom,
                        onCheckedChange = callbacks.onChapterTitleAtBottomChanged,
                        modifier = Modifier.testTag("reader-options-chapter-title-bottom"),
                    )
                    ReaderOptionDivider()
                }
                ReaderOptionSwitchRow(
                    label = strings.hideMenuBlur,
                    checked = state.hideMenuBlur,
                    onCheckedChange = callbacks.onHideMenuBlurChanged,
                    modifier = Modifier.testTag("reader-options-hide-menu-blur"),
                )
            }
        }
        if (features.sceneRenderers) {
            item {
                // One switch per renderer family, so the experimental paged engine can be tried
                // without turning the webtoon renderer off. Engine preferences, editable in any mode.
                ReaderOptionGroup(title = strings.sectionRenderer) {
                    ReaderOptionSwitchRow(
                        label = strings.sceneRendererWebtoon,
                        checked = state.webtoonSceneReader,
                        onCheckedChange = callbacks.onWebtoonSceneReaderChanged,
                    )
                    ReaderOptionDivider()
                    ReaderOptionSwitchRow(
                        label = strings.sceneRendererPaged,
                        checked = state.pagedSceneReader,
                        onCheckedChange = callbacks.onPagedSceneReaderChanged,
                    )
                }
            }
        }
        if (features.optimization || features.preloadReduction) {
            item {
                ReaderOptionGroup(title = strings.sectionPerformance) {
                    if (features.optimization) {
                        ReaderOptionSwitchRow(
                            label = strings.optimize,
                            checked = state.optimization,
                            onCheckedChange = callbacks.onOptimizationChanged,
                        )
                    }
                    if (features.optimization && features.preloadReduction) ReaderOptionDivider()
                    if (features.preloadReduction) {
                        ReaderOptionSwitchRow(
                            label = strings.reducePagePreloading,
                            checked = state.preloadReduction,
                            onCheckedChange = callbacks.onPreloadReductionChanged,
                            modifier = Modifier.testTag("reader-options-preload-reduction"),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Colour correction (with an optional before/after [appearancePreview] placed beside or directly above
 * the controls), saving the filter, page resolution readout, background, super resolution and image server.
 */
@Composable
fun ReaderDisplayOptionsPage(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    features: ReaderOptionsFeatures = ReaderOptionsFeatures(),
    appearancePreview: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availableWidthDp = maxWidth.value
        val availableHeightDp = maxHeight.value
        val imageAspectRatio = state.pageResolution?.let { info ->
            val w = info.regionWidthPx ?: info.originalWidthPx
            val h = info.regionHeightPx ?: info.originalHeightPx
            if (w != null && h != null && w > 0 && h > 0) w.toFloat() / h.toFloat() else null
        }
        val effectiveComparison = resolveEffectiveComparisonMode(
            requested = state.comparisonMode,
            availableWidthDp = (availableWidthDp - 48f).coerceAtLeast(0f),
            availableHeightDp = (availableHeightDp * 0.48f).coerceAtLeast(0f),
            imageAspectRatio = imageAspectRatio,
        )
        val useTwoPane = appearancePreview != null && shouldUseTwoPaneDisplayLayout(
            availableWidthDp = availableWidthDp,
            availableHeightDp = availableHeightDp,
            effectiveComparisonMode = effectiveComparison,
        )

        if (useTwoPane) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxSize(),
                ) {
                    ReaderOptionGroup(modifier = Modifier.fillMaxSize()) {
                        appearancePreview()
                    }
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ReaderDisplayControlsListContent(
                        state = state,
                        callbacks = callbacks,
                        strings = strings,
                        features = features,
                    )
                }
            }
        } else {
            ReaderOptionsPageList {
                if (appearancePreview != null) {
                    item {
                        ReaderOptionGroup {
                            appearancePreview()
                        }
                    }
                }
                item {
                    ReaderColorCorrectionControls(
                        colorFilter = state.colorFilter,
                        isLoading = state.appearancePreviewLoading,
                        onColorFilterChange = callbacks.onColorFilterChanged,
                        onReset = { callbacks.onColorFilterChanged(null) },
                        labels = strings.colorCorrection,
                    )
                }
                if (features.saveColorFilter) item {
                    ReaderColorFilterSaveGroup(state, callbacks, strings, features)
                }
                if (features.imageScaling &&
                    strings.upsamplingOptions.size == ReaderUpsamplingMode.entries.size &&
                    strings.downsamplingOptions.size == ReaderDownsamplingMode.entries.size
                ) {
                    item {
                        ReaderImageScalingGroup(state, callbacks, strings)
                    }
                }
                if (state.pageResolution != null && strings.pageInfoTitle.isNotBlank()) {
                    item {
                        ReaderPageResolutionCard(
                            info = state.pageResolution,
                            strings = strings,
                        )
                    }
                }
                item {
                    ReaderOptionSection(strings.background) {
                        ReaderBackgroundSwatches(
                            selected = state.background,
                            labels = strings.backgrounds,
                            onSelected = callbacks.onBackgroundChanged,
                        )
                    }
                }
                if (features.superResolution) {
                    item {
                        ReaderOptionGroup {
                            ReaderOptionSwitchRow(
                                label = strings.superResolution,
                                checked = state.superResolution,
                                onCheckedChange = callbacks.onSuperResolutionChanged,
                                modifier = Modifier.testTag("reader-options-super-resolution"),
                            )
                        }
                    }
                }
                state.imageServer?.let { imageServer ->
                    item {
                        val labels = imageServer.entries.map { it.label ?: strings.automatic }
                        val selected = imageServer.entries
                            .indexOfFirst { it.value == imageServer.selectedValue }
                            .coerceAtLeast(0)
                        ReaderOptionGroup {
                            SelectRow(
                                title = strings.imageServer,
                                selected = labels.getOrElse(selected) { strings.automatic },
                                options = labels,
                                onSelected = { callbacks.onImageServerChanged(imageServer.entries[it].value) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderDisplayControlsListContent(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    features: ReaderOptionsFeatures,
) {
    ReaderColorCorrectionControls(
        colorFilter = state.colorFilter,
        isLoading = state.appearancePreviewLoading,
        onColorFilterChange = callbacks.onColorFilterChanged,
        onReset = { callbacks.onColorFilterChanged(null) },
        labels = strings.colorCorrection,
    )
    if (features.saveColorFilter) {
        ReaderColorFilterSaveGroup(state, callbacks, strings, features)
    }
    if (features.imageScaling &&
        strings.upsamplingOptions.size == ReaderUpsamplingMode.entries.size &&
        strings.downsamplingOptions.size == ReaderDownsamplingMode.entries.size
    ) {
        ReaderImageScalingGroup(state, callbacks, strings)
    }
    if (state.pageResolution != null && strings.pageInfoTitle.isNotBlank()) {
        ReaderPageResolutionCard(
            info = state.pageResolution,
            strings = strings,
        )
    }
    ReaderOptionSection(strings.background) {
        ReaderBackgroundSwatches(
            selected = state.background,
            labels = strings.backgrounds,
            onSelected = callbacks.onBackgroundChanged,
        )
    }
    if (features.superResolution) {
        ReaderOptionGroup {
            ReaderOptionSwitchRow(
                label = strings.superResolution,
                checked = state.superResolution,
                onCheckedChange = callbacks.onSuperResolutionChanged,
                modifier = Modifier.testTag("reader-options-super-resolution"),
            )
        }
    }
    state.imageServer?.let { imageServer ->
        val labels = imageServer.entries.map { it.label ?: strings.automatic }
        val selected = imageServer.entries
            .indexOfFirst { it.value == imageServer.selectedValue }
            .coerceAtLeast(0)
        ReaderOptionGroup {
            SelectRow(
                title = strings.imageServer,
                selected = labels.getOrElse(selected) { strings.automatic },
                options = labels,
                onSelected = { callbacks.onImageServerChanged(imageServer.entries[it].value) },
            )
        }
    }
}

@Composable
private fun ReaderColorFilterSaveGroup(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
    features: ReaderOptionsFeatures,
) {
    ReaderOptionGroup {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 4.dp),
        ) {
            Text(
                text = strings.save,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f).padding(start = 12.dp),
            )
            TextButton(
                onClick = { callbacks.onSaveColorFilterGlobally(state.colorFilter) },
                modifier = Modifier.testTag("reader-options-color-save-global"),
            ) {
                Text(strings.globally)
            }
            if (features.saveColorFilterForManga) {
                TextButton(onClick = { callbacks.onSaveColorFilterForManga(state.colorFilter) }) {
                    Text(strings.thisManga)
                }
            }
        }
    }
}

@Composable
private fun ReaderImageScalingGroup(
    state: ComposeReaderOptionsState,
    callbacks: ComposeReaderOptionsCallbacks,
    strings: ReaderOptionsStrings,
) {
    val unselectedColor = currentReaderPanelColors().container
    ReaderOptionGroup(
        title = strings.sectionScaling.takeIf { it.isNotBlank() },
        modifier = Modifier.testTag("reader-options-scaling-group"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (strings.upsamplingLabel.isNotBlank()) {
                Text(
                    text = strings.upsamplingLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Two rows of two chips so "Bicubic (AR)" never ellipsizes on narrow cover screens
            // or larger font scales while keeping one-tap selection.
            val selectedUp = state.upsamplingMode.ordinal.coerceIn(0, strings.upsamplingOptions.lastIndex)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("reader-options-upsampling-chips"),
            ) {
                strings.upsamplingOptions.chunked(2).forEachIndexed { rowIdx, rowOptions ->
                    val baseIdx = rowIdx * 2
                    ReaderChoiceChips(
                        options = rowOptions,
                        selectedIndex = if (selectedUp in baseIdx until (baseIdx + rowOptions.size)) {
                            selectedUp - baseIdx
                        } else {
                            -1
                        },
                        onSelected = { localIdx ->
                            ReaderUpsamplingMode.entries.getOrNull(baseIdx + localIdx)
                                ?.let(callbacks.onUpsamplingModeChanged)
                        },
                        height = 40.dp,
                        unselectedColor = unselectedColor,
                    )
                }
            }
            if (strings.downsamplingLabel.isNotBlank()) {
                Text(
                    text = strings.downsamplingLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Two rows of two chips so "EWA Robidoux" / localized labels never ellipsize on narrow
            // cover screens or larger font scales while keeping one-tap selection.
            val selectedDown = state.downsamplingMode.ordinal.coerceIn(0, strings.downsamplingOptions.lastIndex)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("reader-options-downsampling-chips"),
            ) {
                strings.downsamplingOptions.chunked(2).forEachIndexed { rowIdx, rowOptions ->
                    val baseIdx = rowIdx * 2
                    ReaderChoiceChips(
                        options = rowOptions,
                        selectedIndex = if (selectedDown in baseIdx until (baseIdx + rowOptions.size)) {
                            selectedDown - baseIdx
                        } else {
                            -1
                        },
                        onSelected = { localIdx ->
                            ReaderDownsamplingMode.entries.getOrNull(baseIdx + localIdx)
                                ?.let(callbacks.onDownsamplingModeChanged)
                        },
                        height = 40.dp,
                        unselectedColor = unselectedColor,
                    )
                }
            }
        }
    }
}

/** Compact card showing original source resolution and projected displayed resolution in physical pixels. */
@Composable
fun ReaderPageResolutionCard(
    info: ReaderPageResolutionInfo,
    strings: ReaderOptionsStrings,
    modifier: Modifier = Modifier,
) {
    ReaderOptionGroup(
        title = strings.pageInfoTitle.takeIf { it.isNotBlank() },
        modifier = modifier.testTag("reader-page-resolution-card"),
    ) {
        ReaderPageResolutionEntry(info = info, strings = strings)
        info.secondaryPage?.let { companion ->
            ReaderOptionDivider()
            ReaderPageResolutionEntry(info = companion, strings = strings)
        }
    }
}

@Composable
private fun ReaderPageResolutionEntry(
    info: ReaderPageResolutionInfo,
    strings: ReaderOptionsStrings,
) {
    val colors = currentReaderPanelColors()
    val originalText = when {
        info.hasOriginalDimensions -> formatPixelDimensions(info.originalWidthPx!!, info.originalHeightPx!!)
        info.isOriginalUnavailable || info.pageKey == null -> strings.pageInfoUnavailable.ifBlank { "Unavailable" }
        else -> strings.pageInfoPending.ifBlank { "Pending…" }
    }
    val scalePercent = resolveDisplayedScalePercent(info)
    val displayedText = if (info.hasDisplayedDimensions) {
        val dims = formatPixelDimensions(info.displayedWidthPx!!, info.displayedHeightPx!!)
        if (scalePercent != null) "$dims ($scalePercent%)" else dims
    } else {
        strings.pageInfoPending.ifBlank { "Pending…" }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        val slotLabel = when (info.pageSlot) {
            ReaderPageSlot.LEFT -> strings.pageInfoLeft
            ReaderPageSlot.RIGHT -> strings.pageInfoRight
            null -> ""
        }
        if (slotLabel.isNotBlank()) {
            Text(
                text = slotLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
            )
        }
        ResolutionMetricRow(
            label = strings.pageInfoOriginal.ifBlank { "Original" },
            value = originalText,
            valueTag = "reader-page-info-original",
        )
        if (info.hasDistinctRegion) {
            val regionLabel = when {
                info.isSplit -> strings.pageInfoSplitRegion.ifBlank { "Split page" }
                else -> strings.pageInfoCroppedRegion.ifBlank { "Cropped region" }
            }
            ResolutionMetricRow(
                label = regionLabel,
                value = formatPixelDimensions(info.regionWidthPx!!, info.regionHeightPx!!),
                valueTag = "reader-page-info-region",
            )
        }
        ResolutionMetricRow(
            label = strings.pageInfoDisplayed.ifBlank { "Displayed" },
            value = displayedText,
            valueTag = "reader-page-info-displayed",
        )
    }
}

@Composable
private fun ResolutionMetricRow(
    label: String,
    value: String,
    valueTag: String,
) {
    val colors = currentReaderPanelColors()
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.contentSecondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.content,
            modifier = Modifier.testTag(valueTag),
        )
    }
}

/** Small inline badge indicating whether a control applies to this title or globally as default. */
@Composable
fun ReaderScopeBadge(
    label: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (label.isBlank()) return
    val colors = currentReaderPanelColors()
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) colors.selectedContainer else colors.card)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (accent) colors.content else colors.contentSecondary,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderBackgroundSwatches(
    selected: ReaderBackground,
    labels: List<String>,
    onSelected: (ReaderBackground) -> Unit,
) {
    val colors = currentReaderPanelColors()
    // Wraps instead of scrolling, so no swatch is cut off at the edge.
    FlowRow(
        maxItemsInEachRow = 3,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        ReaderBackground.entries.forEachIndexed { index, background ->
            val isSelected = background == selected
            val shape = RoundedCornerShape(16.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (isSelected) colors.selectedContainer else colors.card)
                    .border(1.dp, if (isSelected) colors.accent else Color.Transparent, shape)
                    .tvFocusable(shape = shape, addFocusTarget = false)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelected(background) })
                    .testTag("reader-options-background:${background.name}")
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                ReaderBackgroundIcon(background)
                Text(
                    text = labels.getOrElse(index) { background.name },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) colors.content else colors.contentSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ReaderOptionsPageList(
    content: LazyListScope.() -> Unit,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        // A scrollable list is itself a focus stop on TV: the first direction press would land on the
        // list instead of its first row, so the ring stays hidden for one press.
        modifier = Modifier.fillMaxSize().testTag("reader-options-list")
            .focusProperties { if (isTv) canFocus = false },
        content = content,
    )
}

@Composable
private fun SelectRow(
    title: String,
    selected: String,
    options: List<String>,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        ReaderOptionValueRow(
            label = title,
            value = selected,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; onSelected(index) })
            }
        }
    }
}

fun ReaderMode.icon(): ImageVector = when (this) {
    ReaderMode.STANDARD -> ReaderPanelIcons.ReaderLtr
    ReaderMode.REVERSED -> ReaderPanelIcons.ReaderRtl
    ReaderMode.VERTICAL -> ReaderPanelIcons.ReaderVertical
    ReaderMode.WEBTOON -> ReaderPanelIcons.GestureVertical
    ReaderMode.CONTINUOUS_HORIZONTAL -> ReaderPanelIcons.MoveHorizontal
}

fun ZoomMode.icon(): ImageVector = when (this) {
    ZoomMode.FIT_CENTER -> ReaderPanelIcons.Fullscreen
    ZoomMode.FIT_HEIGHT -> ReaderPanelIcons.SwapVert
    ZoomMode.FIT_WIDTH -> ReaderPanelIcons.MoveHorizontal
    ZoomMode.KEEP_START -> ReaderPanelIcons.SizeLarge
}

@Composable
fun ReaderAnimationIcon(animation: ReaderAnimation) {
    val color = LocalContentColor.current
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        val left = size.width * 0.18f
        val top = size.height * 0.16f
        val right = size.width * 0.82f
        val bottom = size.height * 0.84f
        when (animation) {
            ReaderAnimation.NONE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, top),
                    size = Size(right - left, bottom - top),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = stroke,
                )
                drawLine(
                    color = color,
                    start = Offset(left, bottom),
                    end = Offset(right, top),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
            ReaderAnimation.DEFAULT -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, top),
                    size = Size(size.width * 0.46f, bottom - top),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = stroke,
                )
                val arrowEnd = Offset(right, size.height * 0.5f)
                drawLine(
                    color,
                    Offset(size.width * 0.62f, size.height * 0.5f),
                    arrowEnd,
                    stroke.width,
                    StrokeCap.Round,
                )
                drawLine(
                    color,
                    Offset(size.width * 0.72f, size.height * 0.4f),
                    arrowEnd,
                    stroke.width,
                    StrokeCap.Round,
                )
                drawLine(
                    color,
                    Offset(size.width * 0.72f, size.height * 0.6f),
                    arrowEnd,
                    stroke.width,
                    StrokeCap.Round,
                )
            }
            ReaderAnimation.ADVANCED -> {
                repeat(3) { index ->
                    val offset = index * size.width * 0.12f
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left + offset, top + offset * 0.35f),
                        size = Size(size.width * 0.44f, size.height * 0.58f),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                        style = stroke,
                    )
                }
            }
            ReaderAnimation.SIMULATION -> {
                val path = Path().apply {
                    moveTo(left, top)
                    lineTo(size.width * 0.56f, top)
                    cubicTo(right, size.height * 0.28f, right, size.height * 0.7f, size.width * 0.58f, bottom)
                    lineTo(left, bottom)
                    close()
                }
                drawPath(path, color, style = stroke)
                drawLine(
                    color = color,
                    start = Offset(size.width * 0.58f, bottom),
                    end = Offset(right, size.height * 0.68f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun ReaderBackgroundIcon(background: ReaderBackground) {
    val colors = MaterialTheme.colorScheme
    val outline = LocalContentColor.current
    Canvas(modifier = Modifier.size(24.dp)) {
        val radius = size.minDimension * 0.38f
        val glyphTopLeft = Offset(
            x = center.x - radius,
            y = center.y - radius,
        )
        val glyphSize = Size(radius * 2f, radius * 2f)
        when (background) {
            ReaderBackground.DEFAULT -> {
                drawArc(
                    color = colors.surface,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = glyphTopLeft,
                    size = glyphSize,
                )
                drawArc(
                    color = colors.onSurface,
                    startAngle = 90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = glyphTopLeft,
                    size = glyphSize,
                )
            }
            ReaderBackground.LIGHT -> drawCircle(Color(0xFFF1F0F4), radius)
            ReaderBackground.DARK -> drawCircle(Color(0xFF2A292E), radius)
            ReaderBackground.WHITE -> drawCircle(Color.White, radius)
            ReaderBackground.BLACK -> drawCircle(Color.Black, radius)
            ReaderBackground.AUTO -> {
                drawCircle(colors.primaryContainer, radius)
                drawCircle(colors.primary, radius * 0.42f)
            }
        }
        drawCircle(outline, radius, center, style = Stroke(width = 1.5.dp.toPx()))
    }
}

/** Panel colours for the manga reader, following its page background (as [ReaderBackground] is light or dark). */
@Composable
fun rememberMangaReaderPanelColors(background: ReaderBackground) =
    org.skepsun.kototoro.reader.ui.compose.design.mangaReaderPanelColors(
        background,
        isSystemInDarkTheme(),
        MaterialTheme.colorScheme,
    )
