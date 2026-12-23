package org.skepsun.kototoro.core.ui.chapters

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.isRuntimeShaderSupported
import org.skepsun.kototoro.core.ui.compose.supportsVariableBlurRadius
import kotlin.math.asin
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Runs the chapter directory like a conveyor belt: one flat, full-width surface that curves away and
 * melts into the panel only in a band at the top and bottom edge. Both providers are read while drawing, so motion
 * never recomposes or measures rows.
 */
@Stable
class ChapterDirectoryMotion(
    /** Part of the list below the visible edge of its host, such as a sheet that is only half open. */
    val hiddenBottomPx: () -> Float = { 0f },
    /** Milliseconds since the panel opened; [CHAPTER_ENTRANCE_TOTAL_MILLIS] or more leaves every chapter in place. */
    val entranceMillis: () -> Float = { CHAPTER_ENTRANCE_TOTAL_MILLIS.toFloat() },
    val edgeBlur: ChapterEdgeBlur = ChapterEdgeBlur(),
) {
    /** Turns true with the first laid out chapter, so that hosts can hold the entrance until there is one to move. */
    var hasChapters by mutableStateOf(false)
        internal set
}

/** Blur radius where chapters meet each edge; it falls to nothing within a short band, like the main tabs' edges. */
@Immutable
data class ChapterEdgeBlur(val top: Dp = 0.dp, val bottom: Dp = 0.dp)

/** Null keeps the directory plain, which is also what reduced effects, E-ink and television hosts use. */
val LocalChapterDirectoryMotion = staticCompositionLocalOf<ChapterDirectoryMotion?> { null }

/** How far the belt has turned away where it meets the panel's edge; a quarter turn would squash it to a line. */
private const val BELT_EDGE_ANGLE = 1.28f

/** Share of the band in which the belt melts into the panel; the curve's shader has the same number. */
private const val BELT_MELT_FRACTION = 0.14f
private const val BELT_MAX_VIEWPORT_FRACTION = 0.21f
private val BeltBand = 110.dp
private val BeltEdgeBlur = 2.5.dp
private val EdgeBlurBand = 36.dp

/** The curve shows more belt than the band is tall. The list is laid out this much past each edge to supply it. */
internal val ChapterBeltOverscan: Dp = BeltBand * (BELT_EDGE_ANGLE / sin(BELT_EDGE_ANGLE) - 1f)

/** Extra room above a located chapter, so that it rests on the flat part of the belt. */
internal val ChapterLocateInset = 48.dp

private const val ENTRANCE_STAGGER_MILLIS = 85f
private const val ENTRANCE_ITEM_MILLIS = 620f
private const val ENTRANCE_MAX_SLOT = 9f
private val EntranceRise = 240.dp

const val CHAPTER_ENTRANCE_TOTAL_MILLIS: Int =
    (ENTRANCE_ITEM_MILLIS + ENTRANCE_STAGGER_MILLIS * ENTRANCE_MAX_SLOT).toInt()

/** Height of the curved band at each edge. A half open panel gets a proportionally smaller one. */
internal fun chapterBeltBand(maximum: Float, visibleHeight: Float): Float =
    min(maximum, visibleHeight * BELT_MAX_VIEWPORT_FRACTION).coerceAtLeast(1f)

/**
 * Extra belt between the flat part and a point [distance] from the panel's edge, for a belt that has turned by [angle]
 * where it reaches the edge. The shader below evaluates the same curve for every pixel.
 */
internal fun chapterBeltShift(distance: Float, band: Float, angle: Float = BELT_EDGE_ANGLE): Float {
    val along = band - distance.coerceIn(0f, band)
    if (along <= 0f || angle < 0.01f) return 0f
    val radius = band / sin(angle)
    return radius * asin(along / radius) - along
}

/** Without anything beyond an edge the belt stays flat there, so the first and last chapters are never bent. */
internal fun chapterBeltEngagement(contentBeyond: Float, band: Float): Float {
    val fraction = (contentBeyond / band).coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}

internal fun chapterEntranceFraction(millis: Float, slot: Int): Float =
    ((millis - slot.coerceIn(0, ENTRANCE_MAX_SLOT.toInt()) * ENTRANCE_STAGGER_MILLIS) / ENTRANCE_ITEM_MILLIS)
        .coerceIn(0f, 1f)

