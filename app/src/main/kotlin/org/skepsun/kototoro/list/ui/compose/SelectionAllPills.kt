package org.skepsun.kototoro.list.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.compose.currentAnimatorScale
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassSurface
import org.skepsun.kototoro.main.ui.compose.TopBarControlSurface
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val SelectionPillGap = 8.dp
internal val PillHeight = 48.dp

private val Offset.openFraction get() = (x + y - 1f).coerceIn(0f, 1f)

/**
 * X tracks Clear, Y tracks Select. Their sum controls the stretch. Switching directly between
 * empty and full keeps a single capsule, and a drag within the partial state never restarts it.
 */
@Composable
internal fun SelectionAllPills(
    selected: Int,
    total: Int,
    reduced: Boolean,
    labelWidth: Dp?,
    labelStyle: TextStyle,
    clearLabel: String,
    selectLabel: String,
    selectDescription: String,
    onClear: () -> Unit,
    onSelect: () -> Unit,
) {
    val clear = selected > 0
    val select = !clear || selected < total
    val target = Offset(if (clear) 1f else 0f, if (select) 1f else 0f)
    val scale = currentAnimatorScale()
    val instant = reduced || scale <= 0f
    val merging = !(clear && select)
    var amount by remember {
        // Long press enters with a partial selection. Let it split from the Select all state.
        mutableStateOf(if (!merging && !instant) Offset(0f, 1f) else target)
    }
    var frame by remember { mutableStateOf(selectionPillFrame(amount.openFraction, merging)) }
    val ripple = remember(target, instant, scale) { Animatable(0f) }
    LaunchedEffect(target, instant, scale) {
        val start = amount
        val initial = frame
        if (instant || start == target) {
            amount = target
            frame = selectionPillFrame(target.openFraction, merging)
        } else if (merging && start.openFraction == 0f) {
            // One capsule throughout. Its label boundary can reverse in place on a second tap.
            val duration = selectionSweepDuration(scale, abs(target.y - start.y))
            animate(start.y, target.y, animationSpec = tween(duration, easing = LinearEasing)) { y, _ ->
                amount = Offset(1f - y, y)
            }
        } else {
            val remaining = initial.remainingMotion(start.openFraction, target.openFraction)
            val duration = (selectionPillDuration(scale, merging) * remaining).roundToInt().coerceAtLeast(110)
            val blendUntil = if (start.openFraction > 0f && start.openFraction < 1f) .65f else 0f
            // On a full split, start both clocks on the same frame. Waiting for the first
            // separated outline to launch the wave costs another frame at the break.
            var waveStarted = !merging && start.openFraction == 0f
            if (waveStarted) {
                launch {
                    ripple.animateTo(1f, tween(selectionRippleDuration(scale),
                        delayMillis = (SelectionPillTear * duration).roundToInt(), easing = LinearEasing))
                }
            }
            animate(0f, 1f, animationSpec = tween(duration, easing = LinearEasing)) { progress, _ ->
                amount = lerp(start, target, progress)
                val next = selectionPillFrame(amount.openFraction, merging)
                // A quick reversal starts at the exact outline on screen, even during recoil.
                frame = if (progress < blendUntil) {
                    initial.blendTo(next, progress.smoothBetween(0f, blendUntil))
                } else next
                // Follow the actual outline on a reversal. A tap that never breaks the
                // strand should not launch another wave. Let the crest outlive the shape.
                if (!waveStarted && frame.separated != initial.separated) {
                    waveStarted = true
                    launch {
                        ripple.animateTo(1f, tween(selectionRippleDuration(scale), easing = LinearEasing))
                    }
                }
            }
        }
    }
    val width = labelWidth ?: PillHeight
    val sweep = if (!instant && merging && amount.openFraction == 0f && amount != target) {
        SelectionSweep(amount.y, down = select)
    } else null
    // The labels reach their slots first. Only the inner glass edges keep moving as the
    // strand stretches and pulls back, so the break cannot shake either touch target.
    val shift = (width + SelectionPillGap) * frame.travel
    val mirrored = LocalSelectionRail.current == null && LocalLayoutDirection.current == LayoutDirection.Rtl
    val selectEdge = if (mirrored) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight
    val clearEdge = if (mirrored) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft
    val fade = if (amount.openFraction >= 1f) 0f else (1f - frame.travel) / (1f - amount.openFraction)
    Box(
        Modifier.width(width * 2 + SelectionPillGap).height(64.dp),
        contentAlignment = selectEdge,
    ) {
        Box(Modifier.width(width + shift).fillMaxHeight(), contentAlignment = selectEdge) {
            val left = Modifier.align(clearEdge)
            val right = Modifier.align(selectEdge)
            val glassHeight = PillHeight * frame.height
            val gap = frame.gap * frame.retraction
            // Give the displaced rim and its shadow room outside the resting capsule bounds.
            Box(
                Modifier.matchParentSize().requiredWidth(width + shift + RipplePadding * 2)
                    .selectionGlassRipple(ripple.asState(), gap, if (merging) width else null, sweep, mirrored)
                    .padding(horizontal = RipplePadding),
                contentAlignment = Alignment.Center,
            ) {
                if (frame.retraction >= 1f) {
                    val body = (width + shift - gap) / 2
                    TopBarControlSurface(pressFeedbackEnabled = false,
                        modifier = left.size(body, glassHeight)) { }
                    TopBarControlSurface(pressFeedbackEnabled = false,
                        modifier = right.size(body, glassHeight)) { }
                } else {
                    val joined = frame.neck >= 1f && frame.taper == 0f
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth().height(glassHeight),
                        shape = if (joined) CircleShape else PinchedCapsule(frame, mirrored),
                        style = GlassDefaults.topBarChromeStyle(),
                        componentRole = GlassComponentRole.PillControl,
                        pressFeedbackEnabled = false,
                        lensEnabled = joined,
                    ) { }
                }
            }
            SelectionPillLabel(
                modifier = left.width(width),
                text = clearLabel, description = clearLabel, icon = R.drawable.ic_clear_all,
                showText = labelWidth != null, style = labelStyle,
                fraction = 1f - (1f - amount.x) * fade, sweep = sweep,
                visible = clear, enabled = true, onClick = onClear,
            )
            SelectionPillLabel(
                modifier = right.width(width),
                text = selectLabel, description = selectDescription, icon = R.drawable.ic_select_all,
                showText = labelWidth != null, style = labelStyle,
                fraction = 1f - (1f - amount.y) * fade, sweep = sweep,
                visible = select, enabled = total > 0, onClick = onSelect,
            )
        }
    }
}

