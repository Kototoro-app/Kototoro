package org.skepsun.kototoro.core.ui.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.RuntimeShaderCache
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.isRuntimeShaderSupported
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

/** A round-ended part of a [LiquidPillsShape]. [stretch] is the radius of the liquid towards the next part. */
@Immutable
data class LiquidPill(val start: Float, val end: Float, val stretch: Float = 0f)

/**
 * Three round-ended pills in a row that liquid can join, as one outline.
 *
 * The pills are as high as the surface and are measured from its start edge, in the unit of [width]. Unlike
 * other free outlines, the glass lens and rim light follow this one, so parts keep their material while they
 * run together or tear apart.
 */
@Immutable
data class LiquidPillsShape(val width: Float, val pills: List<LiquidPill>) : Shape {
    init {
        require(pills.size == PillCount)
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(LiquidOutline(LiquidRow(this, size, layoutDirection)).build())
}

private const val PillCount = 3

/** Whether liquid of radius [stretch] bridges two round ends of [radius] whose centres are [distance] apart. */
fun isLiquidJoined(distance: Float, radius: Float, stretch: Float): Boolean =
    distance < 2f * liquidReach(radius, stretch)

/** How far a round end of [radius] reaches from its centre when liquid of radius [stretch] clings to it. */
private fun liquidReach(radius: Float, stretch: Float): Float =
    sqrt(radius * radius + 2f * radius * stretch)

/** The pills in pixels, from left to right. */
private class LiquidRow(shape: LiquidPillsShape, size: Size, layoutDirection: LayoutDirection) {
    val radius = size.height / 2f

    /** The centres of the round ends of each pill. */
    val left = FloatArray(PillCount)
    val right = FloatArray(PillCount)

    /** The liquid between a pill and the next one, whether it joins them, and its circles for the shader. */
    val stretch = FloatArray(PillCount - 1)
    val joined = BooleanArray(PillCount - 1)
    val necks = FloatArray((PillCount - 1) * 4)

    init {
        val scale = size.width / shape.width
        val isRtl = layoutDirection == LayoutDirection.Rtl
        for (i in 0 until PillCount) {
            val pill = shape.pills[if (isRtl) PillCount - 1 - i else i]
            val start = (if (isRtl) shape.width - pill.end else pill.start) * scale
            val end = (if (isRtl) shape.width - pill.start else pill.end) * scale
            left[i] = start + radius
            right[i] = maxOf(end - radius, start + radius)
        }
        for (i in 0 until PillCount - 1) {
            stretch[i] = shape.pills[if (isRtl) PillCount - 2 - i else i].stretch * scale
            joined[i] = isLiquidJoined(left[i + 1] - right[i], radius, stretch[i])
            val middle = (right[i] + left[i + 1]) / 2f
            val reach = liquidReach(radius, stretch[i])
            necks[i * 4] = if (joined[i]) middle else right[i] + reach
            necks[i * 4 + 1] = if (joined[i]) middle else left[i + 1] - reach
            necks[i * 4 + 2] = if (joined[i]) rise(i) else stretch[i]
            necks[i * 4 + 3] = stretch[i]
        }
    }

    /**
     * How far the parts have become one plain pill, whose ends then get the smooth corners of the resting
     * glass pills. It fades with the first dent, while that is still too shallow to be seen.
     */
    val smoothness: Float
        get() {
            val dent = maxOf(left[1] - right[0], left[2] - right[1])
            val room = (right[2] - left[0]) / (2f * radius)
            return room.coerceIn(0f, 1f) * (1f - dent / (radius * .25f)).coerceIn(0f, 1f)
        }

    /** How far the circle resting on both ends lies from the middle line. */
    fun rise(index: Int): Float {
        val half = (left[index + 1] - right[index]).coerceAtLeast(0f) / 2f
        val reach = radius + stretch[index]
        return sqrt((reach * reach - half * half).coerceAtLeast(0f))
    }

    fun ends() = FloatArray(PillCount * 2) { if (it % 2 == 0) left[it / 2] else right[it / 2] }

