package org.skepsun.kototoro.core.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.BackdropQuality
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.effect

internal expect fun supportsVariableBlurRadius(): Boolean

/**
 * One step of the progressive blur. Positions run from the screen edge (0) to the content side of the band (1): the
 * step is fully present up to [fullUntil] and fades linearly to zero by [fadeEnd].
 */
internal class ImmersiveEdgeBlurStep(val radiusFraction: Float, val fullUntil: Float, val fadeEnd: Float)

/**
 * The fallback mixes adjacent radii over equal thirds of the band. The sharp base keeps the composite opaque, so the
 * original page is replaced rather than showing through a second opacity fade.
 */
internal val ImmersiveEdgeBlurSteps = listOf(
    ImmersiveEdgeBlurStep(radiusFraction = 0f, fullUntil = 1f, fadeEnd = 1f),
    ImmersiveEdgeBlurStep(radiusFraction = 1f / 3f, fullUntil = 2f / 3f, fadeEnd = 1f),
    ImmersiveEdgeBlurStep(radiusFraction = 2f / 3f, fullUntil = 1f / 3f, fadeEnd = 2f / 3f),
    ImmersiveEdgeBlurStep(radiusFraction = 1f, fullUntil = 0f, fadeEnd = 1f / 3f),
)

/** Each mask cross-fades neighbouring radii while the opaque base keeps the total opacity fixed. */
internal fun immersiveEdgeBlurMaskStops(step: ImmersiveEdgeBlurStep, edge: ImmersiveEdge): Array<Pair<Float, Color>> {
    if (step.radiusFraction == 0f) {
        return arrayOf(0f to Color.Black, 1f to Color.Black)
    }
    val fromEdge = listOf(
        0f to Color.Black,
        step.fullUntil to Color.Black,
        step.fadeEnd to Color.Transparent,
        1f to Color.Transparent,
    ).distinctBy { it.first }
    return when (edge) {
        ImmersiveEdge.TOP -> fromEdge
        ImmersiveEdge.BOTTOM -> fromEdge.map { (position, color) -> 1f - position to color }.reversed()
    }.toTypedArray()
}

/** Two endpoints let the platform interpolate the radius linearly across the entire band. */
internal fun immersiveEdgeBlurRadiusStops(edge: ImmersiveEdge, radius: Dp): List<BlurStop> =
    when (edge) {
        ImmersiveEdge.TOP -> listOf(BlurStop(0f, radius), BlurStop(1f, 0.dp))
        ImmersiveEdge.BOTTOM -> listOf(BlurStop(0f, 0.dp), BlurStop(1f, radius))
    }

/**
 * Resolution of the variable blur relative to the screen. The blur takes up to one sample per pixel of radius in each
 * direction, so half the resolution needs about an eighth of the samples. A narrow blur is cheap anyway and too weak to
 * hide the resampling, so it keeps the screen resolution.
 */
internal fun immersiveEdgeBlurResolution(quality: Float, radiusPx: Float): Float =
    if (quality < BackdropQuality.QUALITY && radiusPx >= HalfResolutionMinRadiusPx) 0.5f else 1f

/** Two pixels of the half-resolution copy: a narrower blur can no longer hide the resampling. */
private const val OpaqueCopyRadiusPx = 4f

/** Limits the part of the band in which the half-resolution copy fades out to a sixth. */
private const val HalfResolutionMinRadiusPx = OpaqueCopyRadiusPx * 6f

/**
 * Opacity of the half-resolution copy. It follows the radius below [OpaqueCopyRadiusPx], so the page itself meets the
 * content side.
 */
internal fun immersiveEdgeBlurCopyStops(edge: ImmersiveEdge, radiusPx: Float): Array<Pair<Float, Color>> {
    val fromEdge = listOf(
        0f to Color.Black,
        1f - OpaqueCopyRadiusPx / radiusPx to Color.Black,
        1f to Color.Transparent,
    )
    return when (edge) {
        ImmersiveEdge.TOP -> fromEdge
        ImmersiveEdge.BOTTOM -> fromEdge.map { (position, color) -> 1f - position to color }.reversed()
    }.toTypedArray()
}

/** Records the band at [immersiveEdgeBlurResolution], whatever scale the other glass surfaces use. */
private class ImmersiveEdgeBackdrop(source: Backdrop, private val resolution: Float) : Backdrop by source {
    override val effectInputScale: Float get() = resolution / BackdropQuality.inputScale

