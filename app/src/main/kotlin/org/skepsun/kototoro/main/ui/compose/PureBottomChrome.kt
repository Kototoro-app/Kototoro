package org.skepsun.kototoro.main.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dokar.sonner.Toaster
import com.dokar.sonner.ToasterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.pureMainNavItems
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.ui.widgets.BadgeInfo
import org.skepsun.kototoro.core.ui.widgets.BottomNavState
import org.skepsun.kototoro.core.ui.widgets.premiumIconResId
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP = 44f
internal const val PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP = 20f
internal const val PURE_BOTTOM_CHROME_MINIMIZE_FLING_VELOCITY_DP_PER_SEC = 850f
internal const val PURE_BOTTOM_CHROME_MINIMIZE_FLING_MIN_DISTANCE_DP = 20f
internal const val PURE_BOTTOM_CHROME_EXPAND_FLING_VELOCITY_DP_PER_SEC = 950f
internal const val PURE_BOTTOM_CHROME_EXPAND_FLING_MIN_DISTANCE_DP = 16f

private val PureExpandedNavHeight = 64.dp
private val PureMinimizedRowHeight = 56.dp
private val PureSearchFabSize = 56.dp
private val PureExpandedNavSearchGap = 12.dp
private val PureInlineItemGap = 10.dp
private val PureExpandedContinueBarHeight = 68.dp
private val PureExpandedContinueRowGap = 10.dp

/**
 * Scroll-driven collapse state for Kototoro Pure's iOS 26 minimized tab bar + inline Continue
 * Reading morph.
 *
 * Sign convention matches Compose NestedScroll `Offset.y` / `Velocity.y`:
 * - `< 0f`: scrolling DOWN the list -> accumulates toward minimizing (`isMinimized = true`)
 * - `> 0f`: scrolling UP toward the top -> accumulates toward expanding (`isMinimized = false`)
 */
internal data class PureBottomChromeCollapseState(
    val isMinimized: Boolean = false,
    val accumulatedDownPx: Float = 0f,
    val accumulatedUpPx: Float = 0f,
)

/**
 * Pure, deterministic state machine for Kototoro Pure's iOS 26 bottom chrome minimization.
 *
 * - Downward scroll >= `44.dp` (or fast downward fling >= `850.dp/s` with >= `20.dp` travel)
 *   minimizes the 4-tab bar into a left `56.dp` active-tab circle and morphs Continue Reading
 *   into a compact inline pill between the active-tab circle and the anchored right Search FAB.
 * - Tapping the collapsed active-tab circle immediately expands back (`isMinimized = false`)
 *   without triggering scroll-to-top reselection.
 * - Upward scroll >= `20.dp` anywhere on the page, fast upward fling (`>= 950.dp/s` with
 *   `>= 16.dp` travel), or reaching the top edge (`reachedTop = true`) immediately restores expanded.
 * - Direction reversals clear the opposite accumulator so micro finger jitter never flickers.
 */
internal object PureBottomChromeCollapsePolicy {

    fun initial(): PureBottomChromeCollapseState = PureBottomChromeCollapseState(
        isMinimized = false,
        accumulatedDownPx = 0f,
        accumulatedUpPx = 0f,
    )

    fun expand(): PureBottomChromeCollapseState = initial()

    fun onTapCollapsedActiveTab(state: PureBottomChromeCollapseState): PureBottomChromeCollapseState =
        expand()

    fun shouldTriggerTabReselection(isMinimized: Boolean): Boolean = !isMinimized

    fun onScroll(
        state: PureBottomChromeCollapseState,
        deltaY: Float,
        minimizeThresholdPx: Float,
        expandThresholdPx: Float,
        reachedTop: Boolean = false,
    ): PureBottomChromeCollapseState {
        if (reachedTop) {
            return expand()
        }
        if (!deltaY.isFinite() || deltaY == 0f) {
            return state
        }
        val safeMinimize = minimizeThresholdPx.coerceAtLeast(1f)
        val safeExpand = expandThresholdPx.coerceAtLeast(1f)
        return if (deltaY < 0f) {
            if (state.isMinimized) {
                state.copy(accumulatedDownPx = 0f, accumulatedUpPx = 0f)
            } else {
                val nextDown = state.accumulatedDownPx + (-deltaY)
                if (nextDown >= safeMinimize) {
                    PureBottomChromeCollapseState(
                        isMinimized = true,
                        accumulatedDownPx = 0f,
                        accumulatedUpPx = 0f,
                    )
                } else {
                    state.copy(accumulatedDownPx = nextDown, accumulatedUpPx = 0f)
                }
            }
        } else {
            if (!state.isMinimized) {
                state.copy(accumulatedDownPx = 0f, accumulatedUpPx = 0f)
            } else {
                val nextUp = state.accumulatedUpPx + deltaY
                if (nextUp >= safeExpand) {
                    expand()
                } else {
                    state.copy(accumulatedDownPx = 0f, accumulatedUpPx = nextUp)
                }
            }
        }
    }