@Composable
private fun SelectionPillLabel(
    modifier: Modifier,
    text: String,
    description: String,
    icon: Int,
    showText: Boolean,
    style: TextStyle,
    fraction: Float,
    sweep: SelectionSweep?,
    visible: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val reveal = if (sweep != null) 1f else ((fraction - .60f) / .30f).coerceIn(0f, 1f)
    if (reveal == 0f) return
    val control = if (visible && reveal >= .5f) {
        Modifier.semantics { contentDescription = description }.clickable(
            enabled = enabled, role = Role.Button, onClick = onClick,
        )
    } else Modifier.clearAndSetSemantics { }
    Box(modifier.height(PillHeight).clip(CircleShape).then(control), contentAlignment = Alignment.Center) {
        val label = Modifier.clearAndSetSemantics { }.graphicsLayer {
            if (sweep != null) {
                // The crest carries the outgoing word away and draws the next one in.
                // Keep letters whole and the touch target stationary throughout.
                val amount = if (visible) sweep.progress else 1f - sweep.progress
                alpha = amount.smoothBetween(.44f, .66f)
                translationY = (if (visible) -1 else 1) * sweep.direction * (1f - alpha) * 5.dp.toPx()
            } else {
                alpha = reveal
                scaleX = .76f + .24f * reveal
                scaleY = scaleX
            }
        }
        val color = MaterialTheme.colorScheme.onSurface.let { if (enabled) it else it.copy(alpha = .38f) }
        if (showText) Text(text, label, style = style, color = color, maxLines = 1)
        else Icon(painterResource(icon), null, label.size(22.dp), tint = color)
    }
}

