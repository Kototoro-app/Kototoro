package org.skepsun.kototoro.details.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.pow
import org.skepsun.kototoro.core.ui.compose.CoverPath
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalGlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.suppressTransitionInput

internal enum class RevealGroup(
    val start: Int,
    val end: Int,
    val rise: Int = 0,
    val initialScale: Float = 1f,
    val hasShadow: Boolean = false,
    val defaultModulateAlpha: Boolean = false,
    val returnStart: Float = 0f,
    val returnEnd: Float = 0.38f,
) {
    Artwork(20, 205, initialScale = 1.05f, returnStart = 0f, returnEnd = 0.98f),
    CoverFallback(25, 230, 6, hasShadow = true, returnStart = 0.04f, returnEnd = 0.45f),
    Toolbar(115, 345, -8, hasShadow = true, returnStart = 0.04f, returnEnd = 0.38f),
    Title(135, 345, 10, defaultModulateAlpha = true, returnStart = 0.04f, returnEnd = 0.38f),
    Metadata(180, 385, 14, 0.98f, returnStart = 0.02f, returnEnd = 0.34f),
    Description(225, 425, 16, 0.982f, defaultModulateAlpha = true, returnStart = 0f, returnEnd = 0.28f),
    Tags(260, 450, 11, defaultModulateAlpha = true, returnStart = 0f, returnEnd = 0.24f),
    Dock(195, 420, 19, 0.97f, hasShadow = true, returnStart = 0f, returnEnd = 0.30f),
    Frame(270, 395, hasShadow = true, returnStart = 0f, returnEnd = 0.26f);

    fun fraction(millis: Float, onset: Int = start): Float {
        val finish = minOf(GlassDetailsMotion.OpenMillis, end + onset - start)
        return ((millis - onset) / (finish - onset)).coerceIn(0f, 1f)
    }

    fun opacity(millis: Float, onset: Int = start): Float {
        val t = fraction(millis, onset)
        return if (this == Artwork) smoothOpacity(t) else smoothOpacity((t * 1.14f).coerceAtMost(1f))
    }

    // Dedicated Back schedule expressed on return progress (0 at settled Details -> 1 on the
    // origin list). Foreground Details content clears early while the backdrop dissolves across
    // nearly the whole return instead of compressing into a sudden late brightness cliff.
    fun returnFraction(millis: Float): Float {
        val progress = (1f - millis / GlassDetailsMotion.OpenMillis).coerceIn(0f, 1f)
        val dismissed = ((progress - returnStart) / (returnEnd - returnStart)).coerceIn(0f, 1f)
        return 1f - dismissed
    }

    fun returnOpacity(millis: Float): Float {
        val dismissed = 1f - returnFraction(millis)
        return if (this == Artwork) {
            1f - smoothOpacity(dismissed.pow(0.85f))
        } else {
            1f - smoothOpacity(dismissed)
        }
    }
}

internal fun smoothOpacity(t: Float) = t * t * (3f - 2f * t)

internal class DetailsReveal(
    val millis: State<Float>,
    val host: GlassDetailsMotion,
    private val returningProvider: () -> Boolean = { false },
) {
    var origin by mutableStateOf(Offset.Zero)
    val isReturning: Boolean
        get() = returningProvider()
}

internal val LocalDetailsReveal = staticCompositionLocalOf<DetailsReveal?> { null }

@Composable
internal fun rememberDetailsReveal(): DetailsReveal? {
    val host = LocalGlassDetailsMotion.current ?: return null
    val transition = LocalNavAnimatedVisibilityScope.current?.transition ?: return null
    DisposableEffect(host, transition) {
        host.scene = transition
        onDispose {
            if (host.scene === transition) host.scene = null
        }
    }
    if (host.reduced) return null
    // Linear *time* on the same seekable transition as sharedElement. Spatial curves
    // and opacity are functions of time, so a late-loaded group joins mid-flight.
    val millis = transition.animateFloat(
        transitionSpec = {
            val duration = if (targetState == EnterExitState.Visible) {
                host.openDuration
            } else host.returnDuration
            tween(duration, easing = LinearEasing)
        },
        label = "details reveal time",
    ) { if (it == EnterExitState.Visible) GlassDetailsMotion.OpenMillis.toFloat() else 0f }
    DisposableEffect(host, millis) {
        host.revealMillis = millis
        onDispose { if (host.revealMillis === millis) host.revealMillis = null }
    }
    val returningProvider = remember(transition) {
        // Stay on the return schedule throughout Back, predictive Back seek, and predictive Back
        // cancel unwind (currentState stays Visible) while keeping Open (PreEnter -> Visible) on
        // the forward reveal schedule.
        { transition.targetState == EnterExitState.PostExit || transition.currentState != EnterExitState.PreEnter }
    }
    return remember(millis, host, returningProvider) { DetailsReveal(millis, host, returningProvider) }
}

internal fun LayoutCoordinates.revealBounds() = Rect(positionInRoot(), size.toSize())

// Compute the last uncleared millisecond so non-monotonic arcs (such as lifting up into
// the toolbar mid-flight) still postpone the fade to start cleanly at zero opacity.
internal fun RevealGroup.onset(path: CoverPath, area: Rect, rtl: Boolean): Int {
    fun clearAt(ms: Int): Boolean {
        val cover = path.at(ms.toFloat())
        return when (this) {
            RevealGroup.Title -> if (rtl) cover.left >= area.right else cover.right <= area.left
            RevealGroup.Toolbar -> cover.top >= area.bottom
            else -> cover.bottom <= area.top
        }
    }
    // Some layouts intentionally place actions next to the poster, or overlap
    // the header. Never postpone a group that cannot clear on this axis.
    if (!clearAt(GlassDetailsMotion.CoverMillis)) return start
    for (ms in GlassDetailsMotion.CoverMillis - 1 downTo start) {
        if (!clearAt(ms)) return ms + 1
    }
    return start
}

