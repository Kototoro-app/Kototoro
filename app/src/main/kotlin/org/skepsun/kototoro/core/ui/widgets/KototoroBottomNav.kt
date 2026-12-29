package org.skepsun.kototoro.core.ui.widgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.StateFlow
import org.skepsun.kototoro.core.ui.adaptive.TabletNavigationDestination
import org.skepsun.kototoro.core.ui.adaptive.TabletVerticalBar
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.NavIndicatorStyle
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.limitMainNavigationItems
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.BaseActivityEntryPoint
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.theme.LocalAmoledTheme
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.core.ui.continuebar.FloatingContinueBarMetrics
import org.skepsun.kototoro.core.ui.continuebar.resolveContinueBarOuterGeometry
import org.skepsun.kototoro.core.ui.continuebar.resolveExpandedContinueBarHeightDp
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.GlassSurfaceRoute
import org.skepsun.kototoro.core.ui.glass.GlassStyle
import org.skepsun.kototoro.core.ui.glass.backdropSurfaceAlpha
import org.skepsun.kototoro.core.ui.glass.currentGlassSurfaceRoute
import org.skepsun.kototoro.core.ui.glass.rememberGlassPrefsOrFallback
import org.skepsun.kototoro.core.ui.theme.isDarkTheme
import org.skepsun.kototoro.core.util.FoldableUtils
import dagger.hilt.android.EntryPointAccessors
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import coil3.compose.rememberAsyncImagePainter
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Gap between the tablet's vertical bar and the screen edges. */
internal val TabletVerticalBarEdgeGap = 10.dp

data class BadgeInfo(val number: Int = 0, val isVisible: Boolean = false)

data class BottomNavState(
    val items: List<NavItem> = emptyList(),
    val selectedItemId: Int = 0,
    val showLabels: Boolean = true,
    val badges: Map<Int, BadgeInfo> = emptyMap(),
    val itemVisibility: Map<Int, Boolean> = emptyMap(),
)

