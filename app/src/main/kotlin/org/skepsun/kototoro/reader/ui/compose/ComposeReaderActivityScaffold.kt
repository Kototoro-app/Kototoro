package org.skepsun.kototoro.reader.ui.compose

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.BatteryManager
import android.view.RoundedCorner
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.adaptive.tvIconButtonRing
import org.skepsun.kototoro.core.ui.buttons.IconButton
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_BOOKMARKS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_CHAPTERS
import org.skepsun.kototoro.details.ui.compose.DETAILS_TAB_PAGES
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionBar
import org.skepsun.kototoro.details.ui.pager.chapters.compose.ChapterSelectionUiState
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.core.prefs.ReaderInfoBarLayout
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.prefs.ReaderProgressPosition
import org.skepsun.kototoro.core.prefs.ReaderSideProgressSettings
import org.skepsun.kototoro.core.prefs.rememberChapterRowActionPrefs
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassLayerBackdrop
import org.skepsun.kototoro.core.ui.compose.TvModalBottomSheet
import org.skepsun.kototoro.core.ui.compose.KototoroLoadingIndicator
import org.skepsun.kototoro.core.ui.compose.KototoroMotion
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelIcons
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterTitleChip
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChromeTopBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarAlignment
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarBounds
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarCutout
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarInsets
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarRow
import org.skepsun.kototoro.reader.ui.compose.design.resolveReaderInfoBarRoundedCornerPadding
import org.skepsun.kototoro.reader.ui.compose.design.ReaderInfoBarText
import org.skepsun.kototoro.reader.ui.compose.design.ReaderFloatingControlButton
import org.skepsun.kototoro.reader.ui.compose.design.ReaderZoomControls
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvFocusable
import org.skepsun.kototoro.core.ui.adaptive.tvHorizontalEdgeGuard
import org.skepsun.kototoro.core.ui.adaptive.tvSliderDpad
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.reader.ui.ReaderActionsCallbacks
import org.skepsun.kototoro.reader.ui.ReaderActionsUiState
import org.skepsun.kototoro.reader.ui.compose.design.ReaderAutoScrollSpeedControl
import org.skepsun.kototoro.reader.domain.TapGridArea
import org.skepsun.kototoro.reader.ui.compose.design.ReaderControlDestination
import org.skepsun.kototoro.reader.ui.compose.design.ReaderControlTokens
import org.skepsun.kototoro.reader.ui.compose.design.ReaderChapterPanelHeader
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPanelTabBar
import org.skepsun.kototoro.reader.ui.compose.design.forEInk
import org.skepsun.kototoro.reader.ui.compose.design.mangaReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.materialReaderPanelColors
import org.skepsun.kototoro.reader.ui.compose.design.readerChapterPanelSubtitle
import org.skepsun.kototoro.reader.ui.compose.panel.LocalTvFocusRequest
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelHost
import org.skepsun.kototoro.reader.ui.compose.panel.ReaderPanelSurfaceMode
import org.skepsun.kototoro.reader.ui.compose.panel.rememberReaderPanelSurfaceMode
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.reader.ui.compose.design.ReaderPageLayer
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressBar
import org.skepsun.kototoro.reader.ui.compose.design.ReaderProgressMinimumSideHeight
import org.skepsun.kototoro.reader.ui.compose.design.ReaderRulerInset
import org.skepsun.kototoro.reader.ui.compose.design.readerControlContentColor
import org.skepsun.kototoro.main.ui.compose.CompactDropdownMenuItem
import org.skepsun.kototoro.main.ui.compose.GlassDropdownMenu
import kotlin.math.roundToInt

internal fun shouldUseReaderSideProgress(
    mode: ReaderMode,
    selectedModes: Set<ReaderMode>,
    availableHeight: Dp,
    isTv: Boolean,
): Boolean = !isTv && mode in selectedModes && availableHeight >= ReaderProgressMinimumSideHeight

private val ReaderInfoBarHorizontalPadding = 20.dp
private val ReaderInfoBarVerticalPadding = 6.dp
private val ReaderInfoBarObstructionSpacing = 4.dp
private val ReaderInfoBarItemSpacing = 10.dp
/**
 * 底部右侧悬浮控件列的基准：离导航条的距离与单个药丸的高度。
 * 放在底部居中的东西（章节标题药丸）要用同一组值才能和它们对齐（issue #509）。
 */
private val ReaderFloatingControlInset = 62.dp
private val ReaderFloatingControlHeight = 44.dp

/** The bottom distance of the chapter title when no horizontal progress bar is under it. */
private val ReaderChapterTitleSideProgressInset = 16.dp

/**
 * Where the floating column sits (which side) and how far above the navigation bar the bottom chapter title is.
 * A visible horizontal ruler raises both controls together.
 */
internal data class ReaderFloatingPlacement(
    val onStart: Boolean,
    val titleBottomInset: Dp,
    val controlsBottomInset: Dp = titleBottomInset,
)

/**
 * With the horizontal progress bar the floating column is at the end of the row and the chapter title above the bar.
 * The side (vertical) progress bar leaves nothing under the title, so it drops to the bottom, and the column moves to
 * the side opposite the bar: the buttons stack vertically and would otherwise run into the bar's track.
 */
internal fun resolveReaderFloatingPlacement(
    sideProgressActive: Boolean,
    sideProgressPosition: ReaderProgressPosition,
    horizontalProgressVisible: Boolean = false,
): ReaderFloatingPlacement = if (sideProgressActive) {
    ReaderFloatingPlacement(
        onStart = sideProgressPosition == ReaderProgressPosition.RIGHT,
        titleBottomInset = ReaderChapterTitleSideProgressInset,
        controlsBottomInset = ReaderFloatingControlInset,
    )
} else {
    ReaderFloatingPlacement(
        onStart = false,
        titleBottomInset = if (horizontalProgressVisible) ReaderRulerInset else ReaderFloatingControlInset,
    )
}

@Immutable
internal data class ComposeReaderChromeState(
    val controlsVisible: Boolean = true,
    val keepBackInImmersive: Boolean = false,
    val eInkModeEnabled: Boolean = false,
    val eInkRefresh: ReaderEInkRefresh? = null,
    val loadingVisible: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val zoomVisible: Boolean = false,
    val infoBar: ReaderInfoBarState = ReaderInfoBarState(),
    val message: ReaderMessage? = null,
    val autoScroll: ReaderAutoScrollUiState = ReaderAutoScrollUiState(),
    val actions: ReaderActionsUiState = ReaderActionsUiState(),
    val progressVisible: Boolean = true,
    val reverseDoubleTapDrag: Boolean = false,
    val sideProgress: ReaderSideProgressSettings = ReaderSideProgressSettings(),
    val options: ComposeReaderOptionsState = ComposeReaderOptionsState(),
    val toolsVisible: Boolean = false,
    val chaptersVisible: Boolean = false,
    val chapterPanel: ReaderChapterPanelUiState = ReaderChapterPanelUiState(),
)

@Immutable
internal data class ReaderEInkRefresh(
    val id: Long,
    val durationMillis: Int,
    val colorArgb: Int,
)

@Immutable
internal data class ReaderChapterPanelUiState(
    val searchEnabled: Boolean = true,
    val searchVisible: Boolean = false,
    val searchQuery: String = "",
    val chaptersReversed: Boolean = false,
    val chaptersInGridView: Boolean = false,
    val hideReadChapters: Boolean = false,
    val mergeRepeatedChapters: Boolean = false,
    val showMergeRepeatedChapters: Boolean = false,
    val downloadedOnly: Boolean = false,
    val downloadedFilterVisible: Boolean = false,
)

