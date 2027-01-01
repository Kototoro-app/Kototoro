package org.skepsun.kototoro.reader.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

internal class SmartZoomLens {
    var session by mutableIntStateOf(0)
        private set
    var pressed by mutableStateOf(false)
        private set
    var point by mutableStateOf(Offset.Zero)
        private set

    fun move(position: Offset) {
        if (!pressed) session++
        point = position
        pressed = true
    }

    var onLift: ((Offset) -> Unit)? = null

    fun release(at: Offset? = null) {
        if (pressed && at != null) onLift?.let { commit ->
            point = at
            commit(at)
        }
        pressed = false
    }
}

/** A balloon cut out along its drawn edge. It grows out of its place on the page and sinks back into it. */
internal class GrownBalloon(val outline: Path, val bounds: Rect) {
    val growth = Animatable(0f)

    /** Where it floats, kept while it sinks back after the finger has moved on. */
    var place by mutableStateOf(bounds.center)
    var zoom by mutableStateOf(1f)
}

internal data class LensFrame(val bounds: Rect, val source: Offset, val zoom: Float)

internal fun lensFrame(view: Size, finger: Offset, region: Rect?, dp: Float): LensFrame {
    // Large windows get a larger lens, so whole paragraphs still fit.
    val width = minOf(maxOf(312 * dp, view.width * .4f), view.width * .86f)
    val height = minOf(maxOf(240 * dp, view.height * .28f), view.height * .38f)
    val fit = region?.let { minOf(width / (it.width + 12 * dp), height / (it.height + 12 * dp)) } ?: 0f
    val target = region?.takeIf { fit >= 1.25f }
    val zoom = if (target == null) 2.35f else minOf(3.2f, fit)
    val w = minOf(width, maxOf(144 * dp, target?.let { (it.width + 12 * dp) * zoom } ?: 224 * dp))
    val h = minOf(height, maxOf(96 * dp, target?.let { (it.height + 12 * dp) * zoom } ?: 148 * dp))
    val center = target?.center ?: finger
    val x = center.x.coerceIn(w / 2 + view.width * .03f, view.width * .97f - w / 2)
    val gap = minOf(46 * dp, view.height * .08f)
    val pointerY = finger.y.coerceIn(0f, view.height)
    val y = if (pointerY >= height + gap + view.height * .04f) {
        pointerY - gap - h / 2
    } else {
        pointerY + gap + h / 2
    }
    val dx = w / (2 * zoom)
    val dy = h / (2 * zoom)
    val source = Offset(center.x.coerceIn(dx, view.width - dx), center.y.coerceIn(dy, view.height - dy))
    return LensFrame(Rect(Offset(x - w / 2, y - h / 2), Size(w, h)), source, zoom)
}

/** Snapshot the target under the final finger position, not whichever crop completed most recently. */
internal fun bubbleLookupRegion(targets: List<SmartZoomTarget>, point: Offset, viewport: IntSize, density: Float): Rect {
    val region = targets.at(point)?.let { it.balloon?.box ?: it.focus }
    if (region != null) return region
    val frame = lensFrame(Size(viewport.width.toFloat(), viewport.height.toFloat()), point, null, density)
    val half = Offset(frame.bounds.width, frame.bounds.height) / (2f * frame.zoom)
    return Rect(frame.source - half, frame.source + half)
}

/** Null when the balloon already fills most of the screen; its lettering then goes into the plain lens. */
internal fun balloonFrame(view: Size, finger: Offset, balloon: Rect, dp: Float): LensFrame? {
    if (balloon.isEmpty) return null
    val zoom = minOf(2.6f, view.width * .92f / balloon.width, view.height * .4f / balloon.height)
    if (zoom < 1.25f) return null
    val size = balloon.size * zoom
    val x = balloon.center.x.coerceIn(size.width / 2 + view.width * .03f, view.width * .97f - size.width / 2)
    val gap = minOf(40 * dp, view.height * .07f)
    val pointerY = finger.y.coerceIn(0f, view.height)
    val above = pointerY - gap - size.height
    val top = if (above >= view.height * .03f) above else pointerY + gap
    return LensFrame(Rect(Offset(x - size.width / 2, top), size), balloon.center, zoom)
}