@Immutable
private data class BottomNavPrefs(
    val isFloating: Boolean,
    val indicatorStyle: NavIndicatorStyle,
    val isNavFullWidth: Boolean,
    val isNavLabelsAlwaysVisible: Boolean,
    val isSampleBlueNavAccentEnabled: Boolean,
    val navHeight: Int,
    val navFloatingHeight: Int,
    val isNavCapsuleEnabled: Boolean,
    val isTabletNavBarOnLeft: Boolean,
    val isTabletNavLabelsVisible: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KototoroBottomNav(
    state: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    railHeaderContent: (@Composable () -> Unit)? = null,
    railActionsContent: (@Composable () -> Unit)? = null,
    adjacentAction: (@Composable () -> Unit)? = null,
    floatingAccessory: (@Composable (collapseProgressProvider: () -> Float, expandedBarWidthPxProvider: () -> Int) -> Unit)? = null,
    floatingAccessoryCollapseProgress: (() -> Float)? = null,
    // For the bar and the accessory each, when they morph together. The space around them belongs to the page.
    floatingAccessorySurfaceModifier: Modifier = Modifier,
    onNavBarHeightMeasured: ((Int) -> Unit)? = null,
) {
    val navState by state.collectAsStateWithLifecycle()
    val clickPulses = remember { mutableStateMapOf<Int, Int>() }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val layoutDirection = LocalLayoutDirection.current
    val appSettings = remember {
        EntryPointAccessors.fromApplication<BaseActivityEntryPoint>(context.applicationContext).settings
    }

    val prefs by appSettings.observeAsState(
        AppSettings.KEY_NAV_FLOATING,
        AppSettings.KEY_NAV_INDICATOR_STYLE,
        AppSettings.KEY_NAV_FULL_WIDTH,
        AppSettings.KEY_NAV_LABELS_ALWAYS_VISIBLE,
        AppSettings.KEY_NAV_ACCENT_SAMPLE_BLUE,
        AppSettings.KEY_NAV_HEIGHT,
        AppSettings.KEY_NAV_FLOATING_HEIGHT,
        AppSettings.KEY_NAV_CAPSULE,
        AppSettings.KEY_TABLET_NAV_BAR_LEFT,
        AppSettings.KEY_TABLET_NAV_LABELS,
    ) {
        BottomNavPrefs(
            isFloating = isNavFloating,
            indicatorStyle = navIndicatorStyle,
            isNavFullWidth = isNavFullWidth,
            isNavLabelsAlwaysVisible = isNavLabelsAlwaysVisible,
            isSampleBlueNavAccentEnabled = isSampleBlueNavAccentEnabled,
            navHeight = navHeight,
            navFloatingHeight = navFloatingHeight,
            isNavCapsuleEnabled = isNavCapsuleEnabled,
            isTabletNavBarOnLeft = isTabletNavBarOnLeft,
            isTabletNavLabelsVisible = isTabletNavLabelsVisible,
        )
    }
    val isFloating = prefs.isFloating
    val isExpressivePillEnabled = prefs.indicatorStyle == NavIndicatorStyle.LABELS_RIGHT
    val isCapsuleEnabled = prefs.isNavCapsuleEnabled
    val navHeight = prefs.navHeight
    val navFloatingHeight = prefs.navFloatingHeight
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    // Full-width floating navigation bar: the AndroidLiquidGlass LiquidBottomTabs
    // layout spans the full screen width with evenly weighted tabs. It is now an
    // independent toggle (on for fresh installs) that combines with either label
    // arrangement instead of being the implicit look of a "full-width capsule
    // indicator" flag.
    val useFullWidthIndicator = prefs.isNavFullWidth
    // Optional sample-blue accent (0xFF0088FF / 0xFF0091FF) for the selected
    // tab content, mirroring the LiquidBottomTabs sample.
    val sampleAccent = if (isIosStyle && prefs.isSampleBlueNavAccentEnabled) {
        if (MaterialTheme.colorScheme.isDarkTheme()) Color(0xFF0091FF) else Color(0xFF0088FF)
    } else {
        null
    }
    // Persistent labels: with the labels-right (pill) arrangement off this
    // reproduces the sample's always-visible tab labels.
    val labelsAlwaysVisible = prefs.isNavLabelsAlwaysVisible
    val tabletUiMode by appSettings.observeAsState(AppSettings.KEY_TABLET_UI_MODE) { tabletUiMode }

    val activeItems = navState.items
        .filter { navState.itemVisibility[it.id] != false }
        .limitMainNavigationItems()
    val showSelectedLabels = navState.showLabels
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val useNavigationRail = remember(
        configuration.orientation,
        configuration.screenWidthDp,
        tabletUiMode,
        isTvPresentation,
    ) {
        isTvPresentation || FoldableUtils.shouldUseTabletLayout(context, appSettings, configuration)
    }
    val systemBarsPadding = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    val statusBarTopPadding = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    // Height of the system navigation-bar inset. The docked bar paints its surface all the way
    // down over this strip (the row used to consume it as outer padding, which left the strip
    // transparent and let the page content show through below the bar).
    val navigationBarsBottomInset = systemBarsPadding.calculateBottomPadding()
    val railBottomInset = navigationBarsBottomInset

    val targetAlpha = 0.84f

    val floatingVerticalPadding by androidx.compose.animation.core.animateDpAsState(
        if (isFloating && !useNavigationRail) 16.dp else 0.dp,
    )
    val navBarModifier = Modifier
        .then(
            if (useNavigationRail) {
                Modifier.fillMaxHeight()
            } else {
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isFloating) 12.dp else 0.dp,
                        top = floatingVerticalPadding,
                        end = if (isFloating) 12.dp else 0.dp,
                        bottom = floatingVerticalPadding,
                    )
                    .run {
                        if (isFloating) {
                            windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                        } else {
                            this
                        }
                    }
            },
        )
    val floatingNavModifier = Modifier
        .fillMaxWidth()
        .padding(vertical = floatingVerticalPadding)
        .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)

    val currentExplicitHeight by androidx.compose.animation.core.animateDpAsState(
        if (isFloating && !useNavigationRail) (navFloatingHeight + 4).dp else navHeight.dp,
    )
    val nonFloatingContentHorizontalPadding = 6.dp
    val nonFloatingTopPadding = 4.dp

    val navContainerStyle = if (isFloating) {
        GlassDefaults.bottomBarChromeStyle().copy(
            containerAlpha = targetAlpha,
            borderAlpha = 0.10f,
        )
    } else {
        GlassDefaults.bottomBarChromeStyle().copy(
            containerAlpha = (targetAlpha - 0.06f).coerceAtLeast(0.70f),
            borderAlpha = 0f,
        )
    }
    if (useNavigationRail) {
        // iPhone Duo's vertical bar: floating glass controls along one hardware edge instead of a
        // full-height tinted rail. The bar stays on its physical side in right-to-left languages.
        val barOnLeft = prefs.isTabletNavBarOnLeft
        val edgeInset = if (barOnLeft) {
            systemBarsPadding.calculateLeftPadding(layoutDirection)
        } else {
            systemBarsPadding.calculateRightPadding(layoutDirection)
        }
        TabletVerticalBar(
            destinations = activeItems.map { TabletNavigationDestination(it.id, stringResource(it.title)) },
            selectedId = navState.selectedItemId,
            onSelect = { id ->
                clickPulses[id] = (clickPulses[id] ?: 0) + 1
                onItemSelected(id)
            },
            onReselect = onItemReselected,
            icon = { id, selected ->
                val item = activeItems.first { it.id == id }
                PremiumNavigationIcon(
                    itemId = id, isSelected = selected, clickPulse = clickPulses[id] ?: 0,
                    badge = navState.badges[id], contentDescription = stringResource(item.title),
                    selectedTint = sampleAccent,
                )
            },
            capsule = { capsuleModifier, content ->
                MainNavBottomContainer(
                    modifier = capsuleModifier,
                    style = GlassDefaults.bottomBarChromeStyle().copy(
                        containerAlpha = targetAlpha,
                        borderAlpha = 0.10f,
                    ),
                    shape = Capsule(),
                    content = content,
                )
            },
            modifier = Modifier
                .fillMaxHeight()
                .absolutePadding(
                    left = TabletVerticalBarEdgeGap + if (barOnLeft) edgeInset else 0.dp,
                    right = TabletVerticalBarEdgeGap + if (barOnLeft) 0.dp else edgeInset,
                    top = statusBarTopPadding + TabletVerticalBarEdgeGap,
                    bottom = railBottomInset + TabletVerticalBarEdgeGap,
                ),
            showLabels = prefs.isTabletNavLabelsVisible,
            selectedContentColor = sampleAccent ?: if (isIosStyle) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSecondaryContainer,
            indicatorColor = if (isIosStyle) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.secondaryContainer,
            header = railHeaderContent,
            actions = railActionsContent,
            accessory = adjacentAction,
        )
    } else if (isFloating) {
        val hasMorphingAccessory = floatingAccessory != null && floatingAccessoryCollapseProgress != null
        if (hasMorphingAccessory) {
            val fabSize = resolveNavBarHeight(
                isFloating = true,
                navHeight = navHeight,
                navFloatingHeight = navFloatingHeight,
            )
            val density = LocalDensity.current
            val titleLineHeightDp = with(density) { MaterialTheme.typography.titleSmall.lineHeight.toDp() }
            val subtitleLineHeightDp = with(density) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
            val expandedBarHeight = resolveExpandedContinueBarHeightDp(
                titleLineHeightDp = titleLineHeightDp,
                subtitleLineHeightDp = subtitleLineHeightDp,
            )
            val stableNavSlotHeightPx = with(density) {
                val navHeight = if (useFullWidthIndicator) (navFloatingHeight + 4).dp else currentExplicitHeight
                (navHeight + floatingVerticalPadding * 2 + navigationBarsBottomInset).roundToPx()
            }
            LaunchedEffect(stableNavSlotHeightPx, onNavBarHeightMeasured) {
                onNavBarHeightMeasured?.invoke(stableNavSlotHeightPx)
            }
            val expandedBarWidthPxHolder = remember { intArrayOf(0) }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val layoutSpec = remember(
                    maxWidth,
                    activeItems.size,
                    showSelectedLabels,
                    isExpressivePillEnabled,
                    navFloatingHeight,
                ) {
                    resolveBottomNavLayout(
                        availableWidth = maxWidth,
                        itemCount = activeItems.size,
                        fabWidth = fabSize,
                        showLabels = showSelectedLabels,
                        isExpressivePill = isExpressivePillEnabled,
                    )
                }
                Layout(
                    content = {
                        Box(modifier = Modifier.layoutId("bottom_nav_bar").then(floatingAccessorySurfaceModifier)) {
                            if (useFullWidthIndicator) {
                                FullWidthFloatingBottomNavRow(
                                    items = activeItems,
                                    selectedItemId = navState.selectedItemId,
                                    badges = navState.badges,
                                    clickPulses = clickPulses,
                                    showSelectedLabels = showSelectedLabels,
                                    labelsAlwaysVisible = labelsAlwaysVisible,
                                    labelsToTheRight = isExpressivePillEnabled,
                                    accentOverride = sampleAccent,
                                    snapIndicatorOnResize = true,
                                    capsuleEnabled = isCapsuleEnabled,
                                    onItemSelected = onItemSelected,
                                    onItemReselected = onItemReselected,
                                    barStyle = navContainerStyle,
                                    barShape = Capsule(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height((navFloatingHeight + 4).dp),
                                )
                            } else {
                                FloatingBottomNavRow(
                                    items = activeItems,
                                    selectedItemId = navState.selectedItemId,
                                    badges = navState.badges,
                                    clickPulses = clickPulses,
                                    showSelectedLabels = layoutSpec.showLabels,
                                    useExpressivePill = isExpressivePillEnabled,
                                    labelsAlwaysVisible = labelsAlwaysVisible,
                                    capsuleEnabled = isCapsuleEnabled,
                                    itemSpacing = layoutSpec.itemSpacing,
                                    horizontalPadding = layoutSpec.horizontalPadding,
                                    labelScale = layoutSpec.labelScale,
                                    labelMaxWidth = layoutSpec.labelMaxWidth,
                                    accentOverride = sampleAccent,
                                    fillAvailableWidth = true,
                                    snapIndicatorOnResize = true,
                                    onItemSelected = onItemSelected,
                                    onItemReselected = onItemReselected,
                                    barStyle = navContainerStyle,
                                    barShape = Capsule(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(currentExplicitHeight),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .layoutId("continue_reading_bar")
                                .then(floatingAccessorySurfaceModifier),
                        ) {
                            floatingAccessory(
                                floatingAccessoryCollapseProgress,
                                { expandedBarWidthPxHolder[0] },
                            )
                        }
                    },
                ) { measurables, constraints ->
                    // Keep spring overshoot unclamped so the geometry solver renders a genuine bounce.
                    val rawProgress = floatingAccessoryCollapseProgress()
                    val containerWidthPx = constraints.maxWidth.toFloat()
                    val outerPadPx = layoutSpec.outerHorizontalPadding.toPx()
                    val topShadowPadPx = floatingVerticalPadding.toPx()
                    val bottomShadowPadPx = floatingVerticalPadding.toPx()
                    val barNavGapPx = FloatingContinueBarMetrics.BarNavGap.toPx()
                    val fabGapPx = layoutSpec.fabGap.toPx()
                    val navHeightPx = (if (useFullWidthIndicator) (navFloatingHeight + 4).dp else currentExplicitHeight).toPx()
                    val expandedBarHeightPx = expandedBarHeight.toPx()
                    val fabSizePx = fabSize.toPx()

                    val navMeasurable = measurables.first { it.layoutId == "bottom_nav_bar" }
                    val barMeasurable = measurables.first { it.layoutId == "continue_reading_bar" }

                    val geometry = resolveContinueBarOuterGeometry(
                        collapseProgress = rawProgress,
                        containerWidth = containerWidthPx,
                        outerHorizontalPadding = outerPadPx,
                        topShadowPadding = topShadowPadPx,
                        bottomShadowPadding = bottomShadowPadPx,
                        barNavGap = barNavGapPx,
                        fabGap = fabGapPx,
                        navHeight = navHeightPx,
                        measuredWrapNavWidth = 0f,
                        expandedBarHeight = expandedBarHeightPx,
                        minExpandedBarWidth = FloatingContinueBarMetrics.MinExpandedWidth.toPx(),
                        maxExpandedBarWidth = FloatingContinueBarMetrics.MaxExpandedWidth.toPx(),
                        fabSize = fabSizePx,
                        useFullWidthNav = useFullWidthIndicator,
                    )
                    expandedBarWidthPxHolder[0] = geometry.expandedBarWidth.roundToInt()

                    val navPlaceable = navMeasurable.measure(
                        Constraints.fixed(
                            width = geometry.navWidth.roundToInt().coerceAtLeast(0),
                            height = navHeightPx.roundToInt().coerceAtLeast(0),
                        ),
                    )
                    val barPlaceable = barMeasurable.measure(
                        Constraints.fixed(
                            width = geometry.barWidth.roundToInt().coerceAtLeast(0),
                            height = geometry.barHeight.roundToInt().coerceAtLeast(0),
                        ),
                    )

                    layout(constraints.maxWidth, geometry.totalHeight.roundToInt().coerceAtLeast(0)) {
                        navPlaceable.placeRelative(
                            x = geometry.navX.roundToInt(),
                            y = geometry.navY.roundToInt(),
                            zIndex = 0f,
                        )
                        barPlaceable.placeRelative(
                            x = geometry.barX.roundToInt(),
                            y = geometry.barY.roundToInt(),
                            zIndex = 1f,
                        )
                    }
                }
            }
        } else {
            BoxWithConstraints(
                modifier = floatingNavModifier,
                contentAlignment = Alignment.Center,
            ) {
            val layoutSpec = remember(
                maxWidth,
                activeItems.size,
                adjacentAction != null,
                showSelectedLabels,
                isExpressivePillEnabled,
                navFloatingHeight,
            ) {
                resolveBottomNavLayout(
                    availableWidth = maxWidth,
                    itemCount = activeItems.size,
                    fabWidth = resolveNavBarHeight(
                        isFloating = true,
                        navHeight = navHeight,
                        navFloatingHeight = navFloatingHeight,
                    ).takeIf { adjacentAction != null },
                    showLabels = showSelectedLabels,
                    isExpressivePill = isExpressivePillEnabled,
                )
            }
            if (useFullWidthIndicator) {
                // LiquidBottomTabs sample layout: a full-width capsule bar whose
                // tabs are split evenly (weight 1f) with the content inset by 4dp
                // on every side, and the selected tab is highlighted by a 56dp
                // full-tab pill. Bar height follows the floating-height slider so
                // 64dp (the sample look) stays reachable via the nav settings.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = layoutSpec.outerHorizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(layoutSpec.fabGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FullWidthFloatingBottomNavRow(
                        items = activeItems,
                        selectedItemId = navState.selectedItemId,
                        badges = navState.badges,
                        clickPulses = clickPulses,
                        showSelectedLabels = showSelectedLabels,
                        labelsAlwaysVisible = labelsAlwaysVisible,
                        labelsToTheRight = isExpressivePillEnabled,
                        accentOverride = sampleAccent,
                        capsuleEnabled = isCapsuleEnabled,
                        onItemSelected = onItemSelected,
                        onItemReselected = onItemReselected,
                        barStyle = navContainerStyle,
                        barShape = Capsule(),
                        modifier = Modifier
                            .weight(1f)
                            .height((navFloatingHeight + 4).dp),
                    )
                    adjacentAction?.invoke()
                }
            } else {
                Row(
                    modifier = Modifier
                        .wrapContentWidth()
                        .padding(horizontal = layoutSpec.outerHorizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(layoutSpec.fabGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FloatingBottomNavRow(
                        items = activeItems,
                        selectedItemId = navState.selectedItemId,
                        badges = navState.badges,
                        clickPulses = clickPulses,
                        showSelectedLabels = layoutSpec.showLabels,
                        useExpressivePill = isExpressivePillEnabled,
                        labelsAlwaysVisible = labelsAlwaysVisible,
                        capsuleEnabled = isCapsuleEnabled,
                        itemSpacing = layoutSpec.itemSpacing,
                        horizontalPadding = layoutSpec.horizontalPadding,
                        labelScale = layoutSpec.labelScale,
                        labelMaxWidth = layoutSpec.labelMaxWidth,
                        accentOverride = sampleAccent,
                        onItemSelected = onItemSelected,
                        onItemReselected = onItemReselected,
                        barStyle = navContainerStyle,
                        barShape = FloatingNavBarShape,
                        modifier = Modifier
                            .wrapContentWidth()
                            .height(currentExplicitHeight),
                    )
                    adjacentAction?.invoke()
                }
            }
        }
        }
    } else {
        Row(
            modifier = navBarModifier
                .then(if (adjacentAction != null) Modifier.padding(end = 12.dp) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MainNavBottomContainer(
                modifier = Modifier.weight(1f),
                style = navContainerStyle,
                shape = RectangleShape,
            ) {
                NavigationBar(
                    containerColor = Color.Transparent,
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(currentExplicitHeight + navigationBarsBottomInset)
                        .padding(
                            start = nonFloatingContentHorizontalPadding,
                            end = nonFloatingContentHorizontalPadding,
                            top = nonFloatingTopPadding,
                        ),
                    // The docked bar's glass surface reaches the screen bottom; the inset is
                    // applied inside the NavigationBar so its items stay above the system
                    // gesture/navigation area instead of the whole container being pushed up.
                    windowInsets = WindowInsets.navigationBarsIgnoringVisibility
                        .only(WindowInsetsSides.Bottom),
                ) {
                    activeItems.forEach { item ->
                        val isSelected = navState.selectedItemId == item.id
                        val badge = navState.badges[item.id]

                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                if (isSelected) {
                                    onItemReselected(item.id)
                                } else {
                                    clickPulses[item.id] = (clickPulses[item.id] ?: 0) + 1
                                    onItemSelected(item.id)
                                }
                            },
                            icon = {
                                PremiumNavigationIcon(
                                    itemId = item.id,
                                    isSelected = isSelected,
                                    clickPulse = clickPulses[item.id] ?: 0,
                                    badge = badge,
                                    contentDescription = stringResource(item.title),
                                    selectedTint = sampleAccent,
                                )
                            },
                            label = { Text(stringResource(item.title)) },
                            alwaysShowLabel = showSelectedLabels,
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = Color.Transparent,
                                selectedIconColor = sampleAccent ?: if (isIosStyle) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
            adjacentAction?.invoke()
        }
    }
}

@Composable
private fun MainNavBottomContainer(
    modifier: Modifier,
    style: GlassStyle,
    shape: Shape,
    shellBackdrop: LayerBackdrop? = null,
    lensEnabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    GlassSurface(
        // Capture the finished shell, including its outline clip and rim. drawBackdrop's
        // exported material is recorded inside that clip and below the rim modifiers.
        modifier = if (shellBackdrop != null) modifier.layerBackdrop(shellBackdrop) else modifier,
        style = style,
        shape = shape,
        componentRole = GlassComponentRole.BottomBar,
        lensEnabled = lensEnabled,
        content = content,
    )
}

private val FloatingNavBarShape = RoundedRectangle(28.dp)
private val NavIndicatorCapsuleShape = Capsule()

@Composable
private fun rememberBottomNavShellBackdrop(
    pressProgress: () -> Float,
    indicatorOffset: IntOffset,
    indicatorSize: IntSize,
): LayerBackdrop {
    val latestPressProgress by rememberUpdatedState(pressProgress)
    val indicatorCenter by rememberUpdatedState(
        Offset(indicatorOffset.x + indicatorSize.width / 2f, indicatorOffset.y + indicatorSize.height / 2f),
    )
    val drawShell: ContentDrawScope.() -> Unit = remember {
        capture@{
            // Use the catalog's 8dp height difference to set a uniform scale around the lens.
            val inset = 8.dp.toPx() * latestPressProgress().coerceIn(0f, 1f)
            val shellScale = 1f - (inset / size.height.coerceAtLeast(1f)).coerceAtMost(1f)
            scale(scaleX = shellScale, scaleY = shellScale, pivot = indicatorCenter) { this@capture.drawContent() }
        }
    }
    return rememberLayerBackdrop(onDraw = drawShell)
}

internal data class BottomNavPillEffectSpec(
    val progress: Float,
    val idleMaterialFraction: Float,
    val lensHeightDp: Float,
    val lensAmountDp: Float,
    val highlightAlpha: Float,
    val innerShadowAlpha: Float,
)

internal fun resolveBottomNavPillEffect(progress: Float): BottomNavPillEffectSpec {
    val p = progress.coerceIn(0f, 1f)
    return BottomNavPillEffectSpec(
        progress = p,
        idleMaterialFraction = 1f - p,
        lensHeightDp = 10f * p,
        lensAmountDp = 14f * p,
        highlightAlpha = p,
        innerShadowAlpha = 0.15f * p,
    )
}

internal fun resolveBottomNavMagnifyScale(): Float = 78f / 56f

/**
 * Actual on-screen height of the navigation bar shell: the floating bar is the
 * floating-height setting plus the 4dp glass inset, the docked bar is exactly
 * the nav-height setting. The continue-reading FAB next to the bar mirrors the
 * same value so both stay visually consistent when the height slider changes.
 */
internal fun resolveNavBarHeight(
    isFloating: Boolean,
    navHeight: Int,
    navFloatingHeight: Int,
): Dp = if (isFloating) (navFloatingHeight + 4).dp else navHeight.dp

/**
 * Resting height of the full-width tab pill. The sample design is a 56dp pill
 * inside a 64dp bar (the 4dp content inset on each side leaves a 56dp tab).
 * The floating bar height is user-configurable down to 48dp (a 52dp bar whose
 * content area is only 44dp), so the pill fills the tab's measured content
 * height up to the 56dp sample cap instead of overflowing the nav shell. While
 * the pill is in motion (press/fly-to-tab) it may still cross the bar — only
 * the resting capsule is clamped.
 */
internal fun resolveBottomNavFullWidthPillHeight(
    tabContentHeightPx: Int,
    idealPillHeightPx: Int,
): Int = if (tabContentHeightPx <= 0) {
    idealPillHeightPx
} else {
    tabContentHeightPx.coerceAtMost(idealPillHeightPx)
}

internal fun resolveBottomNavInsetPillHeight(
    itemHeightPx: Int,
    maxPillHeightPx: Int,
    verticalInsetPx: Int,
): Int = (itemHeightPx - verticalInsetPx.coerceAtLeast(0) * 2)
    .coerceIn(0, maxPillHeightPx.coerceAtLeast(0))

internal fun resolveBottomNavDragIndicatorX(
    pointerX: Float?,
    indicatorWidth: Int,
    containerWidth: Int,
    snappedOffsetX: Int,
): Int {
    if (pointerX == null || indicatorWidth <= 0 || containerWidth <= 0) return snappedOffsetX
    val maxOffset = (containerWidth - indicatorWidth).coerceAtLeast(0)
    return (pointerX - indicatorWidth / 2f).roundToInt().coerceIn(0, maxOffset)
}

internal fun interpolateBottomNavSettleX(startX: Float, targetX: Float, progress: Float): Float =
    startX + (targetX - startX) * progress.coerceIn(0f, 1f)

private data class BottomNavSettleMotion(
    val startCenterX: Float,
    val targetCenterX: Float,
)

/**
 * Tracks the floating bottom-nav selection pill offset and size.
 *
 * When [snapOnContainerResize] is false (Material 3, docked, layered, and non-morphing floating
 * navigation), preserves the exact stock `animateIntOffsetAsState` / `animateIntSizeAsState`
 * behavior. When [snapOnContainerResize] is true (morphing iOS Continue bar active), snaps
 * instantaneously only when [containerWidthPx] itself changes during a bar-width morph while
 * continuing to animate tab switches and Expressive Pill label expansions smoothly.
 */
@Composable
private fun rememberFloatingNavIndicatorGeometry(
    displayedSelectedItemId: Int,
    targetIndicatorOffset: IntOffset,
    targetIndicatorSize: IntSize,
    containerWidthPx: Int,
    isDirectlyPositioned: Boolean,
    snapOnContainerResize: Boolean,
    labelPrefix: String,
): Pair<IntOffset, IntSize> {
    if (!snapOnContainerResize) {
        val animatedOffset by animateIntOffsetAsState(
            targetValue = targetIndicatorOffset,
            label = "${labelPrefix}Offset",
        )
        val animatedSize by animateIntSizeAsState(
            targetValue = targetIndicatorSize,
            label = "${labelPrefix}Size",
        )
        return if (isDirectlyPositioned) {
            targetIndicatorOffset to targetIndicatorSize
        } else {
            animatedOffset to animatedSize
        }
    }

    val indicatorOffsetAnim = remember { Animatable(targetIndicatorOffset, IntOffset.VectorConverter) }
    val indicatorSizeAnim = remember { Animatable(targetIndicatorSize, IntSize.VectorConverter) }
    var lastContainerWidthPx by remember { mutableIntStateOf(containerWidthPx) }
    var lastSelectedItemId by remember { mutableIntStateOf(displayedSelectedItemId) }
    val isContainerResizing = lastContainerWidthPx != containerWidthPx

    LaunchedEffect(displayedSelectedItemId, targetIndicatorOffset, targetIndicatorSize, containerWidthPx) {
        if (targetIndicatorSize == IntSize.Zero) return@LaunchedEffect
        val widthChanged = lastContainerWidthPx != containerWidthPx
        val tabChanged = lastSelectedItemId != displayedSelectedItemId
        lastContainerWidthPx = containerWidthPx
        lastSelectedItemId = displayedSelectedItemId
        val hasInitialSize = indicatorSizeAnim.value != IntSize.Zero
        if (widthChanged && !tabChanged) {
            indicatorOffsetAnim.snapTo(targetIndicatorOffset)
            indicatorSizeAnim.snapTo(targetIndicatorSize)
        } else if (hasInitialSize) {
            coroutineScope {
                launch { indicatorOffsetAnim.animateTo(targetIndicatorOffset) }
                launch { indicatorSizeAnim.animateTo(targetIndicatorSize) }
            }
        } else {
            indicatorOffsetAnim.snapTo(targetIndicatorOffset)
            indicatorSizeAnim.snapTo(targetIndicatorSize)
        }
    }

    return if (isDirectlyPositioned || (isContainerResizing && lastSelectedItemId == displayedSelectedItemId)) {
        targetIndicatorOffset to targetIndicatorSize
    } else {
        indicatorOffsetAnim.value to indicatorSizeAnim.value
    }
}


@Composable
private fun Modifier.mainNavBackdrop(
    shape: Shape,
    enabled: Boolean,
    backdrop: com.kyant.backdrop.Backdrop?,
    selectionTint: Color,
    pressProgress: () -> Float = { 0f },
    magnifyScale: Float = 1f,
): Modifier {
    // Capturing the page backdrop into the pill is only meaningful while the
    // liquid glass effect is active. When it is off (glass toggled off, reduced
    // visual effects, or a non-iOS style that provides no backdrop) drawing the
    // captured layer would turn the capsule into a transparent window into the
    // content behind the bar. Fall back to the flat translucent pill: it keeps
    // the selected icon/label visible through it (the pill floats above the
    // items) without ever becoming a see-through window.
    val useBackdropCapture = enabled && backdrop != null &&
        rememberGlassPrefsOrFallback().isGlassEffectEnabled
    return then(if (useBackdropCapture) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                val spec = resolveBottomNavPillEffect(pressProgress())
                // The combined backdrop already contains the single, fully
                // rendered navigation glass shell. BiliPai does not blur that
                // material a second time inside each indicator; only the
                // moving/magnified state adds a lens.
                if (spec.progress > 0.001f) {
                    lens(
                        refractionHeight = spec.lensHeightDp.dp.toPx(),
                        refractionAmount = spec.lensAmountDp.dp.toPx(),
                        depthEffect = true,
                        chromaticAberration = true,
                    )
                }
            },
            highlight = {
                val spec = resolveBottomNavPillEffect(pressProgress())
                if (spec.highlightAlpha > 0f) Highlight(width = 0.5.dp, alpha = spec.highlightAlpha) else null
            },
            // Kyant enables Shadow.Default unless it is explicitly replaced.
            // BiliPai's indicator has no independent idle shadow: the whole
            // navigation shell is one glass surface.
            shadow = { null },
            innerShadow = {
                val spec = resolveBottomNavPillEffect(pressProgress())
                if (spec.innerShadowAlpha > 0f) {
                    InnerShadow(
                        radius = 8.dp * spec.progress,
                        color = Color.Black.copy(alpha = 0.15f),
                        alpha = spec.innerShadowAlpha,
                    )
                } else {
                    null
                }
            },
            // BiliPai scales the Backdrop render layer itself. Scaling the
            // outer Compose node leaves the sampled layer at its resting
            // bounds, which makes the out-of-bar portion stale or clipped.
            layerBlock = {
                val progress = resolveBottomNavPillEffect(pressProgress()).progress
                val scale = 1f + (magnifyScale - 1f) * progress
                scaleX = scale
                scaleY = scale
            },
            onDrawSurface = {
                val spec = resolveBottomNavPillEffect(pressProgress())
                if (spec.idleMaterialFraction > 0f) {
                    drawRect(selectionTint, alpha = spec.idleMaterialFraction)
                }
            },
        )
    } else {
        // Translucent flat pill (same as the non-iOS labels-below look): the
        // selection tint is subtle enough that the icon and label stay fully
        // visible through it while the capsule no longer captures the page.
        Modifier.background(selectionTint, shape)
    })
}

@Composable
private fun FloatingBottomNavRow(
    items: List<NavItem>,
    selectedItemId: Int,
    badges: Map<Int, BadgeInfo>,
    clickPulses: MutableMap<Int, Int>,
    showSelectedLabels: Boolean,
    useExpressivePill: Boolean,
    labelsAlwaysVisible: Boolean,
    capsuleEnabled: Boolean,
    accentOverride: Color? = null,
    fillAvailableWidth: Boolean = false,
    snapIndicatorOnResize: Boolean = false,
    itemSpacing: Dp,
    horizontalPadding: Dp,
    labelScale: Float,
    labelMaxWidth: Dp?,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    barStyle: GlassStyle,
    barShape: Shape,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalLiquidGlassBackdrop.current
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    // The shared moving capsule is the indicator for the labels-below
    // arrangement (labels-below + non-full-width previously had no capsule at
    // all) and for the iOS expressive pill. Non-iOS expressive keeps its
    // per-item static capsule instead. Disabling the nav capsule switch hides
    // every capsule background and leaves only the accent content color.
    val useSharedLiquidGlassPill = capsuleEnabled && (!useExpressivePill || isIosStyle)
    val pillSelectionTint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    // pointerInput blocks only restart when their keys change, so any parameter
    // they capture (selectedItemId, onItemSelected) goes stale across
    // recompositions. rememberUpdatedState keeps the drag handlers reading the
    // live selection and callback.
    val currentSelectedItemId by rememberUpdatedState(selectedItemId)
    val currentOnItemSelected by rememberUpdatedState(onItemSelected)
    val itemBounds = remember { mutableStateMapOf<Int, NavItemBounds>() }
    var containerPositionInRoot by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var dragPreviewItemId by remember { mutableStateOf<Int?>(null) }
    var dragIndicatorCenterX by remember { mutableStateOf<Float?>(null) }
    var dragIndicatorWidthPx by remember { mutableStateOf<Int?>(null) }
    var settleMotion by remember { mutableStateOf<BottomNavSettleMotion?>(null) }
    val settleProgress by animateFloatAsState(
        targetValue = if (settleMotion == null) 0f else 1f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "bottomNavPillSettleProgress",
    )
    LaunchedEffect(settleMotion, settleProgress) {
        val motion = settleMotion ?: return@LaunchedEffect
        if (settleProgress >= 0.999f) {
            dragPreviewItemId = null
            dragIndicatorCenterX = null
            delay(180)
            if (settleMotion == motion) {
                settleMotion = null
                dragIndicatorWidthPx = null
            }
        }
    }
    var isPillPressed by remember { mutableStateOf(false) }
    val isPillActive = isPillPressed || dragPreviewItemId != null
    val pillPressProgress = remember { Animatable(0f) }
    LaunchedEffect(isPillActive) {
        pillPressProgress.animateTo(
            targetValue = if (isPillActive) 1f else 0f,
            animationSpec = tween(if (isPillActive) 90 else 160),
        )
    }
    val pillSelectPulse = remember { Animatable(0f) }
    var hasInitialSelection by remember { mutableStateOf(false) }
    var justReleasedFromDrag by remember { mutableStateOf(false) }
    LaunchedEffect(selectedItemId) {
        if (!hasInitialSelection) {
            hasInitialSelection = true
            return@LaunchedEffect
        }
        if (justReleasedFromDrag) {
            justReleasedFromDrag = false
            return@LaunchedEffect
        }
        pillSelectPulse.snapTo(0f)
        pillSelectPulse.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 400
                0f at 0
                1f at 200 using FastOutSlowInEasing
                0f at 400 using FastOutSlowInEasing
            },
        )
    }
    val displayedSelectedItemId = dragPreviewItemId ?: selectedItemId
    val selectedBounds = itemBounds[displayedSelectedItemId]
    val density = LocalDensity.current
    val selectedContentColor = accentOverride ?: if (isIosStyle) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    // Icon-and-label (labels-below) tabs are taller than the classic 40dp pill.
    // Keep the capsule around the whole selected content while leaving the same
    // 4dp vertical breathing room used by the full-width layout. Expressive
    // (icon beside label) layouts keep the compact 40dp pill that already has
    // sufficient room inside the shell.
    val pillHeightPx = with(density) {
        val idealPillHeight = 40.dp.roundToPx()
        if (useSharedLiquidGlassPill && !useExpressivePill) {
            selectedBounds?.size?.height?.let { itemHeightPx ->
                resolveBottomNavInsetPillHeight(
                    itemHeightPx = itemHeightPx,
                    maxPillHeightPx = 56.dp.roundToPx(),
                    verticalInsetPx = 4.dp.roundToPx(),
                )
            } ?: idealPillHeight
        } else {
            idealPillHeight
        }
    }
    // Use the same relative magnification as the 56dp BiliPai indicator: the
    // compact 40dp expressive pill grows to about 56dp rather than nearly
    // doubling to 78dp. The growth happens while the pill is in motion and may
    // cross the bar edge; the resting capsule stays inside the shell.
    val pillMagnifyScale = resolveBottomNavMagnifyScale()
    // Center the capsule on the selected item (not anchored to its top), so it
    // stays symmetric for any bar height.
    val targetIndicatorWidth = dragIndicatorWidthPx ?: selectedBounds?.size?.width ?: 0
    val snappedIndicatorOffset = selectedBounds?.let {
        IntOffset(
            it.offset.x,
            it.offset.y + (it.size.height - pillHeightPx) / 2,
        )
    } ?: IntOffset.Zero
    val targetIndicatorOffset = snappedIndicatorOffset.copy(
        x = resolveBottomNavDragIndicatorX(
            pointerX = settleMotion?.let {
                interpolateBottomNavSettleX(it.startCenterX, it.targetCenterX, settleProgress)
            } ?: dragIndicatorCenterX,
            indicatorWidth = targetIndicatorWidth,
            containerWidth = containerSize.width,
            snappedOffsetX = snappedIndicatorOffset.x,
        ),
    )
    val targetIndicatorSize = if (targetIndicatorWidth > 0) {
        IntSize(targetIndicatorWidth, pillHeightPx)
    } else {
        IntSize.Zero
    }
    val isIndicatorDirectlyPositioned = dragIndicatorCenterX != null || settleMotion != null
    val (indicatorOffset, indicatorSize) = rememberFloatingNavIndicatorGeometry(
        displayedSelectedItemId = displayedSelectedItemId,
        targetIndicatorOffset = targetIndicatorOffset,
        targetIndicatorSize = targetIndicatorSize,
        containerWidthPx = containerSize.width,
        isDirectlyPositioned = isIndicatorDirectlyPositioned,
        snapOnContainerResize = snapIndicatorOnResize,
        labelPrefix = "bottomNavGlassPill",
    )
    val pillEffectProgressProvider = remember(pillSelectPulse, pillPressProgress) {
        { maxOf(pillSelectPulse.value, pillPressProgress.value) }
    }
    val navigationShellBackdrop = rememberBottomNavShellBackdrop(
        pressProgress = pillEffectProgressProvider,
        indicatorOffset = indicatorOffset,
        indicatorSize = indicatorSize,
    )
    val navigationContentBackdrop = rememberLayerBackdrop()
    val indicatorBackdrop = if (useSharedLiquidGlassPill && backdrop != null &&
        currentGlassSurfaceRoute(backdrop, GlassComponentRole.BottomBar) == GlassSurfaceRoute.Live
    ) {
        rememberCombinedBackdrop(backdrop, navigationShellBackdrop, navigationContentBackdrop)
    } else {
        null
    }
    Box(
        modifier = modifier
            .onGloballyPositioned { coordinates ->
                containerPositionInRoot = coordinates.positionInRoot()
                containerSize = coordinates.size
            },
        contentAlignment = Alignment.Center,
    ) {
        MainNavBottomContainer(
            modifier = Modifier.matchParentSize(),
            style = barStyle,
            shape = barShape,
            shellBackdrop = navigationShellBackdrop.takeIf { indicatorBackdrop != null },
        ) {}
        if (useSharedLiquidGlassPill && targetIndicatorSize != IntSize.Zero) {
            Box(
                modifier = Modifier
                    // positionInRoot and pointer input are both relative to the physical left edge.
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset { indicatorOffset }
                    .size(
                        width = with(density) { indicatorSize.width.toDp() },
                        height = with(density) { indicatorSize.height.toDp() },
                    )
                    .graphicsLayer {
                        clip = false
                    }
                    .zIndex(2f)
                    .mainNavBackdrop(
                        shape = NavIndicatorCapsuleShape,
                        enabled = indicatorBackdrop != null,
                        backdrop = indicatorBackdrop,
                        selectionTint = pillSelectionTint,
                        pressProgress = pillEffectProgressProvider,
                        magnifyScale = pillMagnifyScale,
                    ),
            )
        }
        Row(
            modifier = Modifier
                .then(if (fillAvailableWidth) Modifier.fillMaxWidth() else Modifier)
                .align(Alignment.Center)
                .padding(horizontal = horizontalPadding)
                .layerBackdrop(navigationContentBackdrop),
            horizontalArrangement = if (fillAvailableWidth) {
                Arrangement.SpaceEvenly
            } else {
                Arrangement.spacedBy(itemSpacing, Alignment.CenterHorizontally)
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        items.forEach { item ->
            val isSelected = displayedSelectedItemId == item.id
            val interactionSource = remember(item.id) { MutableInteractionSource() }
            val iconOffsetY by androidx.compose.animation.core.animateDpAsState(
                targetValue = if (isSelected && !useExpressivePill) (-3).dp else 0.dp,
            )
            val contentColor = if (isSelected) {
                selectedContentColor
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val useLiquidGlassPill = isSelected && capsuleEnabled && useExpressivePill && isIosStyle
            val selectedContainerColor = if (isSelected && capsuleEnabled && useExpressivePill && !isIosStyle) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                Color.Transparent
            }
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                val itemModifier = Modifier
                    .widthIn(min = 48.dp)
                    .onGloballyPositioned { coordinates ->
                        if (useSharedLiquidGlassPill) {
                            val position = coordinates.positionInRoot() - containerPositionInRoot
                            itemBounds[item.id] = NavItemBounds(
                                itemId = item.id,
                                offset = IntOffset(position.x.roundToInt(), position.y.roundToInt()),
                                size = IntSize(coordinates.size.width, coordinates.size.height),
                            )
                        }
                    }
                    .pointerInput(useSharedLiquidGlassPill, item.id) {
                        if (useSharedLiquidGlassPill) {
                            var pointerX = 0f
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    settleMotion = null
                                    val itemOffset = itemBounds[item.id]?.offset?.x?.toFloat() ?: 0f
                                    // detectDragGestures reports startOffset in the item's
                                    // local coordinates; convert it to the shared row space
                                    // before comparing against sibling bounds.
                                    pointerX = itemOffset + startOffset.x
                                    dragIndicatorCenterX = pointerX
                                    dragIndicatorWidthPx = itemBounds[item.id]?.size?.width
                                    dragPreviewItemId = item.id
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    pointerX += dragAmount.x
                                    dragIndicatorCenterX = pointerX
                                    val targetItemId = itemBounds
                                        .values
                                        .firstOrNull { it.containsHorizontal(pointerX) }
                                        ?.itemId
                                    if (targetItemId != null) {
                                        dragPreviewItemId = targetItemId
                                    }
                                },
                                onDragCancel = {
                                    settleMotion = null
                                    dragIndicatorCenterX = null
                                    dragIndicatorWidthPx = null
                                    dragPreviewItemId = null
                                },
                                onDragEnd = {
                                    val targetItemId = dragPreviewItemId
                                    val targetBounds = targetItemId?.let(itemBounds::get)
                                    if (targetItemId != null && targetBounds != null) {
                                        settleMotion = BottomNavSettleMotion(
                                            startCenterX = pointerX,
                                            targetCenterX = targetBounds.offset.x + targetBounds.size.width / 2f,
                                        )
                                    }
                                    if (targetItemId != null && targetItemId != currentSelectedItemId) {
                                        justReleasedFromDrag = true
                                        currentOnItemSelected(targetItemId)
                                    }
                                    if (targetBounds == null) {
                                        dragIndicatorCenterX = null
                                        dragIndicatorWidthPx = null
                                        dragPreviewItemId = null
                                    }
                                },
                            )
                        }
                    }
                    .pointerInput(item.id, isSelected, useSharedLiquidGlassPill) {
                        if (!isSelected || !useSharedLiquidGlassPill) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            isPillPressed = true
                            try {
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                } while (event.changes.any { it.pressed })
                            } finally {
                                isPillPressed = false
                            }
                        }
                    }
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = {
                            if (isSelected) {
                                onItemReselected(item.id)
                            } else {
                                clickPulses[item.id] = (clickPulses[item.id] ?: 0) + 1
                                onItemSelected(item.id)
                            }
                        },
                    )
                if (useExpressivePill) {
                    val hasNumberBadge = badges[item.id]?.let { it.isVisible && it.number > 0 } == true
                    Box(
                        modifier = itemModifier
                            .height(48.dp)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .height(40.dp)
                                .widthIn(min = 40.dp)
                                .then(
                                    if (useSharedLiquidGlassPill) {
                                        Modifier
                                    } else {
                                        Modifier
                                            .background(selectedContainerColor, Capsule())
                                            .then(
                                                if (useLiquidGlassPill) {
                                                    Modifier.mainNavBackdrop(
                                                        shape = Capsule(),
                                                        enabled = backdrop != null,
                                                        backdrop = backdrop,
                                                        selectionTint = pillSelectionTint,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .then(
                                                if (useLiquidGlassPill) {
                                                    Modifier.border(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.62f),
                                                        Capsule(),
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            )
                                    },
                                )
                                .padding(horizontal = if (isSelected) 8.dp else 0.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PremiumNavigationIcon(
                                itemId = item.id,
                                isSelected = isSelected,
                                clickPulse = clickPulses[item.id] ?: 0,
                                badge = badges[item.id],
                                contentDescription = stringResource(item.title),
                                selectedTint = selectedContentColor,
                            )
                            AnimatedVisibility(
                                visible = isSelected && showSelectedLabels,
                                enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
                                exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
                            ) {
                                NavigationLabelFontScale {
                                    Text(
                                        text = stringResource(item.title),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontSize = MaterialTheme.typography.labelMedium.fontSize * labelScale,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .padding(start = if (hasNumberBadge) 20.dp else 8.dp)
                                            .then(
                                                labelMaxWidth?.let { Modifier.widthIn(max = it) } ?: Modifier,
                                            ),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                    modifier = Modifier
                        .then(itemModifier.fillMaxHeight())
                        .padding(
                            horizontal = if (isSelected && useSharedLiquidGlassPill) 8.dp else 1.dp,
                            vertical = 6.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(modifier = Modifier.offset(y = iconOffsetY)) {
                        PremiumNavigationIcon(
                            itemId = item.id,
                            isSelected = isSelected,
                            clickPulse = clickPulses[item.id] ?: 0,
                            badge = badges[item.id],
                            contentDescription = stringResource(item.title),
                            selectedTint = selectedContentColor,
                        )
                    }
                    if ((isSelected || labelsAlwaysVisible) && showSelectedLabels) {
                        Spacer(modifier = Modifier.height(0.dp))
                        NavigationLabelFontScale {
                            Text(
                                text = stringResource(item.title),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    }
                }
                }
            }
        }
    }
}
}

/**
 * Full-width floating navigation row (the AndroidLiquidGlass LiquidBottomTabs
 * layout): evenly weighted tabs with 4dp insets and a selected tab wrapped by
 * a 56dp full-tab capsule pill whose glass follows the bottom navigation shell
 * material while idle. With [labelsToTheRight] each tab lays its label beside
 * the icon (the pill arrangement) instead of below it.
 * The selected content may optionally take the sample's blue accent.
 */
@Composable
private fun FullWidthFloatingBottomNavRow(
    items: List<NavItem>,
    selectedItemId: Int,
    badges: Map<Int, BadgeInfo>,
    clickPulses: MutableMap<Int, Int>,
    showSelectedLabels: Boolean,
    labelsAlwaysVisible: Boolean,
    labelsToTheRight: Boolean = false,
    accentOverride: Color? = null,
    snapIndicatorOnResize: Boolean = false,
    capsuleEnabled: Boolean,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    barStyle: GlassStyle,
    barShape: Shape,
    modifier: Modifier = Modifier,
) {
    val backdrop = LocalLiquidGlassBackdrop.current
    val accentColor = accentOverride ?: MaterialTheme.colorScheme.primary
    val pillSelectionTint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    // pointerInput blocks only restart when their keys change, so any parameter
    // they capture (selectedItemId, onItemSelected) goes stale across
    // recompositions. rememberUpdatedState keeps the drag handlers reading the
    // live selection and callback.
    val currentSelectedItemId by rememberUpdatedState(selectedItemId)
    val currentOnItemSelected by rememberUpdatedState(onItemSelected)
    val itemBounds = remember { mutableStateMapOf<Int, NavItemBounds>() }
    var containerPositionInRoot by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var dragPreviewItemId by remember { mutableStateOf<Int?>(null) }
    var dragIndicatorCenterX by remember { mutableStateOf<Float?>(null) }
    var dragIndicatorWidthPx by remember { mutableStateOf<Int?>(null) }
    var settleMotion by remember { mutableStateOf<BottomNavSettleMotion?>(null) }
    val settleProgress by animateFloatAsState(
        targetValue = if (settleMotion == null) 0f else 1f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "bottomNavFullWidthPillSettleProgress",
    )
    LaunchedEffect(settleMotion, settleProgress) {
        val motion = settleMotion ?: return@LaunchedEffect
        if (settleProgress >= 0.999f) {
            dragPreviewItemId = null
            dragIndicatorCenterX = null
            delay(180)
            if (settleMotion == motion) {
                settleMotion = null
                dragIndicatorWidthPx = null
            }
        }
    }
    var isPillPressed by remember { mutableStateOf(false) }
    val isPillActive = isPillPressed || dragPreviewItemId != null
    val pillPressProgress = remember { Animatable(0f) }
    LaunchedEffect(isPillActive) {
        pillPressProgress.animateTo(
            targetValue = if (isPillActive) 1f else 0f,
            animationSpec = tween(if (isPillActive) 90 else 160),
        )
    }
    // Selection "magnet magnify" mirroring the LiquidBottomTabs sample: the pill
    // swells while flying to the new tab, then settles on arrival. The transient
    // growth is allowed to cross the bar edge; only the resting capsule below is
    // kept inside the nav shell.
    val pillSelectPulse = remember { Animatable(0f) }
    var hasInitialSelection by remember { mutableStateOf(false) }
    var justReleasedFromDrag by remember { mutableStateOf(false) }
    LaunchedEffect(selectedItemId) {
        if (!hasInitialSelection) {
            hasInitialSelection = true
            return@LaunchedEffect
        }
        if (justReleasedFromDrag) {
            justReleasedFromDrag = false
            return@LaunchedEffect
        }
        pillSelectPulse.snapTo(0f)
        pillSelectPulse.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 400
                0f at 0
                1f at 200 using FastOutSlowInEasing
                0f at 400 using FastOutSlowInEasing
            },
        )
    }
    val displayedSelectedItemId = dragPreviewItemId ?: selectedItemId
    val selectedBounds = itemBounds[displayedSelectedItemId]
    val density = LocalDensity.current
    // The pill is 56dp tall at the sample's 64dp bar (64dp minus the 4dp inset
    // on each side) and spans the selected tab's full content width. Smaller
    // floating bars (the height slider goes down to 48dp -> a 52dp bar) shrink
    // the resting pill to the tab's measured content height so the capsule
    // never overflows the navigation shell edges.
    val restingPillHeightPx = with(density) { 56.dp.roundToPx() }
    val pillHeightPx = resolveBottomNavFullWidthPillHeight(
        tabContentHeightPx = selectedBounds?.size?.height ?: 0,
        idealPillHeightPx = restingPillHeightPx,
    )
    // Motion magnification keeps the full BiliPai amplitude (it may cross the
    // bar while flying between tabs); the resting capsule stays in bounds.
    val pillMagnifyScale = resolveBottomNavMagnifyScale()
    val targetIndicatorWidth = dragIndicatorWidthPx ?: selectedBounds?.size?.width ?: 0
    val snappedIndicatorOffset = selectedBounds?.let {
        IntOffset(
            it.offset.x,
            it.offset.y + (it.size.height - pillHeightPx) / 2,
        )
    } ?: IntOffset.Zero
    val targetIndicatorOffset = snappedIndicatorOffset.copy(
        x = resolveBottomNavDragIndicatorX(
            pointerX = settleMotion?.let {
                interpolateBottomNavSettleX(it.startCenterX, it.targetCenterX, settleProgress)
            } ?: dragIndicatorCenterX,
            indicatorWidth = targetIndicatorWidth,
            containerWidth = containerSize.width,
            snappedOffsetX = snappedIndicatorOffset.x,
        ),
    )
    val targetIndicatorSize = if (targetIndicatorWidth > 0) {
        IntSize(targetIndicatorWidth, pillHeightPx)
    } else {
        IntSize.Zero
    }
    val isIndicatorDirectlyPositioned = dragIndicatorCenterX != null || settleMotion != null
    val (indicatorOffset, indicatorSize) = rememberFloatingNavIndicatorGeometry(
        displayedSelectedItemId = displayedSelectedItemId,
        targetIndicatorOffset = targetIndicatorOffset,
        targetIndicatorSize = targetIndicatorSize,
        containerWidthPx = containerSize.width,
        isDirectlyPositioned = isIndicatorDirectlyPositioned,
        snapOnContainerResize = snapIndicatorOnResize,
        labelPrefix = "bottomNavFullWidthGlassPill",
    )
    val pillEffectProgressProvider = remember(pillSelectPulse, pillPressProgress) {
        { maxOf(pillSelectPulse.value, pillPressProgress.value) }
    }
    val navigationShellBackdrop = rememberBottomNavShellBackdrop(
        pressProgress = pillEffectProgressProvider,
        indicatorOffset = indicatorOffset,
        indicatorSize = indicatorSize,
    )
    val navigationContentBackdrop = rememberLayerBackdrop()
    val indicatorBackdrop = if (capsuleEnabled && backdrop != null &&
        currentGlassSurfaceRoute(backdrop, GlassComponentRole.BottomBar) == GlassSurfaceRoute.Live
    ) {
        rememberCombinedBackdrop(backdrop, navigationShellBackdrop, navigationContentBackdrop)
    } else {
        null
    }
    Box(
        modifier = modifier.onGloballyPositioned { coordinates ->
            containerPositionInRoot = coordinates.positionInRoot()
            containerSize = coordinates.size
        },
        contentAlignment = Alignment.Center,
    ) {
        MainNavBottomContainer(
            modifier = Modifier.matchParentSize(),
            style = barStyle,
            shape = barShape,
            shellBackdrop = navigationShellBackdrop.takeIf { indicatorBackdrop != null },
        ) {}
        if (capsuleEnabled && targetIndicatorSize != IntSize.Zero) {
            Box(
                modifier = Modifier
                    // positionInRoot and pointer input are both relative to the physical left edge.
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset { indicatorOffset }
                    .size(
                        width = with(density) { indicatorSize.width.toDp() },
                        height = with(density) { indicatorSize.height.toDp() },
                    )
                    .graphicsLayer {
                        clip = false
                    }
                    .zIndex(2f)
                    .mainNavBackdrop(
                        shape = NavIndicatorCapsuleShape,
                        enabled = indicatorBackdrop != null,
                        backdrop = indicatorBackdrop,
                        selectionTint = pillSelectionTint,
                        pressProgress = pillEffectProgressProvider,
                        magnifyScale = pillMagnifyScale,
                    ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .layerBackdrop(navigationContentBackdrop),
            horizontalArrangement = Arrangement.spacedBy(0.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val isSelected = displayedSelectedItemId == item.id
                val contentColor = if (isSelected) {
                    accentColor
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    val itemModifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .onGloballyPositioned { coordinates ->
                            if (capsuleEnabled) {
                                val position = coordinates.positionInRoot() - containerPositionInRoot
                                itemBounds[item.id] = NavItemBounds(
                                    itemId = item.id,
                                    offset = IntOffset(position.x.roundToInt(), position.y.roundToInt()),
                                    size = IntSize(coordinates.size.width, coordinates.size.height),
                                )
                            }
                        }
                        .pointerInput(items, item.id) {
                            if (!capsuleEnabled) return@pointerInput
                            var pointerX = 0f
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    settleMotion = null
                                    val itemOffset = itemBounds[item.id]?.offset?.x?.toFloat() ?: 0f
                                    pointerX = itemOffset + startOffset.x
                                    dragIndicatorCenterX = pointerX
                                    dragIndicatorWidthPx = itemBounds[item.id]?.size?.width
                                    dragPreviewItemId = item.id
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    pointerX += dragAmount.x
                                    dragIndicatorCenterX = pointerX
                                    val targetItemId = itemBounds
                                        .values
                                        .firstOrNull { it.containsHorizontal(pointerX) }
                                        ?.itemId
                                    if (targetItemId != null) {
                                        dragPreviewItemId = targetItemId
                                    }
                                },
                                onDragCancel = {
                                    settleMotion = null
                                    dragIndicatorCenterX = null
                                    dragIndicatorWidthPx = null
                                    dragPreviewItemId = null
                                },
                                onDragEnd = {
                                    val targetItemId = dragPreviewItemId
                                    val targetBounds = targetItemId?.let(itemBounds::get)
                                    if (targetItemId != null && targetBounds != null) {
                                        settleMotion = BottomNavSettleMotion(
                                            startCenterX = pointerX,
                                            targetCenterX = targetBounds.offset.x + targetBounds.size.width / 2f,
                                        )
                                    }
                                    if (targetItemId != null && targetItemId != currentSelectedItemId) {
                                        justReleasedFromDrag = true
                                        currentOnItemSelected(targetItemId)
                                    }
                                    if (targetBounds == null) {
                                        dragIndicatorCenterX = null
                                        dragIndicatorWidthPx = null
                                        dragPreviewItemId = null
                                    }
                                },
                            )
                        }
                        .pointerInput(item.id, isSelected, capsuleEnabled) {
                            if (!isSelected || !capsuleEnabled) return@pointerInput
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                isPillPressed = true
                                try {
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    isPillPressed = false
                                }
                            }
                        }
                        .clickable(
                            interactionSource = remember(item.id) { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (isSelected) {
                                    onItemReselected(item.id)
                                } else {
                                    clickPulses[item.id] = (clickPulses[item.id] ?: 0) + 1
                                    onItemSelected(item.id)
                                }
                            },
                        )
                    if (labelsToTheRight) {
                        Row(
                            modifier = itemModifier,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PremiumNavigationIcon(
                                itemId = item.id,
                                isSelected = isSelected,
                                clickPulse = clickPulses[item.id] ?: 0,
                                badge = badges[item.id],
                                contentDescription = stringResource(item.title),
                                selectedTint = accentColor,
                            )
                            // Pill arrangement shows its label beside the selected
                            // icon only (mirrors the compact pill behaviour).
                            if (showSelectedLabels && isSelected) {
                                Text(
                                    text = stringResource(item.title),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 72.dp),
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = itemModifier,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PremiumNavigationIcon(
                                itemId = item.id,
                                isSelected = isSelected,
                                clickPulse = clickPulses[item.id] ?: 0,
                                badge = badges[item.id],
                                contentDescription = stringResource(item.title),
                                selectedTint = accentColor,
                            )
                            // The sample always keeps every tab label visible; expose
                            // that via the "always show labels" toggle (fall back to
                            // the selected-only label when it is off).
                            if (showSelectedLabels && (isSelected || labelsAlwaysVisible)) {
                                Text(
                                    text = stringResource(item.title),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class NavItemBounds(
    val itemId: Int,
    val offset: IntOffset,
    val size: IntSize,
) {
    fun containsHorizontal(positionX: Float): Boolean =
        positionX >= offset.x && positionX <= offset.x + size.width
}

@Composable
private fun PremiumNavigationIcon(
    itemId: Int,
    isSelected: Boolean,
    clickPulse: Int,
    badge: BadgeInfo?,
    contentDescription: String,
    selectedTint: Color? = null,
) {
    BadgedBox(
        modifier = Modifier.wrapContentSize(unbounded = true),
        badge = {
            if (badge?.isVisible == true) {
                if (badge.number > 0) {
                    Badge(
                        modifier = Modifier
                            .heightIn(min = 16.dp)
                            .widthIn(min = 24.dp),
                    ) {
                        Text(
                            text = formatBottomNavBadgeNumber(badge.number),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                } else {
                    Badge()
                }
            }
        },
    ) {
        AnimatedNavigationIcon(
            itemId = itemId,
            isSelected = isSelected,
            clickPulse = clickPulse,
            contentDescription = contentDescription,
            selectedTint = selectedTint,
        )
    }
}

internal fun formatBottomNavBadgeNumber(number: Int): String = when {
    number > 999 -> "999+"
    number > 0 -> number.toString()
    else -> ""
}

@Composable
private fun AnimatedNavigationIcon(
    itemId: Int,
    isSelected: Boolean,
    clickPulse: Int,
    contentDescription: String,
    selectedTint: Color? = null,
) {
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val animatedResId = remember(itemId) { navEnterAnimationResId(itemId) }
    val staticResId = remember(itemId, isSelected) { premiumIconResId(itemId, isSelected) }
    val enterAnimationResId = if (isSelected && clickPulse > 0) animatedResId else null
    val tint = lerp(
        MaterialTheme.colorScheme.onSurfaceVariant,
        selectedTint ?: if (isIosStyle) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
        if (isSelected) 1f else 0f,
    )

    if (enterAnimationResId != null) {
        key(clickPulse) {
            AndroidView(
                modifier = Modifier.size(24.dp),
                factory = { context ->
                    android.widget.ImageView(context).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER
                        setColorFilter(tint.toArgb())
                        this.contentDescription = contentDescription
                    }
                },
                update = { view ->
                    view.contentDescription = contentDescription
                    view.setColorFilter(tint.toArgb())
                    view.setImageDrawable(ContextCompat.getDrawable(view.context, enterAnimationResId)?.mutate())
                    (view.drawable as? android.graphics.drawable.Animatable)?.start()
                },
            )
        }
    } else {
        Icon(
            painter = painterResource(staticResId),
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp),
        )
    }
}

internal fun premiumIconResId(itemId: Int, isSelected: Boolean): Int {
    return when (itemId) {
        R.id.nav_home -> if (isSelected) R.drawable.ic_home_filled else R.drawable.ic_home
        R.id.nav_history -> R.drawable.ic_history
        R.id.nav_favorites -> if (isSelected) R.drawable.ic_heart else R.drawable.ic_heart_outline
        R.id.nav_explore -> if (isSelected) R.drawable.ic_explore_checked else R.drawable.ic_explore_normal
        R.id.nav_discover -> if (isSelected) R.drawable.ic_bangumi else R.drawable.ic_bangumi_outline
        R.id.nav_suggestions -> if (isSelected) R.drawable.ic_suggestion_checked else R.drawable.ic_suggestion
        R.id.nav_feed -> R.drawable.ic_feed
        R.id.nav_updated -> if (isSelected) R.drawable.ic_updated_checked else R.drawable.ic_updated
        R.id.nav_bookmarks -> if (isSelected) R.drawable.ic_bookmark_checked else R.drawable.ic_bookmark
        R.id.nav_local -> if (isSelected) R.drawable.ic_storage_checked else R.drawable.ic_storage
        R.id.nav_records -> R.drawable.ic_history
        R.id.nav_settings -> R.drawable.ic_settings
        else -> R.drawable.ic_home // fallback
    }
}

private fun navEnterAnimationResId(itemId: Int): Int? {
    return when (itemId) {
        R.id.nav_home -> R.drawable.avd_home_enter
        R.id.nav_history -> R.drawable.avd_history_enter
        R.id.nav_feed -> R.drawable.avd_feed_enter
        R.id.nav_explore -> R.drawable.avd_explore_enter
        R.id.nav_favorites -> R.drawable.avd_favourites_enter
        else -> null
    }
}

/**
 * The bar has a fixed height and its tab labels are a single line, so at a 2x system font they were clipped to the top
 * half of their glyphs. Labels follow the system font up to this cap, like the platform's own navigation bar; the rest
 * of the screen keeps scaling.
 */
private const val NavigationLabelMaxFontScale = 1.3f

internal fun navigationLabelFontScale(systemFontScale: Float): Float =
    systemFontScale.coerceAtMost(NavigationLabelMaxFontScale)

@Composable
private fun NavigationLabelFontScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val capped = navigationLabelFontScale(density.fontScale)
    if (capped == density.fontScale) {
        content()
    } else {
        CompositionLocalProvider(LocalDensity provides Density(density.density, capped)) { content() }
    }
}
