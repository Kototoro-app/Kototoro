package org.skepsun.kototoro.core.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Material's bounded ripple, drawn by Compose.
 *
 * Material on Android shows a press with the system's `RippleDrawable`. That one is animated by the render thread,
 * which redraws the whole window between the app's own frames until the ripple has faded. When the tap opens a page,
 * those redraws fall into the page's busiest frames, and on a large screen each costs about as much as a frame.
 *
 * Shape, strength and timing are Material's.
 */
object ComposeRipple : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = ComposeRippleNode(interactionSource)

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = -1
}

/** Makes [ComposeRipple] the default press feedback. Belongs directly inside a `MaterialTheme`, which sets its own. */
@Composable
fun ProvideComposeRipple(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIndication provides ComposeRipple, content = content)
}

private class ComposeRippleNode(
    private val interactionSource: InteractionSource,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private val ripples = LinkedHashMap<PressInteraction.Press, PressRipple>()

    /** Hovers, focuses and drags that last, the latest at the end. It alone decides the tint. */
    private val lasting = ArrayList<Interaction>()
    private var tinted: Interaction? = null
    private var tint = Animatable(0f)

    override fun onAttach() {
        // Undispatched, so that a press right after attaching is not missed.
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> press(interaction)
                    is PressInteraction.Release -> ripples[interaction.press]?.release()
                    is PressInteraction.Cancel -> ripples[interaction.press]?.release()
                    else -> updateTint(interaction)
                }
            }
        }
    }

    override fun onDetach() {
        ripples.clear()
        lasting.clear()
        tinted = null
        // A list reuses this node for another item, which must start clean.
        tint = Animatable(0f)
    }

    private fun press(press: PressInteraction.Press) {
        ripples.values.forEach(PressRipple::release)
        val ripple = PressRipple(press.pressPosition)
        ripples[press] = ripple
        coroutineScope.launch {
            try {
                ripple.run()
            } finally {
                ripples.remove(press)
                invalidateDraw()
            }
        }
        invalidateDraw()
    }

    private fun updateTint(interaction: Interaction) {
        when (interaction) {
            is HoverInteraction.Enter, is FocusInteraction.Focus, is DragInteraction.Start -> lasting += interaction
            is HoverInteraction.Exit -> lasting -= interaction.enter
            is FocusInteraction.Unfocus -> lasting -= interaction.focus
            is DragInteraction.Stop -> lasting -= interaction.start
            is DragInteraction.Cancel -> lasting -= interaction.start
        }
        val previous = tinted
        val current = lasting.lastOrNull()
        if (current == previous) return
        tinted = current
        val target = when (current) {
            is HoverInteraction.Enter -> HOVER_ALPHA
            is FocusInteraction.Focus -> FOCUS_ALPHA
            is DragInteraction.Start -> DRAG_ALPHA
            else -> 0f
        }
        val millis = when {
            current is FocusInteraction.Focus || current is DragInteraction.Start -> TINT_IN_MILLIS
            current == null && previous is DragInteraction.Start -> DRAG_OUT_MILLIS
            else -> TINT_MILLIS
        }
        coroutineScope.launch { tint.animateTo(target, tween(millis, easing = LinearEasing)) }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val tintAlpha = tint.value
        if (tintAlpha <= 0f && ripples.isEmpty()) return
        val color = currentValueOf(LocalContentColor)
        if (tintAlpha > 0f) drawRect(color, alpha = tintAlpha)
        if (ripples.isNotEmpty()) {
            clipRect { ripples.values.forEach { with(it) { draw(color) } } }
        }
    }
}

/** One press: a circle that grows from the finger until it fills the control, stays while held, then fades. */
private class PressRipple(private val origin: Offset) {
    private val growth = Animatable(0f)
    private val fade = Animatable(1f)
    private val released = CompletableDeferred<Unit>()
    private var isReleased by mutableStateOf(false)

    suspend fun run() {
        growth.animateTo(1f, tween(GROW_MILLIS, easing = LinearEasing))
        released.await()
        fade.animateTo(0f, tween(FADE_OUT_MILLIS, easing = LinearEasing))
    }

    fun release() {
        isReleased = true
        released.complete(Unit)
    }

    fun DrawScope.draw(color: Color) {
        val grown = growth.value
        // A quick tap is over before the circle has faded in. It shows at full strength for the rest of its growth.
        val strength = when {
            grown == 1f -> fade.value
            isReleased -> 1f
            else -> (grown * GROW_MILLIS / FADE_IN_MILLIS).coerceAtMost(1f)
        }
        if (strength <= 0f) return
        drawCircle(
            color = color,
            radius = lerp(
                start = size.maxDimension * START_RADIUS_FRACTION,
                stop = hypot(size.width, size.height) / 2 + EXTRA_RADIUS.toPx(),
                fraction = FastOutSlowInEasing.transform(grown),
            ),
            center = lerp(origin, center, grown),
            alpha = strength * PRESS_ALPHA,
        )
    }
}

private const val PRESS_ALPHA = 0.10f
private const val HOVER_ALPHA = 0.08f
private const val FOCUS_ALPHA = 0.10f
private const val DRAG_ALPHA = 0.16f

private const val FADE_IN_MILLIS = 75
private const val GROW_MILLIS = 225
private const val FADE_OUT_MILLIS = 150
private const val TINT_MILLIS = 15
private const val TINT_IN_MILLIS = 45
private const val DRAG_OUT_MILLIS = 150

private const val START_RADIUS_FRACTION = 0.3f
private val EXTRA_RADIUS = 10.dp
