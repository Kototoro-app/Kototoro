package org.skepsun.kototoro.list.ui.compose

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val RipplePadding = 8.dp

internal data class SelectionSweep(val position: Float, val down: Boolean) {
    val progress get() = if (down) position else 1f - position
    val direction get() = if (down) 1f else -1f
}

internal fun selectionSweepDuration(scale: Float, distance: Float): Int =
    if (scale <= 0f) 0 else (maxOf(340f, 280f / scale) * distance).roundToInt()

// This clock continues after the two controls have reached their final sizes.
internal fun selectionRippleDuration(scale: Float): Int =
    if (scale <= 0f) 0 else maxOf(360, (300f / scale).roundToInt())

/** One outward-moving crest. Its wake dissipates before it can reflect off the far edge. */
internal fun rippleStrength(progress: Float): Float {
    val rise = (progress / .16f).coerceIn(0f, 1f)
    val fall = ((1f - progress) / .55f).coerceIn(0f, 1f)
    return rise * rise * (3f - 2f * rise) * fall * fall * (3f - 2f * fall)
}

@Composable
internal fun Modifier.selectionGlassRipple(
    clock: State<Float>,
    gap: Dp,
    receivingWidth: Dp?,
    sweep: SelectionSweep?,
    mirrored: Boolean,
): Modifier {
    // The crest outlives the shape animation. Update the layer for its remaining frames
    // without recomposing the labels, layout, and glass surfaces.
    val moving = remember(clock) { derivedStateOf { clock.value > 0f && clock.value < 1f } }
    val visible = if (sweep == null) moving.value else rippleStrength(sweep.progress) > 0f
    if (Build.VERSION.SDK_INT >= 33) {
        return refractGlass(clock, visible, gap, receivingWidth, sweep, mirrored)
    }
    if (!visible) return this
    // Older renderers can move light across the captured glass but cannot displace its pixels.
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val progress = clock.value
        val strength = rippleStrength(sweep?.progress ?: progress)
        val reach = receivingWidth?.toPx() ?: (center.x - RipplePadding.toPx())
        val front = progress * reach
        val band = reach * .19f
        val shadow = Color.Black.copy(alpha = .13f * strength)
        val glint = Color.White.copy(alpha = .28f * strength)
        val light = if (sweep != null) {
            val y = center.y + (sweep.position - .5f) * PillHeight.toPx()
            val colors = listOf(Color.Transparent, shadow, glint, Color.Transparent)
            Brush.verticalGradient(
                if (sweep.down) colors else colors.reversed(),
                startY = y - 12.dp.toPx(), endY = y + 12.dp.toPx(),
            )
        } else if (receivingWidth == null) {
            val radius = front + band
            Brush.radialGradient(
                0f to Color.Transparent,
                ((front - band) / radius).coerceAtLeast(.001f) to shadow,
                (front / radius).coerceAtLeast(.002f) to glint,
                1f to Color.Transparent,
                center = center, radius = radius,
            )
        } else {
            val x = if (mirrored) RipplePadding.toPx() + reach - front
                else size.width - RipplePadding.toPx() - reach + front
            val direction = if (mirrored) -1f else 1f
            Brush.horizontalGradient(
                listOf(Color.Transparent, shadow, glint, Color.Transparent),
                startX = x - 2f * band * direction, endX = x + band * direction,
            )
        }
        drawRect(light, blendMode = BlendMode.SrcAtop)
    }
}

@RequiresApi(33)
@Composable
private fun Modifier.refractGlass(
    clock: State<Float>,
    visible: Boolean,
    gap: Dp,
    receivingWidth: Dp?,
    sweep: SelectionSweep?,
    mirrored: Boolean,
): Modifier {
    // Keep one shader per control. Only the glass layer receives the effect, never its labels.
    val shader = remember { RuntimeShader(RippleShader) }
    if (!visible) return this
    return graphicsLayer {
        val progress = clock.value
        val strength = rippleStrength(sweep?.progress ?: progress)
        val halfGap = gap.toPx() / 2f
        val padding = RipplePadding.toPx()
        // On contact, anchor a single wave to the receiving pill. The moving seam
        // would otherwise pull the wave backwards as the pair contracts.
        val reach = receivingWidth?.toPx() ?: (size.width / 2f - padding - halfGap)
        val origin = when {
            receivingWidth == null -> size.width / 2f
            mirrored -> padding + reach
            else -> size.width - padding - reach
        }
        val front = progress * reach * (1f + .12f * (1f - progress))
        val band = (reach * .19f).coerceIn(11.dp.toPx(), 20.dp.toPx())
        shader.setFloatUniform("geometry", origin, size.height / 2f, halfGap, PillHeight.toPx() / 2f)
        if (sweep != null) {
            val y = (sweep.position - .5f) * PillHeight.toPx()
            shader.setFloatUniform("wave", y, 7.dp.toPx(), strength, 2f * sweep.direction)
        } else {
            val direction = if (receivingWidth == null) 0f else if (mirrored) -1f else 1f
            shader.setFloatUniform("wave", front, band, strength, direction)
        }
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "glass").asComposeRenderEffect()
    }
}

// Measure distance from each end of the broken strand. A rounded crest followed by one
// shallow trough lifts the rim locally. The slope refracts the live backdrop under it.
private const val RippleShader = """
    uniform shader glass;
    uniform float4 geometry;
    uniform float4 wave;

    half4 main(float2 xy) {
        float2 p = xy - geometry.xy;
        if (abs(wave.w) > 1.5) {
            // Roll a horizontal highlight and its softer trailing shadow over the label boundary.
            float direction = sign(wave.w);
            float q = direction * (p.y - wave.x) / wave.y;
            float crest = exp(-q * q);
            float tail = q + 1.35;
            float wake = exp(-tail * tail);
            float lift = (crest - 0.45 * wake) * wave.z;
            half4 color = glass.eval(xy - float2(0.0, direction * lift * wave.y * 0.44));
            float light = (0.26 * crest - 0.13 * wake) * wave.z;
            return half4(clamp(color.rgb + half3(light * color.a), half3(0.0), half3(color.a)), color.a);
        }
        float2 delta = float2(sign(p.x) * max(0.0, abs(p.x) - geometry.z), p.y);
        float distance = length(delta);
        // Ease the displacement away from the origin so opposite refraction
        // directions cannot fold the rim back over the very tip of the glass.
        float2 normal = delta / max(distance, 0.65 * geometry.w);
        if (abs(wave.w) > 0.5) {
            // A curved front sweeps toward the fixed end as the moving lobe is absorbed.
            float curve = p.y / (2.0 * geometry.w);
            distance = p.x * wave.w + 0.5 * p.y * curve;
            normal = normalize(float2(wave.w, curve));
        }
        float q = (distance - wave.x) / wave.y;
        float crest = exp(-q * q);
        float tail = q + 1.45;
        float wake = 0.32 * exp(-tail * tail);
        float height = (crest - wake) * wave.z;
        float slope = (q * crest - tail * wake) * wave.z;
        float rim = smoothstep(0.45, 1.0, abs(p.y) / geometry.w);
        float2 bend = normal * (geometry.w * 0.35 * slope * (1.0 - rim));
        bend.y += clamp(p.y, -geometry.w, geometry.w) * (0.17 * height);
        half4 color = glass.eval(xy - bend);
        float light = (0.31 * slope + 0.08 * height + 0.09 * rim * crest * wave.z) * (1.0 - 0.35 * normal.y);
        return half4(clamp(color.rgb + half3(light * color.a), half3(0.0), half3(color.a)), color.a);
    }
"""
