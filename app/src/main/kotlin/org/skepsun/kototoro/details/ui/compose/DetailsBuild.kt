package org.skepsun.kototoro.details.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.core.ui.compose.GlassDetailsMotion
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope

/** The parts of a title page in the order in which an opening page adds them. */
internal enum class DetailsPart { Cover, Facts, Toolbar, Dock, Description, Rating, Related }

/**
 * Spreads the work of building a title page over the first frames of its opening.
 *
 * Built in one go, the page took several frames' time and the flying cover jumped. Here the first frame has only what
 * is seen at once, and each later part joins in a frame of its own, long before its [RevealGroup] starts to show.
 */
internal class DetailsBuild {
    private var latest by mutableStateOf(DetailsPart.Cover)

    /** How far below the screen's top edge the next lower part starts, and where the screen ends. Not observed. */
    private var nextTop = Float.POSITIVE_INFINITY
    private var screenBottom = 0f

    fun has(part: DetailsPart): Boolean = latest >= part

    /** Whether [part] is the one that joins next. */
    fun awaits(part: DetailsPart): Boolean = latest.ordinal + 1 == part.ordinal

    fun placeNext(top: Float, screenBottom: Float) {
        nextTop = top
        this.screenBottom = screenBottom
    }

    /** [millis] is the opening's own clock, which ends at [GlassDetailsMotion.OpenMillis]. */
    suspend fun run(millis: () -> Float) {
        while (latest < DetailsPart.Description) {
            withFrameNanos { }
            latest = DetailsPart.entries[latest.ordinal + 1]
        }
        // The parts further down take their turn by where they are. Reading the clock makes this ask again every frame.
        while (latest < DetailsPart.entries.last()) {
            snapshotFlow { lowerPartIsDue(millis(), nextTop, screenBottom) }.first { it }
            // The end of the motion has work of its own, as the page underneath is taken down. What nobody sees yet
            // stays out of those frames.
            var frames = 0
            while (nextTop >= screenBottom && frames++ < SETTLE_FRAMES) withFrameNanos { }
            // Unknown until the part after this one has found its place.
            nextTop = Float.POSITIVE_INFINITY
            latest = DetailsPart.entries[latest.ordinal + 1]
        }
    }
}

/**
 * A part below the edge of the screen waits until the page stands still. One in view is built shortly before it fades
 * in, once the text above it has taken its place.
 */
internal fun lowerPartIsDue(millis: Float, top: Float, screenBottom: Float): Boolean =
    millis >= GlassDetailsMotion.OpenMillis || (millis >= LOWER_PARTS_DECISION_MILLIS && top < screenBottom)

private val LOWER_PARTS_DECISION_MILLIS = RevealGroup.Tags.start - 80

/** Frames between the end of the motion and each part that is still below the edge of the screen. */
private const val SETTLE_FRAMES = 8

/** Null when the page is complete from the start. */
internal val LocalDetailsBuild = staticCompositionLocalOf<DetailsBuild?> { null }

/**
 * Only a page that opens for the first time with the staged reveal is built in parts. A page that comes back, for
 * example under another title or after a rotation, has a scroll position to restore and needs its full height at once.
 */
@Composable
internal fun rememberDetailsBuild(reveal: DetailsReveal?, mayBuildInParts: () -> Boolean): DetailsBuild? {
    val transition = LocalNavAnimatedVisibilityScope.current?.transition
    val build = remember {
        DetailsBuild().takeIf {
            // Asked once. Observing the scroll position here would run the page again for every scrolled pixel.
            Snapshot.withoutReadObservation {
                reveal != null && transition?.currentState == EnterExitState.PreEnter && mayBuildInParts()
            }
        }
    } ?: return null
    // Read through state, so that a replaced or removed clock cannot leave the page unfinished.
    val clock by rememberUpdatedState(reveal)
    LaunchedEffect(build) {
        build.run { clock?.millis?.value ?: GlassDetailsMotion.OpenMillis.toFloat() }
    }
    return build
}

/** Shows [content] once the opening page has reached [part]. Has its own scope, so the page itself does not run again. */
@Composable
internal fun DetailsPartHost(part: DetailsPart, content: @Composable () -> Unit) {
    val build = LocalDetailsBuild.current
    if (build == null || build.has(part)) content()
}

/**
 * Builds the chapters beside the page on a wide screen in steps of their own, once the page above the fold is there:
 * first the list without any rows, then its rows from the top down, a little more of its height with every frame.
 *
 * In one go they took several frames' time and stopped the cover in its flight. Built after the flight, the pane came
 * in late. This way the chapters are ready when [RevealGroup.Dock] brings them in.
 */
internal class SidePaneBuild {
    var hasList by mutableStateOf(false)
        private set

    /** Share of the list's height that has its rows. Meant for layout, as it changes with every frame. */
    var rowsFraction by mutableFloatStateOf(0f)
        private set

    suspend fun run(isPageBuilt: () -> Boolean) {
        snapshotFlow(isPageBuilt).first { it }
        withFrameNanos { }
        hasList = true
        for (step in 1..SIDE_PANE_ROW_STEPS) {
            withFrameNanos { }
            rowsFraction = step / SIDE_PANE_ROW_STEPS.toFloat()
        }
    }
}

/** About one row per frame on a large screen. */
private const val SIDE_PANE_ROW_STEPS = 8

/** Null when the pane is complete from the start, like the page itself, and for the panel of a compact screen. */
@Composable
internal fun rememberSidePaneBuild(isSidePane: Boolean): SidePaneBuild? {
    val page = LocalDetailsBuild.current ?: return null
    val build = remember(page, isSidePane) {
        // A page that has been open for a while can still turn wide, for example when the device is unfolded.
        val isPageOpening = Snapshot.withoutReadObservation { !page.has(DetailsPart.entries.last()) }
        if (isSidePane && isPageOpening) SidePaneBuild() else null
    } ?: return null
    LaunchedEffect(build) {
        build.run { page.has(DetailsPart.Description) }
    }
    return build
}

/** [DetailsPartHost] for a part that may be below the edge of the screen: tells where it is going to start. */
@Composable
internal fun DetailsLowerPartHost(part: DetailsPart, content: @Composable () -> Unit) {
    val build = LocalDetailsBuild.current
    if (build != null && build.awaits(part)) {
        Spacer(
            Modifier.onPlaced {
                build.placeNext(it.positionInRoot().y, it.findRootCoordinates().size.height.toFloat())
            },
        )
    }
    DetailsPartHost(part, content)
}

/**
 * How many of [count] rows of cards are there. A page that opens gets one more with every frame, because a single row
 * already takes most of a frame to build.
 */
@Composable
internal fun rowsBuilt(count: Int): Int {
    if (LocalDetailsBuild.current == null) return count
    var built by remember { mutableIntStateOf(1) }
    LaunchedEffect(count) {
        while (built < count) {
            withFrameNanos { }
            built++
        }
    }
    return minOf(built, count)
}
