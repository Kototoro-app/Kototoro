package org.skepsun.kototoro.list.ui.compose

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.TabletLayoutClass
import org.skepsun.kototoro.core.ui.adaptive.rememberAndroidTabletLayoutClass
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput
import org.skepsun.kototoro.core.ui.glass.GlassBottomBarContainer
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.GlassTuningParam
import org.skepsun.kototoro.core.ui.glass.GlassTuningScope
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.GlassDropdownMenu
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface

private const val NavigationPhase = .54f

// The shell already reserves the measured rail width. Standalone lists reserve it themselves.
internal data class SelectionRail(val onLeft: Boolean, val width: Dp = 76.dp)

// Reserve a stack, a gap and a full-sized More target below the header. Use the same decision
// for the grid insets, header layout and dock when a split-screen window shrinks.
private val MinimumRailHeight: Dp get() = RailTopClearance + BarHeight * 2 + BarGap + 12.dp

@Composable
internal fun SelectionRail.fittingWindow(): SelectionRail? {
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val height = LocalWindowInfo.current.containerSize.height - safe.getTop(density) - safe.getBottom(density)
    return takeIf { height >= with(density) { MinimumRailHeight.roundToPx() } }
}

internal val LocalSelectionRail = compositionLocalOf<SelectionRail?> { null }
internal val selectionBottomInset: Dp
    @Composable get() = if (LocalSelectionRail.current == null) 84.dp else 0.dp

@Composable
internal fun standaloneSelectionRail(settings: AppSettings): SelectionRail? {
    if (LocalUiPresentationConfig.current.isTv ||
        rememberAndroidTabletLayoutClass(settings) == TabletLayoutClass.COMPACT) return null
    val onLeft by settings.observeAsState(AppSettings.KEY_TABLET_NAV_BAR_LEFT) { isTabletNavBarOnLeft }
    return SelectionRail(onLeft).fittingWindow()
}

@Composable
internal fun Modifier.selectionRailPadding(rail: SelectionRail?) = when {
    // A standalone list has no permanent navigation gutter. Keep the original grid under
    // the finger for the whole initiating drag, then reserve space for the visible rail.
    rail == null || LocalSelectionOverlay.current?.dragging == true -> this
    rail.onLeft -> absolutePadding(left = rail.width)
    else -> absolutePadding(right = rail.width)
}

internal fun selectionExitDuration(scale: Float): Int =
    if (scale <= 0f) 0 else maxOf(330, (300f / scale).roundToInt())

/** Both bars leave on the same frame, before the normal navigation controls return. */
internal class GlassSelectionMotion(
    val toolbar: ContentSelectionTopBarOverrideState?,
    val active: Boolean,
    private val progress: State<Float>,
) {
    // The entrance already has an eased clock. On exit, ease each bar separately
    // so the selection gets a full slide before navigation reaches the same edge.
    val navigationHiddenFraction get() = if (active) (progress.value / NavigationPhase).coerceIn(0f, 1f)
        else progress.value.smoothBetween(0f, NavigationPhase)
    val navigationRestored by derivedStateOf { toolbar == null && navigationHiddenFraction == 0f }
    private val selectionHiddenFraction get() = if (active) {
        ((1f - progress.value) / (1f - NavigationPhase)).coerceIn(0f, 1f)
    } else 1f - progress.value.smoothBetween(NavigationPhase, 1f)

    @Composable
    fun headerModifier(): Modifier {
        // Keep the header available immediately on long press, including its initial pill split.
        val moving by remember(progress) { derivedStateOf { progress.value > 0f } }
        if (active || !moving) return Modifier
        val inset = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
        val leaving = toolbar != null
        return Modifier.suppressTransitionInput(leaving)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                // Keep the clock and battery readable while the controls pass the status bar.
                val mask = Brush.verticalGradient(listOf(Color.Black, Color.Transparent),
                    startY = inset * .72f, endY = inset + 8.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    val hidden = if (leaving) selectionHiddenFraction else navigationHiddenFraction
                    drawRect(mask, alpha = (hidden * 4f).coerceAtMost(1f), blendMode = BlendMode.DstOut)
                }
            }
            .graphicsLayer {
                val hidden = if (leaving) selectionHiddenFraction else navigationHiddenFraction
                translationY = -hidden * (size.height - inset + 12.dp.toPx())
                if (leaving) scaleX = 1f - .07f * hidden
            }
    }

    fun dockModifier(rail: SelectionRail?) = Modifier.suppressTransitionInput(!active).graphicsLayer {
        val hidden = selectionHiddenFraction
        if (rail != null) {
            translationX = (if (rail.onLeft) -1 else 1) * hidden * (size.width + 24.dp.toPx())
            scaleY = 1f - .07f * hidden
        } else {
            translationY = hidden * (size.height + 24.dp.toPx())
            scaleX = 1f - .07f * hidden
        }
    }
}