/** Runs in quickly and settles without overshooting, as a belt coming to rest. */
internal fun chapterEntranceEasing(fraction: Float): Float {
    val left = 1f - fraction
    return 1f - left * left * left
}

/** The laid out content in the list's own coordinates; edges are infinite while there are more chapters beyond it. */
internal class ChapterBeltExtent(val top: Float, val bottom: Float, val itemAt: (y: Float) -> Int?)

/** The curve at both edges for one list position, shared by the shader and by touch handling. */
internal class ChapterBeltShape(
    val top: Float,
    val bottom: Float,
    maxBand: Float,
    extent: ChapterBeltExtent,
) {
    val band = chapterBeltBand(maxBand, bottom - top)
    val topAmount = chapterBeltEngagement(top - extent.top, band)
    val bottomAmount = chapterBeltEngagement(extent.bottom - bottom, band)

    /** The point of the flat list that is drawn at [y]. */
    fun source(y: Float): Float = if (y - top < bottom - y) {
        y - chapterBeltShift(y - top, band, topAmount * BELT_EDGE_ANGLE)
    } else {
        y + chapterBeltShift(bottom - y, band, bottomAmount * BELT_EDGE_ANGLE)
    }
}

private val EmptyBelt = ChapterBeltExtent(0f, 0f) { null }

internal fun LazyListState.beltExtent(): ChapterBeltExtent {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return EmptyBelt
    val last = info.visibleItemsInfo.last()
    return ChapterBeltExtent(
        top = if (first.index > 0) Float.NEGATIVE_INFINITY else (first.offset - info.viewportStartOffset).toFloat(),
        bottom = if (last.index < info.totalItemsCount - 1) Float.POSITIVE_INFINITY else {
            (last.offset + last.size - info.viewportStartOffset).toFloat()
        },
        itemAt = { y ->
            val offset = y + info.viewportStartOffset
            info.visibleItemsInfo.firstOrNull { offset >= it.offset && offset < it.offset + it.size }?.index
        },
    )
}

internal fun LazyGridState.beltExtent(): ChapterBeltExtent {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return EmptyBelt
    val last = info.visibleItemsInfo.last()
    return ChapterBeltExtent(
        top = if (first.index > 0) Float.NEGATIVE_INFINITY else (first.offset.y - info.viewportStartOffset).toFloat(),
        bottom = if (last.index < info.totalItemsCount - 1) Float.POSITIVE_INFINITY else {
            (last.offset.y + last.size.height - info.viewportStartOffset).toFloat()
        },
        // The curve only moves things vertically, so the row is all that can differ.
        itemAt = { y ->
            val offset = y + info.viewportStartOffset
            info.visibleItemsInfo.firstOrNull { offset >= it.offset.y && offset < it.offset.y + it.size.height }?.row
        },
    )
}

/**
 * Bends the whole list as one surface: rows keep their full width and only get shorter towards the edge, the way a
 * belt looks from the front. The list is laid out past both edges to supply the curve, so the caller adds
 * [ChapterBeltOverscan] to its vertical content padding. Before Android 13 the list stays flat.
 */
internal fun Modifier.chapterBelt(
    motion: ChapterDirectoryMotion,
    bend: ChapterBeltBend,
    extent: () -> ChapterBeltExtent,
): Modifier {
    fun Density.shape(listHeight: Float): ChapterBeltShape {
        val overscan = ChapterBeltOverscan.toPx().roundToInt().toFloat()
        val bottom = listHeight - overscan - motion.hiddenBottomPx().coerceAtLeast(0f)
        return ChapterBeltShape(overscan, bottom, BeltBand.toPx(), extent())
    }
    return clipToBounds()
        .chapterBeltOverscan()
        .then(if (isRuntimeShaderSupported()) Modifier.ignoreMisplacedTaps(motion, extent) { shape(it) } else Modifier)
        .graphicsLayer { renderEffect = bend.effect(shape(size.height), motion.edgeBlur, size, this) }
}

/**
 * Compose resolves touches on the flat list. Where the curve shows one row and the flat list has another at the same
 * place, a tap would open the wrong chapter, so it does nothing there. Scrolling does not depend on that press.
 */
