package org.skepsun.kototoro.core.ui.menu

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.kyant.shapes.RoundedRectangle
import kotlin.math.roundToInt

/**
 * Corner to which an in-place morphing menu pins itself when expanding from an anchor pill.
 */
enum class MorphingAnchorAlignment {
    /**
     * In LTR, aligns the menu's left edge to `anchorBounds.left` and top edge to `anchorBounds.top`
     * (expands down and right). Mirrored in RTL.
     */
    TopStart,

    /**
     * In LTR, aligns the menu's right edge to `anchorBounds.right` and top edge to `anchorBounds.top`
     * (expands down and left). Mirrored in RTL.
     */
    TopEnd,
}

/**
 * Visual styling and layout metrics for [MorphingAnchorMenuSurface].
 */
@Immutable
data class MorphingAnchorMenuStyle(
    val minWidth: Dp = 228.dp,
    val edgeInset: Dp = 12.dp,
    val maxHeightFraction: Float = 0.65f,
    val startCornerRadius: Dp = 22.dp,
    val endCornerRadius: Dp = 22.dp,
    val startShadowElevation: Dp = 4.dp,
    val endShadowElevation: Dp = 8.dp,
    val borderWidth: Dp = 1.dp,
    val contentGlideDistance: Dp = 8.dp,
)

/**
 * Pure geometry and motion-curve math for 120Hz in-place container-transform morphing menus.
 *
 * Shared in `core-ui/commonMain` so Android and Desktop can reuse identical container bounds,
 * clamping, overshoot handling, and crossfade schedules.
 */
object MorphingAnchorMenuGeometry {
    /** Mild expressive spring overshoot ceiling for container width/height interpolation. */
    const val MAX_SIZE_OVERSHOOT: Float = 1.04f

    /** Lower bound for container size interpolation so dimensions never shrink below the anchor pill. */
    const val MIN_SIZE_PROGRESS: Float = 0f

    /** Retract completion threshold at which the overlay can unmount seamlessly onto the anchor pill. */
    const val RETRACT_COMPLETE_EPSILON: Float = 0.01f

    private const val CONTENT_FADE_START: Float = 0.14f
    private const val CONTENT_FADE_END: Float = 0.65f
    private const val ANCHOR_SNAPSHOT_FADE_END: Float = 0.28f
    private const val CONTENT_GLIDE_START: Float = 0.08f
    private const val CONTENT_GLIDE_END: Float = 0.76f

    /**
     * Computes the final resting rectangle (in overlay-local pixels) for the expanded menu.
     *
     * - Clamps menu dimensions to `[rootSize - 2 * edgeInsetPx]` so narrow screens never clip the card.
     * - Pins the chosen anchor edge (`TopStart` -> left, `TopEnd` -> right, mirrored in RTL) and top
     *   (or bottom when [openAboveAnchor] is true) before clamping inside the safe viewport.
     */
    fun computeTargetRect(
        rootSize: IntSize,
        anchorBounds: Rect,
        menuSize: IntSize,
        alignment: MorphingAnchorAlignment,
        edgeInsetPx: Float = 0f,
        isRtl: Boolean = false,
        openAboveAnchor: Boolean = false,
    ): Rect {
        val safeInset = edgeInsetPx.coerceAtLeast(0f)
        val rootW = rootSize.width.toFloat().coerceAtLeast(1f)
        val rootH = rootSize.height.toFloat().coerceAtLeast(1f)
        val availableWidth = (rootW - 2f * safeInset).coerceAtLeast(1f)
        val availableHeight = (rootH - 2f * safeInset).coerceAtLeast(1f)
        val targetWidth = menuSize.width.toFloat().coerceIn(1f, availableWidth)
        val targetHeight = menuSize.height.toFloat().coerceIn(1f, availableHeight)

        val alignPhysicalEnd = isPhysicalEndAligned(alignment = alignment, isRtl = isRtl)
        val preferredLeft = if (alignPhysicalEnd) {
            anchorBounds.right - targetWidth
        } else {
            anchorBounds.left
        }
        val maxLeft = (rootW - targetWidth - safeInset).coerceAtLeast(0f)
        val minLeft = safeInset.coerceAtMost(maxLeft)
        val left = preferredLeft.coerceIn(minLeft, maxLeft)

        val preferredTop = if (openAboveAnchor) {
            anchorBounds.bottom - targetHeight
        } else {
            anchorBounds.top
        }
        val maxTop = (rootH - targetHeight - safeInset).coerceAtLeast(0f)
        val minTop = safeInset.coerceAtMost(maxTop)
        val top = preferredTop.coerceIn(minTop, maxTop)

        return Rect(
            left = left,
            top = top,
            right = left + targetWidth,
            bottom = top + targetHeight,
        )
    }

