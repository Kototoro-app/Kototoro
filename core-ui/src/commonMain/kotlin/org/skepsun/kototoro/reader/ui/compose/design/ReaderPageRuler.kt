package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.shapes.Capsule
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassStyle
import org.skepsun.kototoro.core.ui.glass.LocalGlassTuning
import org.skepsun.kototoro.core.ui.glass.SharedLiquidGlassSurface
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

// Both rows have independent hit areas. Leave room above them for the floating tools and bottom title.
internal val PageRulerHeight = 56.dp
internal val PageSliderHeight = 36.dp
// Two 48 dp chapter buttons and at least 104 dp for the vertical ruler.
val ReaderProgressMinimumSideHeight = 200.dp
val ReaderRulerInset = PageRulerHeight + PageSliderHeight + 12.dp

// Unwrapped gap between consecutive labels on the cylinder; foreshortens smoothly with scaleX outward.
private const val BaseLabelGapDp = 12.5f
private const val MaxLabelsPerSide = 2

// Positions and curved half-widths are in dp, measured outwards from the middle of the lens in reading order.
internal data class RulerMark(
    val x: Float,
    val scale: Float,
    val reveal: Float,
    val halfWidth: Float,
)

internal fun readerRulerLayout(
    page: Int,
    lastPage: Int,
    halfWidth: Float,
    lensRadius: Float,
    advancesDp: FloatArray = DefaultRulerDigitAdvancesDp,
    vertical: Boolean = false,
): Map<Int, RulerMark> {
    val labelLimit = (lensRadius - 9f).coerceAtLeast(0f)
    val centerLabel = (page + 1).toString()
    fun span(label: String) = if (vertical) RulerCapHeightDp
        else naturalLabelWidthDp(label, advancesDp).coerceAtLeast(1f)
    val centerNatural = span(centerLabel)
    val focusScale = minOf(1f, (2f * labelLimit) / centerNatural)
    val centerHalf = if (vertical) {
        centerNatural * focusScale * 0.5f
    } else {
        measureCurvedCenterLabelWidth(centerLabel, advancesDp, lensRadius, focusScale) * 0.5f
    }
    val marks = mutableMapOf(page to RulerMark(0f, focusScale, 1f, centerHalf))
    for (side in -1..1 step 2) {
        var edge = centerHalf
        var distance = 1
        while (edge < halfWidth + 12f) {
            val index = page + side * distance
            if (index !in 0..lastPage) break
            val label = (index + 1).toString()
            val natural = span(label)
            val labelFitScale = minOf(1f, (2f * labelLimit) / natural)
            // Foreshorten the gap at the current cylindrical edge so outer gaps tighten smoothly with the curve.
            val gap = BaseLabelGapDp * evaluateRulerOptics(edge, lensRadius, 1f).scaleX
            val start = edge + gap
            val space = labelLimit - start
            val curvedWidth = if (distance <= MaxLabelsPerSide && space > 0f) {
                if (vertical) {
                    val mid = start + natural * evaluateRulerOptics(start, lensRadius, labelFitScale).scaleX * 0.5f
                    natural * evaluateRulerOptics(mid, lensRadius, labelFitScale).scaleX
                } else {
                    measureCurvedLabelFromEdge(label, advancesDp, start, side, lensRadius, labelFitScale)
                }
            } else {
                0f
            }
            val minReveal = if (distance == 1) 0.78f else 0.94f
            if (distance <= MaxLabelsPerSide && curvedWidth > 0f && space >= curvedWidth * minReveal) {
                val rawReveal = (space / curvedWidth).coerceAtMost(1f)
                val reveal = if (rawReveal >= 0.98f) 1f else rawReveal
                val exposed = if (reveal >= 1f) curvedWidth else minOf(curvedWidth, space)
                val centerX = start + exposed * 0.5f
                val opticalScale = evaluateRulerOptics(centerX, lensRadius, labelFitScale).scaleY
                marks[index] = RulerMark(side * centerX, opticalScale, reveal, exposed * 0.5f)
                edge = start + exposed
            } else {
                edge = maxOf(lensRadius + 6f, edge + 10f)
                val tickScale = evaluateRulerOptics(edge, lensRadius, labelFitScale).scaleY
                marks[index] = RulerMark(side * edge, tickScale, 0f, 0f)
            }
            distance++
        }
    }
    return marks
}