// Keep the liquid bridge legible at fast system settings without delaying the first response.
// Compose applies the system scale to the result. A zero scale skips the motion completely.
internal fun selectionPillDuration(scale: Float, merging: Boolean): Int = when {
    scale <= 0f -> 0
    merging -> maxOf(390, (330f / scale).roundToInt())
    else -> maxOf(470, (380f / scale).roundToInt())
}

internal data class SelectionPillFrame(
    val travel: Float,
    val gap: Dp,
    // The neck runs from full thickness (+1) through contact (0) to fully rounded ends (-1).
    val neck: Float,
    val height: Float,
    // During coalescence the left end loses volume as the receiving end rises.
    val taper: Float = 0f,
) {
    val separated get() = neck < 0f
    val retraction get() = (-neck).coerceAtLeast(0f)

    // The split covers most of its distance early. Allow time to pull that width back
    // when a tap reverses the motion before the neck has even formed.
    fun remainingMotion(start: Float, target: Float): Float =
        maxOf(abs(target - start), .7f * abs(target - travel))

    fun blendTo(next: SelectionPillFrame, fraction: Float) = SelectionPillFrame(
        lerp(travel, next.travel, fraction),
        lerp(gap, next.gap, fraction),
        lerp(neck, next.neck, fraction),
        lerp(height, next.height, fraction),
        lerp(taper, next.taper, fraction),
    )
}