@Immutable
internal data class ReaderInfoBarState(
    val visible: Boolean = false,
    val text: String = "",
    val progressText: String = "",
    val showSystemStatus: Boolean = true,
    val drawBackground: Boolean = false,
    val darkContent: Boolean = false,
    val layout: ReaderInfoBarLayout = ReaderInfoBarLayout.CENTERED,
    val avoidDisplayCutout: Boolean = false,
)

@Immutable
internal data class ReaderMessage(
    val id: Long,
    val text: String,
    val durationMillis: Long?,
    val actionLabel: String? = null,
    val secondaryActionLabel: String? = null,
    val savedFileName: String? = null,
    /** Whether the message asks the reader for something, and must not be overlooked. */
    val isRequest: Boolean = false,
)

internal data class ComposeReaderChromeCallbacks(
    val onNavigateBack: () -> Unit = {},
    val onZoomIn: () -> Unit = {},
    val onZoomOut: () -> Unit = {},
    val onMessageExpired: (Long) -> Unit = {},
    val onEInkRefreshConsumed: (Long) -> Unit = {},
    val onMessageAction: () -> Unit = {},
    val onMessageSecondaryAction: () -> Unit = {},
    val autoScroll: ReaderAutoScrollCallbacks = ReaderAutoScrollCallbacks(),
    val actions: ReaderActionsCallbacks = ReaderActionsCallbacks(),
    val onReaderInteraction: () -> Unit = {},
    val onGridTap: (TapGridArea) -> Unit = {},
    val onGridLongTap: (TapGridArea, Offset, IntSize) -> Unit = { _, _, _ -> },
    val onBackPressed: () -> Unit = {},
    val options: ComposeReaderOptionsCallbacks = ComposeReaderOptionsCallbacks(),
    /** Detect the reading mode again, whatever is stored for the title. */
    val onAutoReaderMode: () -> Unit = {},
    val onOptionsDestinationChanged: (ReaderMenuDestination) -> Unit = {},
    val onOptionsSettingsTabChanged: (ReaderSettingsTab) -> Unit = {},
    val chapterPanel: ReaderChapterPanelCallbacks = ReaderChapterPanelCallbacks(),
    val onPrimaryDestination: (ReaderControlDestination) -> Unit = {},
    val onPrimaryDestinationLongPress: (ReaderControlDestination) -> Unit = {},
)

internal data class ReaderChapterPanelCallbacks(
    val onTabSelected: (Int) -> Unit = {},
    val onSearchToggle: () -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onToggleChaptersReversed: () -> Unit = {},
    val onToggleChaptersGrid: () -> Unit = {},
    val onToggleHideReadChapters: () -> Unit = {},
    val onToggleMergeRepeatedChapters: () -> Unit = {},
    val onToggleDownloadedOnly: () -> Unit = {},
)

private val ReaderChapterPanelTabs = listOf(
    DETAILS_TAB_CHAPTERS to R.string.chapters,
    DETAILS_TAB_PAGES to R.string.pages,
    DETAILS_TAB_BOOKMARKS to R.string.bookmarks,
)

/**
 * Shared Back unwind order for the chapter directory (used by both the standalone Chapters sheet
 * and the Options sheet's Navigate destination): clears multi-select first, then closes chapter
 * search, before allowing Back to dismiss the sheet.
 */
internal fun handleChapterPanelBackOverride(
    chapterPanelTabId: Int,
    chapterSelectionState: ChapterSelectionUiState?,
    searchVisible: Boolean,
    onSearchToggle: () -> Unit,
): Boolean = when {
    chapterPanelTabId == DETAILS_TAB_CHAPTERS && chapterSelectionState != null -> {
        chapterSelectionState.onClearSelection()
        true
    }
    searchVisible -> {
        onSearchToggle()
        true
    }
    else -> false
}

/** Search and list options for the chapters tab, at the end of the chapter panel header. */
@Composable
internal fun ReaderChapterPanelActions(
    state: ReaderChapterPanelUiState,
    callbacks: ReaderChapterPanelCallbacks,
) {
    var moreMenuExpanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = callbacks.onSearchToggle,
            enabled = state.searchEnabled,
            // Beside the tab bar, so a remote has to be able to walk here and see where it is.
            modifier = Modifier
                .size(44.dp)
                .tvFocusable(shape = CircleShape, addFocusTarget = false),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = stringResource(R.string.search_chapters),
                tint = if (state.searchVisible) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Box {
            IconButton(
                onClick = { moreMenuExpanded = true },
                // Right-most control of the header row: keep the press here instead of the scrim.
                modifier = Modifier
                    .size(44.dp)
                    .tvFocusable(shape = CircleShape, addFocusTarget = false)
                    .tvHorizontalEdgeGuard(blockRight = true),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.options),
                )
            }
            ReaderChapterPanelMoreMenu(
                expanded = moreMenuExpanded,
                state = state,
                callbacks = callbacks,
                onDismissRequest = { moreMenuExpanded = false },
            )
        }
    }
}

@Composable
private fun ReaderChapterPanelMoreMenu(
    expanded: Boolean,
    state: ReaderChapterPanelUiState,
    callbacks: ReaderChapterPanelCallbacks,
    onDismissRequest: () -> Unit,
) {
    GlassDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 4.dp),
    ) {
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.search_chapters),
            selected = state.searchVisible,
            enabled = state.searchEnabled,
            onClick = {
                onDismissRequest()
                callbacks.onSearchToggle()
            },
        )
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.reverse),
            selected = state.chaptersReversed,
            onClick = {
                onDismissRequest()
                callbacks.onToggleChaptersReversed()
            },
        )
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.chapters_grid_view),
            selected = state.chaptersInGridView,
            onClick = {
                onDismissRequest()
                callbacks.onToggleChaptersGrid()
            },
        )
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.hide_read_chapters),
            selected = state.hideReadChapters,
            onClick = {
                onDismissRequest()
                callbacks.onToggleHideReadChapters()
            },
        )
        if (state.showMergeRepeatedChapters) {
            ReaderChapterPanelMenuItem(
                text = stringResource(R.string.merge_branch_chapters),
                selected = state.mergeRepeatedChapters,
                onClick = {
                    onDismissRequest()
                    callbacks.onToggleMergeRepeatedChapters()
                },
            )
        }
        if (state.downloadedFilterVisible) {
            ReaderChapterPanelMenuItem(
                text = stringResource(R.string.downloaded),
                selected = state.downloadedOnly,
                onClick = {
                    onDismissRequest()
                    callbacks.onToggleDownloadedOnly()
                },
            )
        }
        val editionPolicy = LocalUiEditionPolicy.current
        val rowActions = rememberChapterRowActionPrefs()
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.chapter_show_download_button),
            selected = rowActions.showDownload,
            onClick = {
                onDismissRequest()
                rowActions.setShowDownload(!rowActions.showDownload)
            },
        )
        if (!editionPolicy.simplifiedFourControlReader && !editionPolicy.hideAiAndCommunity) {
            ReaderChapterPanelMenuItem(
                text = stringResource(R.string.chapter_show_translate_button),
                selected = rowActions.showTranslate,
                onClick = {
                    onDismissRequest()
                    rowActions.setShowTranslate(!rowActions.showTranslate)
                },
            )
        }
        ReaderChapterPanelMenuItem(
            text = stringResource(R.string.chapter_show_thumbnails),
            selected = rowActions.showThumbnails,
            onClick = {
                onDismissRequest()
                rowActions.setShowThumbnails(!rowActions.showThumbnails)
            },
        )
    }
}