@Composable
internal fun rememberGlassSelectionMotion(
    selection: ContentSelectionTopBarOverrideState?,
    reduced: Boolean = LocalGlassPrefs.current?.isReducedVisualEffectsEnabled == true,
): GlassSelectionMotion {
    val active = selection?.glass != null
    val scale = currentAnimatorScale()
    val instant = reduced || scale <= 0f
    val progress = animateFloatAsState(if (active) 1f else 0f, when {
        instant -> snap()
        active -> tween(330)
        else -> tween(selectionExitDuration(scale), easing = LinearEasing)
    }, label = "selection chrome")
    val onScreen by remember { derivedStateOf { progress.value > NavigationPhase } }
    var last by remember { mutableStateOf<ContentSelectionTopBarOverrideState?>(null) }
    if (active) SideEffect { last = selection }
    else if (!onScreen || instant) SideEffect { last = null }
    val toolbar = if (active) selection else if (onScreen && !instant) last else null
    return remember(toolbar, active, progress) { GlassSelectionMotion(toolbar, active, progress) }
}

@Composable
internal fun GlassSelectionHeader(state: ContentSelectionTopBarOverrideState, modifier: Modifier) {
    val glass = requireNotNull(state.glass)
    val haptics = LocalHapticFeedback.current
    val reduced = LocalGlassPrefs.current?.isReducedVisualEffectsEnabled == true
    val selectAll = stringResource(R.string.select_all)
    val clearAll = stringResource(R.string.selection_clear_all)
    val selectDescription = state.loadedSelectionCount?.let { stringResource(R.string.select_loaded_entries, it) }
        ?: selectAll
    val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    val labelWidth = remember(measure, selectAll, clearAll, labelStyle) {
        maxOf(measure.measure(selectAll, labelStyle).size.width, measure.measure(clearAll, labelStyle).size.width)
    }
    val longestCount = pluralStringResource(R.plurals.selection_count, glass.totalCount, glass.totalCount)
    val titleStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = 20.sp, letterSpacing = (-.4).sp, fontWeight = FontWeight.Bold,
    )
    val countWidth = remember(measure, longestCount, titleStyle) { measure.measure(longestCount, titleStyle).size.width }
    val count = pluralStringResource(R.plurals.selection_count, state.selectedCount, state.selectedCount)
    val colors = MaterialTheme.colorScheme
    val rail = LocalSelectionRail.current
    val tablet = rail != null
    val closeSize = if (tablet) BarHeight else PillHeight
    val spacing = 12.dp
    val headerPadding = if (rail == null) {
        Modifier.padding(horizontal = 14.dp)
    } else {
        // The close button stays on the physical right, even with a left rail or RTL text.
        val right = if (rail.onLeft) 14.dp else (rail.width - closeSize) / 2
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .absolutePadding(left = 14.dp, right = right)
    }
    BoxWithConstraints(
        modifier.behindSelectionReview().fillMaxWidth().background(Brush.verticalGradient(listOf(
            colors.surface.copy(alpha = .94f), colors.surface.copy(alpha = .82f),
            colors.surface.copy(alpha = .68f), Color.Transparent,
        ))).statusBarsPadding().height(64.dp).then(headerPadding),
    ) {
        // Reserve the pair's width even in the single-action state so the title never jumps.
        val density = LocalDensity.current
        val pillWidth = with(density) { labelWidth.toDp() + 24.dp }.coerceAtLeast(48.dp)
        val spaceForActions = maxWidth - closeSize - spacing * 2 - with(density) { countWidth.toDp() }
        val compact = spaceForActions < 96.dp + SelectionPillGap || density.fontScale > 1.3f
        val close: @Composable () -> Unit = {
            TopBarControlSurface(pressFeedbackEnabled = false) {
                Box(Modifier.size(closeSize).clickable(role = Role.Button) {
                    haptics.performSelectionHapticFeedback()
                    state.onClearSelection()
                }, contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_tts_close), stringResource(R.string.close),
                        Modifier.size(if (tablet) 24.dp else 22.dp), tint = colors.onSurface)
                }
            }
        }
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (tablet) Arrangement.Absolute.spacedBy(spacing) else Arrangement.spacedBy(spacing),
        ) {
            if (!tablet) close()
            Column(Modifier.weight(1f).clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = listOfNotNull(count, glass.category).joinToString(", ")
            }) {
                AnimatedContent(state.selectedCount, transitionSpec = {
                    if (reduced) EnterTransition.None togetherWith ExitTransition.None
                    else (fadeIn(tween(150)) + slideInVertically(tween(150)) { it / 4 }) togetherWith fadeOut(tween(90))
                }, contentAlignment = Alignment.CenterStart, label = "selection count") { n ->
                    val title = if (n == 0 && state.loadedSelectionCount != null) {
                        stringResource(R.string.selection_loaded, glass.totalCount)
                    } else pluralStringResource(R.plurals.selection_count, n, n)
                    Text(if (compact) n.toString() else title, modifier = Modifier.fillMaxWidth(),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurface, style = titleStyle)
                }
                if (!compact && !glass.category.isNullOrBlank()) {
                    Text(glass.category, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = colors.onSurface.copy(alpha = .78f))
                }
            }
            SelectionAllPills(
                selected = state.selectedCount,
                total = glass.totalCount,
                reduced = reduced,
                labelWidth = pillWidth.takeIf { it * 2 + SelectionPillGap <= spaceForActions },
                labelStyle = labelStyle,
                clearLabel = clearAll,
                selectLabel = selectAll,
                selectDescription = selectDescription,
                onClear = {
                    haptics.performSelectionHapticFeedback()
                    state.onDeselectAll()
                },
                onSelect = { state.onActionClick(SelectionAction.SELECT_ALL) },
            )
            if (tablet) close()
        }
    }
}