/** Same glass, tuning and press response as the reader's floating translate control. */
@Composable
internal fun ReaderRulerSurface(backdrop: Backdrop?, modifier: Modifier, content: @Composable () -> Unit) {
    if (LocalReaderChromeSurfaces.current != null || backdrop == null) {
        ReaderTopControlSurface(ReaderRailShape, modifier = modifier, content = content)
    } else {
        SharedLiquidGlassSurface(
            backdrop = backdrop,
            tuning = LocalGlassTuning.current ?: remember { emptyGlassTuningState() },
            style = GlassStyle(0.84f, 0.20f, 0.dp, ReaderControlTokens.ChromeShadowElevation),
            shape = Capsule(),
            componentRole = GlassComponentRole.PillControl,
            modifier = modifier,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
        }
    }
}

/**
 * The scale travels under a fixed lens. Only the few graduations in view are drawn, even in very long chapters.
 * The slider owns accessibility and keyboard input for the same position.
 */
@Composable
internal fun ReaderPageRuler(
    value: Float,
    lastPage: Int,
    animateChanges: Boolean,
    backdrop: Backdrop?,
    onDrag: (Float) -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    vertical: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(value)
    val drag by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onFinish)
    val cancel by rememberUpdatedState(onCancel)
    val density = LocalDensity.current
    val direction = if (!vertical && LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val projection = remember { Matrix() }
    val widthScratch = remember { FloatArray(8) }
    val ink = readerControlContentColor()
    val contrastShade = if (ink == Color.White) Color.Black else Color.White
    val digitFace = rememberRulerDigitFace()
    // Reserve the widest page in this chapter so the glass stays still across 99 -> 100.
    val thickness = if (vertical) ((lastPage + 1).toString().length * 20 + 16).coerceIn(48, 76).dp else 48.dp
    val bounds = if (vertical) modifier.width(thickness + 8.dp) else modifier.height(PageRulerHeight)
    BoxWithConstraints(bounds, contentAlignment = Alignment.Center) {
        val length = if (vertical) maxHeight else maxWidth
        val lensLength = minOf(length * 0.78f, 184.dp)
        val lens = if (vertical) Modifier.size(thickness, lensLength) else Modifier.size(lensLength, thickness)
        ReaderRulerSurface(backdrop, lens) {
            val tint = remember(contrastShade) {
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.34f to contrastShade.copy(alpha = 0.16f),
                    0.66f to contrastShade.copy(alpha = 0.16f),
                    1f to Color.Transparent,
                )
            }
            Canvas(Modifier.fillMaxSize()) { drawRect(tint) }
        }
        val animatedPosition by animateFloatAsState(
            targetValue = value,
            animationSpec = if (animateChanges) {
                spring(dampingRatio = 0.85f, stiffness = 400f, visibilityThreshold = 0.002f)
            } else snap(),
        )
        val position = animatedPosition.coerceIn(0f, lastPage.toFloat())
        val visiblePosition by rememberUpdatedState(position)
        // Interpolate between two complete cylindrical layouts. Each side keeps its own foreshortened
        // spacing across digit changes such as 99 -> 100, including while the pointer is between pages.
        val lower = position.toInt().coerceIn(0, lastPage)
        val upper = minOf(lower + 1, lastPage)
        val halfWidth = length.value / 2f
        val lensRadius = lensLength.value / 2f
        fun layout(page: Int) = readerRulerLayout(page, lastPage, halfWidth, lensRadius, digitFace.advancesDp, vertical)
        val from = remember(lower, lastPage, halfWidth, digitFace, vertical) { layout(lower) }
        val to = remember(upper, lastPage, halfWidth, digitFace, vertical) { layout(upper) }
        val targets by rememberUpdatedState(if (position - lower < 0.5f) from else to)
        val step = with(density) { 34.dp.toPx() } * direction
        Canvas(
            Modifier.fillMaxSize().testTag("reader-page-ruler")
                .pointerInput(density, direction, lastPage, vertical) {
                    detectTapGestures { point ->
                        val delta = if (vertical) point.y - size.height / 2f else point.x - size.width / 2f
                        val offset = delta / density.density * direction
                        val page = targets.minBy { abs(it.value.x - offset) }.key
                        if (page != current.roundToInt()) {
                            drag(page.toFloat())
                            finish()
                        }
                    }
                }
                .pointerInput(step, lastPage, vertical) {
                    var page = 0f
                    // Catch the moving wheel where it is if another drag interrupts the spring.
                    val start: (Offset) -> Unit = { page = visiblePosition }
                    val move: (PointerInputChange, Float) -> Unit = { change, delta ->
                        change.consume()
                        page = (page - delta / step).coerceIn(0f, lastPage.toFloat())
                        drag(page)
                    }
                    if (vertical) {
                        detectVerticalDragGestures(start, { finish() }, { cancel() }, move)
                    } else {
                        detectHorizontalDragGestures(start, { finish() }, { cancel() }, move)
                    }
                },
        ) {
            val progress = (position - lower).coerceIn(0f, 1f)
            val origin = if (vertical) center.y else center.x
            val lensStartPx = origin - (lensRadius - 3f).dp.toPx()
            val lensEndPx = origin + (lensRadius - 3f).dp.toPx()
            val labelLimit = (lensRadius - 9f).coerceAtLeast(0f)
            for ((index, start) in from) {
                val end = to[index] ?: continue
                val offset = lerp(start.x, end.x, progress) * direction
                val x = origin + offset.dp.toPx()
                val reveal = lerp(start.reveal, end.reveal, progress).coerceIn(0f, 1f)
                val halfSpan = lerp(start.halfWidth, end.halfWidth, progress)
                val distance = abs(offset)
                if (reveal < 0.40f) {
                    val span = (halfWidth - lensRadius).coerceAtLeast(1f)
                    val fade = ((halfWidth - distance) / span).coerceIn(0f, 1f)
                    val half = (1.5f + 4.2f * fade).dp.toPx()
                    val tickX = x + sign(offset) * halfSpan.dp.toPx()
                    val tickFade = ((0.40f - reveal) / 0.40f).coerceIn(0f, 1f)
                    val tickAlpha = fade.pow(if (vertical) 0.8f else 1.25f) * tickFade * 0.92f
                    if (tickAlpha > 0.01f) {
                        if (vertical) {
                            // Side ticks sit directly over the artwork. A fine light edge keeps
                            // the charcoal stroke visible even across solid black panels.
                            val left = Offset(center.x - half, tickX)
                            val right = Offset(center.x + half, tickX)
                            val stroke = (0.9f + 0.8f * fade).dp.toPx()
                            drawLine(Color.White.copy(alpha = tickAlpha * 0.55f), left, right, stroke + 1.2.dp.toPx())
                            drawLine(Color(0xFF54555B).copy(alpha = tickAlpha), left, right, stroke)
                        } else {
                            drawLine(
                                ink.copy(alpha = tickAlpha),
                                Offset(tickX, center.y - half), Offset(tickX, center.y + half),
                                (0.60f + 0.85f * fade).dp.toPx(), StrokeCap.Butt,
                            )
                        }
                    }
                }
                if (reveal <= 0f) continue
                val label = (index + 1).toString()
                val natural = naturalLabelWidthDp(label, digitFace.advancesDp).coerceAtLeast(1f)
                val fitScale = if (vertical) {
                    minOf(1f, (thickness.value - 14f) / natural, 2f * labelLimit / RulerCapHeightDp)
                } else {
                    minOf(1f, (2f * labelLimit) / natural)
                }
                val fullHalfSpan = if (reveal < 0.999f && reveal > 0.05f) halfSpan / reveal else halfSpan
                val revealShiftDp = sign(offset) * (fullHalfSpan - halfSpan)
                withTransform({
                    if (reveal < 1f) {
                        if (vertical) clipRect(top = lensStartPx, bottom = lensEndPx)
                        else clipRect(left = lensStartPx, right = lensEndPx)
                    }
                }) {
                    drawRulerLabel(
                        label = label,
                        face = digitFace,
                        labelCenterDp = offset + revealShiftDp,
                        lensRadiusDp = lensRadius,
                        fitScale = fitScale,
                        reveal = reveal,
                        ink = ink,
                        contrastShade = contrastShade,
                        projection = projection,
                        widthScratch = widthScratch,
                        vertical = vertical,
                    )
                }
            }
        }
    }
}
