package org.skepsun.kototoro.core.ui.compose

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedDurationBasedAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.pow
import kotlin.math.roundToInt
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.prefs.ListToDetailsTransition
import org.skepsun.kototoro.core.prefs.observeAsState
import org.skepsun.kototoro.core.util.ext.animatorDurationScale

@Composable
internal fun currentAnimatorScale(): Float =
    rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor
        ?: LocalContext.current.animatorDurationScale

@Composable
internal fun rememberGlassDetailsMotion(
    settings: AppSettings,
    style: InterfaceStyle,
    preference: ListToDetailsTransition,
    reduced: Boolean,
    animatorScale: Float,
): GlassDetailsMotion? {
    val speed by settings.observeAsState(AppSettings.KEY_DETAILS_TRANSITION_SPEED) { detailsTransitionSpeedPercent }
    return remember(style, preference, reduced, animatorScale, speed) {
        GlassDetailsMotion.create(style, preference, reduced, animatorScale, speed)
    }
}

/** One per NavDisplay. The actual scene, including a seek or cancellation, owns chrome protection. */
internal class GlassDetailsMotion private constructor(val reduced: Boolean, animatorScale: Float, speed: Int) {
    // Compose scales the duration by the system scale. Invert that once on
    // the shared clock, leaving the gesture fraction and all other routes alone.
    private val durationFactor = (100f / speed.coerceIn(AppSettings.DETAILS_TRANSITION_SPEED_RANGE)) /
        (animatorScale.takeIf { it > 0f } ?: 1f)
    private fun duration(millis: Int) = (millis * durationFactor).roundToInt().coerceAtLeast(1)

    val openDuration = duration(OpenMillis)
    val coverDuration = duration(CoverMillis)
    val returnDuration = duration(ReturnMillis)

    // Only nonstandard corners need a hand-off. The detail entry remembers its
    // origin radius before the list leaves composition.
    val originCorners = mutableMapOf<String, Dp>()
    // One overlay is shared by the two renderers. The renderer may switch to
    // the list on Back, including when a predictive gesture changes direction.
    val overlay = CoverOverlay()
    var revealMillis by mutableStateOf<State<Float>?>(null)
    var scene by mutableStateOf<Transition<EnterExitState>?>(null)

    val phase: HeroTransitionPhase
        get() {
            val transition = scene ?: return HeroTransitionPhase.Idle
            return when {
                transition.targetState != EnterExitState.Visible -> HeroTransitionPhase.ReturningFromDetails
                transition.currentState != EnterExitState.Visible || transition.isRunning ->
                    HeroTransitionPhase.EnteringDetails
                else -> HeroTransitionPhase.Idle
            }
        }

    companion object {
        const val OpenMillis = 450
        const val ReturnMillis = 280
        const val CoverMillis = 385

        fun create(
            style: InterfaceStyle,
            preference: ListToDetailsTransition,
            reduced: Boolean,
            animatorScale: Float = 1f,
            speedPercent: Int = 100,
        ) =
            if (style == InterfaceStyle.IOS && preference == ListToDetailsTransition.HERO_EXPAND) {
                GlassDetailsMotion(reduced || animatorScale <= 0f, animatorScale, speedPercent)
            } else null

        // The floating accessory and navigation are drawn above both scenes.
        // Clear them before the details dock appears, including on a seek.
        fun originChromeAlpha(millis: Float): Float {
            val t = (millis / 120f).coerceIn(0f, 1f)
            return 1f - t * t * (3f - 2f * t)
        }

        fun shouldMountOriginChrome(revealMillis: Float?, directPushPending: Boolean): Boolean =
            if (revealMillis == null) directPushPending else originChromeAlpha(revealMillis) > 0f

        fun shouldBlockTransparentInput(alpha: Float): Boolean = alpha < 0.05f

        // The prototype's fast takeoff with a flat tangent at the landing.
        fun coverFraction(t: Float): Float {
            val remaining = 1f - t
            return 1f - remaining * remaining * remaining * (1f + 1.55f * t)
        }
    }
}

internal class CoverOverlay {
    var key: String? = null
    var painter: Painter? = null
    var flight by mutableStateOf<CoverFlight?>(null)
    val path: CoverPath? get() = flight?.path

    fun clear() {
        key = null
        painter = null
        flight = null
    }
}