    /**
     * The middle and half width of the body each pill belongs to. Neighbours count as far as their neck is
     * open, so that nothing jumps when it snaps.
     */
    fun bodies(): FloatArray {
        val from = FloatArray(PillCount) { left[it] - radius }
        val to = FloatArray(PillCount) { right[it] + radius }
        val open = FloatArray(PillCount - 1) { if (joined[it]) ((rise(it) - stretch[it]) / radius).coerceIn(0f, 1f) else 0f }
        for (i in 1 until PillCount) from[i] = lerp(from[i], from[i - 1], open[i - 1])
        for (i in PillCount - 2 downTo 0) to[i] = lerp(to[i], to[i + 1], open[i])
        return FloatArray(PillCount * 2) {
            if (it % 2 == 0) (from[it / 2] + to[it / 2]) / 2f else (to[it / 2] - from[it / 2]) / 2f
        }
    }

    fun applyTo(shader: RuntimeShader) {
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("pills", ends())
        shader.setFloatUniform("bodies", bodies())
        shader.setFloatUniform("necks", necks)
    }
}

/** Draws the outline of a [LiquidRow]. */
private class LiquidOutline(private val row: LiquidRow) {
    private val radius = row.radius
    private val path = Path()

    fun build(): Path {
        val smoothness = row.smoothness
        if (smoothness > 0f) {
            smoothPill(row.left.first() - radius, row.right.last() + radius, smoothness)
            return path
        }
        var first = 0
        while (first < PillCount) {
            var last = first
            while (last < PillCount - 1 && row.joined[last]) last++
            contour(first, last)
            first = last + 1
        }
        return path
    }

    /**
     * The curve of `RoundedRectangle` in com.kyant.shapes for a corner of half the height. Points are the way
     * in from the end and from the top, in radii: for a circle, and for a pill with room for smooth corners.
     */
    private fun smoothPill(start: Float, end: Float, smoothness: Float) {
        fun x(at: Float, isRight: Boolean) = if (isRight) end - at * radius else start + at * radius
        fun y(at: Float, isTop: Boolean) = if (isTop) at * radius else (2f - at) * radius
        fun mix(circle: Float, smooth: Float) = lerp(circle, smooth, smoothness)
        val flat = mix(1f, 1.6667f)
        val firstX = mix(.957f, 1.0962f)
        val secondX = mix(.8027f, .82f)
        val shoulderX = mix(.6173f, .5865f)
        val shoulderY = mix(.0763f, .0967f)
        val thirdX = mix(.3715f, .336f)
        val thirdY = mix(.178f, .2005f)
        val fourthX = mix(.1773f, .1646f)
        val fourthY = mix(.3731f, .4033f)
        fun corner(isRight: Boolean, isTop: Boolean, isInwards: Boolean) {
            val points = floatArrayOf(
                flat, 0f, firstX, 0f, secondX, 0f, shoulderX, shoulderY,
                thirdX, thirdY, fourthX, fourthY, .0758f, .6178f,
                0f, .8008f, 0f, .9543f, 0f, 1f,
            )
            fun px(i: Int) = x(points[(if (isInwards) 9 - i else i) * 2], isRight)
            fun py(i: Int) = y(points[(if (isInwards) 9 - i else i) * 2 + 1], isTop)
            path.lineTo(px(0), py(0))
            for (i in 1..7 step 3) path.cubicTo(px(i), py(i), px(i + 1), py(i + 1), px(i + 2), py(i + 2))
        }
        path.moveTo(x(flat, isRight = false), 0f)
        corner(isRight = true, isTop = true, isInwards = false)
        corner(isRight = true, isTop = false, isInwards = true)
        corner(isRight = false, isTop = false, isInwards = false)
        corner(isRight = false, isTop = true, isInwards = true)
        path.close()
    }

    private fun contour(first: Int, last: Int) {
        path.moveTo(row.left[first], 0f)
        for (i in first until last) strand(i, top = true)
        end(row.right[last], if (last < PillCount - 1) row.stretch[last] else 0f, isRight = true)
        for (i in last - 1 downTo first) strand(i, top = false)
        end(row.left[first], if (first > 0) row.stretch[first - 1] else 0f, isRight = false)
        path.close()
    }

    /** Runs over the first end, along the circle resting on both ends, and over the second end. */
    private fun strand(index: Int, top: Boolean) {
        val from = if (top) row.right[index] else row.left[index + 1]
        val to = if (top) row.left[index + 1] else row.right[index]
        val rise = row.rise(index)
        val half = (row.left[index + 1] - row.right[index]).coerceAtLeast(0f) / 2f
        val angle = degrees(-rise, half)
        val turn = if (top) 0f else 180f
        arc(from, radius, radius, turn - 90f, 90f + angle)
        arc(
            x = (from + to) / 2f,
            y = if (top) radius - rise else radius + rise,
            radius = row.stretch[index],
            start = turn + angle + 180f,
            sweep = -180f - 2f * angle,
        )
        arc(to, radius, radius, turn - 180f - angle, 90f + angle)
    }