    fun onFling(
        state: PureBottomChromeCollapseState,
        velocityY: Float,
        minimizeFlingVelocityPxPerSec: Float,
        expandFlingVelocityPxPerSec: Float,
        minimizeFlingMinDistancePx: Float,
        expandFlingMinDistancePx: Float,
    ): PureBottomChromeCollapseState {
        if (!velocityY.isFinite()) {
            return state.copy(accumulatedDownPx = 0f, accumulatedUpPx = 0f)
        }
        val nextMinimized = when {
            !state.isMinimized &&
                state.accumulatedDownPx >= minimizeFlingMinDistancePx &&
                velocityY <= -abs(minimizeFlingVelocityPxPerSec) -> true

            state.isMinimized &&
                state.accumulatedUpPx >= expandFlingMinDistancePx &&
                velocityY >= abs(expandFlingVelocityPxPerSec) -> false

            else -> state.isMinimized
        }
        return PureBottomChromeCollapseState(
            isMinimized = nextMinimized,
            accumulatedDownPx = 0f,
            accumulatedUpPx = 0f,
        )
    }
}

/**
 * Single-`Layout` pixel geometry for Kototoro Pure's morphing bottom dock.
 * All X coordinates are start-relative so Compose `placeRelative` mirrors automatically in RTL.
 */
internal data class PureBottomChromeDockGeometry(
    val dockWidth: Float,
    val totalHeight: Float,
    val navX: Float,
    val navY: Float,
    val navWidth: Float,
    val navHeight: Float,
    val expandedNavWidth: Float,
    val continueX: Float,
    val continueY: Float,
    val continueWidth: Float,
    val continueHeight: Float,
    val inlineContinueWidth: Float,
    val searchX: Float,
    val searchY: Float,
    val searchSize: Float,
)

/**
 * Resolves synchronized dock geometry across `progress in [0f, 1f]` (allowing mild bounded spring
 * overshoot). Keeps [searchX] and [searchY] rock-steady on the bottom centerline so the detached
 * Search FAB never jumps during scroll minimization.
 */
