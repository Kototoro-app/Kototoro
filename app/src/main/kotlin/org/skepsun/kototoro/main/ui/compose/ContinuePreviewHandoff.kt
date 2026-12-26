package org.skepsun.kototoro.main.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.lerp
import coil3.asDrawable
import org.skepsun.kototoro.core.ui.compose.ContentCoverCornerRadius
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.HeroCoverSnapshotStore
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.LocalSharedTransitionScope
import org.skepsun.kototoro.core.ui.compose.listCoverElement
import org.skepsun.kototoro.core.ui.compose.rememberDrawablePainter
import org.skepsun.kototoro.core.ui.continuebar.ContinuePreviewMetrics
import org.skepsun.kototoro.core.ui.continuebar.FloatingContinueBarMetrics
import org.skepsun.kototoro.core.ui.continuebar.resolveContinueBarContentTransform
import kotlin.math.roundToInt

/**
 * The panel's cover on its way into the details page, and back into the button from there.
 *
 * The details page takes its cover over from a cover on the page below it. The panel floats above all pages, so
 * [ContinuePreviewHandoffCover] stands in for it there.
 */
@Stable
internal class ContinuePreviewHandoff(
    val contentId: Long,
    val poster: Rect,
    val button: Rect,
    val buttonCornerRadius: Dp,
    val windowSize: IntSize,
) {
    val key: String = continuePreviewCoverKey(contentId)

    /** The panel leaves a gap for the cover from here on. Before, its glass must not pick the cover up. */
    var isShown by mutableStateOf(false)

    /** The details page has taken over; from now on the cover's place on the page below is the button. */
    var isDeparted by mutableStateOf(false)
}

internal fun continuePreviewCoverKey(contentId: Long): String = "continue-preview:$contentId"

/** Where the button itself draws its cover, for any state between the wide bar and the round button. */
internal fun ContinuePreviewAnchor.coverPlace(density: Density, isRtl: Boolean): Pair<Rect, Dp> = with(density) {
    val cover = resolveContinueBarContentTransform(
        collapseProgress = collapseProgress,
        barWidth = rect.width,
        barHeight = rect.height,
        expandedCoverWidth = FloatingContinueBarMetrics.CoverWidth.toPx(),
        expandedCoverHeight = FloatingContinueBarMetrics.CoverHeight.toPx(),
        expandedCoverStartPadding = FloatingContinueBarMetrics.CoverStartPadding.toPx(),
        expandedCoverCornerRadius = FloatingContinueBarMetrics.CoverCornerRadius.toPx(),
        expandedIconEndPadding = 0f,
        iconSize = 0f,
        textShiftMaxPx = 0f,
        hasCover = true,
    )
    val left = rect.left + if (isRtl) rect.width - cover.coverX - cover.coverWidth else cover.coverX
    val top = rect.top + cover.coverY
    Rect(left, top, left + cover.coverWidth, top + cover.coverHeight) to cover.coverCornerRadius.toDp()
}

/** Mount it on every page the panel can open details from. It is empty unless a cover is being handed over. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun ContinuePreviewHandoffCover(state: ContinuePreviewState) {
    val handoff = state.handoff ?: return
    val sharedTransitionScope = LocalSharedTransitionScope.current ?: return
    val visibilityScope = LocalNavAnimatedVisibilityScope.current ?: return
    val transition = visibilityScope.transition
    val isLeaving = transition.targetState != EnterExitState.Visible
    val isBack = handoff.isDeparted && !isLeaving
    val isDone = isBack && transition.currentState == EnterExitState.Visible && !transition.isRunning
    val isWindowChanged = LocalWindowInfo.current.containerSize != handoff.windowSize
    SideEffect {
        if (isLeaving) handoff.isDeparted = true
        // The button shows its own cover again, or is somewhere else by now.
        if (isDone || isWindowChanged) state.handoff = null
    }
    if (isDone || isWindowChanged) return

    val motion = LocalGlassDetailsMotion.current
    // Always the picture the panel had on screen. Loading it again would cost frames in the middle of the flight.
    val resources = LocalResources.current
    val cover = rememberDrawablePainter(
        remember(handoff, resources) { HeroCoverSnapshotStore.get(handoff.key)?.asDrawable(resources) },
    )
    val cornerRadius = if (isBack) handoff.buttonCornerRadius else ContinuePreviewMetrics.PosterCornerRadius
    val element = with(sharedTransitionScope) {
        listCoverElement(handoff.key, visibilityScope, cornerRadius)
    }
    Box(
        Modifier
            .placeInRoot(if (isBack) handoff.button else handoff.poster)
            .graphicsLayer { alpha = if (handoff.isShown || handoff.isDeparted) 1f else 0f }
            .then(element)
            .graphicsLayer {
                val opened = motion?.revealMillis?.value ?: 0f
                val returned = GlassDetailsMotion.returnCoverFraction(1f - opened / GlassDetailsMotion.OpenMillis)
                shape = RoundedCornerShape(lerp(ContentCoverCornerRadius, cornerRadius, returned))
                clip = true
            },
    ) {
        Image(
            painter = cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun Modifier.placeInRoot(rect: Rect): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(
        Constraints.fixed(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)),
    )
    layout(constraints.maxWidth, constraints.maxHeight) {
        val origin = coordinates?.positionInRoot() ?: Offset.Zero
        placeable.place((rect.left - origin.x).roundToInt(), (rect.top - origin.y).roundToInt())
    }
}