internal val shadowOutsets = LayerOutsets(left = 28.dp, top = 28.dp, right = 28.dp, bottom = 28.dp)

internal class RevealOnsetCache(private val group: RevealGroup) {
    private var bounds: Rect? = null
    private var placementVersion by mutableIntStateOf(0)
    private var lastBounds: Rect? = null
    private var lastPath: CoverPath? = null
    private var lastOrigin: Offset = Offset.Unspecified
    private var lastRtl: Boolean = false
    private var cachedOnset: Int = group.start

    fun place(area: Rect, time: State<Float>) {
        if (area == bounds) return
        bounds = area
        // A paused predictive seek can reflow without another clock tick. Keep settled
        // scrolling write-free, and never subscribe layout to the animation clock.
        Snapshot.withoutReadObservation {
            if (time.value < GlassDetailsMotion.OpenMillis) placementVersion++
        }
    }

    fun resolve(path: CoverPath?, origin: Offset, rtl: Boolean): Int {
        placementVersion
        val area = bounds
        if (area == null || path == null) return group.start
        if (area == lastBounds && path == lastPath && origin == lastOrigin && rtl == lastRtl) {
            return cachedOnset
        }
        lastBounds = area
        lastPath = path
        lastOrigin = origin
        lastRtl = rtl
        cachedOnset = group.onset(path, area.translate(-origin), rtl)
        return cachedOnset
    }
}

@Composable
internal fun Modifier.detailsReveal(group: RevealGroup, modulateAlpha: Boolean = false): Modifier {
    val reveal = LocalDetailsReveal.current ?: return this
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val guard = group == RevealGroup.Title || group == RevealGroup.Metadata ||
        group == RevealGroup.Description || group == RevealGroup.Toolbar
    val onsetCache = remember(reveal, group) { if (guard) RevealOnsetCache(group) else null }
    // Record bounds without triggering snapshot invalidations on settled scroll frames.
    val placed = if (onsetCache != null) onPlaced { onsetCache.place(it.revealBounds(), reveal.millis) } else this
    val inputGuarded = if (group != RevealGroup.Artwork) {
        val isBlocked = remember(reveal, group, rtl, onsetCache) {
            {
                val time = reveal.millis.value
                if (time >= GlassDetailsMotion.OpenMillis) {
                    false
                } else if (reveal.isReturning) {
                    GlassDetailsMotion.shouldBlockTransparentInput(group.returnOpacity(time))
                } else {
                    val onset = onsetCache?.resolve(reveal.host.overlay.path, reveal.origin, rtl) ?: group.start
                    GlassDetailsMotion.shouldBlockTransparentInput(group.opacity(time, onset))
                }
            }
        }
        placed.suppressTransitionInput(key = group, isBlocked = isBlocked)
    } else {
        placed
    }
    val useModulateAlpha = modulateAlpha || group.defaultModulateAlpha
    return inputGuarded.graphicsLayer {
        val time = reveal.millis.value
        if (time >= GlassDetailsMotion.OpenMillis) {
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            if (useModulateAlpha) compositingStrategy = CompositingStrategy.ModulateAlpha
            outsets = LayerOutsets.Zero
            return@graphicsLayer
        }
        val returning = reveal.isReturning
        val onset = if (returning) group.start else {
            onsetCache?.resolve(reveal.host.overlay.path, reveal.origin, rtl) ?: group.start
        }
        val t = if (returning) group.returnFraction(time) else group.fraction(time, onset)
        // Keep visible movement through the fade. Previously, at half opacity
        // the cubic translation had already spent 87.5% of its travel.
        val spatial = if (!returning && group == RevealGroup.Artwork) {
            (time / GlassDetailsMotion.CoverMillis).coerceIn(0f, 1f)
        } else {
            t
        }
        val remaining = 1f - spatial
        val distance = remaining * remaining
        translationY = group.rise.dp.toPx() * distance
        scaleX = 1f + (group.initialScale - 1f) * distance
        scaleY = scaleX
        if (useModulateAlpha) compositingStrategy = CompositingStrategy.ModulateAlpha
        val resolvedAlpha = if (returning) group.returnOpacity(time) else group.opacity(time, onset)
        outsets = if (group.hasShadow && !useModulateAlpha && resolvedAlpha > 0f && resolvedAlpha < 1f) {
            shadowOutsets
        } else {
            LayerOutsets.Zero
        }
        alpha = resolvedAlpha
    }
}

// Only the solid scrim changes. Keep the route and its backdrop recording
// outside this draw invalidation, and avoid a second full-screen alpha buffer.
// On Back, Artwork crossfades directly into the origin list without re-darkening it.
internal fun Modifier.dimOrigin(reveal: DetailsReveal): Modifier =
    onPlaced { reveal.origin = it.positionInRoot() }.graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val time = reveal.millis.value
        alpha = if (!reveal.isReturning && time < RevealGroup.Artwork.end) {
            0.65f * smoothOpacity((time / 165f).coerceIn(0f, 1f))
        } else 0f
    }