internal fun resolvePureBottomChromeDockGeometry(
    progress: Float,
    dockWidth: Float,
    hasContinueBar: Boolean,
    expandedNavHeight: Float,
    minimizedRowHeight: Float,
    searchFabSize: Float,
    expandedNavSearchGap: Float,
    inlineItemGap: Float,
    expandedContinueHeight: Float,
    expandedContinueRowGap: Float,
): PureBottomChromeDockGeometry {
    val safeDockWidth = dockWidth.coerceAtLeast(searchFabSize)
    val safeExpandedNavH = expandedNavHeight.coerceAtLeast(minimizedRowHeight)
    val safeMinimizedH = minimizedRowHeight.coerceAtLeast(1f)
    val safeSearchSize = searchFabSize.coerceAtLeast(1f)
    val safeExpandedContinueH = expandedContinueHeight.coerceAtLeast(safeMinimizedH)
    val safeContinueRowGap = expandedContinueRowGap.coerceAtLeast(0f)

    val rawP = if (progress.isFinite()) progress.coerceIn(-0.08f, 1.08f) else 0f
    val p = rawP.coerceIn(0f, 1f)
    val overshoot = rawP - p

    val topBlockHeight = if (hasContinueBar) safeExpandedContinueH + safeContinueRowGap else 0f
    val totalHeight = topBlockHeight + safeExpandedNavH
    val bottomRowCenterY = totalHeight - safeExpandedNavH / 2f

    val expandedNavWidth = (safeDockWidth - expandedNavSearchGap - safeSearchSize).coerceAtLeast(safeMinimizedH)
    val baseNavWidth = lerpPureFloat(expandedNavWidth, safeMinimizedH, p)
    val navWidthOvershoot = when {
        overshoot < 0f -> (-overshoot * safeMinimizedH * 0.35f).coerceAtMost(expandedNavSearchGap * 0.4f)
        overshoot > 0f -> -(overshoot * safeMinimizedH * 0.14f)
        else -> 0f
    }
    val navWidth = (baseNavWidth + navWidthOvershoot).coerceIn(safeMinimizedH * 0.92f, safeDockWidth - safeSearchSize)
    val navHeight = lerpPureFloat(safeExpandedNavH, safeMinimizedH, p)
    val navX = 0f
    val navY = bottomRowCenterY - navHeight / 2f

    val searchX = (safeDockWidth - safeSearchSize).coerceAtLeast(0f)
    val searchY = bottomRowCenterY - safeSearchSize / 2f

    val inlineContinueLeft = safeMinimizedH + inlineItemGap
    val inlineContinueWidth = (safeDockWidth - inlineContinueLeft - safeSearchSize - inlineItemGap)
        .coerceAtLeast(safeMinimizedH)
    val continueX = lerpPureFloat(0f, inlineContinueLeft, p)
    val continueWidth = lerpPureFloat(safeDockWidth, inlineContinueWidth, p)
    val continueHeight = lerpPureFloat(safeExpandedContinueH, safeMinimizedH, p)
    val continueExpandedY = 0f
    val continueMinimizedY = bottomRowCenterY - safeMinimizedH / 2f
    val continueY = lerpPureFloat(continueExpandedY, continueMinimizedY, p)

    return PureBottomChromeDockGeometry(
        dockWidth = safeDockWidth,
        totalHeight = totalHeight,
        navX = navX,
        navY = navY,
        navWidth = navWidth,
        navHeight = navHeight,
        expandedNavWidth = expandedNavWidth,
        continueX = continueX,
        continueY = continueY,
        continueWidth = continueWidth,
        continueHeight = continueHeight,
        inlineContinueWidth = inlineContinueWidth,
        searchX = searchX,
        searchY = searchY,
        searchSize = safeSearchSize,
    )
}

internal fun resolvePureExpandedTabsAlpha(progress: Float): Float =
    (1f - progress.coerceIn(0f, 1f) / 0.35f).coerceIn(0f, 1f)

internal fun resolvePureMinimizedTabAlpha(progress: Float): Float =
    ((progress.coerceIn(0f, 1f) - 0.18f) / 0.37f).coerceIn(0f, 1f)

internal fun resolvePureExpandedContinueAlpha(progress: Float): Float =
    (1f - progress.coerceIn(0f, 1f) / 0.30f).coerceIn(0f, 1f)

internal fun resolvePureInlineContinueAlpha(progress: Float): Float =
    ((progress.coerceIn(0f, 1f) - 0.35f) / 0.43f).coerceIn(0f, 1f)