@Composable
internal fun ReaderChapterPanelMenuItem(
    text: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    CompactDropdownMenuItem(
        text = { Text(text) },
        leadingIcon = {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ComposeReaderActivityScaffold(
    state: ComposeReaderChromeState,
    callbacks: ComposeReaderChromeCallbacks,
    showFloatingControlLabels: Boolean,
    infoBarEmbedded: Boolean = false,
    readerMode: ReaderMode = ReaderMode.STANDARD,
    isDoublePage: Boolean = false,
    isAutomaticReaderMode: Boolean = false,
    modifier: Modifier = Modifier,
    chapterPanelTabId: Int = DETAILS_TAB_CHAPTERS,
    chaptersPanelContent: @Composable (
        Int,
        ReaderChapterPanelUiState,
        (ChapterSelectionUiState?) -> Unit,
        Modifier,
    ) -> Unit = { _, _, _, _ -> },
    translationTaskPanelContent: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    var chapterSelectionState by remember { mutableStateOf<ChapterSelectionUiState?>(null) }
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val defaultFocusRequester = remember { FocusRequester() }
    var topBarHasFocus by remember { mutableStateOf(false) }
    val hostView = LocalView.current
    // A television stays in touch mode after one tap on the screen or one closed sheet, and Compose
    // silently drops a programmatic focus request there: the chrome would open with no ring at all
    // and every direction press would be lost. Taking the Android focus back first makes the request
    // land, so every panel in the reader shares this through LocalTvFocusRequest.
    val requestTvFocus: (FocusRequester) -> Boolean = remember(hostView) {
        { requester ->
            // A Compose focus request is dropped while the window is in touch mode, which is the
            // state the reader is in after any pointer input: taking the Android focus back first
            // makes the request land.
            hostView.requestFocusFromTouch()
            runCatching { requester.requestFocus() }.getOrDefault(false)
        }
    }
    val editionPolicy = LocalUiEditionPolicy.current
    val isPureReader = editionPolicy.simplifiedFourControlReader
    val pureContext = LocalContext.current
    var pureBrightnessVisible by remember { mutableStateOf(false) }
    var pureBrightness by remember(pureContext) { mutableStateOf(pureContext.readPureReaderWindowBrightness()) }
    LaunchedEffect(state.controlsVisible, state.chaptersVisible, state.options.visible) {
        if (!state.controlsVisible || state.chaptersVisible || state.options.visible) {
            pureBrightnessVisible = false
        }
    }
    val expandedPanelVisible = state.chaptersVisible || state.options.visible ||
        (!isPureReader && (state.toolsVisible || state.autoScroll.visible))
    val chapterTabsFocusRequester = remember { FocusRequester() }
    val chapterTabsRestoreScope = rememberCoroutineScope()
    LaunchedEffect(isTvPresentation, state.controlsVisible, expandedPanelVisible) {
        if (isTvPresentation && state.controlsVisible && !expandedPanelVisible) {
            // One request on the state change is not enough on a television. A sheet that closes
            // releases the focus owner a few frames after its dismissal starts, so a request
            // issued on that same frame is dropped with it and every later direction press lands
            // on nothing: the remote looks dead until the chrome is hidden and shown again. Retry
            // while the top bar owns no ring yet, and stop the moment it does.
            repeat(5) {
                withFrameNanos { }
                if (topBarHasFocus) return@LaunchedEffect
                requestTvFocus(defaultFocusRequester)
                delay(70)
            }
        }
    }
    BackHandler { callbacks.onBackPressed() }
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val glassPrefs = rememberGlassPrefsOrFallback()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val readerBackdrop = if (!editionPolicy.disableLiquidGlassBackdrop && isIosStyle && !state.eInkModeEnabled) {
        rememberLayerBackdrop { drawContent() }
    } else {
        null
    }
    CompositionLocalProvider(
        LocalReverseReaderDoubleTapDrag provides state.reverseDoubleTapDrag,
        LocalLiquidGlassBackdrop provides readerBackdrop,
        LocalLiquidGlassLayerBackdrop provides readerBackdrop,
        LocalTvFocusRequest provides requestTvFocus,
    ) {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        ReaderPageLayer(
            controlsVisible = state.controlsVisible,
            glassBackdrop = readerBackdrop,
            topInset = topInset,
            bottomInset = bottomInset,
            blurEnabled = !editionPolicy.disableLiquidGlassBackdrop &&
                !isPureReader &&
                !state.eInkModeEnabled &&
                !glassPrefs.isReducedVisualEffectsEnabled,
            hideMenuBlur = editionPolicy.disableLiquidGlassBackdrop || isPureReader || state.options.hideMenuBlur,
            animationsEnabled = !state.eInkModeEnabled,
            content = content,
        )

        val keepBackInThisWindow = shouldKeepReaderBack(
            enabled = state.keepBackInImmersive,
            smallestScreenWidthDp = LocalConfiguration.current.smallestScreenWidthDp,
            windowWidthDp = maxWidth.value,
            isTv = isTvPresentation,
        )
        val topChrome = resolveReaderTopChrome(
            controlsVisible = state.controlsVisible,
            keepBackInThisWindow = keepBackInThisWindow,
            expandedPanelVisible = expandedPanelVisible,
            isTv = isTvPresentation,
            simplifiedFourControlReader = isPureReader,
        )
        val stableBackInsets = WindowInsets.statusBarsIgnoringVisibility
            .union(WindowInsets.displayCutout)
        // Don't leave a clickable retained button behind the panel during an exit animation.
        if (!(keepBackInThisWindow && expandedPanelVisible)) AnimatedVisibility(
            // A panel is composed next to the chrome, not in its own window: on a television the
            // D-pad can step off the panel onto the dimmed toolbar behind it, where the ring hides
            // under the sheet and CENTER runs the wrong action. With the chrome gone there is no
            // such target at all, and a direction press at the panel edge simply stays put.
            visible = topChrome != ReaderTopChrome.Hidden,
            // Alpha animations create an offscreen layer that clips Backdrop shadows to these bounds.
            enter = slideInVertically { -it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            exit = slideOutVertically { -it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            if (isPureReader) {
                Box(
                    modifier = (if (keepBackInThisWindow) {
                        Modifier.windowInsetsPadding(
                            stableBackInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                        )
                    } else {
                        Modifier
                    })
                        .fillMaxWidth()
                        .onFocusChanged { topBarHasFocus = it.hasFocus },
                ) {
                    PureReaderTopBar(
                        title = state.title,
                        subtitle = state.subtitle,
                        showSecondaryControls = topChrome != ReaderTopChrome.BackOnly,
                        onNavigateBack = callbacks.onNavigateBack,
                        onChaptersClick = {
                            pureBrightnessVisible = false
                            callbacks.actions.onPages()
                        },
                        onModeOptionsClick = {
                            pureBrightnessVisible = false
                            callbacks.actions.onOptions()
                        },
                        titleFocusRequester = defaultFocusRequester.takeIf { isTvPresentation },
                    )
                }
            } else {
                ReaderComposeTopBar(
                    state = state,
                    onNavigateBack = callbacks.onNavigateBack,
                    onChapters = callbacks.actions.onPages,
                    onOptions = callbacks.actions.onOptions,
                    showSecondaryControls = topChrome != ReaderTopChrome.BackOnly,
                    modifier = if (keepBackInThisWindow) {
                        Modifier.windowInsetsPadding(stableBackInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                    } else Modifier,
                    defaultFocusRequester = defaultFocusRequester,
                    onFocusChanged = { topBarHasFocus = it },
                )
            }
        }

        AnimatedVisibility(
            visible = shouldShowReaderInfoBar(
                infoBarEnabled = state.infoBar.visible,
                controlsVisible = state.controlsVisible,
                isTvPresentation = isTvPresentation,
            ) && !infoBarEmbedded,
            enter = fadeIn(
                animationSpec = KototoroMotion.InfoBarEnter,
            ).whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            exit = fadeOut(animationSpec = KototoroMotion.fadeFast())
                .whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Box(
                modifier = if (topChrome == ReaderTopChrome.BackOnly) {
                    Modifier
                        .windowInsetsPadding(stableBackInsets.only(WindowInsetsSides.Horizontal))
                        .padding(start = 72.dp)
                } else Modifier,
            ) {
                ReaderComposeInfoBar(state.infoBar)
            }
        }

        val progressAvailable = state.progressVisible && state.actions.sliderEnabled
        if (isPureReader) {
            val pureFloatingPlacement = resolveReaderFloatingPlacement(
                sideProgressActive = false,
                sideProgressPosition = state.sideProgress.position,
                horizontalProgressVisible = progressAvailable,
            )
            val floatingControlExitOffset = with(LocalDensity.current) { 32.dp.roundToPx() }
            AnimatedVisibility(
                visible = state.controlsVisible && !state.chaptersVisible && !state.options.visible,
                enter = slideInVertically { it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                exit = slideOutVertically { it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (progressAvailable) {
                        ReaderProgressControl(
                            state = state.actions,
                            callbacks = callbacks.actions,
                            isIosStyle = false,
                            animationsEnabled = !state.eInkModeEnabled,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    AnimatedVisibility(
                        visible = pureBrightnessVisible,
                        enter = fadeIn().whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        exit = fadeOut().whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .padding(
                                start = 16.dp,
                                end = if (showFloatingControlLabels) 16.dp else 72.dp,
                                bottom = pureFloatingPlacement.controlsBottomInset,
                            ),
                    ) {
                        PureReaderBrightnessOverlay(
                            brightness = pureBrightness,
                            onBrightnessChange = { next ->
                                pureBrightness = next
                                pureContext.applyPureReaderWindowBrightness(next)
                            },
                            onDismiss = { pureBrightnessVisible = false },
                            showCloseButton = showFloatingControlLabels,
                        )
                    }
                    AnimatedVisibility(
                        visible = !(showFloatingControlLabels && pureBrightnessVisible),
                        enter = slideInHorizontally { it + floatingControlExitOffset }
                            .whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        exit = slideOutHorizontally { it + floatingControlExitOffset }
                            .whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = pureFloatingPlacement.controlsBottomInset),
                    ) {
                        PureReaderControlsBar(
                            modeSheetOpen = state.options.visible,
                            brightnessOverlayOpen = pureBrightnessVisible,
                            chaptersOpen = state.chaptersVisible,
                            bookmarkAdded = state.actions.bookmarkAdded,
                            showLabels = showFloatingControlLabels,
                            onModeClick = {
                                pureBrightnessVisible = false
                                callbacks.actions.onOptions()
                            },
                            onBrightnessClick = {
                                pureBrightnessVisible = !pureBrightnessVisible
                            },
                            onChaptersClick = {
                                pureBrightnessVisible = false
                                callbacks.actions.onPages()
                            },
                            onBookmarkClick = callbacks.actions.onBookmark,
                            onBookmarkLongClick = callbacks.actions.onBookmarkLongClick,
                        )
                    }
                }
            }
        } else {
        val floatingControls = resolveReaderFloatingControls(
            configured = state.actions.controls,
            translationAvailable = state.actions.translateRequestedVisible,
            translationContextualVisible = state.actions.translateContextualVisible,
        )
        val sideRegionTop = topInset + 76.dp
        val sideRegionBottom = bottomInset + if (state.options.chapterTitleAtBottom) 68.dp else 12.dp
        val sideRegionHeight = maxHeight - sideRegionTop - sideRegionBottom
        val verticalProgress = shouldUseReaderSideProgress(
            mode = readerMode,
            selectedModes = state.sideProgress.modes,
            availableHeight = sideRegionHeight,
            isTv = isTvPresentation,
        )
        val sideControlsVisible = verticalProgress && state.controlsVisible &&
            progressAvailable && !expandedPanelVisible
        if (verticalProgress) {
            val sideDockHeight = (maxHeight * (state.sideProgress.heightPercent / 100f))
                .coerceIn(ReaderProgressMinimumSideHeight, sideRegionHeight)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = sideRegionTop, bottom = sideRegionBottom),
            ) {
                AnimatedVisibility(
                    visible = sideControlsVisible,
                    enter = fadeIn().whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                    exit = fadeOut().whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    ReaderProgressControl(
                        state = state.actions,
                        callbacks = callbacks.actions,
                        isIosStyle = isIosStyle && glassPrefs.isGlassEffectEnabled,
                        vertical = true,
                        wheelOnLeft = state.sideProgress.position == ReaderProgressPosition.LEFT,
                        animationsEnabled = !state.eInkModeEnabled && !glassPrefs.isReducedVisualEffectsEnabled,
                        modifier = Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .padding(horizontal = 12.dp)
                            .height(sideDockHeight),
                    )
                }
            }
        }
        val chapterTitleAtBottom = state.options.chapterTitleAtBottom
        val bottomChromeVisibility = resolveReaderBottomChromeVisibility(
            controlsVisible = state.controlsVisible,
            progressAvailable = progressAvailable && !verticalProgress,
            chapterTitleAtBottom = chapterTitleAtBottom,
            floatingControlsAvailable = floatingControls.isNotEmpty(),
            floatingControlsPinned = state.options.floatingControlsPinned,
        )
        val floatingControlExitOffset = with(LocalDensity.current) { 32.dp.roundToPx() }
        val floatingPlacement = resolveReaderFloatingPlacement(
            verticalProgress,
            state.sideProgress.position,
            horizontalProgressVisible = bottomChromeVisibility.progressVisible,
        )
        AnimatedVisibility(
            visible = bottomChromeVisibility.visible && !(isTvPresentation && expandedPanelVisible),
            enter = slideInVertically { it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            exit = slideOutVertically { it }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            // 标题与进度条必须在同一个 AnimatedVisibility 中，避免两个独立
            // transition 在隐藏控件时出现不同步的残留帧。
            Box(modifier = Modifier.fillMaxWidth()) {
                if (bottomChromeVisibility.progressVisible) {
                    ReaderProgressControl(
                        state = state.actions,
                        callbacks = callbacks.actions,
                        isIosStyle = isIosStyle && glassPrefs.isGlassEffectEnabled,
                        animationsEnabled = !state.eInkModeEnabled && !glassPrefs.isReducedVisualEffectsEnabled,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                if (bottomChromeVisibility.chapterTitleVisible) {
                    // 底部标题药丸跟右侧悬浮按钮共用同一组基准（同高、同底距），
                    // 否则它会和最近的那颗悬浮按钮错位（issue #509 的反馈）。
                    ReaderChapterTitleChip(
                        title = state.title,
                        subtitle = state.subtitle,
                        onClick = callbacks.actions.onPages,
                        height = ReaderFloatingControlHeight,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = floatingPlacement.titleBottomInset),
                    )
                }
                if (bottomChromeVisibility.floatingControlsVisible) {
                    // 阅读控件整体隐藏时由外层 AnimatedVisibility 统一带走；章节面板
                    // 单独打开时仍保留悬浮列原有的水平退场，避免两类状态互相影响。
                    // 常驻开关（issue #683）只放宽外层的“控件可见”条件，章节面板照旧让位。
                    AnimatedVisibility(
                        visible = !state.chaptersVisible,
                        enter = slideInHorizontally {
                            if (floatingPlacement.onStart) -(it + floatingControlExitOffset) else it + floatingControlExitOffset
                        }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        exit = slideOutHorizontally {
                            if (floatingPlacement.onStart) -(it + floatingControlExitOffset) else it + floatingControlExitOffset
                        }.whenReaderAnimationsEnabled(!state.eInkModeEnabled),
                        modifier = Modifier
                            .align(
                                when {
                                    floatingPlacement.onStart -> AbsoluteAlignment.BottomLeft
                                    verticalProgress -> AbsoluteAlignment.BottomRight
                                    else -> Alignment.BottomEnd
                                },
                            )
                            .navigationBarsPadding()
                            .then(
                                if (sideControlsVisible) Modifier
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                    .padding(horizontal = 52.dp)
                                else Modifier,
                            )
                            .padding(horizontal = 16.dp)
                            .padding(bottom = floatingPlacement.controlsBottomInset),
                    ) {
                        Column(
                            horizontalAlignment = if (floatingPlacement.onStart) AbsoluteAlignment.Left else Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = if (showFloatingControlLabels) {
                                Modifier.width(IntrinsicSize.Max).widthIn(max = 200.dp)
                            } else {
                                Modifier
                            },
                        ) {
                            floatingControls.forEach { control ->
                                ReaderControlFloatingButton(
                                    control = control,
                                    state = state.actions,
                                    callbacks = callbacks.actions,
                                    showLabel = showFloatingControlLabels,
                                )
                            }
                        }
                    }
                }
            }
        }
        }

            if (state.chaptersVisible) {
                // In the reader window (not a dialog), like the options panel, so it shares its
                // glass and page-derived colours. Pure inherits the active MaterialKolor HCT theme
                // with an opaque surface (zero backdrop blur).
                val chapterPanelColors = if (isPureReader) {
                    materialReaderPanelColors(MaterialTheme.colorScheme)
                } else {
                    mangaReaderPanelColors(
                        state.options.background,
                        isSystemInDarkTheme(),
                        MaterialTheme.colorScheme,
                    )
                }
                val chapterPanelSurfaceMode = if (isPureReader) {
                    if (state.eInkModeEnabled) ReaderPanelSurfaceMode.EInk else ReaderPanelSurfaceMode.Opaque
                } else {
                    rememberReaderPanelSurfaceMode(state.eInkModeEnabled)
                }
                ReaderPanelHost(
                    colors = if (state.eInkModeEnabled) chapterPanelColors.forEInk() else chapterPanelColors,
                    surfaceMode = chapterPanelSurfaceMode,
                    onDismissRequest = callbacks.onBackPressed,
                    onBackOverride = {
                        handleChapterPanelBackOverride(
                            chapterPanelTabId = chapterPanelTabId,
                            chapterSelectionState = chapterSelectionState,
                            searchVisible = state.chapterPanel.searchVisible,
                            onSearchToggle = callbacks.chapterPanel.onSearchToggle,
                        )
                    },
                    header = {
                        val selectionState = chapterSelectionState
                        if (chapterPanelTabId == DETAILS_TAB_CHAPTERS && selectionState != null) {
                            ChapterSelectionBar(
                                state = selectionState,
                                modifier = Modifier.height(52.dp),
                            )
                        } else {
                            ReaderChapterPanelHeader(
                                title = state.title,
                                subtitle = readerChapterPanelSubtitle(
                                    listOf(state.subtitle, state.infoBar.text, state.infoBar.progressText),
                                ),
                                modifier = Modifier.testTag("reader-chapter-panel-header"),
                                actions = {
                                    if (chapterPanelTabId == DETAILS_TAB_CHAPTERS) {
                                        ReaderChapterPanelActions(state.chapterPanel, callbacks.chapterPanel)
                                    }
                                },
                            )
                            ReaderPanelTabBar(
                                labels = ReaderChapterPanelTabs.map { stringResource(it.second) },
                                selectedIndex = ReaderChapterPanelTabs
                                    .indexOfFirst { it.first == chapterPanelTabId }
                                    .coerceAtLeast(0),
                                onSelected = { index ->
                                    callbacks.chapterPanel.onTabSelected(ReaderChapterPanelTabs[index].first)
                                    if (isTvPresentation) {
                                        // The tab pages are a second composition inside the sheet, so
                                        // switching one rebuilds the body and can release the ring a
                                        // frame later; nothing is focused then and every direction
                                        // press is lost until BACK. Put the ring back on the tab bar.
                                        chapterTabsRestoreScope.launch {
                                            repeat(6) {
                                                withFrameNanos { }
                                                if (hostView.findFocus() != null) return@launch
                                                requestTvFocus(chapterTabsFocusRequester)
                                                delay(70)
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("reader-chapter-panel-tabs"),
                                // Tabs sit on their own row below the header actions.
                                guardLastTabRight = true,
                                selectedFocusRequester = chapterTabsFocusRequester,
                            )
                        }
                    },
                ) { dragModifier ->
                    chaptersPanelContent(
                        chapterPanelTabId,
                        state.chapterPanel,
                        { chapterSelectionState = it },
                        dragModifier,
                    )
                }
            }

            if (state.options.visible) {
                // In the reader window (not a dialog) so the panel's glass can show the page.
                ComposeReaderOptionsPanel(
                    state = state.options,
                    callbacks = callbacks.options,
                    onCropSave = callbacks.actions.onCropSave,
                    title = state.title,
                    subtitle = state.subtitle,
                    infoBarText = state.infoBar.text,
                    infoBarProgressText = state.infoBar.progressText,
                    isBookmarked = state.actions.bookmarkAdded,
                    translationAvailable = state.actions.translateRequestedVisible,
                    translationActive = state.actions.translateActive,
                    eInkMode = state.eInkModeEnabled,
                    isDoublePage = isDoublePage,
                    chapterPanelTabId = chapterPanelTabId,
                    chapterPanelState = state.chapterPanel,
                    chapterPanelCallbacks = callbacks.chapterPanel,
                    chaptersPanelContent = chaptersPanelContent,
                    translationTaskPanelContent = translationTaskPanelContent,
                    onDestinationChanged = callbacks.onOptionsDestinationChanged,
                    onSettingsTabChanged = callbacks.onOptionsSettingsTabChanged,
                    isAutomaticReaderMode = isAutomaticReaderMode,
                    onAutoReaderMode = callbacks.onAutoReaderMode,
                )
        }

        if (!isPureReader && state.toolsVisible) {
            TvModalBottomSheet(
                onDismissRequest = {
                    callbacks.onPrimaryDestination(ReaderControlDestination.TOOLS)
                },
            ) {
                ComposeReaderToolsSheet(
                    visible = true,
                    translateActive = state.actions.translateActive,
                    callbacks = callbacks.options,
                    onDismiss = {
                        callbacks.onPrimaryDestination(ReaderControlDestination.TOOLS)
                    },
                    embedded = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!isPureReader && state.autoScroll.visible) {
            TvModalBottomSheet(onDismissRequest = callbacks.autoScroll.onClose) {
                ReaderAutoScrollPanel(state.autoScroll, callbacks.autoScroll)
            }
        }

        if (state.zoomVisible) {
            ReaderZoomControls(
                onZoomIn = callbacks.onZoomIn,
                onZoomOut = callbacks.onZoomOut,
                zoomInDescription = stringResource(R.string.zoom_in),
                zoomOutDescription = stringResource(R.string.zoom_out),
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        if (state.loadingVisible) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.align(Alignment.Center),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(20.dp),
                ) {
                    KototoroLoadingIndicator()
                    Text(
                        text = stringResource(R.string.loading_),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }

        ReaderMessageHost(
            message = state.message,
            animationsEnabled = !state.eInkModeEnabled,
            onExpired = callbacks.onMessageExpired,
            onAction = callbacks.onMessageAction,
            onSecondaryAction = callbacks.onMessageSecondaryAction,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (state.controlsVisible) 104.dp else 20.dp),
        )

        if (!isPureReader && state.autoScroll.active && state.autoScroll.fabVisible && !state.controlsVisible && !state.autoScroll.visible) {
            ReaderAutoScrollFab(
                onClick = callbacks.autoScroll.onOpen,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 16.dp),
            )
        }

        EInkRefreshOverlay(state.eInkRefresh, callbacks.onEInkRefreshConsumed)
        }
    }
}

@Composable
internal fun EInkRefreshOverlay(
    command: ReaderEInkRefresh?,
    onConsumed: (Long) -> Unit = {},
) {
    var activeCommand by remember { mutableStateOf<ReaderEInkRefresh?>(null) }
    LaunchedEffect(command?.id) {
        activeCommand = command
        if (command != null) {
            delay(command.durationMillis.toLong())
            if (activeCommand?.id == command.id) {
                activeCommand = null
                onConsumed(command.id)
            }
        }
    }
    activeCommand?.let { active ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(active.colorArgb)),
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ReaderProgressControl(
    state: ReaderActionsUiState,
    callbacks: ReaderActionsCallbacks,
    isIosStyle: Boolean,
    vertical: Boolean = false,
    wheelOnLeft: Boolean = false,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    ReaderProgressBar(
        modifier = modifier,
        pageRuler = true,
        wheelOnLeft = wheelOnLeft,
        rightToLeft = state.sliderReversed,
        animationsEnabled = animationsEnabled,
        value = state.sliderValue,
        max = state.sliderMax.toFloat(),
        onValueChangeStarted = callbacks.onSliderValueChangeStarted,
        onValueChange = callbacks.onSliderValueChanged,
        onValueChangeFinished = callbacks.onSliderValueChangeFinished,
        onPreviousChapter = callbacks.onPreviousChapter,
        onNextChapter = callbacks.onNextChapter,
        previousDescription = stringResource(R.string.prev_chapter),
        nextDescription = stringResource(R.string.next_chapter),
        previousEnabled = state.previousEnabled,
        nextEnabled = state.nextEnabled,
        isIosStyle = isIosStyle,
        vertical = vertical,
        onLiveSeek = if (state.liveSeek) callbacks.onLiveSeek else null,
        preview = if (state.sliderPreviewEnabled) callbacks.sliderPreview else null,
    )
}

@Composable
internal fun ReaderComposeInfoBar(
    state: ReaderInfoBarState,
    systemStatus: ReaderSystemStatus = rememberReaderSystemStatus(),
) {
    val contentColor = if (state.darkContent) Color.Black.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.78f)
    val scrimColor = if (state.darkContent) Color.White.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.78f)
    val textStyle = TextStyle(
        color = contentColor,
        fontSize = 12.sp,
        fontFeatureSettings = "tnum",
    )
    Surface(
        color = if (state.drawBackground) scrimColor else Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ReaderCutoutAwareInfoBarLayout(
            layout = state.layout,
            avoidDisplayCutout = state.avoidDisplayCutout,
            readingStatus = {
                ReaderInfoBarText(
                    text = state.text,
                    style = textStyle,
                    outlineColor = scrimColor,
                    drawOutline = !state.drawBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            progressStatus = if (state.progressText.isNotEmpty()) {
                {
                    ReaderInfoBarText(
                        text = state.progressText,
                        style = textStyle,
                        outlineColor = scrimColor,
                        drawOutline = !state.drawBackground,
                        maxLines = 1,
                    )
                }
            } else {
                null
            },
            systemStatus = if (state.showSystemStatus) {
                {
                    ReaderSystemStatusContent(
                        status = systemStatus,
                        contentColor = contentColor,
                        outlineColor = scrimColor,
                        drawOutline = !state.drawBackground,
                        textStyle = textStyle,
                    )
                }
            } else {
                null
            },
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 80)
@Composable
private fun ReaderComposeInfoBarPreview() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White),
    ) {
        Box(modifier = Modifier.padding(top = 32.dp)) {
            ReaderComposeInfoBar(
                state = ReaderInfoBarState(
                    visible = true,
                    text = "第 17/38 章 第 18/120 页",
                    progressText = "14%",
                    showSystemStatus = true,
                    darkContent = false,
                    layout = ReaderInfoBarLayout.CENTERED,
                    avoidDisplayCutout = true,
                ),
                systemStatus = ReaderSystemStatus(
                    time = "14:30",
                    battery = "72%",
                ),
            )
        }
    }
}

@Composable
private fun ReaderInfoBarText(
    text: String,
    style: TextStyle,
    outlineColor: Color,
    drawOutline: Boolean,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val outlineWidth = with(LocalDensity.current) { 0.75.dp.toPx() }
    Box(modifier = modifier) {
        if (drawOutline) {
            Text(
                text = text,
                style = style.copy(
                    color = outlineColor,
                    drawStyle = Stroke(width = outlineWidth),
                ),
                maxLines = maxLines,
                overflow = overflow,
            )
        }
        Text(
            text = text,
            style = style,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}

@Composable
private fun ReaderCutoutAwareInfoBarLayout(
    layout: ReaderInfoBarLayout,
    avoidDisplayCutout: Boolean,
    readingStatus: @Composable () -> Unit,
    progressStatus: (@Composable () -> Unit)?,
    systemStatus: (@Composable () -> Unit)?,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val view = LocalView.current
    val baseHorizontalPadding = with(density) { ReaderInfoBarHorizontalPadding.roundToPx() }
    val verticalPadding = with(density) { ReaderInfoBarVerticalPadding.roundToPx() }
    val obstructionSpacing = with(density) { ReaderInfoBarObstructionSpacing.roundToPx() }
    // Reading the Compose inset values keeps this branch in sync when immersive mode or rotation changes.
    val displayCutoutInsets = WindowInsets.displayCutout
    val hasDisplayCutoutInsets = displayCutoutInsets.getLeft(density, layoutDirection) > 0 ||
        displayCutoutInsets.getTop(density) > 0 ||
        displayCutoutInsets.getRight(density, layoutDirection) > 0 ||
        displayCutoutInsets.getBottom(density) > 0
    ReaderInfoBarRow(
        alignment = when (layout) {
            ReaderInfoBarLayout.CENTERED -> ReaderInfoBarAlignment.CENTERED
            ReaderInfoBarLayout.SPLIT -> ReaderInfoBarAlignment.SPLIT
            ReaderInfoBarLayout.SPLIT_LEADING_PROGRESS -> ReaderInfoBarAlignment.SPLIT_LEADING_PROGRESS
        },
        readingStatus = readingStatus,
        progressStatus = progressStatus,
        systemStatus = systemStatus,
        itemSpacing = ReaderInfoBarItemSpacing,
        obstructionSpacing = ReaderInfoBarObstructionSpacing,
        insets = { bounds ->
            val contentTopInWindow = bounds?.top?.plus(verticalPadding)
            val (leftCornerPadding, rightCornerPadding) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && bounds != null) {
                val rootInsets = view.rootWindowInsets
                val left = rootInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.let { corner ->
                    resolveReaderInfoBarRoundedCornerPadding(
                        edgeDistanceToCenter = corner.center.x - bounds.left,
                        cornerCenterY = corner.center.y,
                        radius = corner.radius,
                        contentTopY = contentTopInWindow ?: bounds.top,
                        spacing = obstructionSpacing,
                    )
                } ?: 0
                val right = rootInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.let { corner ->
                    resolveReaderInfoBarRoundedCornerPadding(
                        edgeDistanceToCenter = bounds.right - corner.center.x,
                        cornerCenterY = corner.center.y,
                        radius = corner.radius,
                        contentTopY = contentTopInWindow ?: bounds.top,
                        spacing = obstructionSpacing,
                    )
                } ?: 0
                left to right
            } else {
                0 to 0
            }
            ReaderInfoBarInsets(
                left = maxOf(baseHorizontalPadding, leftCornerPadding),
                right = maxOf(baseHorizontalPadding, rightCornerPadding),
                vertical = verticalPadding,
            )
        },
        cutout = { bounds ->
            val displayCutouts = if (
                avoidDisplayCutout && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && hasDisplayCutoutInsets
            ) {
                view.rootWindowInsets?.displayCutout?.boundingRects.orEmpty()
            } else {
                emptyList()
            }
            resolveDisplayCutout(bounds, displayCutouts)
        },
    )
}

/** The biggest display cutout the bar actually runs into, in bar-local x coordinates. */
private fun resolveDisplayCutout(
    bounds: ReaderInfoBarBounds?,
    displayCutouts: List<android.graphics.Rect>,
): ReaderInfoBarCutout? = bounds?.let { barBounds ->
    displayCutouts
        .asSequence()
        .filter { cutout ->
            cutout.right > barBounds.left && cutout.left < barBounds.right &&
                cutout.bottom > barBounds.top && cutout.top < barBounds.bottom
        }
        .maxByOrNull { cutout ->
            minOf(cutout.right, barBounds.right) - maxOf(cutout.left, barBounds.left)
        }
        ?.let { cutout ->
            ReaderInfoBarCutout(
                left = (cutout.left - barBounds.left).coerceAtLeast(0),
                right = (cutout.right - barBounds.left).coerceAtMost(barBounds.width),
            )
        }
}

@Composable
private fun ReaderSystemStatusContent(
    status: ReaderSystemStatus,
    contentColor: Color,
    outlineColor: Color,
    drawOutline: Boolean,
    textStyle: TextStyle,
) {
    val icon = painterResource(
        if (status.isCharging) {
            R.drawable.ic_battery_charging_outline
        } else {
            R.drawable.ic_battery_outline
        },
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 10.dp),
    ) {
        ReaderOutlinedBatteryIcon(
            painter = icon,
            contentColor = contentColor,
            outlineColor = outlineColor,
            drawOutline = drawOutline,
        )
        ReaderInfoBarText(
            text = status.battery,
            style = textStyle,
            outlineColor = outlineColor,
            drawOutline = drawOutline,
            modifier = Modifier.width(38.dp),
        )
        ReaderInfoBarText(
            text = status.time,
            style = textStyle,
            outlineColor = outlineColor,
            drawOutline = drawOutline,
            maxLines = 1,
        )
    }
}

@Composable
private fun ReaderOutlinedBatteryIcon(
    painter: androidx.compose.ui.graphics.painter.Painter,
    contentColor: Color,
    outlineColor: Color,
    drawOutline: Boolean,
) {
    val iconSize = 16.dp
    val outlineWidth = 0.75.dp
    Canvas(modifier = Modifier.size(18.dp)) {
        val iconSizePx = iconSize.toPx()
        val outlineWidthPx = outlineWidth.toPx()
        val iconOffset = Offset(
            x = (size.width - iconSizePx) / 2f,
            y = (size.height - iconSizePx) / 2f,
        )
        fun drawLayer(scale: Float, tint: Color) {
            withTransform({
                translate(iconOffset.x, iconOffset.y)
                scale(
                    scaleX = scale,
                    scaleY = scale,
                    pivot = Offset(iconSizePx / 2f, iconSizePx / 2f),
                )
            }) {
                with(painter) {
                    draw(
                        size = Size(iconSizePx, iconSizePx),
                        colorFilter = ColorFilter.tint(tint),
                    )
                }
            }
        }
        if (drawOutline) {
            val outerScale = (iconSizePx + outlineWidthPx * 2f) / iconSizePx
            drawLayer(outerScale, outlineColor)
            drawLayer(1f / outerScale, outlineColor)
        }
        drawLayer(1f, contentColor)
    }
}

@Immutable
internal data class ReaderSystemStatus(
    val time: String = "",
    val battery: String = "",
    val isCharging: Boolean = false,
)

@Composable
internal fun rememberReaderSystemStatus(): ReaderSystemStatus {
    val context = LocalContext.current
    var status by remember { mutableStateOf(ReaderSystemStatus()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val batteryStatus = intent.getIntExtra(
                    BatteryManager.EXTRA_STATUS,
                    BatteryManager.BATTERY_STATUS_UNKNOWN,
                )
                val battery = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else status.battery
                val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
                status = ReaderSystemStatus(
                    time = time,
                    battery = battery,
                    isCharging = isReaderBatteryCharging(batteryStatus),
                )
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return status
}

@Composable
internal fun BoxScope.ReaderPageInfoBar(
    state: ReaderInfoBarState,
    controlsVisible: Boolean,
    systemStatus: ReaderSystemStatus,
    animationsEnabled: Boolean = true,
) {
    AnimatedVisibility(
        visible = shouldShowReaderInfoBar(
            infoBarEnabled = state.visible,
            controlsVisible = controlsVisible,
            isTvPresentation = LocalUiPresentationConfig.current.isTv,
        ),
        enter = fadeIn(animationSpec = KototoroMotion.InfoBarEnter)
            .whenReaderAnimationsEnabled(animationsEnabled),
        exit = fadeOut(animationSpec = KototoroMotion.fadeFast())
            .whenReaderAnimationsEnabled(animationsEnabled),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        ReaderComposeInfoBar(state, systemStatus)
    }
}

internal fun readerMessagePadding(message: ReaderMessage?, isTv: Boolean): PaddingValues {
    val horizontal = if (isTv) 20.dp else 10.dp
    val hasAction = message?.actionLabel != null || message?.secondaryActionLabel != null
    return PaddingValues(start = horizontal, end = if (hasAction && !isTv) 0.dp else horizontal)
}

@Composable
internal fun ReaderMessageHost(
    message: ReaderMessage?,
    animationsEnabled: Boolean,
    onExpired: (Long) -> Unit,
    onAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var displayedMessage by remember { mutableStateOf(message) }
    LaunchedEffect(message) {
        if (message != null) displayedMessage = message
    }
    LaunchedEffect(message?.id) {
        val current = message ?: return@LaunchedEffect
        delay(current.durationMillis ?: return@LaunchedEffect)
        onExpired(current.id)
    }
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn().whenReaderAnimationsEnabled(animationsEnabled),
        exit = fadeOut().whenReaderAnimationsEnabled(animationsEnabled),
        modifier = modifier,
    ) {
        val current = displayedMessage
        if (current != null && (current.savedFileName != null || current.isRequest)) {
            ReaderMessageCard(current, onAction, onSecondaryAction)
            return@AnimatedVisibility
        }

        // The reader's only feedback channel for actions like "rotation unlocked" or "saved":
        // bodySmall on a 78% black plate is fine in the hand but unreadable from a couch, so the
        // television gets the chrome's own surface ramp and body-sized text instead.
        val isTvPresentation = LocalUiPresentationConfig.current.isTv
        Surface(
            shape = if (isTvPresentation) RoundedCornerShape(12.dp) else MaterialTheme.shapes.small,
            color = if (isTvPresentation) {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
            } else {
                Color.Black.copy(alpha = 0.78f)
            },
            contentColor = if (isTvPresentation) MaterialTheme.colorScheme.onSurface else Color.White,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(readerMessagePadding(current, isTvPresentation)),
            ) {
                Text(
                    text = displayedMessage?.text.orEmpty(),
                    style = if (isTvPresentation) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    modifier = Modifier.padding(vertical = if (isTvPresentation) 14.dp else 10.dp),
                )
                displayedMessage?.actionLabel?.let { label ->
                    TvTextButton(onClick = onAction) { Text(label) }
                }
                displayedMessage?.secondaryActionLabel?.let { label ->
                    TvTextButton(onClick = onSecondaryAction) { Text(label) }
                }
            }
        }
    }
}

@Composable
private fun ReaderMessageCard(
    message: ReaderMessage,
    onAction: () -> Unit,
    onSecondaryAction: () -> Unit,
) {
    val isTv = LocalUiPresentationConfig.current.isTv
    Surface(
        modifier = Modifier.padding(horizontal = 12.dp).widthIn(max = if (isTv) 480.dp else 380.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (message.isRequest) ReaderPanelIcons.User else Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = message.text,
                    style = if (isTv) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                )
            }
            message.savedFileName?.let { fileName ->
                // One line keeps the message compact. Keep the filename end visible (collision suffix and
                // extension), while Text's accessibility semantics carry the complete provider name.
                Text(
                    text = fileName,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    style = if (isTv) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            if (message.actionLabel != null || message.secondaryActionLabel != null) {
                // The filename has its own width. Wrap whole buttons, rather than squeezing the last
                // label if the screen is narrow or the user increases system font size.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    message.actionLabel?.let { label ->
                        TvTextButton(onClick = onAction) { Text(label) }
                    }
                    message.secondaryActionLabel?.let { label ->
                        TvTextButton(onClick = onSecondaryAction) { Text(label) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderComposeTopBar(
    state: ComposeReaderChromeState,
    onNavigateBack: () -> Unit,
    onChapters: () -> Unit,
    onOptions: () -> Unit,
    showSecondaryControls: Boolean,
    modifier: Modifier = Modifier,
    defaultFocusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    // Shared with the Windows reader (core-ui `ReaderChromeTopBar`).
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { onFocusChanged(it.hasFocus) },
    ) {
        ReaderChromeTopBar(
            title = state.title,
            subtitle = state.subtitle,
            chapterTitleAtBottom = state.options.chapterTitleAtBottom,
            backDescription = stringResource(androidx.appcompat.R.string.abc_action_bar_up_description),
            optionsDescription = stringResource(R.string.options),
            onNavigateBack = onNavigateBack,
            onChapters = onChapters,
            onOptions = onOptions,
            showSecondaryControls = showSecondaryControls,
            titleFocusRequester = defaultFocusRequester.takeIf {
                isTvPresentation && !state.options.chapterTitleAtBottom
            },
            optionsFocusRequester = defaultFocusRequester.takeIf {
                isTvPresentation && state.options.chapterTitleAtBottom
            },
        )
    }
}

internal fun shouldShowReaderInfoBar(    infoBarEnabled: Boolean,
    controlsVisible: Boolean,
    isTvPresentation: Boolean = false,
): Boolean = infoBarEnabled && !controlsVisible && !isTvPresentation

internal fun isReaderBatteryCharging(status: Int): Boolean =
    status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

internal fun resolveReaderFloatingControls(
    configured: Set<ReaderControl>,
    translationAvailable: Boolean,
    translationContextualVisible: Boolean,
): List<ReaderControl> {
    val configuredControls = ReaderControl.FLOATING
        .filter { control -> control in configured && (control != ReaderControl.TRANSLATE || translationAvailable) }
    if (!translationAvailable || !translationContextualVisible || ReaderControl.TRANSLATE in configuredControls) {
        return configuredControls.take(ReaderControl.MAX_FLOATING_CONTROLS)
    }
    return configuredControls
        .take(ReaderControl.MAX_FLOATING_CONTROLS - 1)
        .plus(ReaderControl.TRANSLATE)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReaderControlFloatingButton(
    control: ReaderControl,
    state: ReaderActionsUiState,
    callbacks: ReaderActionsCallbacks,
    showLabel: Boolean,
) {
    val icon = when (control) {
        ReaderControl.SCREEN_ROTATION -> if (state.autoRotationEnabled) {
            R.drawable.ic_screen_rotation_lock
        } else {
            R.drawable.ic_screen_rotation
        }
        ReaderControl.SAVE_PAGE -> R.drawable.ic_save
        ReaderControl.CROP_SAVE -> R.drawable.ic_crop
        ReaderControl.TIMER -> if (state.timerActive) R.drawable.ic_timer_run else R.drawable.ic_timer
        ReaderControl.BOOKMARK -> if (state.bookmarkAdded) R.drawable.ic_bookmark_added else R.drawable.ic_bookmark
        ReaderControl.TRANSLATE -> R.drawable.ic_translate
        ReaderControl.DOWNLOAD -> R.drawable.ic_download
        else -> return
    }
    val contentDescription = when (control) {
        ReaderControl.SCREEN_ROTATION -> stringResource(
            if (state.autoRotationEnabled) R.string.lock_screen_rotation else R.string.rotate_screen,
        )
        ReaderControl.SAVE_PAGE -> stringResource(R.string.save_page)
        ReaderControl.CROP_SAVE -> stringResource(R.string.crop_and_save_page)
        ReaderControl.TIMER -> stringResource(R.string.automatic_scroll)
        ReaderControl.BOOKMARK -> stringResource(
            if (state.bookmarkAdded) R.string.bookmark_remove else R.string.bookmark_add,
        )
        ReaderControl.TRANSLATE -> state.translateContentDescription.ifEmpty {
            stringResource(R.string.novel_translate)
        }
        ReaderControl.DOWNLOAD -> stringResource(R.string.download)
        else -> return
    }
    val visibleLabel = if (control == ReaderControl.TRANSLATE) {
        stringResource(R.string.novel_translate)
    } else {
        contentDescription
    }
    val onClick: () -> Unit = when (control) {
        ReaderControl.SCREEN_ROTATION -> callbacks.onScreenRotation
        ReaderControl.SAVE_PAGE -> callbacks.onSavePage
        ReaderControl.CROP_SAVE -> callbacks.onCropSave
        ReaderControl.TIMER -> { { callbacks.onTimer(false) } }
        ReaderControl.BOOKMARK -> callbacks.onBookmark
        ReaderControl.TRANSLATE -> callbacks.onTranslate
        ReaderControl.DOWNLOAD -> callbacks.onDownload
        else -> return
    }
    val onLongClick: (() -> Unit)? = when (control) {
        ReaderControl.TIMER -> { { callbacks.onTimer(true) } }
        ReaderControl.SAVE_PAGE -> callbacks.onSavePageLongClick
        ReaderControl.BOOKMARK -> callbacks.onBookmarkLongClick
        ReaderControl.TRANSLATE -> callbacks.onTranslateLongClick
        else -> null
    }
    val active = when (control) {
        ReaderControl.TIMER -> state.timerActive
        ReaderControl.BOOKMARK -> state.bookmarkAdded
        ReaderControl.TRANSLATE -> state.translateActive
        else -> false
    }
    ReaderFloatingControlButton(
        icon = painterResource(icon),
        contentDescription = contentDescription,
        label = visibleLabel,
        active = active,
        showLabel = showLabel,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}
