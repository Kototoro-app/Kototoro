package org.skepsun.kototoro.reader.ui.compose.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.TimeSource

// Compact base pill geometry; at rest it collapses horizontally into the vertical wavy line,
// and on press/drag it inflates with Kyant's damped spring physics into a sleek liquid glass lens.
private val SliderTrackHeight = 3.5.dp
private val SliderTrackEndInset = 16.dp
private val SliderThumbBaseWidth = 34.dp
private val SliderThumbBaseHeight = 20.dp
private const val RestScaleX = 0.14f
private const val RestScaleY = 0.72f
private const val PressedScale = 1.32f

/**
 * Spring-damped slider physics modeled directly on Kyant's AndroidLiquidGlass DampedDragAnimation:
 * underdamped X/Y scale expansion, velocity-driven horizontal stretch / vertical squash, and
 * smooth settled release before collapsing back to the idle wavy marker.
 */
internal class ReaderDampedSliderState(
    private val animationScope: CoroutineScope,
    initialValue: Float,
    private val maxValue: Float,
) {
    private val span = maxValue.coerceAtLeast(1f)
    private val visibilityThreshold = (span * 0.002f).coerceAtLeast(0.001f)
    private val valueAnimationSpec = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = visibilityThreshold)
    private val velocityAnimationSpec = spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = 0.05f)
    private val pressProgressAnimationSpec = spring(dampingRatio = 1f, stiffness = 900f, visibilityThreshold = 0.001f)
    private val scaleXAnimationSpec = spring(dampingRatio = 0.58f, stiffness = 250f, visibilityThreshold = 0.001f)
    private val scaleYAnimationSpec = spring(dampingRatio = 0.68f, stiffness = 250f, visibilityThreshold = 0.001f)

    private val valueAnimation = Animatable(initialValue.coerceIn(0f, span), visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 0.05f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(RestScaleX, 0.001f)
    private val scaleYAnimation = Animatable(RestScaleY, 0.001f)

    private val velocityTracker = VelocityTracker()
    private val timeOrigin = TimeSource.Monotonic.markNow()

    var isInteracting by mutableStateOf(false)
        private set

    val value: Float get() = valueAnimation.value
    val targetValue: Float get() = valueAnimation.targetValue
    val progress: Float get() = (valueAnimation.value / span).coerceIn(0f, 1f)
    val pressProgress: Float get() = pressProgressAnimation.value.coerceIn(0f, 1f)
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    val velocity: Float get() = velocityAnimation.value

    fun press() {
        isInteracting = true
        velocityTracker.resetTracking()
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(PressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(PressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        animationScope.launch {
            if (abs(valueAnimation.value - valueAnimation.targetValue) > span * 0.02f) {
                val threshold = (span * 0.025f).coerceAtLeast(0.05f)
                snapshotFlow { valueAnimation.value }
                    .filter { abs(it - valueAnimation.targetValue) <= threshold }
                    .first()
            }
            launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(RestScaleX, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(RestScaleY, scaleYAnimationSpec) }
            isInteracting = false
        }
    }

    fun updateValue(newValue: Float, trackVelocity: Boolean = true) {
        val clamped = newValue.coerceIn(0f, span)
        animationScope.launch {
            valueAnimation.animateTo(clamped, valueAnimationSpec) {
                if (trackVelocity) recordVelocity()
            }
            if (trackVelocity) {
                velocityAnimation.animateTo(0f, velocityAnimationSpec)
            }
        }
    }

    fun snapValue(newValue: Float) {
        val clamped = newValue.coerceIn(0f, span)
        animationScope.launch {
            valueAnimation.snapTo(clamped)
            velocityAnimation.snapTo(0f)
        }
    }

    private fun recordVelocity() {
        val nowMs = timeOrigin.elapsedNow().inWholeMilliseconds
        velocityTracker.addPosition(nowMs, Offset(valueAnimation.value, 0f))
        val normalizedVelocity = (velocityTracker.calculateVelocity().x / span).coerceIn(-12f, 12f)
        animationScope.launch {
            velocityAnimation.animateTo(normalizedVelocity, velocityAnimationSpec)
        }
    }
}

/**
 * Secondary page scrubber, below the horizontal wheel or on the opposite edge in side mode:
 * - At rest: sleek 3.5 dp line + gently undulating vertical wavy indicator.
 * - On touch/drag/tap: morphs smoothly into a refracting liquid glass pill with damped velocity
 *   squash-and-stretch, streaming its continuous animated position back so the thumbwheel rolls live.
 */
@Composable
internal fun ReaderLiquidProgressSlider(
    value: Float,
    max: Float,
    backdrop: Backdrop?,
    trackLayer: LayerBackdrop?,
    stateDescriptionText: String,
    onScrubStart: () -> Unit,
    onScrubValue: (Float) -> Unit,
    onScrubVisualPosition: (Float?) -> Unit,
    onScrubFinished: () -> Unit,
    onSemanticSetProgress: (Float) -> Unit,
    animationsEnabled: Boolean = true,
    vertical: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val effectiveMax = max.coerceAtLeast(1f)
    val isDark = isSystemInDarkTheme()
    val activeColor = MaterialTheme.colorScheme.primary
    val ink = readerControlContentColor()
    val trackColor = when {
        vertical -> ink.copy(alpha = 0.48f)
        isDark -> Color(0xFF8E8E93).copy(alpha = 0.42f)
        else -> Color(0xFF787880).copy(alpha = 0.34f)
    }
    val contrastShade = if (ink == Color.White) Color.Black else Color.White

    val scope = rememberCoroutineScope()
    val damped = remember(effectiveMax) { ReaderDampedSliderState(scope, value, effectiveMax) }
    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnScrubValue by rememberUpdatedState(onScrubValue)
    val currentOnVisualPosition by rememberUpdatedState(onScrubVisualPosition)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val currentOnSemanticSetProgress by rememberUpdatedState(onSemanticSetProgress)

    // Keep external page changes (ruler drag, chapter buttons, page swipes) synced to the quiet wavy marker.
    LaunchedEffect(damped, value) {
        if (!damped.isInteracting && abs(damped.targetValue - value) > 0.001f) {
            damped.updateValue(value, trackVelocity = false)
        }
    }

    // Stream continuous damped value while interacting so the thumbwheel above rolls smoothly in lockstep.
    LaunchedEffect(damped) {
        snapshotFlow { if (damped.isInteracting) damped.value else null }
            .collectLatest { live ->
                currentOnVisualPosition(live)
            }
    }

    // Calm continuous phase for the idle wavy indicator; read only in draw phase to avoid recomposition.
    val wavePhaseState: State<Float> = if (animationsEnabled) {
        val waveTransition = rememberInfiniteTransition(label = "slider-wavy-indicator")
        waveTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "slider-wave-phase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val forward = vertical || LocalLayoutDirection.current == LayoutDirection.Ltr
    val trackAlignment = if (vertical) Alignment.TopCenter else Alignment.CenterStart
    val fullLength = if (vertical) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()
    val trackThickness = if (vertical) Modifier.width(SliderTrackHeight) else Modifier.height(SliderTrackHeight)
    val thumbSize = if (vertical) {
        Modifier.size(SliderThumbBaseHeight, SliderThumbBaseWidth)
    } else {
        Modifier.size(SliderThumbBaseWidth, SliderThumbBaseHeight)
    }
    fun Offset.alongTrack() = if (vertical) y else x
    val density = LocalDensity.current
    val insetPx = with(density) { SliderTrackEndInset.toPx() }
    val wavePath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier
            .then(fullLength)
            .then(if (vertical) Modifier.width(48.dp) else Modifier.height(PageSliderHeight))
            .semantics(mergeDescendants = true) {
                stateDescription = stateDescriptionText
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, effectiveMax), 0f..effectiveMax)
                setProgress { target ->
                    val clamped = target.coerceIn(0f, effectiveMax)
                    damped.snapValue(clamped)
                    currentOnSemanticSetProgress(clamped)
                    true
                }
            }
            .pointerInput(effectiveMax, forward, insetPx, vertical) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val length = if (vertical) size.height else size.width
                    val trackLength = (length - insetPx * 2f).coerceAtLeast(1f)
                    fun pointerToValue(alongPx: Float): Float {
                        val rawFraction = ((alongPx - insetPx) / trackLength).coerceIn(0f, 1f)
                        val directed = if (forward) rawFraction else 1f - rawFraction
                        return directed * effectiveMax
                    }

                    val initialTarget = pointerToValue(down.position.alongTrack())
                    var lastTarget = initialTarget
                    var moved = false
                    currentOnScrubStart()
                    damped.press()
                    damped.updateValue(initialTarget)
                    currentOnScrubValue(initialTarget)
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        if (abs(change.position.alongTrack() - down.position.alongTrack()) > 1f) {
                            moved = true
                        }
                        val nextTarget = pointerToValue(change.position.alongTrack())
                        if (abs(nextTarget - lastTarget) > 0.0005f) {
                            lastTarget = nextTarget
                            damped.updateValue(nextTarget)
                            currentOnScrubValue(nextTarget)
                        }
                        change.consume()
                    }
                    if (!moved) {
                        damped.updateValue(lastTarget)
                        currentOnScrubValue(lastTarget)
                    }
                    damped.release()
                    currentOnScrubFinished()
                }
            },
        contentAlignment = trackAlignment,
    ) {
        val totalLengthPx = (if (vertical) constraints.maxHeight else constraints.maxWidth).toFloat()
        val trackSpanPx = (totalLengthPx - insetPx * 2f).coerceAtLeast(1f)
        val thumbLengthPx = with(density) { SliderThumbBaseWidth.toPx() }

        // Keep the slim glass rail behind the track. The 48 dp touch area and the moving
        // lens stay independent of its clip, especially at the two rounded ends.
        if (vertical) {
            ReaderRulerSurface(
                backdrop,
                Modifier.align(Alignment.Center).width(36.dp).fillMaxHeight(),
            ) { }
        }

        // 1. Slim progress track (recorded into trackLayer so the liquid glass pill refracts it sharply).
        Box(
            modifier = Modifier
                .then(fullLength)
                .then(if (vertical) Modifier.padding(vertical = SliderTrackEndInset)
                    else Modifier.padding(horizontal = SliderTrackEndInset))
                .then(if (trackLayer != null) Modifier.layerBackdrop(trackLayer) else Modifier),
            contentAlignment = trackAlignment,
        ) {
            Box(
                Modifier
                    .then(fullLength)
                    .then(trackThickness)
                    .clip(Capsule())
                    .background(trackColor),
            )
            Box(
                Modifier
                    .then(trackThickness)
                    .clip(Capsule())
                    .background(activeColor)
                    .layout { measurable, boxConstraints ->
                        val placeable = measurable.measure(boxConstraints)
                        val span = if (vertical) boxConstraints.maxHeight else boxConstraints.maxWidth
                        val fill = (span * damped.progress).fastRoundToInt().coerceIn(0, span)
                        val width = if (vertical) placeable.width else fill
                        val height = if (vertical) fill else placeable.height
                        layout(width, height) {
                            placeable.place(0, 0)
                        }
                    },
            )
        }

        // 2. Idle wavy indicator perpendicular to the track that flattens and dissolves into the glass pill on touch.
        Canvas(Modifier.fillMaxSize()) {
            val press = damped.pressProgress
            val lineAlpha = (1f - (press * 2.2f).coerceIn(0f, 1f))
            if (lineAlpha <= 0.01f) return@Canvas

            val progress = damped.progress
            val marker = insetPx + trackSpanPx * if (forward) progress else 1f - progress
            val halfH = 7.5.dp.toPx()
            val flatten = 1f - (press * 2.4f).coerceIn(0f, 1f)
            val amplitude = 1.35.dp.toPx() * flatten
            val strokePx = 2.2.dp.toPx()

            val phase = wavePhaseState.value
            wavePath.reset()
            val samples = 18
            for (i in 0..samples) {
                val u = i / samples.toFloat()
                val cross = (if (vertical) center.x else center.y) - halfH + u * (halfH * 2f)
                val envelope = 0.35f + 0.65f * sin(u * PI).toFloat()
                val along = marker + sin(u * 2.4f * PI + phase).toFloat() * amplitude * envelope
                val px = if (vertical) cross else along
                val py = if (vertical) along else cross
                if (i == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
            }

            // Subtle contrasting halo so the crisp wavy line reads cleanly over pure white and black manga pages.
            drawPath(
                path = wavePath,
                color = contrastShade.copy(alpha = 0.22f * lineAlpha),
                style = Stroke(width = strokePx + 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = wavePath,
                color = ink.copy(alpha = 0.94f * lineAlpha),
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 3. Expanding liquid glass pill (Kyant LiquidSlider animation with velocity squash-and-stretch).
        val thumbOffsetModifier = Modifier.graphicsLayer {
            val offset = insetPx + trackSpanPx * damped.progress - thumbLengthPx * 0.5f
            if (vertical) translationY = offset else translationX = if (forward) offset else -offset
        }

        if (backdrop == null || trackLayer == null) {
            Box(
                modifier = thumbOffsetModifier
                    .graphicsLayer {
                        val press = damped.pressProgress
                        alpha = (press * 3.2f).coerceIn(0f, 1f)
                        applyThumbStretch(damped, vertical)
                    }
                    .then(thumbSize)
                    .background(Color.White.copy(alpha = 0.28f), Capsule())
                    .border(1.dp, Color.White.copy(alpha = 0.68f), Capsule()),
            )
        } else {
            val combinedBackdrop = rememberCombinedBackdrop(
                backdrop,
                rememberBackdrop(trackLayer) { drawBackdrop ->
                    val p = damped.pressProgress
                    val sx = lerp(2f / 3f, 1f, p)
                    val sy = lerp(0f, 1f, p)
                    scale(if (vertical) sy else sx, if (vertical) sx else sy) {
                        drawBackdrop()
                    }
                },
            )
            Box(
                modifier = thumbOffsetModifier
                    .drawBackdrop(
                        backdrop = combinedBackdrop,
                        shape = { Capsule() },
                        effects = {
                            val p = damped.pressProgress
                            if (p > 0.005f) {
                                blur(6f.dp.toPx() * (1f - p))
                                lens(
                                    9f.dp.toPx() * p,
                                    13f.dp.toPx() * p,
                                    chromaticAberration = true,
                                )
                            }
                        },
                        highlight = {
                            val p = damped.pressProgress
                            Highlight.Ambient.copy(
                                width = Highlight.Ambient.width / 1.5f,
                                blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                                alpha = p,
                            )
                        },
                        shadow = {
                            val p = damped.pressProgress
                            Shadow(
                                radius = 4f.dp,
                                color = Color.Black.copy(alpha = 0.10f * p),
                            )
                        },
                        innerShadow = {
                            val p = damped.pressProgress
                            InnerShadow(
                                radius = 4f.dp * p,
                                alpha = p,
                            )
                        },
                        layerBlock = {
                            val p = damped.pressProgress
                            alpha = (p * 4f).coerceIn(0f, 1f)
                            applyThumbStretch(damped, vertical)
                        },
                        onDrawSurface = {
                            val p = damped.pressProgress
                            // Soft luminous flash mid-morph that clears to 100% pure crystal-clear liquid glass at p=1.
                            val morphSheen = (p * (1f - p) * 2.4f).coerceIn(0f, 0.55f)
                            if (morphSheen > 0.005f) {
                                drawRect(Color.White.copy(alpha = morphSheen))
                            }
                        },
                    )
                    .then(thumbSize),
            )
        }
    }
}

private fun GraphicsLayerScope.applyThumbStretch(state: ReaderDampedSliderState, vertical: Boolean) {
    val v = state.velocity / 10f
    val along = state.scaleX / (1f - (v * 0.75f).coerceIn(-0.22f, 0.22f))
    val cross = state.scaleY * (1f - (v * 0.25f).coerceIn(-0.22f, 0.22f))
    scaleX = if (vertical) cross else along
    scaleY = if (vertical) along else cross
}
