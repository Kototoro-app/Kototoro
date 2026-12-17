package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
): Map<Int, RulerMark> {
    val labelLimit = (lensRadius - 9f).coerceAtLeast(0f)
    val centerLabel = (page + 1).toString()
    val centerNatural = naturalLabelWidthDp(centerLabel, advancesDp).coerceAtLeast(1f)
    val focusScale = minOf(1f, (2f * labelLimit) / centerNatural)
    val centerHalf = measureCurvedCenterLabelWidth(centerLabel, advancesDp, lensRadius, focusScale) * 0.5f
    val marks = mutableMapOf(page to RulerMark(0f, focusScale, 1f, centerHalf))
    for (side in -1..1 step 2) {
        var edge = centerHalf
        var distance = 1
        while (edge < halfWidth + 12f) {
            val index = page + side * distance
            if (index !in 0..lastPage) break
            val label = (index + 1).toString()
            val natural = naturalLabelWidthDp(label, advancesDp).coerceAtLeast(1f)
            val labelFitScale = minOf(1f, (2f * labelLimit) / natural)
            // Foreshorten the gap at the current cylindrical edge so outer gaps tighten smoothly with the curve.
            val gap = BaseLabelGapDp * evaluateRulerOptics(edge, lensRadius, 1f).scaleX
            val start = edge + gap
            val space = labelLimit - start
            val curvedWidth = if (distance <= MaxLabelsPerSide && space > 0f) {
                measureCurvedLabelFromEdge(label, advancesDp, start, side, lensRadius, labelFitScale)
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
        ReaderTopControlSurface(Capsule(), modifier = modifier, content = content)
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
 * The slider below owns accessibility and keyboard input for the same position.
 */
@Composable
internal fun ReaderPageRuler(
    value: Float,
    lastPage: Int,
    scrubbingLine: Boolean,
    backdrop: Backdrop?,
    onDrag: (Float) -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(value)
    val drag by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onFinish)
    val cancel by rememberUpdatedState(onCancel)
    val density = LocalDensity.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val projection = remember { Matrix() }
    val widthScratch = remember { FloatArray(8) }
    val ink = readerControlContentColor()
    val contrastShade = if (ink == Color.White) Color.Black else Color.White
    val digitFace = rememberRulerDigitFace()
    BoxWithConstraints(modifier.height(PageRulerHeight), contentAlignment = Alignment.Center) {
        val lensWidth = minOf(maxWidth * 0.78f, 184.dp)
        ReaderRulerSurface(backdrop, Modifier.size(lensWidth, 48.dp)) {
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
        val position by animateFloatAsState(
            targetValue = value,
            animationSpec = if (scrubbingLine || value % 1f != 0f) snap() else spring(0.95f, 580f),
        )
        // Interpolate between two complete cylindrical layouts. Each side keeps its own foreshortened
        // spacing across digit changes such as 99 -> 100, including while the pointer is between pages.
        val lower = position.toInt().coerceIn(0, lastPage)
        val upper = minOf(lower + 1, lastPage)
        val halfWidth = maxWidth.value / 2f
        val lensRadius = lensWidth.value / 2f
        fun layout(page: Int) = readerRulerLayout(page, lastPage, halfWidth, lensRadius, digitFace.advancesDp)
        val from = remember(lower, lastPage, halfWidth, digitFace) { layout(lower) }
        val to = remember(upper, lastPage, halfWidth, digitFace) { layout(upper) }
        val targets by rememberUpdatedState(if (position - lower < 0.5f) from else to)
        val step = with(density) { 34.dp.toPx() } * direction
        Canvas(
            Modifier.fillMaxSize().testTag("reader-page-ruler")
                .pointerInput(density, direction, lastPage) {
                    detectTapGestures { point ->
                        val offset = (point.x - size.width / 2f) / density.density * direction
                        val page = targets.minBy { abs(it.value.x - offset) }.key
                        if (page != current.roundToInt()) {
                            drag(page.toFloat())
                            finish()
                        }
                    }
                }
                .pointerInput(step, lastPage) {
                    var page = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { page = current },
                        onDragCancel = { cancel() },
                        onDragEnd = { finish() },
                    ) { change, dx ->
                        change.consume()
                        page = (page - dx / step).coerceIn(0f, lastPage.toFloat())
                        drag(page)
                    }
                },
        ) {
            val progress = (position - lower).coerceIn(0f, 1f)
            val lensLeftPx = center.x - (lensRadius - 3f).dp.toPx()
            val lensRightPx = center.x + (lensRadius - 3f).dp.toPx()
            val labelLimit = (lensRadius - 9f).coerceAtLeast(0f)
            for ((index, start) in from) {
                val end = to[index] ?: continue
                val offset = lerp(start.x, end.x, progress) * direction
                val x = center.x + offset.dp.toPx()
                val reveal = lerp(start.reveal, end.reveal, progress).coerceIn(0f, 1f)
                val halfSpan = lerp(start.halfWidth, end.halfWidth, progress)
                val distance = abs(offset)
                if (reveal < 0.40f) {
                    val span = (halfWidth - lensRadius).coerceAtLeast(1f)
                    val fade = ((halfWidth - distance) / span).coerceIn(0f, 1f)
                    val half = (1.5f + 4.2f * fade).dp.toPx()
                    val tickX = x + sign(offset) * halfSpan.dp.toPx()
                    val tickFade = ((0.40f - reveal) / 0.40f).coerceIn(0f, 1f)
                    val tickAlpha = fade.pow(1.25f) * tickFade * 0.92f
                    if (tickAlpha > 0.01f) {
                        val strokePx = (0.60f + 0.85f * fade).dp.toPx()
                        drawLine(
                            ink.copy(alpha = tickAlpha),
                            Offset(tickX, center.y - half), Offset(tickX, center.y + half),
                            strokePx, StrokeCap.Butt,
                        )
                    }
                }
                if (reveal <= 0f) continue
                val label = (index + 1).toString()
                val natural = naturalLabelWidthDp(label, digitFace.advancesDp).coerceAtLeast(1f)
                val fitScale = minOf(1f, (2f * labelLimit) / natural)
                val fullHalfSpan = if (reveal < 0.999f && reveal > 0.05f) halfSpan / reveal else halfSpan
                val revealShiftDp = sign(offset) * (fullHalfSpan - halfSpan)
                withTransform({
                    if (reveal < 1f) {
                        clipRect(left = lensLeftPx, right = lensRightPx)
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
                    )
                }
            }
        }
    }
}