    /** A free end. Liquid that has just snapped still draws it out to a point. */
    private fun end(center: Float, stretch: Float, isRight: Boolean) {
        val turn = if (isRight) 0f else 180f
        val side = if (isRight) 1f else -1f
        if (stretch < MinRadius) {
            arc(center, radius, radius, turn - 90f, 180f)
            return
        }
        val reach = liquidReach(radius, stretch)
        val angle = degrees(-stretch, reach)
        arc(center, radius, radius, turn - 90f, 90f + angle)
        arc(center + side * reach, radius - side * stretch, stretch, turn + angle + 180f, -90f - angle)
        arc(center + side * reach, radius + side * stretch, stretch, turn - 90f, -90f - angle)
        arc(center, radius, radius, turn - angle, 90f + angle)
    }

    private fun arc(x: Float, y: Float, radius: Float, start: Float, sweep: Float) {
        if (radius < MinRadius) return
        path.arcTo(Rect(x - radius, y - radius, x + radius, y + radius), start, sweep, false)
    }

    private fun degrees(y: Float, x: Float): Float = atan2(y, x) * 180f / PI.toFloat()

    private companion object {
        const val MinRadius = .05f
    }
}

/**
 * The outward normal and the distance to the edge of the pills and their liquid. The last component is the
 * strength of the lens: a thin neck bends less, and nothing on its middle line, where its two sides meet.
 * That wears off with the last of the liquid, so that no flat line stays in the round end it leaves.
 */
private const val LiquidEdge = """
uniform float radius;
uniform float2 pills[3];
uniform float2 bodies[3];
uniform float4 necks[2];

float4 liquidEdge(float2 p, out float2 body) {
    float4 edge = float4(0.0, 0.0, -100000.0, 1.0);
    body = bodies[0];
    for (int i = 0; i < 3; i++) {
        float2 v = float2(p.x - clamp(p.x, pills[i].x, pills[i].y), p.y);
        float inside = radius - length(v);
        if (inside > edge.z) {
            edge = float4(v, inside, 1.0);
            body = bodies[i];
        }
    }
    float y = abs(p.y);
    for (int i = 0; i < 2; i++) {
        float a = pills[i].y;
        float b = pills[i + 1].x;
        float4 neck = necks[i];
        if (p.x > a && p.x < b &&
            y * (neck.x - a) < neck.z * (p.x - a) && y * (b - neck.y) < neck.z * (b - p.x)) {
            float side = p.x * 2.0 < a + b ? neck.x : neck.y;
            float2 v = float2(side - p.x, neck.z - y);
            float middle = max(length(float2(v.x, neck.z)) - neck.w, 0.01);
            float reach = p.x * 2.0 < a + b ? side - a : b - side;
            float end = clamp(abs(v.x) * neck.z / max(v.y * reach, 0.001), 0.0, 1.0);
            float strength = mix(clamp((neck.z - neck.w) / radius, 0.0, 1.0), 1.0, end * end);
            float hold = smoothstep(0.0, 0.3 * radius, neck.w);
            edge = float4(v.x, p.y < 0.0 ? -v.y : v.y, length(v) - neck.w,
                mix(1.0, strength * smoothstep(0.0, 0.5, y / middle), hold));
        }
    }
    edge.xy /= max(length(edge.xy), 0.001);
    return edge;
}
"""

/** The lens of the Backdrop library, with the liquid outline in place of a rounded rectangle. */
private const val LiquidLensShader = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float saturation;
uniform float chromaticAberration;
$LiquidEdge
half4 at(float2 coord) {
    half4 c = content.eval(coord);
    if (saturation == 1.0 || c.a <= 0.0) return c;
    half3 rgb = c.rgb / c.a;
    half l = dot(rgb, half3(0.213, 0.715, 0.072));
    return half4(clamp(mix(half3(l), rgb, half(saturation)), 0.0, 1.0) * c.a, c.a);
}

half4 main(float2 coord) {
    float2 body;
    float2 p = coord + offset - float2(0.0, radius);
    float4 edge = liquidEdge(p, body);
    if (edge.z >= refractionHeight) return at(coord);
    float x = 1.0 - max(edge.z, 0.0) / refractionHeight;
    float2 centered = float2(p.x - body.x, p.y);
    float2 normal = edge.xy;
    if (depthEffect > 0.0) normal = normalize(normal + depthEffect * normalize(centered));
    float2 bend = -(1.0 - sqrt(1.0 - x * x)) * refractionAmount * edge.w * normal;
    float2 bent = clamp(coord + bend, -offset, size - offset);
    if (chromaticAberration == 0.0) return at(bent);

    float2 spread = bend * centered.x * centered.y / (body.y * radius);
    half4 red = at(bent + spread);
    half4 orange = at(bent + spread * (2.0 / 3.0));
    half4 yellow = at(bent + spread * (1.0 / 3.0));
    half4 green = at(bent);
    half4 cyan = at(bent - spread * (1.0 / 3.0));
    half4 blue = at(bent - spread * (2.0 / 3.0));
    half4 purple = at(bent - spread);
    return half4(
        (red.r + orange.r + yellow.r) / 3.5 + purple.r / 7.0,
        orange.g / 7.0 + (yellow.g + green.g + cyan.g) / 3.5,
        (cyan.b + blue.b + purple.b) / 3.0,
        (red.a + orange.a + yellow.a + green.a + cyan.a + blue.a + purple.a) / 7.0);
}
"""

/** The library's directional rim light. Its ambient variant only lights the side that faces away. */
private const val LiquidRimShader = """
layout(color) uniform half4 color;
uniform float2 light;
uniform float falloff;
uniform float ambient;
$LiquidEdge
half4 main(float2 coord) {
    float2 body;
    float facing = dot(liquidEdge(coord - float2(0.0, radius), body).xy, light);
    half intensity = half(pow(abs(facing), falloff));
    if (ambient == 0.0) return color * intensity;
    half lit = half(step(0.0, facing));
    return half4(lit, lit, lit, 1.0) * intensity;
}
"""

/** The counterpart of the library's `lens` for a surface with a [LiquidPillsShape]. */
internal fun BackdropEffectScope.liquidLens(
    shape: LiquidPillsShape,
    refractionHeight: Float,
    refractionAmount: Float,
    depthEffect: Boolean,
    chromaticAberration: Boolean,
    saturation: Float,
) {
    if (!isRuntimeShaderSupported()) {
        if (saturation != 1f) colorControls(saturation = saturation)
        return
    }
    padding = (padding - refractionHeight).coerceAtLeast(0f)
    runtimeShaderEffect("LiquidLens", LiquidLensShader, "content") {
        LiquidRow(shape, this@liquidLens.size, layoutDirection).applyTo(this)
        setFloatUniform("size", this@liquidLens.size.width, this@liquidLens.size.height)
        setFloatUniform("offset", -padding, -padding)
        setFloatUniform("refractionHeight", refractionHeight)
        setFloatUniform("refractionAmount", refractionAmount)
        setFloatUniform("depthEffect", if (depthEffect) 1f else 0f)
        setFloatUniform("saturation", saturation)
        setFloatUniform("chromaticAberration", if (chromaticAberration) 1f else 0f)
    }
}

/** [style] on the outline of [liquid]. The library's own shaders light a rounded rectangle. */
@Immutable
internal data class LiquidRimStyle(val style: HighlightStyle, val liquid: LiquidPillsShape) : HighlightStyle {
    override val color: Color get() = style.color
    override val blendMode: BlendMode get() = style.blendMode

    override fun DrawScope.createShader(shape: Shape, runtimeShaderCache: RuntimeShaderCache): RuntimeShader? {
        if (!isRuntimeShaderSupported() || style is HighlightStyle.Plain) return null
        val directional = style as? HighlightStyle.Default
        val angle = (directional?.angle ?: 45f) * PI.toFloat() / 180f
        return runtimeShaderCache.obtainRuntimeShader("LiquidRim", LiquidRimShader).apply {
            LiquidRow(liquid, size, layoutDirection).applyTo(this)
            setColorUniform("color", color.copy(alpha = 1f))
            setFloatUniform("light", kotlin.math.cos(angle), kotlin.math.sin(angle))
            setFloatUniform("falloff", directional?.falloff ?: 1f)
            setFloatUniform("ambient", if (directional == null) 1f else 0f)
        }
    }
}