    /** Returns true when the menu's physical right edge is the anchored edge. */
    fun isPhysicalEndAligned(
        alignment: MorphingAnchorAlignment,
        isRtl: Boolean,
    ): Boolean = when (alignment) {
        MorphingAnchorAlignment.TopStart -> isRtl
        MorphingAnchorAlignment.TopEnd -> !isRtl
    }

    /** Clamps container size progress while preserving mild expressive spring overshoot (`0f..1.04f`). */
    fun clampSizeProgress(progress: Float): Float =
        progress.coerceIn(MIN_SIZE_PROGRESS, MAX_SIZE_OVERSHOOT)

    /** Clamps visual properties (alpha, color, corner radius, elevation) strictly to `0f..1f`. */
    fun clampVisualProgress(progress: Float): Float =
        progress.coerceIn(0f, 1f)

    /**
     * Interpolates container bounds from [start] (anchor pill) to [end] (expanded menu) using
     * [clampSizeProgress]. When an anchor edge matches between [start] and [end], that edge stays
     * rock-steady even during expressive overshoot.
     */
    fun lerpRect(
        start: Rect,
        end: Rect,
        progress: Float,
    ): Rect {
        val t = clampSizeProgress(progress)
        val left = start.left + (end.left - start.left) * t
        val top = start.top + (end.top - start.top) * t
        val right = start.right + (end.right - start.right) * t
        val bottom = start.bottom + (end.bottom - start.bottom) * t
        return Rect(
            left = left,
            top = top,
            right = right.coerceAtLeast(left + 1f),
            bottom = bottom.coerceAtLeast(top + 1f),
        )
    }

    /** Delayed fade-in for menu items (`p in [0.14, 0.65]`) to keep pill-to-menu handoff clean. */
    fun computeContentAlpha(progress: Float): Float {
        val p = clampVisualProgress(progress)
        return ((p - CONTENT_FADE_START) / (CONTENT_FADE_END - CONTENT_FADE_START)).coerceIn(0f, 1f)
    }

    /** Quick crossfade-out for the anchor pill snapshot (`p in [0.0, 0.28]`). */
    fun computeAnchorSnapshotAlpha(progress: Float): Float {
        val p = clampVisualProgress(progress)
        return (1f - p / ANCHOR_SNAPSHOT_FADE_END).coerceIn(0f, 1f)
    }

    /** Vertical glide fraction (`1f -> 0f`) driving the subtle `-8.dp -> 0.dp` item settle. */
    fun computeContentGlideFraction(progress: Float): Float {
        val p = clampVisualProgress(progress)
        return (1f - ((p - CONTENT_GLIDE_START) / (CONTENT_GLIDE_END - CONTENT_GLIDE_START)).coerceIn(0f, 1f))
    }

    /** True once a retracting menu has settled back onto its anchor pill and can unmount safely. */
    fun isRetractComplete(progress: Float): Boolean = progress <= RETRACT_COMPLETE_EPSILON
}

private const val REDUCED_MOTION_OPEN_MS = 120
private const val REDUCED_MOTION_CLOSE_MS = 110
private const val RETRACT_SPRING_DAMPING = 0.90f
private const val RETRACT_SPRING_STIFFNESS = 700f

