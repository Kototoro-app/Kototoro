package org.skepsun.kototoro.reader.ui.compose

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The cover's stationary slot is determined by the same pixel offset used to place its bitmap.
 * In particular, a tiny backward displacement must keep pinning the current slot during the
 * drag-to-snap handoff, and an exact landing must never pin a neighbour just because a snap runs.
 */
internal fun sceneCoverPinnedSlot(anchorSlot: Int, offsetPx: Float, extentPx: Float): Int? {
    if (extentPx <= 0f) return null
    // Rapid requests can pass the original pair before the first turn has settled.
    // Keep comparing in pixels so the last subpixel survives at large offsets.
    val reference = if (abs(offsetPx - anchorSlot * extentPx) > extentPx) {
        (offsetPx / extentPx).roundToInt()
    } else {
        anchorSlot
    }
    val referencePx = reference * extentPx
    return when {
        offsetPx < referencePx -> reference
        offsetPx > referencePx -> reference + 1
        else -> null
    }
}
