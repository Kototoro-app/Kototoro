package org.skepsun.kototoro.main.ui.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout

// The auto-hiding bottom bar is driven from both sides of the collapsing top bar in the nested scroll
// chain. The top bar can consume the collapse delta while it is moving, so:
// - revealing must read the raw delta before the top bar, or the bar stays off-screen until the top bar
//   is fully expanded again (#867);
// - hiding reads what the top bar left over, so the bottom bar goes only after the top bar collapsed.
// Offsets are in pixels: 0 is fully visible, navBarHeightPx is fully hidden.

/** New offset for the scroll delta as it arrives, before any ancestor consumed it. */
internal fun revealNavBarOffset(currentOffsetPx: Float, rawDeltaY: Float, navBarHeightPx: Float): Float {
    if (rawDeltaY <= 0f) return currentOffsetPx
    return (currentOffsetPx - rawDeltaY).coerceIn(0f, navBarHeightPx.coerceAtLeast(0f))
}

/** New offset for the scroll delta that the top bar did not consume. */
internal fun hideNavBarOffset(currentOffsetPx: Float, leftoverDeltaY: Float, navBarHeightPx: Float): Float {
    if (leftoverDeltaY >= 0f) return currentOffsetPx
    return (currentOffsetPx - leftoverDeltaY).coerceIn(0f, navBarHeightPx.coerceAtLeast(0f))
}

/** Keep the slot measured without leaving any pointer or focus targets for fully hidden chrome. */
internal fun Modifier.placeOnlyWhen(shouldPlace: () -> Boolean): Modifier = layout { measurable, constraints ->
    val child = measurable.measure(constraints)
    layout(child.width, child.height) {
        if (shouldPlace()) child.placeRelative(0, 0)
    }
}

internal fun isMainTopChromeOffscreen(offsetPx: Float, measuredHeightPx: Int): Boolean =
    measuredHeightPx > 0 && offsetPx.toInt() <= -measuredHeightPx

internal fun resolveMainTopInsetPx(
    reservedHeightPx: Int,
    statusBarHeightPx: Int,
    offsetPx: Float,
    keepExistingFloor: Boolean,
): Int {
    val safeInset = statusBarHeightPx.coerceIn(0, reservedHeightPx)
    val floor = if (keepExistingFloor) reservedHeightPx - safeInset else safeInset
    return (reservedHeightPx + offsetPx).toInt().coerceIn(floor, reservedHeightPx)
}

/** Keep Material's offset/snap handling, but don't make a reverse drag wait for the bar. */
internal fun scrollContentWhileRevealingTopBar(delegate: NestedScrollConnection): NestedScrollConnection =
    object : NestedScrollConnection by delegate {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val consumed = delegate.onPreScroll(available, source)
            return if (available.y > 0f && consumed.y != 0f) consumed.copy(y = 0f) else consumed
        }
    }
