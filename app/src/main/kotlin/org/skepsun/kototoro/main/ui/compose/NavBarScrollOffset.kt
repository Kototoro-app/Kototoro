package org.skepsun.kototoro.main.ui.compose

// The auto-hiding bottom bar is driven from both sides of the collapsing top bar in the nested scroll
// chain. The top bar consumes the whole delta while it is moving, so:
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
