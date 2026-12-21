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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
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

enum class GlassControlIndicationMode {
    /** Non-iOS styles (Material, Expressive, E-Ink): keep `LocalIndication.current` (ripple, focus, hover). */
    PlatformDefault,

    /** Live iOS liquid glass on a pressable role: defer to the surface's own lens/highlight/scale press reaction. */
    DeferToLiveGlass,

    /** iOS fallback / non-pressable glass control: draw lightweight zero-recomposition [GlassPressIndication]. */
    GlassPressTint,
}

/**
 * Resolves which indication policy an interactive control inside a glass container should use.
 * Preserves [GlassControlIndicationMode.PlatformDefault] on non-iOS styles, defers to active
 * live-glass press feedback when available, and falls back to [GlassControlIndicationMode.GlassPressTint]
 * on iOS degraded/fallback or non-pressable roles.
 */
fun resolveGlassControlIndicationMode(
    isIosStyle: Boolean,
    isLiveGlass: Boolean,
    componentRole: GlassComponentRole,
    pressFeedbackEnabled: Boolean,
): GlassControlIndicationMode = when {
    !isIosStyle -> GlassControlIndicationMode.PlatformDefault
    shouldDeferPressFeedbackToLiveGlass(
        isLiveGlass = isLiveGlass,
        componentRole = componentRole,
        pressFeedbackEnabled = pressFeedbackEnabled,
    ) -> GlassControlIndicationMode.DeferToLiveGlass
    else -> GlassControlIndicationMode.GlassPressTint
}

/**
 * Lightweight Compose-drawn press tint that replaces Android Material's RenderThread
 * `RippleDrawable` on iOS Glass controls. Runs entirely inside a [DrawModifierNode] with zero
 * recompositions on press/release and no asynchronous RenderThread redraw callbacks.
 *
 * When [shape] is non-null, the press tint is drawn directly to that shape's outline so controls
 * whose clickable modifier sits outside a clipped surface never spill past rounded corners.
 */
class GlassPressIndication(
    val color: Color,
    pressedAlpha: Float = GlassPressOverlayAlpha,
    val shape: Shape? = null,
) : IndicationNodeFactory {

    val pressedAlpha: Float = clampGlassPressAlpha(pressedAlpha)

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        GlassPressIndicationNode(interactionSource, color, pressedAlpha, shape)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlassPressIndication) return false
        return color == other.color && pressedAlpha == other.pressedAlpha && shape == other.shape
    }

    override fun hashCode(): Int {
        var result = color.hashCode()
        result = 31 * result + pressedAlpha.hashCode()
        result = 31 * result + (shape?.hashCode() ?: 0)
        return result
    }
}

private class GlassPressIndicationNode(
    private val interactionSource: InteractionSource,
    private val color: Color,
    private val pressedAlpha: Float,
    private val shape: Shape?,
) : Modifier.Node(), DrawModifierNode {

    private val alphaAnim = Animatable(0f)

    override fun onAttach() {
        // Use UNDISPATCHED so a recycled node (e.g. inside LazyRow / ReusableContentHost) snaps
        // any leftover press tint back to 0f synchronously before the first reattached draw frame.
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            alphaAnim.snapTo(0f)
            var pressCount = 0
            var wasPressed = false
            var animJob: Job? = null
            interactionSource.interactions.collect { interaction ->
                val isRelease = interaction is PressInteraction.Release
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
                if (isPressed) {
                    animJob?.cancel()
                    animJob = launch {
                        alphaAnim.animateTo(
                            targetValue = pressedAlpha,
                            animationSpec = tween(durationMillis = GlassPressInDurationMs),
                        )
                    }
                } else if (isRelease) {
                    // On a quick tap (such as a fast tap inside a LazyRow where Press and Release
                    // arrive close together), let the short 80 ms press-in complete before fading
                    // out so the tap still renders crisp feedback.
                    val pendingPressJob = animJob
                    animJob = launch {
                        if (pendingPressJob != null && pendingPressJob.isActive) {
                            pendingPressJob.join()
                        } else if (alphaAnim.value == 0f) {
                            alphaAnim.animateTo(
                                targetValue = pressedAlpha,
                                animationSpec = tween(durationMillis = GlassPressInDurationMs),
                            )
                        }
                        alphaAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = GlassPressOutDurationMs),
                        )
                    }
                } else {
                    // Cancelled gestures (e.g. scroll take-over) clear promptly without waiting.
                    animJob?.cancel()
                    animJob = launch {
                        alphaAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = GlassPressOutDurationMs),
                        )
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = alphaAnim.value
        if (alpha > 0f) {
            val tint = color.copy(alpha = color.alpha * alpha)
            if (shape != null) {
                drawOutline(
                    outline = shape.createOutline(size, layoutDirection, this),
                    color = tint,
                )
            } else {
                drawRect(color = tint)
            }
        }
    }
}

@Composable
fun rememberGlassPressIndication(
    color: Color = MaterialTheme.colorScheme.onSurface,
    pressedAlpha: Float = GlassPressOverlayAlpha,
    shape: Shape? = null,
): IndicationNodeFactory = remember(color, pressedAlpha, shape) {
    GlassPressIndication(color = color, pressedAlpha = pressedAlpha, shape = shape)
}
