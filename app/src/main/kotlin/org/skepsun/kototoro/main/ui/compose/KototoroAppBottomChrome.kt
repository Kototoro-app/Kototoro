package org.skepsun.kototoro.main.ui.compose


import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import org.skepsun.kototoro.list.ui.compose.GlassSelectionMotion
import org.skepsun.kototoro.list.ui.compose.GlassSelectionToolbar
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.edition.LocalUiEditionPolicy
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import org.skepsun.kototoro.core.ui.widgets.BottomNavState
import org.skepsun.kototoro.core.ui.widgets.KototoroBottomNav
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.core.ui.glass.rememberGlassControlPressIndication
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.Icon
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import coil3.compose.rememberAsyncImagePainter
import androidx.compose.ui.tooling.preview.Preview
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.continuebar.resolveContinueBarHideExtraOffsetPx
import org.skepsun.kototoro.main.ui.compose.tv.TvNavigationRail
import kotlin.math.roundToInt

/** Keeps the button's icon readable over any cover. */
internal const val ContinueReadingCoverScrimAlpha = 0.38f

@Composable
internal fun ContinueReadingFab(
    onClick: () -> Unit,
    action: MainResumeAction,
    coverModel: Any?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    onClickLabel: String? = null,
) {
    val isIosStyle = LocalInterfaceStyle.current == InterfaceStyle.IOS
    val hasCover = coverModel != null
    if (isIosStyle) {
        val pressIndication = rememberGlassControlPressIndication(
            componentRole = GlassComponentRole.Surface,
        )
        GlassSurface(
            modifier = modifier.size(size),
            shape = CircleShape,
            style = GlassDefaults.regularStyle(),
            componentRole = GlassComponentRole.Surface,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = pressIndication,
                        role = Role.Button,
                        onClickLabel = onClickLabel,
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                ResumeActionArtwork(
                    action = action,
                    coverModel = coverModel,
                    fallbackIconTint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    } else {
        Surface(
            onClick = onClick,
            // Only names the action; the surface below brings the action itself.
            modifier = modifier.size(size).semantics { onClick(label = onClickLabel, action = null) },
            shape = CircleShape,
            color = if (hasCover) Color.Transparent else MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shadowElevation = 6.dp,
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ResumeActionArtwork(
                    action = action,
                    coverModel = coverModel,
                    fallbackIconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun BoxScope.ResumeActionArtwork(
    action: MainResumeAction,
    coverModel: Any?,
    fallbackIconTint: Color,
) {
    val hasCover = coverModel != null
    if (hasCover) {
        Image(
            painter = rememberAsyncImagePainter(coverModel),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = ContinueReadingCoverScrimAlpha)),
        )
    }
    Icon(
        painter = painterResource(action.iconRes),
        contentDescription = stringResource(action.contentDescriptionRes),
        tint = if (hasCover) Color.White else fallbackIconTint,
        modifier = Modifier.align(Alignment.Center),
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun BoxScope.MainBottomChrome(
    selectionMotion: GlassSelectionMotion,
    reducedMotion: Boolean,
    isLandscapeNavigation: Boolean,
    isNavBarOnLeft: Boolean,
    isTabletNavLabelsVisible: Boolean,
    isLayeredSurface: Boolean,
    chromeSharedTransitionScope: SharedTransitionScope?,
    heroTransitionInProgress: Boolean,
    isDetailsChromeTransitionPending: Boolean,
    glassOriginChromeActive: Boolean = false,
    // Lambda, not a Float: chatty scroll offsets must be read in the layout phase below, never in
    // composition of the caller (which wraps the whole shell).
    effectiveBottomNavOffset: () -> Float,
    shouldPlacePortraitNav: () -> Boolean = { true },
    onLandscapeRailInteractingChange: (Boolean) -> Unit,
    onBottomNavHeightMeasured: (Int) -> Unit,
    navStateFlow: StateFlow<BottomNavState>,
    onItemSelected: (Int) -> Unit,
    onItemReselected: (Int) -> Unit,
    isResumeEnabled: Boolean,
    onResumeClick: () -> Unit,
    resumeAction: MainResumeAction,
    railHeaderContent: (@Composable () -> Unit)?,
    railActionsContent: (@Composable () -> Unit)? = null,
    adjacentAction: (@Composable () -> Unit)?,
    floatingContinueBar: IosFloatingContinueBarData? = null,
    floatingContinueBarCollapseProgress: (() -> Float)? = null,
    floatingContinueBarModifier: Modifier = Modifier,
    bottomNavHeightPx: Int = 0,
    expandedContinueBarHeightPx: Float = 0f,
    expandedContinueBarGapPx: Float = 0f,
    pureSearchClick: (() -> Unit)? = null,
    pureSearchAnchorBoundsChanged: ((Rect) -> Unit)? = null,
    pureSplitContinueBar: PureSplitContinueBarData? = null,
    pureBottomChromeCollapseProgress: (() -> Float)? = null,
    pureBottomChromeMinimized: Boolean = false,
    onPureBottomChromeExpand: (() -> Unit)? = null,
    appSettings: AppSettings? = null,
) {
    val isTvPresentation = LocalUiPresentationConfig.current.isTv
    val uiPolicy = LocalUiEditionPolicy.current
    val usePureBottomChrome = uiPolicy.useFourTabWithDetachedSearch && !isTvPresentation
    val glassMotion = LocalGlassDetailsMotion.current
    val fadeOriginBottomChrome = glassOriginChromeActive && glassMotion != null && !glassMotion.reduced
    val suppressChromeInput = fadeOriginBottomChrome || selectionMotion.active
    val usesMorphingContinueBar = floatingContinueBar != null && floatingContinueBarCollapseProgress != null
    // Always attached, so that a press already held when the suppression starts is cancelled too.
    // One instance that reads the state itself, so a change does not recompose the navigation bar.
    val currentSuppressChromeInput by rememberUpdatedState(suppressChromeInput)
    val floatingSurfaceInput = remember { Modifier.suppressTransitionInput { currentSuppressChromeInput } }
    // Keep the measured nav and its resume controller alive. Sequence the two surfaces through
    // the same edge so their shadows never intersect and no alpha layer clips the glass.
    selectionMotion.toolbar?.let { toolbar ->
        GlassSelectionToolbar(toolbar, selectionMotion, reducedMotion = reducedMotion)
    }
    OriginChromeVisibilityHost(isVisible = {
        selectionMotion.navigationHiddenFraction < 1f && (isLandscapeNavigation || shouldPlacePortraitNav())
    }) {
        Box(
            modifier = Modifier
                .align(
                    when {
                        !isLandscapeNavigation -> Alignment.BottomCenter
                        isTvPresentation -> Alignment.CenterStart
                        // The vertical bar follows the hardware edge, not the layout direction.
                        isNavBarOnLeft -> AbsoluteAlignment.CenterLeft
                        else -> AbsoluteAlignment.CenterRight
                    },
                )
                .renderChromeInSharedTransitionOverlay(
                    sharedTransitionScope = chromeSharedTransitionScope,
                    zIndexInOverlay = 1f,
                    renderInOverlay = {
                        !fadeOriginBottomChrome && (heroTransitionInProgress || isDetailsChromeTransitionPending)
                    },
                )
                .then(
                    // An attached pointer node is hit across its whole bounds even while it lets
                    // events through, which hides the list underneath from hit testing. Two docks keep
                    // their expanded height when collapsed: the surfaces of the morphing continue bar
                    // carry the node themselves, and Pure's dock only gets it while blocking.
                    if (usesMorphingContinueBar ||
                        (usePureBottomChrome && !isLandscapeNavigation && !suppressChromeInput)
                    ) {
                        Modifier
                    } else {
                        Modifier.suppressTransitionInput(suppressChromeInput)
                    },
                )
                .graphicsLayer {
                    val hide = selectionMotion.navigationHiddenFraction
                    if (isLandscapeNavigation) {
                        translationX = (if (isNavBarOnLeft) -1 else 1) * hide * (size.width + 24.dp.toPx())
                    } else translationY = hide * (size.height + 24.dp.toPx())
                }
                .graphicsLayer {
                    if (fadeOriginBottomChrome) {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = GlassDetailsMotion.originChromeAlpha(glassMotion.revealMillis?.value ?: 0f)
                    } else {
                        compositingStrategy = CompositingStrategy.Auto
                        alpha = 1f
                    }
                }
                .then(
                    if (isLandscapeNavigation) {
                        Modifier.pointerInteropFilter { event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> onLandscapeRailInteractingChange(true)
                                MotionEvent.ACTION_UP,
                                MotionEvent.ACTION_CANCEL -> onLandscapeRailInteractingChange(false)
                            }
                            false
                        }
                    } else {
                        Modifier
                    }
                )
                .offset {
                    val offsetPx = effectiveBottomNavOffset()
                    if (isLandscapeNavigation) {
                        val towardsEdge = if (isTvPresentation || isNavBarOnLeft) -1 else 1
                        androidx.compose.ui.unit.IntOffset((towardsEdge * offsetPx).toInt(), 0)
                    } else {
                        val collapseProgressProvider = floatingContinueBarCollapseProgress
                        val extraHidePx = if (floatingContinueBar != null && collapseProgressProvider != null) {
                            resolveContinueBarHideExtraOffsetPx(
                                bottomNavOffsetPx = offsetPx,
                                bottomNavHeightPx = bottomNavHeightPx.toFloat(),
                                collapseProgress = collapseProgressProvider(),
                                expandedBarHeightPx = expandedContinueBarHeightPx,
                                barNavGapPx = expandedContinueBarGapPx,
                            )
                        } else {
                            0f
                        }
                        androidx.compose.ui.unit.IntOffset(0, (offsetPx + extraHidePx).roundToInt())
                    }
                }
                .then(
                    if (usesMorphingContinueBar || (usePureBottomChrome && !isLandscapeNavigation)) {
                        Modifier
                    } else {
                        Modifier.onGloballyPositioned { coords ->
                            val measuredDimensionPx = if (isLandscapeNavigation) coords.size.width else coords.size.height
                            onBottomNavHeightMeasured(measuredDimensionPx)
                        }
                    },
                ),
        ) {
            val bottomNavContent: @Composable () -> Unit = {
                if (isTvPresentation) {
                    TvNavigationRail(
                        state = navStateFlow,
                        onItemSelected = onItemSelected,
                        onItemReselected = onItemReselected,
                        railHeaderContent = railHeaderContent,
                        showContinueReadingButton = isResumeEnabled,
                        onContinueReadingClick = onResumeClick,
                        continueReadingIconRes = resumeAction.iconRes,
                        continueReadingContentDescriptionRes = resumeAction.contentDescriptionRes,
                    )
                } else if (usePureBottomChrome) {
                    if (isLandscapeNavigation) {
                        PureNavigationRail(
                            state = navStateFlow,
                            onItemSelected = onItemSelected,
                            onItemReselected = onItemReselected,
                            onSearchClick = pureSearchClick ?: {},
                            onSearchAnchorBoundsChanged = pureSearchAnchorBoundsChanged ?: {},
                            isBarOnLeft = isNavBarOnLeft,
                            showLabels = isTabletNavLabelsVisible,
                            actions = railActionsContent,
                            accessory = adjacentAction,
                        )
                    } else {
                        PureFloatingBottomBar(
                            state = navStateFlow,
                            onItemSelected = onItemSelected,
                            onItemReselected = onItemReselected,
                            onSearchClick = pureSearchClick ?: {},
                            onSearchAnchorBoundsChanged = pureSearchAnchorBoundsChanged ?: {},
                            onNavBarHeightMeasured = onBottomNavHeightMeasured,
                            collapseProgressProvider = pureBottomChromeCollapseProgress ?: { 0f },
                            isMinimized = pureBottomChromeMinimized,
                            onExpandFromMinimized = onPureBottomChromeExpand ?: {},
                            continueBar = pureSplitContinueBar,
                            appSettings = appSettings,
                        )
                    }
                } else {
                    KototoroBottomNav(
                        railActionsContent = railActionsContent,
                        state = navStateFlow,
                        onItemSelected = onItemSelected,
                        onItemReselected = onItemReselected,
                        railHeaderContent = railHeaderContent,
                        adjacentAction = adjacentAction,
                        floatingAccessory = floatingContinueBar?.let { barData ->
                            { collapseProgressProvider, expandedBarWidthPxProvider ->
                                IosFloatingContinueBar(
                                    data = barData,
                                    collapseProgressProvider = collapseProgressProvider,
                                    expandedBarWidthPxProvider = expandedBarWidthPxProvider,
                                    modifier = Modifier.fillMaxSize().then(floatingContinueBarModifier),
                                )
                            }
                        },
                        floatingAccessoryCollapseProgress = floatingContinueBarCollapseProgress,
                        floatingAccessorySurfaceModifier = floatingSurfaceInput,
                        onNavBarHeightMeasured = if (usesMorphingContinueBar) onBottomNavHeightMeasured else null,
                    )
                }
            }
            if (isLayeredSurface && !isLandscapeNavigation && !isTvPresentation && !usePureBottomChrome) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 6.dp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    bottomNavContent()
                }
            } else {
                bottomNavContent()
            }
        }
    }

}

@Preview(showBackground = true)
@Composable
private fun ContinueReadingFabPreview() {
    KototoroTheme {
        ContinueReadingFab(
            onClick = {},
            action = MainResumeAction.READ,
            coverModel = null,
        )
    }
}