/**
 * Same-window, zero-blur, 120Hz in-place container-transform morphing menu surface.
 *
 * - Drives open (`0f -> 1f`) with MD3E `fastSpatialSpec` and retract (`1f -> 0f`) with a crisp
 *   high-damped spring (`dampingRatio = 0.90f, stiffness = 700f`), invoking [onExitFinished] only
 *   after the card has shrunk cleanly back onto [anchorBounds].
 * - Measures [menuContent] once at its fixed target width constraints so menu text never reflows
 *   across animation frames, while the outer container smoothly interpolates bounds, corner radius,
 *   tonal surface color, and shadow elevation in layout/draw phases with zero recompositions.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MorphingAnchorMenuSurface(
    expanded: Boolean,
    anchorBounds: Rect,
    alignment: MorphingAnchorAlignment,
    onExitFinished: () -> Unit,
    modifier: Modifier = Modifier,
    groupKey: Any? = null,
    reducedMotion: Boolean = false,
    openAboveAnchor: Boolean = false,
    style: MorphingAnchorMenuStyle = MorphingAnchorMenuStyle(),
    startContainerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    endContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
    contentModifier: Modifier = Modifier,
    anchorContent: (@Composable (progressProvider: () -> Float) -> Unit)? = null,
    menuContent: @Composable () -> Unit,
) {
    val progressAnimatable = remember(groupKey) { Animatable(0f) }
    val progressProvider: () -> Float = remember(progressAnimatable) { { progressAnimatable.value } }
    val latestOnExitFinished by rememberUpdatedState(onExitFinished)
    val openSpringSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    LaunchedEffect(groupKey, expanded, reducedMotion) {
        if (expanded) {
            if (reducedMotion) {
                progressAnimatable.animateTo(1f, tween(durationMillis = REDUCED_MOTION_OPEN_MS))
            } else {
                progressAnimatable.animateTo(
                    targetValue = 1f,
                    animationSpec = openSpringSpec,
                )
            }
        } else {
            if (reducedMotion) {
                progressAnimatable.animateTo(0f, tween(durationMillis = REDUCED_MOTION_CLOSE_MS))
            } else {
                progressAnimatable.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = RETRACT_SPRING_DAMPING,
                        stiffness = RETRACT_SPRING_STIFFNESS,
                        visibilityThreshold = 0.002f,
                    ),
                )
            }
            if (MorphingAnchorMenuGeometry.isRetractComplete(progressAnimatable.value)) {
                latestOnExitFinished()
            }
        }
    }

    val density = LocalDensity.current
    val edgeInsetPx = with(density) { style.edgeInset.toPx() }
    val minMenuWidthPx = with(density) { style.minWidth.roundToPx() }
    val contentGlidePx = with(density) { style.contentGlideDistance.toPx() }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val rootWidthPx = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        val rootHeightPx = with(density) { maxHeight.roundToPx() }.coerceAtLeast(1)
        val rootSizePx = IntSize(rootWidthPx, rootHeightPx)
        val maxMenuWidthPx = (rootWidthPx - (edgeInsetPx * 2f).roundToInt()).coerceAtLeast(1)
        val maxMenuHeightPx = (rootHeightPx * style.maxHeightFraction)
            .roundToInt()
            .coerceIn(1, (rootHeightPx - (edgeInsetPx * 2f).roundToInt()).coerceAtLeast(1))
        val currentRectRef = remember { arrayOf<Rect?>(null) }

        Layout(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val rect = currentRectRef[0] ?: anchorBounds
                    layout(rootWidthPx, rootHeightPx) {
                        placeable.place(
                            x = rect.left.roundToInt(),
                            y = rect.top.roundToInt(),
                        )
                    }
                }
                .graphicsLayer {
                    val vp = MorphingAnchorMenuGeometry.clampVisualProgress(progressProvider())
                    shadowElevation = lerp(style.startShadowElevation, style.endShadowElevation, vp).toPx()
                    shape = RoundedRectangle(lerp(style.startCornerRadius, style.endCornerRadius, vp))
                    clip = true
                }
                .drawBehind {
                    val vp = MorphingAnchorMenuGeometry.clampVisualProgress(progressProvider())
                    drawRect(lerp(startContainerColor, endContainerColor, vp))
                }
                .drawWithContent {
                    drawContent()
                    val borderPx = style.borderWidth.toPx()
                    if (borderPx > 0f) {
                        val vp = MorphingAnchorMenuGeometry.clampVisualProgress(progressProvider())
                        val cornerRadius = lerp(style.startCornerRadius, style.endCornerRadius, vp)
                        val innerCorner = (cornerRadius - style.borderWidth / 2f).coerceAtLeast(0.dp)
                        inset(borderPx / 2f) {
                            val outline = RoundedRectangle(innerCorner).createOutline(size, layoutDirection, this)
                            drawOutline(
                                outline = outline,
                                color = borderColor,
                                style = Stroke(width = borderPx),
                            )
                        }
                    }
                }
                // Swallow taps on padding/dividers inside the card so they don't hit the dismiss scrim,
                // and block accidental item taps while retracting back into the anchor pill.
                .then(
                    if (expanded) {
                        Modifier.clickable(
                            interactionSource = null,
                            indication = null,
                            onClick = {},
                        )
                    } else {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                )
                .then(contentModifier),
            content = {
                Box(
                    modifier = Modifier.graphicsLayer {
                        val p = progressProvider()
                        alpha = MorphingAnchorMenuGeometry.computeContentAlpha(p)
                        translationY = -contentGlidePx * MorphingAnchorMenuGeometry.computeContentGlideFraction(p)
                    },
                    // The card is never narrower than `style.minWidth`. Without this, short menus kept their own
                    // width inside it, and their rows and dividers stopped before the card's edge.
                    propagateMinConstraints = true,
                ) {
                    menuContent()
                }
                if (anchorContent != null) {
                    Box(
                        modifier = Modifier.graphicsLayer {
                            alpha = MorphingAnchorMenuGeometry.computeAnchorSnapshotAlpha(progressProvider())
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        anchorContent(progressProvider)
                    }
                }
            },
        ) { measurables, _ ->
            val menuConstraints = Constraints(
                minWidth = minMenuWidthPx.coerceAtMost(maxMenuWidthPx),
                maxWidth = maxMenuWidthPx,
                minHeight = 0,
                maxHeight = maxMenuHeightPx,
            )
            val menuPlaceable = measurables[0].measure(menuConstraints)
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val targetRect = MorphingAnchorMenuGeometry.computeTargetRect(
                rootSize = rootSizePx,
                anchorBounds = anchorBounds,
                menuSize = IntSize(menuPlaceable.width, menuPlaceable.height),
                alignment = alignment,
                edgeInsetPx = edgeInsetPx,
                isRtl = isRtl,
                openAboveAnchor = openAboveAnchor,
            )
            val anchorW = anchorBounds.width.roundToInt().coerceAtLeast(1)
            val anchorH = anchorBounds.height.roundToInt().coerceAtLeast(1)
            val anchorPlaceable = measurables.getOrNull(1)?.measure(
                Constraints.fixed(anchorW, anchorH),
            )
            val currentRect = MorphingAnchorMenuGeometry.lerpRect(
                start = anchorBounds,
                end = targetRect,
                progress = progressProvider(),
            )
            currentRectRef[0] = currentRect
            val currentW = currentRect.width.roundToInt().coerceAtLeast(1)
            val currentH = currentRect.height.roundToInt().coerceAtLeast(1)
            val alignPhysicalEnd = MorphingAnchorMenuGeometry.isPhysicalEndAligned(alignment, isRtl)

            layout(currentW, currentH) {
                val menuX = if (alignPhysicalEnd) currentW - menuPlaceable.width else 0
                val menuY = if (openAboveAnchor) currentH - menuPlaceable.height else 0
                menuPlaceable.place(x = menuX, y = menuY)

                anchorPlaceable?.let { ap ->
                    val ax = (anchorBounds.left - currentRect.left).roundToInt()
                    val ay = (anchorBounds.top - currentRect.top).roundToInt()
                    ap.place(x = ax, y = ay)
                }
            }
        }
    }
}