    // The fade is part of the recorded copy, so the band itself needs no full-size buffer.
    override val prefersAutoCompositing: Boolean get() = true
}

/**
 * A progressive blur of [backdrop] under one immersive edge: the radius itself falls off continuously from the screen
 * edge to nothing at the content side. The blurred copy stays opaque wherever the blur is visible: fading it there would
 * mix sharp text back into the blur and leave a readable outline. The separate tint gradient controls the surface
 * opacity.
 *
 * Android 13+ uses Compose's spatially varying [BlurRadiusSpec] (a separable per-pixel-radius AGSL blur) as a Backdrop
 * effect. It runs again for every frame in which the page moves, so its layer follows [immersiveEdgeBlurResolution] and
 * [immersiveEdgeBlurCopyStops] joins it to the page. At full resolution the zero-radius end already meets the page
 * without a sampling seam. Android 12 and desktop cross-fade [ImmersiveEdgeBlurSteps].
 *
 * The half-resolution copy averages a screen-size one. Drawn straight at half the size, a page bitmap wider than the
 * screen would skip pixels, and its fine screentone would flicker while it scrolls.
 */
@Composable
fun BoxScope.ImmersiveEdgeBlur(
    backdrop: Backdrop,
    edge: ImmersiveEdge,
    height: Dp,
    radius: Dp,
    modifier: Modifier = Modifier,
) {
    if (supportsVariableBlurRadius()) {
        val spec = remember(edge, radius) { BlurRadiusSpec.verticalGradient(immersiveEdgeBlurRadiusStops(edge, radius)) }
        val resolution = immersiveEdgeBlurResolution(
            quality = BackdropQuality.inputScale,
            radiusPx = with(LocalDensity.current) { radius.toPx() },
        )
        val source = remember(backdrop, resolution) { ImmersiveEdgeBackdrop(backdrop, resolution) }
        val effects: BackdropEffectScope.() -> Unit = remember(spec) { { effect(spec.createRenderEffect(size, this)) } }
        val screenCopy = rememberGraphicsLayer()
        val drawCopyBlock: DrawScope.(DrawScope.() -> Unit) -> Unit = remember(edge, radius, resolution, screenCopy) {
            { drawCopy ->
                if (resolution == 1f) {
                    drawCopy()
                } else {
                    screenCopy.compositingStrategy = CompositingStrategy.Offscreen
                    screenCopy.record((size / resolution).toIntSize()) {
                        scale(1f / resolution, pivot = Offset.Zero) { drawCopy() }
                    }
                    scale(resolution, pivot = Offset.Zero) { drawLayer(screenCopy) }
                    val stops = immersiveEdgeBlurCopyStops(edge, radius.toPx())
                    drawRect(
                        brush = Brush.verticalGradient(colorStops = stops, startY = 0f, endY = size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
        Box(
            modifier = modifier
                .height(height)
                .drawPlainBackdrop(
                    backdrop = source,
                    shape = { RectangleShape },
                    effects = effects,
                    onDrawBackdrop = drawCopyBlock,
                ),
        )
    } else {
        ImmersiveEdgeSteppedBlur(backdrop, edge, height, radius, modifier)
    }
}

/**
 * The fallback approximates the radius with linear cross-fades between neighbouring uniform blurs. Their composite
 * stays opaque; only the radius approaches zero at the content side.
 */
@Composable
private fun ImmersiveEdgeSteppedBlur(
    backdrop: Backdrop,
    edge: ImmersiveEdge,
    height: Dp,
    radius: Dp,
    modifier: Modifier,
) {
    Box(modifier = modifier.height(height)) {
        ImmersiveEdgeBlurSteps.forEach { step ->
            val effects: BackdropEffectScope.() -> Unit = remember(radius, step) {
                { blur((radius * step.radiusFraction).toPx()) }
            }
            val drawMask: DrawScope.() -> Unit = remember(edge, step) {
                val stops = immersiveEdgeBlurMaskStops(step, edge)
                val mask: DrawScope.() -> Unit = {
                    drawRect(
                        brush = Brush.verticalGradient(colorStops = stops, startY = 0f, endY = size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                mask
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawPlainBackdrop(
                        backdrop = backdrop,
                        shape = { RectangleShape },
                        effects = effects,
                        onDrawFront = drawMask,
                    ),
            )
        }
    }
}