private fun Modifier.ignoreMisplacedTaps(
    motion: ChapterDirectoryMotion,
    extent: () -> ChapterBeltExtent,
    shape: Density.(listHeight: Float) -> ChapterBeltShape,
): Modifier = pointerInput(motion, extent) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val itemAt = extent().itemAt
        val y = down.position.y
        if (itemAt(y) != itemAt(shape(size.height.toFloat()).source(y))) down.consume()
    }
}

private fun Modifier.chapterBeltOverscan(): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedHeight) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val overscan = ChapterBeltOverscan.toPx().roundToInt()
    val height = constraints.maxHeight + overscan * 2
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, constraints.maxHeight) { placeable.place(0, -overscan) }
}

/** Flies a chapter up into place, one row after another. Rows stay level and at their own size all the way. */
internal fun Modifier.chapterEntrance(motion: ChapterDirectoryMotion, row: () -> Int): Modifier = graphicsLayer {
    val millis = motion.entranceMillis()
    // Once everything is in place the list's scroll position is not even observed here.
    if (millis >= CHAPTER_ENTRANCE_TOTAL_MILLIS) return@graphicsLayer
    applyEntrance(chapterEntranceFraction(millis, row()))
}

private fun GraphicsLayerScope.applyEntrance(fraction: Float) {
    translationY = (1f - chapterEntranceEasing(fraction)) * EntranceRise.toPx()
    alpha = (fraction * 3f).coerceAtMost(1f)
    // Cards overlap nothing of their own, so fading each draw avoids an offscreen buffer per chapter.
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** Position of a row below the first one inside the panel. */
internal fun LazyListState.entranceRow(index: Int, overscanPx: Int): Int {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull { it.offset + it.size > info.viewportStartOffset + overscanPx }
    return if (first == null) 0 else index - first.index
}

internal fun LazyGridState.entranceRow(index: Int, overscanPx: Int): Int {
    val info = layoutInfo
    val items = info.visibleItemsInfo
    val first = items.firstOrNull { it.offset.y + it.size.height > info.viewportStartOffset + overscanPx }
    val item = items.firstOrNull { it.index == index }
    return if (first == null || item == null) 0 else item.row - first.row
}

/**
 * Blur radii down a list of [height] pixels, or null when neither edge has chapters beyond it. The radius follows the
 * curve's engagement, so the first and last chapters stay sharp.
 */
internal fun chapterEdgeBlurStops(
    shape: ChapterBeltShape,
    height: Float,
    maxBand: Float,
    blur: ChapterEdgeBlur,
): List<BlurStop>? {
    val top = blur.top * shape.topAmount
    val bottom = blur.bottom * shape.bottomAmount
    if (shape.bottom <= shape.top || top <= 0.dp && bottom <= 0.dp) return null
    val band = chapterBeltBand(maxBand, shape.bottom - shape.top)
    return listOf(
        BlurStop(0f, top),
        BlurStop(shape.top / height, top),
        BlurStop((shape.top + band) / height, 0.dp),
        BlurStop((shape.bottom - band) / height, 0.dp),
        BlurStop(shape.bottom / height, bottom),
        BlurStop(1f, bottom),
    )
}

/** Keeps the compiled shaders of one list and builds a new effect only when the belt's shape changes. */
internal class ChapterBeltBend {
    private val curve by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(CHAPTER_BELT_SHADER) }
    private val fade by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(CHAPTER_EDGE_FADE_SHADER) }
    private var key: List<Any>? = null
    private var effect: RenderEffect? = null

    fun effect(shape: ChapterBeltShape, blur: ChapterEdgeBlur, size: Size, density: Density): RenderEffect? {
        if (shape.topAmount <= 0f && shape.bottomAmount <= 0f || !isRuntimeShaderSupported()) return null
        val next = listOf(shape.top, shape.bottom, shape.band, shape.topAmount, shape.bottomAmount, blur, size, density.density)
        if (next == key) return effect
        key = next
        return with(density) { create(shape, blur, size) }.also { effect = it }
    }

    private fun Density.create(shape: ChapterBeltShape, blur: ChapterEdgeBlur, size: Size): RenderEffect {
        val stops = if (supportsVariableBlurRadius()) {
            chapterEdgeBlurStops(shape, size.height, EdgeBlurBand.toPx(), blur)
        } else {
            null
        }
        val fadesTop = stops != null && blur.top > 0.dp
        val fadesBottom = stops != null && blur.bottom > 0.dp
        curve.setFloatUniform("edges", shape.top, shape.bottom)
        curve.setFloatUniform("band", shape.band)
        curve.setFloatUniform("amounts", shape.topAmount, shape.bottomAmount)
        curve.setFloatUniform("melts", if (fadesTop) 0f else shape.topAmount, if (fadesBottom) 0f else shape.bottomAmount)
        curve.setFloatUniform("edgeAngle", BELT_EDGE_ANGLE)
        curve.setFloatUniform("edgeBlur", BeltEdgeBlur.toPx())
        val bent = chapterBeltRenderEffect(curve, "content")
        if (stops == null) return bent

        val blurred = BlurRadiusSpec.verticalGradient(stops).createRenderEffect(size, this, TileMode.Clamp)
        // The blur spreads color past the rim, where the list's bounds would cut it off in a visible line. A blurred
        // edge therefore melts into the panel after the blur, which leaves nothing there to cut.
        fade.setFloatUniform("edges", shape.top, shape.bottom)
        fade.setFloatUniform("height", shape.band * BELT_MELT_FRACTION)
        fade.setFloatUniform("amounts", if (fadesTop) shape.topAmount else 0f, if (fadesBottom) shape.bottomAmount else 0f)
        return chainRenderEffects(chapterBeltRenderEffect(fade, "content"), chainRenderEffects(blurred, bent))
    }
}