/** Always expressed list to details, even while scrubbing Back. */
internal data class CoverPath(val source: Rect, val destination: Rect, val lift: Float) {
    fun at(millis: Float): Rect {
        if (millis <= 0f) return source
        if (millis >= GlassDetailsMotion.CoverMillis) return destination
        val t = GlassDetailsMotion.coverFraction(millis / GlassDetailsMotion.CoverMillis)
        // Lead with the horizontal movement and size, like the prototype. Limit
        // the arch on short trips so it cannot pull a nearby cover past its slot.
        val x = 1f - (1f - t).pow(1.35f)
        val size = 1f - (1f - t).pow(1.28f)
        val arc = minOf(lift, (destination.center - source.center).getDistance() / 10f)
        val left = lerp(source.left, destination.left, x)
        val top = lerp(source.top, destination.top, t) - 4f * t * (1f - t) * arc
        return Rect(
            left, top,
            left + lerp(source.width, destination.width, size),
            top + lerp(source.height, destination.height, size),
        )
    }
}

// A retarget can reuse the same spec. Publish changed endpoints to clearance readers,
// keeping each flight independent so a disposed spec cannot overwrite the next one.
internal class CoverFlight(initial: CoverPath) {
    var path by mutableStateOf(initial)
        private set

    fun retarget(source: Rect, destination: Rect): CoverPath {
        val current = path
        if (current.source == source && current.destination == destination) return current
        return CoverPath(source, destination, current.lift).also { path = it }
    }
}

private class CoverBoundsSpec(
    private val opening: Boolean,
    private val duration: Int,
    private val flight: CoverFlight,
) : FiniteAnimationSpec<Rect> {
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<Rect, V>) =
        object : VectorizedDurationBasedAnimationSpec<V> {
            override val durationMillis = duration
            override val delayMillis = 0

            private fun sample(nanos: Long, path: CoverPath): Rect {
                val progress = (nanos / (duration * 1_000_000f)).coerceIn(0f, 1f)
                return if (opening) {
                    path.at(progress * GlassDetailsMotion.CoverMillis)
                } else {
                    path.at((1f - progress) * GlassDetailsMotion.OpenMillis)
                }
            }

            override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V {
                val first = converter.convertFromVector(initialValue)
                val last = converter.convertFromVector(targetValue)
                val path = if (opening) flight.retarget(first, last) else flight.retarget(last, first)
                return converter.convertToVector(sample(playTimeNanos, path))
            }

            override fun getVelocityFromNanos(
                playTimeNanos: Long,
                initialValue: V,
                targetValue: V,
                initialVelocity: V,
            ): V {
                val first = converter.convertFromVector(initialValue)
                val last = converter.convertFromVector(targetValue)
                val lift = flight.path.lift
                val path = if (opening) CoverPath(first, last, lift) else CoverPath(last, first, lift)
                val a = sample(playTimeNanos - 1_000_000L, path)
                val b = sample(playTimeNanos, path)
                return converter.convertToVector(
                    Rect(
                        (b.left - a.left) * 1000f, (b.top - a.top) * 1000f,
                        (b.right - a.right) * 1000f, (b.bottom - a.bottom) * 1000f,
                    ),
                )
            }
        }
}

internal val LocalGlassDetailsMotion = staticCompositionLocalOf<GlassDetailsMotion?> { null }

internal fun Modifier.suppressTransitionInput(active: Boolean): Modifier =
    if (!active) {
        this
    } else {
        this
            .focusProperties { canFocus = false }
            .clearAndSetSemantics { hideFromAccessibility() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    }

// The returning list can be recomposed before Coil has delivered its first frame.
// Reuse only the selected poster. Other grid items keep their normal cache path.
@Composable
internal fun returningCover(key: String): Painter? {
    val overlay = LocalGlassDetailsMotion.current?.overlay ?: return null
    return overlay.painter.takeIf { overlay.key == key }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun rememberCoverBounds(
    scope: AnimatedVisibilityScope,
    details: Boolean,
    host: GlassDetailsMotion,
): BoundsTransform {
    val lift = with(LocalDensity.current) { 9.dp.toPx() }
    return remember(scope, details, host, lift) {
        BoundsTransform { initial, target ->
            val entering = scope.transition.targetState == EnterExitState.Visible
            val opening = entering == details
            val path = if (opening) CoverPath(initial, target, lift) else CoverPath(target, initial, lift)
            val flight = CoverFlight(path)
            host.overlay.flight = flight
            CoverBoundsSpec(opening, if (opening) host.coverDuration else host.returnDuration, flight)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.listCoverElement(
    key: String,
    scope: AnimatedVisibilityScope,
    cornerRadius: Dp = ContentCoverCornerRadius,
): Modifier {
    val state = rememberSharedContentState(key)
    val host = LocalGlassDetailsMotion.current
    return if (host != null) {
        if (cornerRadius != ContentCoverCornerRadius) {
            DisposableEffect(host, key, cornerRadius) {
                host.originCorners[key] = cornerRadius
                onDispose { host.originCorners.remove(key) }
            }
        }
        Modifier.sharedElement(
            state,
            scope,
            boundsTransform = rememberCoverBounds(scope, details = false, host = host),
        )
    } else {
        Modifier.sharedElement(state, scope)
    }
}