@Composable
internal fun Modifier.smartZoomLens(
    lens: SmartZoomLens,
    model: SmartZoomModel?,
    onLookup: ((Rect) -> Unit)?,
    lookupPinned: Boolean,
): Modifier {
    val page = rememberGraphicsLayer()
    val thumbnail = rememberGraphicsLayer()
    val closeUp = rememberGraphicsLayer()
    val cutout = rememberGraphicsLayer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val haptics = LocalHapticFeedback.current
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var targets by remember(lens.session) { mutableStateOf(emptyList<SmartZoomTarget>()) }
    if (model != null) {
        LaunchedEffect(model) {
            try {
                model.prepare()
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { model.release() }
            }
        }
    }
    var frozenTargets by remember(lens.session) { mutableStateOf(emptyList<SmartZoomTarget>()) }
    SideEffect {
        lens.onLift = onLookup?.let { commit ->
            { position ->
                if (viewport.width > 0 && viewport.height > 0) {
                    frozenTargets = targets
                    commit(bubbleLookupRegion(frozenTargets, position, viewport, density.density))
                }
            }
        }
    }
    val pressed = lens.pressed || lookupPinned
    var searching by remember(lens.session) { mutableStateOf(model != null) }
    LaunchedEffect(lens.session) {
        // A ready model answers within this time, and the balloon can grow without a lens flashing up first.
        delay(SEARCH_MILLIS)
        searching = false
    }
    val margin = 8 * density.density
    // Drawn at twice the input size and averaged afterwards. The lens always draws the original display list.
    suspend fun look(layer: GraphicsLayer, area: Rect, size: IntSize): List<SmartZoomBox>? {
        val drawn = IntSize(size.width * 2, size.height * 2)
        val bitmap = try {
            layer.record(density, direction, drawn) {
                drawRect(Color.Gray)
                scale(drawn.width / area.width, drawn.height / area.height, Offset.Zero) {
                    translate(-area.left, -area.top) { drawLayer(page) }
                }
            }
            layer.toImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            // Some graphics backends cannot read back a layer. Free magnification still works.
            return null
        }
        return withContext(Dispatchers.Default) {
            val pixels = IntArray(drawn.width * drawn.height).also { bitmap.readPixels(it) }
            model?.run(smartZoomInput(pixels, size), size.width, size.height)
                ?.boxes(size, IntSize(area.width.roundToInt(), area.height.roundToInt()))
                ?.map { it.copy(rect = it.rect.translate(area.topLeft)) }
        }
    }
    var ready by remember(lens.session) { mutableStateOf(false) }
    LaunchedEffect(lens.pressed, lens.session, viewport) {
        if (!lens.pressed) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        // The first pressed frame records the page. Idle scrolling needs no extra layer.
        withFrameNanos { }
        if (model == null || viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        val area = Rect(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat())
        targets = smartZoomTargets(look(thumbnail, area, smartZoomInputSize(viewport)) ?: return@LaunchedEffect, margin)
        ready = true
    }
    val finger = lens.point
    val view = Size(viewport.width.toFloat(), viewport.height.toFloat())
    val candidate = if (pressed) (if (lookupPinned) frozenTargets else targets).at(finger) else null
    var searched by remember(lens.session) { mutableStateOf(false) }
    LaunchedEffect(lens.session, ready, candidate, lookupPinned) {
        if (!ready || !lens.pressed) return@LaunchedEffect
        // Anything but a balloon needs the lens right away.
        if (candidate?.balloon == null) searching = false
        // A spot without lettering is searched only where the hold began: sliding over art must not keep the model busy.
        if (candidate == null && searched) return@LaunchedEffect
        searched = true
        val point = lens.point
        val area = smartZoomCloseUp(candidate, point, viewport) ?: return@LaunchedEffect
        val boxes = look(closeUp, area, SMART_ZOOM_CLOSE_UP) ?: return@LaunchedEffect
        targets = targets.settle(candidate, point, boxes, margin)
    }
    val target = candidate?.takeIf { it.sure || smartZoomCloseUp(it, finger, viewport) == null }
    val cutouts = remember(lens.session) { mutableStateMapOf<SmartZoomBalloon, GrownBalloon?>() }
    val wanted = target?.balloon
    LaunchedEffect(lens.session, wanted) {
        if (wanted == null || wanted in cutouts) return@LaunchedEffect
        cutouts[wanted] = try {
            cutOut(wanted, viewport) { area, size ->
                cutout.record(density, direction, size) {
                    scale(size.width / area.width, size.height / area.height, pivot = Offset.Zero) {
                        translate(-area.left, -area.top) { drawLayer(page) }
                    }
                }
                cutout.toImageBitmap()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            null
        }
        searching = false
    }
    val scope = rememberCoroutineScope()
    val balloons = remember { mutableStateListOf<GrownBalloon>() }
    val current = wanted?.let { cutouts[it] }
    val balloonFrame = current?.let { balloonFrame(view, finger, it.bounds, density.density) }
    val shown = current?.takeIf { balloonFrame != null }
    LaunchedEffect(shown) {
        for (balloon in balloons.toList()) {
            if (balloon === shown) continue
            scope.launch {
                balloon.growth.animateTo(0f, spring(dampingRatio = 1f, stiffness = 620f, visibilityThreshold = .002f))
                balloons -= balloon
            }
        }
        if (shown != null) {
            // Move to the end, so that the balloon under the finger is drawn on top.
            balloons -= shown
            balloons += shown
            scope.launch { shown.growth.animateTo(1f, spring(dampingRatio = .74f, stiffness = 420f)) }
        }
    }
    val reveal by animateFloatAsState(
        if (pressed) 1f else 0f,
        if (pressed) spring(dampingRatio = .83f, stiffness = 480f) else tween(180),
    )
    val window by animateFloatAsState(
        if (pressed && shown == null && !searching) 1f else 0f,
        if (pressed) spring(dampingRatio = .83f, stiffness = 480f) else tween(125),
    )
    val frame = balloonFrame ?: lensFrame(view, finger, target?.focus, density.density)
    // Start each hold at the current pointer, without flying in from a previous session.
    return key(lens.session) {
        val bounds by animateRectAsState(frame.bounds, spring(stiffness = 850f))
        val source by animateOffsetAsState(frame.source, spring(stiffness = 1400f))
        val zoom by animateFloatAsState(frame.zoom, spring(stiffness = 800f))
        // The balloon follows the finger without lag; only a jump to its other side is animated.
        val side by animateFloatAsState(
            if (balloonFrame == null || balloonFrame.bounds.center.y < finger.y) -1f else 1f, spring(stiffness = 500f),
        )
        if (shown != null && balloonFrame != null) {
            val distance = abs(balloonFrame.bounds.center.y - finger.y)
            val place = Offset(balloonFrame.bounds.center.x, finger.y + distance * side)
            SideEffect {
                shown.place = place
                shown.zoom = balloonFrame.zoom
            }
        }
        val fade = remember { Paint() }
        onSizeChanged { viewport = it }.drawWithContent {
            if (!pressed && reveal <= 0f && balloons.isEmpty()) {
                drawContent()
                return@drawWithContent
            }
            page.record { this@drawWithContent.drawContent() }
            drawLayer(page)
            if (size.isEmpty()) return@drawWithContent
            drawRect(Color.Black.copy(alpha = .22f * reveal.coerceIn(0f, 1f)))
            if (window > 0f) {
                val radius = CornerRadius(22.dp.toPx())
                val progress = window.coerceIn(0f, 1f)
                scale(.78f + .22f * window, pivot = bounds.center) {
                    drawRoundRect(Color.Black.copy(alpha = .28f * progress),
                        bounds.topLeft + Offset(0f, 3.dp.toPx()), bounds.size, radius)
                    val mask = Path().apply { addRoundRect(RoundRect(bounds, radius)) }
                    if (progress < 1f) {
                        fade.alpha = progress
                        drawContext.canvas.saveLayer(bounds, fade)
                    }
                    clipPath(mask) {
                        drawRect(Color.Black)
                        translate(bounds.center.x - source.x * zoom, bounds.center.y - source.y * zoom) {
                            scale(zoom, pivot = Offset.Zero) { drawLayer(page) }
                        }
                    }
                    if (progress < 1f) drawContext.canvas.restore()
                    drawPath(mask, Color.White.copy(alpha = .85f * progress), style = Stroke(1.5.dp.toPx()))
                }
            }
            for (balloon in balloons) {
                val growth = balloon.growth.value
                val solid = growth.coerceIn(0f, 1f)
                val scale = 1f + (balloon.zoom - 1f) * growth
                val origin = balloon.bounds.center
                val center = origin + (balloon.place - origin) * growth
                translate(center.x - origin.x * scale, center.y - origin.y * scale) {
                    scale(scale, pivot = Offset.Zero) {
                        // Widths are divided by the scale to look the same at any size.
                        translate(top = 5.dp.toPx() * solid / scale) {
                            for (ring in 4 downTo 0) {
                                drawPath(balloon.outline, Color.Black.copy(alpha = .07f * solid),
                                    style = Stroke(ring * 5.dp.toPx() / scale, join = StrokeJoin.Round))
                            }
                        }
                        clipPath(balloon.outline) { drawLayer(page) }
                        // A paper rim hides the cut and lifts the balloon off dark art.
                        drawPath(balloon.outline, Color.White.copy(alpha = solid),
                            style = Stroke(2.dp.toPx() / scale, join = StrokeJoin.Round))
                    }
                }
            }
        }
    }
}

/** Looks at a sharper picture of the balloon alone, so the edge stays smooth when magnified. */
private suspend fun cutOut(
    balloon: SmartZoomBalloon,
    viewport: IntSize,
    capture: suspend (area: Rect, size: IntSize) -> ImageBitmap,
): GrownBalloon? {
    val area = balloon.box.inflate(maxOf(balloon.box.width, balloon.box.height) * .12f)
        .intersect(Rect(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat()))
    if (area.width < 8f || area.height < 8f) return null
    val ratio = CUTOUT_SIDE / maxOf(area.width, area.height)
    val size = IntSize((area.width * ratio).roundToInt().coerceAtLeast(1), (area.height * ratio).roundToInt().coerceAtLeast(1))
    val bitmap = capture(area, size)
    return withContext(Dispatchers.Default) {
        val pixels = IntArray(size.width * size.height).also { bitmap.readPixels(it) }
        fun Rect.local() = Rect((left - area.left) * ratio, (top - area.top) * ratio,
            (right - area.left) * ratio, (bottom - area.top) * ratio)
        val outline = traceBalloon(pixels, size.width, size.height, balloon.box.local(), balloon.lettering.local())
            ?.map { Offset(it.x / ratio + area.left, it.y / ratio + area.top) } ?: return@withContext null
        val path = Path().apply {
            moveTo(outline[0].x, outline[0].y)
            for (i in 1 until outline.size) lineTo(outline[i].x, outline[i].y)
            close()
        }
        GrownBalloon(path, outline.bounds())
    }
}

private const val SEARCH_MILLIS = 350L
private const val CUTOUT_SIDE = 256f
