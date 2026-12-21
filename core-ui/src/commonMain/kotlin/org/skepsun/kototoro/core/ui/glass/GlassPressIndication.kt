package org.skepsun.kototoro.core.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.launch

const val GlassPressOverlayAlpha = 0.14f
private const val GlassPressInDurationMs = 80
private const val GlassPressOutDurationMs = 160

internal fun clampGlassPressAlpha(alpha: Float): Float = alpha.coerceIn(0f, 1f)

/**
 * Returns `true` when a live liquid-glass surface already renders its own press feedback
 * (lens boost, rim highlight, inner shadow, and scale), so inner click targets can omit
 * indication instead of layering Material's RenderThread `RippleDrawable` or a duplicate wash.
 *
 * Returns `false` when the surface is on a Material/Stable fallback, reduced motion disables
 * glass press feedback, or the role is not pressable — callers should then attach
 * [rememberGlassPressIndication] so taps still get lightweight Compose press feedback without
 * Material's RenderThread `RippleDrawable`.
 */
fun shouldDeferPressFeedbackToLiveGlass(
    isLiveGlass: Boolean,
    componentRole: GlassComponentRole,
    pressFeedbackEnabled: Boolean,
): Boolean = isLiveGlass &&
    shouldTrackGlassPress(componentRole, pressFeedbackEnabled) &&
    GlassTuningScope.fromRole(componentRole) in GlassTuning.pressableRoles

/**
 * Lightweight Compose-drawn press tint that replaces Android Material's RenderThread
 * `RippleDrawable` on iOS Glass controls. Runs entirely inside a [DrawModifierNode] with zero
 * recompositions on press/release and no asynchronous RenderThread redraw callbacks.
 */
class GlassPressIndication(
    val color: Color,
    pressedAlpha: Float = GlassPressOverlayAlpha,
) : IndicationNodeFactory {

    val pressedAlpha: Float = clampGlassPressAlpha(pressedAlpha)

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlassPressIndicationNode(interactionSource, color, pressedAlpha)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlassPressIndication) return false
        return color == other.color && pressedAlpha == other.pressedAlpha
    }

    override fun hashCode(): Int {
        var result = color.hashCode()
        result = 31 * result + pressedAlpha.hashCode()
        return result
    }
}

private class GlassPressIndicationNode(
    private val interactionSource: InteractionSource,
    private val color: Color,
    private val pressedAlpha: Float,
) : Modifier.Node(), DrawModifierNode {

    private val alphaAnim = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var pressCount = 0
            var wasPressed = false
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> pressCount += 1
                    is PressInteraction.Release,
                    is PressInteraction.Cancel,
                    -> pressCount = (pressCount - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                val isPressed = pressCount > 0
                if (isPressed == wasPressed) return@collect
                wasPressed = isPressed
                val target = if (isPressed) pressedAlpha else 0f
                val duration = if (isPressed) GlassPressInDurationMs else GlassPressOutDurationMs
                launch {
                    alphaAnim.animateTo(
                        targetValue = target,
                        animationSpec = tween(durationMillis = duration),
                    )
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = alphaAnim.value
        if (alpha > 0f) {
            drawRect(color = color.copy(alpha = color.alpha * alpha))
        }
    }
}

@Composable
fun rememberGlassPressIndication(
    color: Color = MaterialTheme.colorScheme.onSurface,
    pressedAlpha: Float = GlassPressOverlayAlpha,
): IndicationNodeFactory = remember(color, pressedAlpha) {
    GlassPressIndication(color = color, pressedAlpha = pressedAlpha)
}
