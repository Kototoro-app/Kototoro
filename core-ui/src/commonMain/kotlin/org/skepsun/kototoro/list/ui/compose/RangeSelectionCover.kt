package org.skepsun.kototoro.list.ui.compose

import androidx.compose.animation.core.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Null at the call site preserves the ordinary card treatment, including desktop and TV. */
data class RangeSelectionCover(val active: Boolean, val reducedMotion: Boolean)

fun Modifier.rangeLongClick(range: RangeSelectionCover?, action: () -> Unit): Modifier =
    if (range == null) this else semantics { onLongClick { action(); true } }

@Composable
fun Modifier.rangeSelectionCover(range: RangeSelectionCover?, selected: Boolean, shape: Shape): Modifier {
    if (range == null) return this
    // A freshly composed card inherits the settled selection. Only a card already on
    // screen when the mode changed should animate in from the idle state.
    val mounted = remember { mutableStateOf(range.active || selected) }
    if (!range.active && !selected && !mounted.value) return this
    val reveal = remember { Animatable(if (mounted.value) 1f else 0f) }
    LaunchedEffect(range.active, range.reducedMotion) {
        mounted.value = true
        reveal.animateTo(if (range.active) 1f else 0f, if (range.reducedMotion) snap() else tween(170))
        if (!range.active) mounted.value = false
    }
    val selectedTarget = if (selected && (mounted.value || range.reducedMotion)) 1f else 0f
    val progress = animateFloatAsState(selectedTarget,
        if (range.reducedMotion) snap() else spring(dampingRatio = .78f, stiffness = 560f), label = "cover")
    val fill = animateFloatAsState(selectedTarget,
        if (range.reducedMotion) snap() else tween(180), label = "check")
    val accent = MaterialTheme.colorScheme.primary
    val check = MaterialTheme.colorScheme.onPrimary
    return graphicsLayer {
        scaleX = 1f - .06f * progress.value
        scaleY = scaleX
    }.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val rim = Stroke(1.5.dp.toPx())
        val ring = Stroke(1.6.dp.toPx())
        val tick = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        val radius = if (size.width < 64.dp.toPx()) 8.dp.toPx() else 11.dp.toPx()
        val center = Offset(size.width - radius - 5.dp.toPx(), size.height - radius - 7.dp.toPx())
        onDrawWithContent {
            drawContent()
            val alpha = reveal.value
            if (alpha <= 0f) return@onDrawWithContent
            val t = fill.value
            if (t > 0f) drawOutline(outline, accent, alpha = t, style = rim)
            val r = radius * (.85f + .15f * alpha + .06f * t)
            drawCircle(lerp(Color.Black.copy(alpha = .48f), accent, t), r, center, alpha = alpha)
            drawCircle(Color.White, r, center, alpha = alpha, style = ring)
            val unit = r * t
            val middle = center + Offset(-.13f, .32f) * unit
            drawLine(check, center + Offset(-.47f, -.02f) * unit, middle, alpha = t, strokeWidth = tick.width,
                cap = tick.cap)
            drawLine(check, middle, center + Offset(.49f, -.34f) * unit, alpha = t, strokeWidth = tick.width,
                cap = tick.cap)
        }
    }
}