internal fun Float.smoothBetween(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun Float.pulse(start: Float, peak: Float, end: Float): Float =
    if (this < peak) smoothBetween(start, peak) else 1f - smoothBetween(peak, end)

internal fun selectionPillFrame(phase: Float, merging: Boolean): SelectionPillFrame =
    if (merging) mergeFrame(1f - phase) else splitFrame(phase)

private const val SelectionPillTear = .40f
private const val Contact = .145f
private const val MaxTaper = .36f

private fun splitFrame(t: Float): SelectionPillFrame {
    // Carry some outward speed all the way to the break. Rounding off the travel
    // before the neck releases leaves a visible pause with two stationary labels.
    val pull = (t / SelectionPillTear).coerceIn(0f, 1f)
    // Surface tension pulls the severed tips back. The opening peaks just after rupture,
    // then closes once towards its resting width without an oscillating spring.
    val peak = .50f
    val gap = if (t <= peak) {
        24.dp * t.smoothBetween(.08f, peak)
    } else {
        SelectionPillGap + 16.dp * (1f - t.smoothBetween(peak, .88f))
    }
    return SelectionPillFrame(
        travel = pull * (1f + .65f * (1f - pull)),
        gap = gap,
        neck = 1f - t.smoothBetween(.01f, SelectionPillTear) - t.smoothBetween(SelectionPillTear, .54f),
        height = 1f - .085f * t.pulse(0f, .17f, SelectionPillTear),
    )
}

private fun mergeFrame(t: Float): SelectionPillFrame {
    // First close the air gap. The liquid bridge fills fastest at contact, before
    // most of the horizontal motion. The left end then drains into the right.
    val fill = ((t - Contact) / (.60f - Contact)).coerceIn(0f, 1f)
    return SelectionPillFrame(
        travel = 1f - .07f * t.smoothBetween(0f, .22f) - .93f * t.smoothBetween(.16f, .76f),
        gap = SelectionPillGap * (1f - t.smoothBetween(0f, .24f)),
        neck = fill * (1.6f - .6f * fill) - (1f - t.smoothBetween(0f, Contact)),
        height = 1f + .105f * t.pulse(.18f, .60f, 1f),
        taper = MaxTaper * t.pulse(Contact, .49f, .775f),
    )
}

/** Keep one continuous glass outline until the neck breaks. */
internal data class PinchedCapsule(
    val frame: SelectionPillFrame,
    val mirrored: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline.Generic {
        val mid = size.width / 2f
        val centerY = size.height / 2f
        val halfGap = with(density) { frame.gap.toPx() / 2f }
        val radius = minOf(centerY, (minOf(mid, size.width - mid) - halfGap) / 2f)
        // Lengthen the shoulder as the left end shrinks. At full contact its curve
        // flows up into the right capsule, even after the notch has disappeared.
        val inset = centerY * frame.taper
        val leftRadius = radius * (1f - frame.taper)
        val taper = frame.taper / MaxTaper
        val left = lerp(mid - radius - halfGap, leftRadius, taper)
        val right = mid + radius + halfGap
        val throat = centerY * frame.neck.coerceAtLeast(0f)
        val pull = frame.retraction
        val tip = mid - halfGap * pull
        // Two cubic arcs per shoulder. Rotate the tangent at the neck from horizontal
        // to vertical as each tip springs back into its own cap.
        val endX = if (pull > 0f) tip else tip - (.7f * halfGap + .08f * radius)
        val path = Path()
        fun shoulder(isLeft: Boolean, top: Boolean, towardsTip: Boolean) {
            val x = if (isLeft) left else right
            val margin = if (isLeft) inset else 0f
            val y = if (top) margin else size.height - margin
            val dx = if (isLeft) mid - halfGap - left else -radius
            val dy = if (top) centerY - throat - margin else margin + throat - centerY
            // Blend the circular shoulder into a smooth slope as the tail drains.
            // Both curves use the same tangent on either side of their shared point.
            val weight = if (isLeft) taper else 0f
            val controlX = if (isLeft) lerp(endX, x + dx * .8333f, weight) else 2 * mid - endX
            val controlY = y + dy * (1f - .2652f * sqrt(pull))
            val startX = x + lerp(.2652f, .1667f, weight) * dx
            val joinX = x + lerp(.7071f, .5f, weight) * dx
            val joinY = y + lerp(.2929f, .5f, weight) * dy
            val tangentX = lerp(.1875f, .1667f, weight) * dx
            val tangentY = lerp(.1875f, .25f, weight) * dy
            if (towardsTip) {
                path.lineTo(x, y)
                path.cubicTo(startX, y, joinX - tangentX, joinY - tangentY, joinX, joinY)
                path.cubicTo(joinX + tangentX, joinY + tangentY, controlX, controlY,
                    if (isLeft) tip else 2 * mid - tip, y + dy)
            } else {
                path.cubicTo(controlX, controlY, joinX + tangentX, joinY + tangentY, joinX, joinY)
                path.cubicTo(joinX - tangentX, joinY - tangentY, startX, y, x, y)
            }
        }
        val leftCap = Rect(0f, inset, 2 * leftRadius, size.height - inset)
        val rightCap = Rect(size.width - 2 * radius, 0f, size.width, size.height)
        path.moveTo(leftRadius, leftCap.top)
        shoulder(isLeft = true, top = true, towardsTip = true)
        if (pull == 0f) {
            shoulder(isLeft = false, top = true, towardsTip = false)
            path.arcTo(rightCap, -90f, 180f, false)
            shoulder(isLeft = false, top = false, towardsTip = true)
        }
        shoulder(isLeft = true, top = false, towardsTip = false)
        path.arcTo(leftCap, 90f, 180f, false)
        path.close()
        if (pull > 0f) {
            path.moveTo(size.width - radius, rightCap.bottom)
            shoulder(isLeft = false, top = false, towardsTip = true)
            shoulder(isLeft = false, top = true, towardsTip = false)
            path.arcTo(rightCap, -90f, 180f, false)
            path.close()
        }
        // Only the merge tail is asymmetric. Mirror its outline, leaving the backdrop upright.
        if (mirrored && frame.taper > 0f) path.transform(Matrix().apply {
            this[0, 0] = -1f
            this[3, 0] = size.width
        })
        return Outline.Generic(path)
    }
}
