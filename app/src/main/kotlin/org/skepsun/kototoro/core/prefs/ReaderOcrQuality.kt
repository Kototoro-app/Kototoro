package org.skepsun.kototoro.core.prefs

import kotlin.math.sqrt

enum class ReaderOcrQuality(val detectionMaxSide: Int, val minBoxSize: Int) {
    FAST(960, 8),
    BALANCED(1536, 6),
    DETAILED(2048, 4);

    // Keep the original resolution for tall strips in detailed mode. Enlarging a whole strip
    // just to read small lettering can easily exhaust the heap.
    internal fun pageScale(width: Int, height: Int): Double {
        if (width <= 0 || height <= 0) return 1.0
        val pixels = width.toDouble() * height
        return when (this) {
            FAST -> maxOf(0.5, sqrt(1_000_000.0 / pixels), 32.0 / minOf(width, height)).coerceAtMost(1.0)
            BALANCED -> 1.0
            DETAILED -> sqrt(4_000_000.0 / pixels).coerceIn(1.0, 2.0)
        }
    }
}