internal expect fun chapterBeltRenderEffect(shader: RuntimeShader, contentName: String): RenderEffect

/** Applies [outer] to the result of [inner]. */
internal expect fun chainRenderEffects(outer: RenderEffect, inner: RenderEffect): RenderEffect

private const val CHAPTER_EDGE_FADE_SHADER = """
uniform shader content;
uniform float2 edges;
uniform float2 amounts;
uniform float height;

half4 main(float2 p) {
    float top = mix(1.0, smoothstep(0.0, height, p.y - edges.x), amounts.x);
    float bottom = mix(1.0, smoothstep(0.0, height, edges.y - p.y), amounts.y);
    return content.eval(p) * (top * bottom);
}
"""

/** Seen from the front, a belt on a roller only gets shorter; nothing is scaled sideways. */
private const val CHAPTER_BELT_SHADER = """
uniform shader content;
uniform float2 edges;
uniform float band;
uniform float2 amounts;
uniform float2 melts;
uniform float edgeAngle;
uniform float edgeBlur;

half4 main(float2 p) {
    float fromTop = p.y - edges.x;
    float fromBottom = edges.y - p.y;
    bool upper = fromTop < fromBottom;
    float along = clamp(band - (upper ? fromTop : fromBottom), 0.0, band);
    float amount = upper ? amounts.x : amounts.y;
    float angle = amount * edgeAngle;
    if (along <= 0.0 || angle < 0.01) return content.eval(p);

    float radius = band / sin(angle);
    float turned = asin(along / radius);
    float shift = radius * turned - along;
    float2 source = float2(p.x, p.y + (upper ? -shift : shift));

    // Averaging along the squashed direction keeps text and artwork smooth where many rows share a pixel.
    float near = along / band;
    float blur = amount * edgeBlur * near * near * near;
    float squash = 1.0 / max(cos(turned), 0.15);
    half4 sum = half4(0.0);
    float total = 0.0;
    for (int i = -3; i <= 3; i++) {
        float step = float(i) / 3.0;
        float weight = exp(-1.5 * step * step);
        float across = blur * step;
        float down = (0.5 * (squash - 1.0) + blur) * step;
        sum += content.eval(source + float2(across, down)) * weight;
        sum += content.eval(source + float2(-across, down)) * weight;
        total += 2.0 * weight;
    }
    half4 color = sum / total;

    // Only the last sliver melts into the panel, where the belt is seen almost edge on.
    return color * mix(1.0, smoothstep(0.0, 0.14, 1.0 - near), upper ? melts.x : melts.y);
}
"""
