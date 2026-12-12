package org.skepsun.kototoro.reader.ui.compose

/**
 * The cover's stationary slot is determined by the same pixel offset used to place its bitmap.
 * In particular, a tiny backward displacement must keep pinning the current slot during the
 * drag-to-snap handoff, and an exact landing must never pin a neighbour just because a snap runs.
 */
internal fun sceneCoverPinnedSlot(anchorSlot: Int, offsetPx: Float, extentPx: Float): Int? {
    if (extentPx <= 0f) return null
    val anchorOffsetPx = anchorSlot * extentPx
    return when {
        offsetPx < anchorOffsetPx -> anchorSlot
        offsetPx > anchorOffsetPx -> anchorSlot + 1
        else -> null
    }
}