@Composable
internal fun BoxScope.GlassSelectionToolbar(
    state: ContentSelectionTopBarOverrideState,
    motion: GlassSelectionMotion? = null,
    reducedMotion: Boolean = false,
) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val usableHeight = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding()
        val rail = LocalSelectionRail.current?.takeIf { usableHeight >= MinimumRailHeight }
        SelectionToolbarContent(state, motion, reducedMotion, rail)
    }
}

@Composable
private fun BoxScope.SelectionToolbarContent(
    state: ContentSelectionTopBarOverrideState,
    motion: GlassSelectionMotion?,
    reducedMotion: Boolean,
    rail: SelectionRail?,
) {
    val glass = requireNotNull(state.glass)
    val vertical = rail != null
    val reduced = reducedMotion || LocalGlassPrefs.current?.isReducedVisualEffectsEnabled == true
    val haptics = LocalHapticFeedback.current
    val covers = remember(glass.ids, glass.cards) {
        glass.ids.asSequence().mapNotNull(glass.cards::get).take(3).toList()
    }
    var expanded by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val flight = remember { Animatable(0f) }
    LaunchedEffect(expanded, covers.isEmpty(), reduced) {
        if (covers.isEmpty()) expanded = false
        val target = if (expanded) 1f else 0f
        if (reduced) flight.snapTo(target)
        else flight.animateTo(target, tween(if (expanded) 560 else 405, easing = LinearEasing))
    }
    val reviewing by remember { derivedStateOf { expanded || flight.value > 0f } }
    val overlay = LocalSelectionOverlay.current
    if (reviewing) DisposableEffect(overlay) {
        overlay?.reviewing = true
        onDispose { overlay?.reviewing = false }
    }
    val items = selectionActions(state)
    val tuning = LocalGlassTuning.current
    val toolbarTuning = remember(tuning) {
        val base = tuning ?: emptyGlassTuningState()
        val scope = GlassTuningScope.BOTTOM_BAR
        val blur = GlassTuningParam.BLUR_RADIUS_DP
        base.withValues(mapOf((scope to blur) to base.value(scope, blur).coerceAtLeast(14f)))
    }
    CompositionLocalProvider(LocalGlassTuning provides toolbarTuning) {
        val slide = motion?.dockModifier(rail) ?: Modifier
        val dock = if (rail != null) {
            Modifier.align(if (rail.onLeft) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight)
                .then(slide).safeDrawingPadding().width(rail.width)
        } else {
            Modifier.align(Alignment.BottomCenter).then(slide).navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp).widthIn(max = 414.dp).fillMaxWidth()
        }
        BoxWithConstraints(
            dock.behindSelectionReview().then(if (reviewing) Modifier.clearAndSetSemantics { } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            val hasSelection = state.selectedCount > 0
            val density = LocalDensity.current
            val label = !vertical && maxWidth >= 336.dp * density.fontScale
            val reviewLabel = stringResource(R.string.selection_review)
            val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            val measurer = rememberTextMeasurer()
            val textWidth = remember(label, density, measurer, reviewLabel, style) {
                if (label) with(density) {
                    (measurer.measure(reviewLabel, style).size.width.toDp() + 5.dp).coerceAtMost(76.dp)
                } else 0.dp
            }
            // Keep the rail centered until it would touch the header. In a short window give up
            // the bottom margin, then the chevron, before moving any actions into More.
            val railHeight = (maxHeight - RailTopClearance - 12.dp).coerceIn(0.dp, 288.dp)
            val compactRail = vertical && railHeight < 92.dp + BarGap + 48.dp * 3 + 12.dp
            val reviewExtent = when {
                compactRail -> BarHeight
                vertical -> 92.dp
                else -> 10.dp + 58.dp + textWidth + 20.dp + 12.dp
            }
            val fraction = rememberBarSplit(hasSelection, reduced)
            val frame = selectionBarFrame(fraction)
            val size = if (vertical) {
                val bottom = (maxHeight - RailTopClearance - railHeight).coerceIn(0.dp, RailTopClearance)
                Modifier.padding(top = RailTopClearance, bottom = bottom).size(BarHeight, railHeight)
            } else Modifier.fillMaxWidth().height(BarHeight)
            Box(size, contentAlignment = if (vertical) Alignment.TopCenter else Alignment.CenterStart) {
                SelectionBarGlass(frame, reviewExtent, vertical)
                if (hasSelection || fraction > 0f) {
                    // Keep the outgoing covers for the fade, but drop the review action
                    // immediately when the last selected book is removed.
                    var previous by remember { mutableStateOf(covers) }
                    if (hasSelection) SideEffect { previous = covers }
                    val review = stringResource(R.string.selection_review_description)
                    val opacity = frame.reviewAlpha
                    val button = if (hasSelection && opacity > 0f) {
                        Modifier.semantics { contentDescription = review }
                            .clickable(role = Role.Button, enabled = covers.isNotEmpty()) {
                                haptics.performSelectionHapticFeedback()
                                expanded = true
                            }
                    } else Modifier.clearAndSetSemantics { }
                    val reviewSize = if (vertical) Modifier.height(reviewExtent).fillMaxWidth()
                        else Modifier.width(reviewExtent).fillMaxHeight()
                    val reviewModifier = reviewSize.graphicsLayer { alpha = opacity }.clip(CircleShape).then(button)
                    val artwork: @Composable () -> Unit = {
                        Box(Modifier.onGloballyPositioned { origin = it.boundsInRoot().center }) {
                            // Covers already here when the bar opens fade in with it.
                            SelectionArtwork(if (hasSelection) covers else previous, reduced || fraction == 0f)
                        }
                    }
                    if (rail != null) {
                        Column(reviewModifier, horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            artwork()
                            if (!compactRail) {
                                Icon(Icons.Default.KeyboardArrowUp, null,
                                    Modifier.size(20.dp).rotate(if (rail.onLeft) 90f else -90f),
                                    tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    } else {
                        Row(reviewModifier.padding(start = 10.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            artwork()
                            if (label) {
                                Text(reviewLabel, Modifier.weight(1f).padding(start = 5.dp).clearAndSetSemantics { },
                                    style = style, color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Default.KeyboardArrowUp, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                val offset = (reviewExtent + BarGap) * frame.travel
                val actions = if (vertical) Modifier.padding(top = offset) else Modifier.padding(start = offset)
                Box(actions.clip(CircleShape)) {
                    SelectionActionButtons(items, hasSelection, false, state.onActionClick, frame.travel, vertical)
                }
            }
        }
        if (reviewing) {
            GlassSelectionReview(state, items, origin, flight.asState(), reduced, onCollapse = { expanded = false })
        }
    }
}

@Composable
private fun rememberBarSplit(hasSelection: Boolean, reduced: Boolean): Float {
    val scale = currentAnimatorScale()
    val target = if (hasSelection) 1f else 0f
    val split = remember { Animatable(0f) }
    val instant = reduced || scale <= 0f
    LaunchedEffect(hasSelection, instant, scale) {
        if (instant) {
            split.snapTo(target)
        } else {
            val duration = maxOf(310f, 230f / scale) * abs(target - split.value)
            split.animateTo(target, tween(duration.roundToInt(), easing = LinearEasing))
        }
    }
    return if (instant) target else split.value
}

private val BarHeight = 60.dp
private val BarGap = 12.dp
private val RailTopClearance = 68.dp
private val JoinFeather = 8.dp
private val JoinedOverlap = BarHeight / 2 + JoinFeather

internal data class SelectionBarFrame(
    val travel: Float,
    val reviewAlpha: Float,
    // Distance each round end extends past the join. Negative values open a gap.
    val overlap: Dp,
)

internal fun selectionBarFrame(fraction: Float): SelectionBarFrame {
    // Hide the entire end cap and a little extra glass when joined. The ends
    // meet at their midpoints first, then slide through each other at full radius.
    val opening = fraction.smoothBetween(.22f, 1f)
    return SelectionBarFrame(
        travel = fraction.smoothBetween(0f, .60f),
        reviewAlpha = fraction.smoothBetween(.36f, .78f),
        overlap = JoinedOverlap - (JoinedOverlap + BarGap / 2) * opening,
    )
}

@Composable
private fun BoxScope.SelectionBarGlass(frame: SelectionBarFrame, reviewExtent: Dp, vertical: Boolean) {
    // Each side owns a whole glass capsule, including its lens, highlight and border.
    // Adjacent pixel-aligned viewports keep overlapping glass from tinting the join twice.
    if (frame.overlap < JoinedOverlap) {
        val join = reviewExtent + BarGap / 2
        if (vertical) {
            Column(Modifier.matchParentSize()) {
                SelectionBarHalf(Modifier.height(join), frame.overlap, atStart = true, vertical = true)
                SelectionBarHalf(Modifier.weight(1f), frame.overlap, atStart = false, vertical = true)
            }
        } else {
            Row(Modifier.matchParentSize()) {
                SelectionBarHalf(Modifier.width(join), frame.overlap, atStart = true, vertical = false)
                SelectionBarHalf(Modifier.weight(1f), frame.overlap, atStart = false, vertical = false)
            }
        }
    }
    // Once the ends touch, the two lenses refract the same artwork in opposite directions.
    // Reveal one continuous lens inside the contact area, leaving both curved rims intact.
    if (frame.overlap > 0.dp) {
        GlassBottomBarContainer(
            modifier = Modifier.matchParentSize().joinMask(frame.overlap, vertical),
            style = GlassDefaults.bottomBarChromeStyle().copy(shadowElevation = 0.dp),
            pressFeedbackEnabled = false,
        ) { }
    }
}

// Half the chord where two equal circles intersect. Once the whole height is
// covered, carry the feather beyond the bar so the single lens is fully visible.
internal fun selectionJoinExtent(overlap: Dp): Dp = when {
    overlap <= 0.dp -> 0.dp
    overlap >= BarHeight / 2 -> overlap
    else -> sqrt(overlap.value * (BarHeight - overlap).value).dp
}

private fun Modifier.joinMask(overlap: Dp, vertical: Boolean): Modifier {
    if (overlap >= JoinedOverlap) return this
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val extent = selectionJoinExtent(overlap).toPx()
        val fade = (JoinFeather.toPx() / (2f * extent)).coerceAtMost(.5f)
        val axis = if (vertical) Offset(extent, 0f) else Offset(0f, extent)
        val center = Offset(size.width / 2, size.height / 2)
        val mask = Brush.linearGradient(
            0f to Color.Transparent, fade to Color.Black, (1f - fade) to Color.Black, 1f to Color.Transparent,
            start = center - axis,
            end = center + axis,
        )
        onDrawWithContent {
            drawContent()
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }
}

@Composable
private fun SelectionBarHalf(modifier: Modifier, overlap: Dp, atStart: Boolean, vertical: Boolean) {
    GlassBottomBarContainer(
        modifier = modifier.fillMaxSize().clipToBounds().layout { measurable, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val glassWidth = if (vertical) width else (width + overlap.roundToPx()).coerceAtLeast(1)
            val glassHeight = if (vertical) (height + overlap.roundToPx()).coerceAtLeast(1) else height
            val glass = measurable.measure(Constraints.fixed(glassWidth, glassHeight))
            layout(width, height) {
                if (atStart) glass.placeRelative(0, 0) else glass.placeRelative(width - glassWidth, height - glassHeight)
            }
        },
        style = GlassDefaults.bottomBarChromeStyle().copy(shadowElevation = 0.dp),
        pressFeedbackEnabled = false,
    ) { }
}

@Composable
private fun selectionActions(state: ContentSelectionTopBarOverrideState): List<SelectionToolbarItem> {
    val actions = buildSet {
        add(SelectionAction.PIN)
        add(SelectionAction.FAVOURITE)
        add(SelectionAction.SAVE)
        addAll(state.preferredInlineActions.orEmpty())
        addAll(state.supportedActions)
        retainAll(state.supportedActions)
        remove(SelectionAction.SELECT_ALL)
        if (!state.isAllNonLocal) remove(SelectionAction.SAVE)
        if (state.includeContextualActions && state.selectedCount > 0) {
            if (state.isAllNonLocal) add(SelectionAction.MIGRATE)
            if (state.isSingleSelection) add(SelectionAction.EDIT_OVERRIDE)
        }
        if (remove(SelectionAction.REMOVE)) add(SelectionAction.REMOVE)
    }
    return actions.map { action ->
        SelectionToolbarItem(action,
            if (action == SelectionAction.FAVOURITE) stringResource(R.string.selection_favourite)
            else selectionActionTitle(action, state.allPinned, state.removeActionTitleRes, state.fixActionTitleRes,
                state.loadedSelectionCount),
            when (action) {
                SelectionAction.EDIT_OVERRIDE -> painterResource(R.drawable.ic_edit)
                SelectionAction.MIGRATE -> painterResource(R.drawable.ic_move_horizontal)
                else -> selectionActionPainter(action, state.allPinned, state.removeActionIconRes)
            },
        )
    }
}

@Composable
internal fun GlassSelectionActions(
    items: List<SelectionToolbarItem>,
    enabled: Boolean,
    showLabels: Boolean,
    modifier: Modifier,
    onAction: (SelectionAction) -> Unit,
) {
    GlassBottomBarContainer(modifier, pressFeedbackEnabled = false) {
        SelectionActionButtons(items, enabled, showLabels, onAction)
    }
}

@Composable
private fun SelectionActionButtons(
    items: List<SelectionToolbarItem>,
    enabled: Boolean,
    showLabels: Boolean,
    onAction: (SelectionAction) -> Unit,
    enabledFraction: Float = if (enabled) 1f else 0f,
    vertical: Boolean = false,
) {
    val clearance = with(LocalDensity.current) { (if (showLabels) 12.dp else 8.dp).toPx() }
    FloatingSelectionActions(items, enabled, onAction, showLabels, enabledFraction, vertical) { menu ->
        GlassDropdownMenu(expanded = menu.expanded, onDismissRequest = menu.onDismiss,
            useRootOverlay = true, openAboveAnchor = !vertical, openBesideAnchor = vertical, alignToAnchorEnd = true,
            anchorBounds = menu.anchorBounds?.let {
                if (vertical) it.inflate(clearance) else it.copy(top = it.top - clearance)
            },
            anchorFocusRequester = menu.anchorFocus, content = menu.content)
    }
}

@Composable
private fun SelectionArtwork(covers: List<ContentListModel>, reduced: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(Modifier.size(58.dp, 50.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        for (index in covers.indices.reversed()) {
            val item = covers[index]
            key(item.id) {
                val arrival = remember { Animatable(if (reduced) 1f else 0f) }
                LaunchedEffect(Unit) {
                    if (arrival.value < 1f) arrival.animateTo(1f, tween(250, easing = LinearOutSlowInEasing))
                }
                val angle = animateFloatAsState(selectionStackAngle(index),
                    if (reduced) snap() else tween(220), label = "thumbnail fan")
                Box(Modifier.size(28.dp, 40.dp).graphicsLayer {
                    val t = arrival.value
                    rotationZ = angle.value + (1f - t) * -9f
                    translationX = angle.value / 12f * 10.dp.toPx()
                    translationY = (1f - t) * 16.dp.toPx()
                    scaleX = .68f + .32f * t
                    scaleY = scaleX
                    alpha = (t * 1.8f).coerceIn(0f, 1f)
                }.clip(shape).background(MaterialTheme.colorScheme.secondaryContainer)
                    .border(1.dp, Color.White.copy(alpha = .8f), shape), contentAlignment = Alignment.Center) {
                    SelectionCoverArt(item)
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.SelectionCoverArt(item: ContentListModel) {
    if (item.folderSize > 0 && item.folderCoverItems.size > 1) {
        FolderCollageCover(item.folderCoverItems.size, Modifier.matchParentSize()) { index ->
            val book = item.folderCoverItems[index]
            AsyncImage(rememberContentCoverRequest(LocalContext.current, book.coverUrl, book, false),
                contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        return
    }
    Text(item.title.take(1), color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1)
    AsyncImage(rememberContentCoverRequest(LocalContext.current, item.coverUrl, item.manga, false),
        contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}