private fun lerpPureFloat(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction.coerceIn(0f, 1f)

/**
 * Single-`Animatable(0f)` controller for Kototoro Pure's iOS 26 minimized tab bar + inline
 * Continue Reading morph. Accumulates scroll deltas without recomposing; only animates
 * [progress] when a discrete threshold, fling, tap, or route reset triggers a state transition.
 */
@Stable
internal class PureBottomChromeCollapseController(
    private val scope: CoroutineScope,
    private val minimizeThresholdPx: Float,
    private val expandThresholdPx: Float,
    private val minimizeFlingVelocityPxPerSec: Float,
    private val expandFlingVelocityPxPerSec: Float,
    private val minimizeFlingMinDistancePx: Float,
    private val expandFlingMinDistancePx: Float,
    private val reducedMotionProvider: () -> Boolean,
    private val spatialSpecProvider: () -> FiniteAnimationSpec<Float>,
) {
    private var state = PureBottomChromeCollapsePolicy.initial()
    private val progressAnimatable = Animatable(0f)
    private var animationJob: Job? = null

    /** Continuous morph progress read exclusively in Layout/Draw phases (`0f` = expanded, `1f` = minimized). */
    val progress: Float
        get() = progressAnimatable.value

    /** Logical minimized state (flips only when a threshold, tap, or reset changes mode). */
    var isMinimized: Boolean by mutableStateOf(false)
        private set

    fun onScrollDelta(deltaY: Float, reachedTop: Boolean = false) {
        val next = PureBottomChromeCollapsePolicy.onScroll(
            state = state,
            deltaY = deltaY,
            minimizeThresholdPx = minimizeThresholdPx,
            expandThresholdPx = expandThresholdPx,
            reachedTop = reachedTop,
        )
        applyState(next, immediate = false)
    }

    fun onScrollFling(velocityY: Float) {
        val next = PureBottomChromeCollapsePolicy.onFling(
            state = state,
            velocityY = velocityY,
            minimizeFlingVelocityPxPerSec = minimizeFlingVelocityPxPerSec,
            expandFlingVelocityPxPerSec = expandFlingVelocityPxPerSec,
            minimizeFlingMinDistancePx = minimizeFlingMinDistancePx,
            expandFlingMinDistancePx = expandFlingMinDistancePx,
        )
        applyState(next, immediate = false)
    }

    fun expand(immediate: Boolean = false) {
        applyState(PureBottomChromeCollapsePolicy.expand(), immediate = immediate)
    }

    fun onTapCollapsedActiveTab() {
        applyState(PureBottomChromeCollapsePolicy.onTapCollapsedActiveTab(state), immediate = false)
    }

    private fun applyState(next: PureBottomChromeCollapseState, immediate: Boolean) {
        val changed = next.isMinimized != state.isMinimized
        state = next
        if (isMinimized != next.isMinimized) {
            isMinimized = next.isMinimized
        }
        val target = if (next.isMinimized) 1f else 0f
        if (changed || (immediate && progressAnimatable.value != target)) {
            animationJob?.cancel()
            animationJob = scope.launch {
                if (immediate || reducedMotionProvider()) {
                    progressAnimatable.snapTo(target)
                } else {
                    progressAnimatable.animateTo(
                        targetValue = target,
                        animationSpec = spatialSpecProvider(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun rememberPureBottomChromeCollapseController(
    reducedMotion: Boolean,
    key: Any? = Unit,
): PureBottomChromeCollapseController {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestReducedMotion by rememberUpdatedState(reducedMotion)
    val latestSpatialSpec by rememberUpdatedState(MaterialTheme.motionScheme.defaultSpatialSpec<Float>())
    return remember(key, scope, density) {
        with(density) {
            PureBottomChromeCollapseController(
                scope = scope,
                minimizeThresholdPx = PURE_BOTTOM_CHROME_MINIMIZE_THRESHOLD_DP.dp.toPx(),
                expandThresholdPx = PURE_BOTTOM_CHROME_EXPAND_THRESHOLD_DP.dp.toPx(),
                minimizeFlingVelocityPxPerSec = PURE_BOTTOM_CHROME_MINIMIZE_FLING_VELOCITY_DP_PER_SEC.dp.toPx(),
                expandFlingVelocityPxPerSec = PURE_BOTTOM_CHROME_EXPAND_FLING_VELOCITY_DP_PER_SEC.dp.toPx(),
                minimizeFlingMinDistancePx = PURE_BOTTOM_CHROME_MINIMIZE_FLING_MIN_DISTANCE_DP.dp.toPx(),
                expandFlingMinDistancePx = PURE_BOTTOM_CHROME_EXPAND_FLING_MIN_DISTANCE_DP.dp.toPx(),
                reducedMotionProvider = { latestReducedMotion },
                spatialSpecProvider = { latestSpatialSpec },
            )
        }
    }
}

/**
 * Resolves a concrete, Compose-safe vector drawable for a Pure navigation destination.
 *
 * [NavItem.icon] points to XML `<selector>` / `<animated-selector>` drawables intended for
 * Android View menus, which Compose's `painterResource(...)` rejects at runtime.
 */
@DrawableRes
internal fun pureNavItemIconRes(item: NavItem, selected: Boolean): Int =
    premiumIconResId(item.id, selected)

/**
 * Exposes the Pure shell's [ToasterState] so Pure screens and actions can emit swipe-to-dismiss
 * toasts positioned clear of the floating bottom bar and SplitButton continue bar.
 */
val LocalPureToaster = staticCompositionLocalOf<ToasterState?> { null }

/**
 * Swipe-to-dismiss Compose Sonner host rendered inside Pure's shell overlay, kept clear of the
 * floating bottom pill and continue reading bar. Zero backdrop blur.
 */
@Composable
fun PureToasterHost(
    toasterState: ToasterState,
    bottomClearance: Dp,
    modifier: Modifier = Modifier,
) {
    Toaster(
        state = toasterState,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = bottomClearance),
        alignment = Alignment.BottomCenter,
        darkTheme = MaterialTheme.colorScheme.isDarkTheme(),
    )
}

/**
 * MD3E 1.5 elevated tonal floating 4-tab pill bar (`浏览 / 作品库 / 记录 / 设置`) paired with a
 * detached circular high-contrast Search FAB and an iOS 26 scroll-minimized inline Continue
 * Reading morph. Zero backdrop blur — uses pure HCT tonal elevation and single-`Layout`
 * Layout/Draw-phase spring interpolation for smooth 120Hz rendering.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PureFloatingBottomBar(
    state: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    onSearchClick: () -> Unit,
    onSearchAnchorBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    onNavBarHeightMeasured: ((Int) -> Unit)? = null,
    collapseProgressProvider: () -> Float = { 0f },
    isMinimized: Boolean = false,
    onExpandFromMinimized: () -> Unit = {},
    continueBar: PureSplitContinueBarData? = null,
    appSettings: AppSettings? = null,
) {
    val navState by state.collectAsStateWithLifecycle()
    val items = remember(navState.items) {
        val visible = navState.items.filter { navState.itemVisibility[it.id] != false }
        if (visible.isNotEmpty()) visible else pureMainNavItems
    }
    val selectedIndex = items.indexOfFirst { it.id == navState.selectedItemId }.coerceAtLeast(0)
    val selectedItem = items[selectedIndex]
    val selectedBadge = navState.badges[selectedItem.id]
    val hasContinueBar = continueBar != null
    val bottomInset = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    val expandedNavHeightPx = with(density) { PureExpandedNavHeight.toPx() }
    val minimizedRowHeightPx = with(density) { PureMinimizedRowHeight.toPx() }
    val searchFabSizePx = with(density) { PureSearchFabSize.toPx() }
    val expandedNavSearchGapPx = with(density) { PureExpandedNavSearchGap.toPx() }
    val inlineItemGapPx = with(density) { PureInlineItemGap.toPx() }
    val expandedContinueHeightPx = with(density) { PureExpandedContinueBarHeight.toPx() }
    val expandedContinueRowGapPx = with(density) { PureExpandedContinueRowGap.toPx() }
    val lastGeometryRef = remember { arrayOf<PureBottomChromeDockGeometry?>(null) }
    val lastReportedNavHeightRef = remember { intArrayOf(-1) }
    val latestOnNavBarHeightMeasured by rememberUpdatedState(onNavBarHeightMeasured)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = bottomInset + 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            content = {
                // Slot 0: Morphing Navigation Pill (4-tab 64dp capsule <-> 56dp active-tab circle).
                CompositionLocalProvider(LocalAbsoluteTonalElevation provides 0.dp) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
                        ),
                        tonalElevation = 0.dp,
                        shadowElevation = 6.dp,
                    ) {
                    Layout(
                        content = {
                            // Expanded 4-tab row (measured at fixed expanded width -> zero label reflow).
                            Row(
                                modifier = Modifier
                                    .graphicsLayer {
                                        alpha = resolvePureExpandedTabsAlpha(collapseProgressProvider())
                                    }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                items.forEach { item ->
                                    val isSelected = navState.selectedItemId == item.id
                                    val badge = navState.badges[item.id]
                                    PureFloatingNavTab(
                                        label = stringResource(item.title),
                                        iconRes = pureNavItemIconRes(item, isSelected),
                                        selected = isSelected,
                                        badge = badge,
                                        enabled = !isMinimized,
                                        onClick = {
                                            if (isSelected) {
                                                if (PureBottomChromeCollapsePolicy.shouldTriggerTabReselection(isMinimized)) {
                                                    onItemReselected(item.id)
                                                }
                                            } else {
                                                onItemSelected(item.id)
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            // Minimized 56dp single active-tab icon button (tap immediately expands without reselecting).
                            val minimizedInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .graphicsLayer {
                                        alpha = resolvePureMinimizedTabAlpha(collapseProgressProvider())
                                    }
                                    .clickable(
                                        enabled = isMinimized,
                                        interactionSource = minimizedInteraction,
                                        indication = ripple(bounded = true),
                                        role = Role.Button,
                                        onClick = onExpandFromMinimized,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                val showBadge = selectedBadge != null &&
                                    selectedBadge.isVisible &&
                                    selectedBadge.number > 0
                                BadgedBox(
                                    badge = {
                                        if (showBadge) {
                                            val count = selectedBadge!!.number
                                            Badge(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                            ) {
                                                Text(
                                                    text = if (count > 99) "99+" else count.toString(),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    },
                                ) {
                                    Icon(
                                        painter = painterResource(pureNavItemIconRes(selectedItem, selected = true)),
                                        contentDescription = stringResource(selectedItem.title),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        },
                    ) { navMeasurables, navConstraints ->
                        val currentW = navConstraints.maxWidth.coerceAtLeast(1)
                        val currentH = navConstraints.maxHeight.coerceAtLeast(1)
                        val expW = (lastGeometryRef[0]?.expandedNavWidth?.roundToInt() ?: currentW).coerceAtLeast(1)
                        val expH = expandedNavHeightPx.roundToInt().coerceAtLeast(1)
                        val minSize = minimizedRowHeightPx.roundToInt().coerceAtLeast(1)

                        val expandedTabsPlaceable = navMeasurables[0].measure(Constraints.fixed(expW, expH))
                        val minimizedIconPlaceable = navMeasurables[1].measure(Constraints.fixed(minSize, minSize))

                        layout(currentW, currentH) {
                            val expY = ((currentH - expH) / 2f).roundToInt()
                            val minX = ((currentW - minSize) / 2f).roundToInt().coerceAtLeast(0)
                            val minY = ((currentH - minSize) / 2f).roundToInt()
                            if (!isMinimized) {
                                minimizedIconPlaceable.placeRelative(x = minX, y = minY)
                                expandedTabsPlaceable.placeRelative(x = 0, y = expY)
                            } else {
                                expandedTabsPlaceable.placeRelative(x = 0, y = expY)
                                minimizedIconPlaceable.placeRelative(x = minX, y = minY)
                            }
                        }
                    }
                    }
                }

                // Slot 1: Anchored detached 56dp Search FAB (stationary on trailing bottom centerline).
                FloatingActionButton(
                    onClick = onSearchClick,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 6.dp,
                        pressedElevation = 8.dp,
                    ),
                    modifier = Modifier
                        .size(PureSearchFabSize)
                        .onGloballyPositioned { coords ->
                            onSearchAnchorBoundsChanged(coords.boundsInRoot())
                        },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.pure_search_fab_description),
                        modifier = Modifier.size(24.dp),
                    )
                }

                // Slot 2 (optional): Unified tonal morphing Continue Reading bar (expanded top <-> inline middle).
                if (hasContinueBar) {
                    PureMorphingContinuePill(
                        data = continueBar!!,
                        collapseProgressProvider = collapseProgressProvider,
                        isMinimized = isMinimized,
                        expandedWidthPxProvider = {
                            (lastGeometryRef[0]?.dockWidth?.roundToInt() ?: 1).coerceAtLeast(1)
                        },
                        expandedHeightPxProvider = { expandedContinueHeightPx.roundToInt().coerceAtLeast(1) },
                        inlineWidthPxProvider = {
                            (lastGeometryRef[0]?.inlineContinueWidth?.roundToInt() ?: 1).coerceAtLeast(1)
                        },
                        inlineHeightPxProvider = { minimizedRowHeightPx.roundToInt().coerceAtLeast(1) },
                    )
                }
            },
        ) { measurables, constraints ->
            val dockWidth = constraints.maxWidth.toFloat().coerceAtLeast(searchFabSizePx)
            val geometry = resolvePureBottomChromeDockGeometry(
                progress = collapseProgressProvider(),
                dockWidth = dockWidth,
                hasContinueBar = hasContinueBar,
                expandedNavHeight = expandedNavHeightPx,
                minimizedRowHeight = minimizedRowHeightPx,
                searchFabSize = searchFabSizePx,
                expandedNavSearchGap = expandedNavSearchGapPx,
                inlineItemGap = inlineItemGapPx,
                expandedContinueHeight = expandedContinueHeightPx,
                expandedContinueRowGap = expandedContinueRowGapPx,
            )
            lastGeometryRef[0] = geometry

            val reportedNavH = expandedNavHeightPx.roundToInt()
            if (lastReportedNavHeightRef[0] != reportedNavH) {
                lastReportedNavHeightRef[0] = reportedNavH
                latestOnNavBarHeightMeasured?.invoke(reportedNavH)
            }

            val navPlaceable = measurables[0].measure(
                Constraints.fixed(
                    width = geometry.navWidth.roundToInt().coerceAtLeast(1),
                    height = geometry.navHeight.roundToInt().coerceAtLeast(1),
                ),
            )
            val searchSizeInt = geometry.searchSize.roundToInt().coerceAtLeast(1)
            val searchPlaceable = measurables[1].measure(Constraints.fixed(searchSizeInt, searchSizeInt))
            val continuePlaceable = measurables.getOrNull(2)?.measure(
                Constraints.fixed(
                    width = geometry.continueWidth.roundToInt().coerceAtLeast(1),
                    height = geometry.continueHeight.roundToInt().coerceAtLeast(1),
                ),
            )

            layout(dockWidth.roundToInt(), geometry.totalHeight.roundToInt()) {
                navPlaceable.placeRelative(
                    x = geometry.navX.roundToInt(),
                    y = geometry.navY.roundToInt(),
                )
                continuePlaceable?.placeRelative(
                    x = geometry.continueX.roundToInt(),
                    y = geometry.continueY.roundToInt(),
                )
                searchPlaceable.placeRelative(
                    x = geometry.searchX.roundToInt(),
                    y = geometry.searchY.roundToInt(),
                )
            }
        }
    }
}

@Composable
private fun PureFloatingNavTab(
    label: String,
    iconRes: Int,
    selected: Boolean,
    badge: BadgeInfo?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pure_nav_pill_color",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pure_nav_content_color",
    )
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .background(pillColor, CircleShape)
            .semantics { this.selected = selected }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val showBadge = badge != null && badge.isVisible && badge.number > 0
        BadgedBox(
            badge = {
                if (showBadge) {
                    val count = badge!!.number
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            text = if (count > 99) "99+" else count.toString(),
                            maxLines = 1,
                        )
                    }
                }
            },
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Wide-screen / tablet Navigation Rail mapping the same 4 Pure tabs (`浏览 / 作品库 / 记录 / 设置`)
 * alongside the detached circular Search FAB and optional Resume reading button. Zero backdrop blur.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PureNavigationRail(
    state: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    onSearchClick: () -> Unit,
    onSearchAnchorBoundsChanged: (Rect) -> Unit,
    isResumeEnabled: Boolean,
    onResumeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navState by state.collectAsStateWithLifecycle()
    val items = remember(navState.items) {
        val visible = navState.items.filter { navState.itemVisibility[it.id] != false }
        if (visible.isNotEmpty()) visible else pureMainNavItems
    }
    val statusTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()

    NavigationRail(
        modifier = modifier
            .fillMaxHeight()
            .padding(top = statusTop, bottom = navBottom),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        header = {
            FloatingActionButton(
                onClick = onSearchClick,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .padding(top = 8.dp, bottom = 12.dp)
                    .size(52.dp)
                    .onGloballyPositioned { coords ->
                        onSearchAnchorBoundsChanged(coords.boundsInRoot())
                    },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.pure_search_fab_description),
                )
            }
        },
    ) {
        Spacer(modifier = Modifier.weight(1f))
        items.forEach { item ->
            val isSelected = navState.selectedItemId == item.id
            val badge = navState.badges[item.id]
            val showBadge = badge != null && badge.isVisible && badge.number > 0
            NavigationRailItem(
                selected = isSelected,
                onClick = {
                    if (isSelected) onItemReselected(item.id) else onItemSelected(item.id)
                },
                icon = {
                    BadgedBox(
                        badge = {
                            if (showBadge) {
                                val count = badge!!.number
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ) {
                                    Text(if (count > 99) "99+" else count.toString())
                                }
                            }
                        },
                    ) {
                        Icon(
                            painter = painterResource(pureNavItemIconRes(item, isSelected)),
                            contentDescription = stringResource(item.title),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                label = {
                    Text(
                        text = stringResource(item.title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (isResumeEnabled) {
            SmallFloatingActionButton(
                onClick = onResumeClick,
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(bottom = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.continue_reading),
                )
            }
        }
    }
}
