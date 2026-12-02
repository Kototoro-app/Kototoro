package org.skepsun.kototoro.reader.image

import kotlin.math.roundToLong

/**
 * Sizes the tile residency cap from what the device actually has (readiness item H3 of
 * `docs/architecture/renderer-engine-review-2026-12.md`).
 *
 * [TileMemoryBudget.DEFAULT_MAX_BYTES] is 256 MB everywhere, and its own doc explains why it must stay above the
 * working set: below it, VISIBLE tiles are pinned anyway and the ledger only churns halo tiles, which was measured
 * taking the frame-overrun P99 from −0.8 ms to +95 ms. A phone with 4 GB of RAM cannot afford a 256 MB ledger of
 * its own, though, and a phone with 12 GB gains nothing from one. The cap therefore follows the per-app heap the
 * platform grants, with the working set as a floor:
 *
 * ```text
 * cap = clamp(0.12 × javaHeapLimit, WORKING_SET_FLOOR, DEFAULT_MAX_BYTES)
 * ```
 *
 * The fraction is a quarter of the heap in practice on the devices this was reasoned against (heap limits run
 * ~256 MB on a 4 GB phone and ~512 MB on an 8 GB one, so 0.12 gives 30 MB and 61 MB): enough to hold the pinned
 * visible set plus a halo, without asking for memory the platform will not grant. Bitmaps do not live in the Java
 * heap on modern Android, which is why this stays well below the heap limit rather than at a fraction of RAM.
 *
 * Pure function so it is testable without a device: the caller reads `ActivityManager.memoryClass` and the heap
 * limit, this decides.
 */
object TileBudgetSizing {

    /**
     * Floor: the measured working set that must never be undercut. Below this the pinned visible tiles plus their
     * halo thrash, and the churn costs more than the memory saves.
     */
    const val WORKING_SET_FLOOR_BYTES: Long = 96L * 1024L * 1024L

    /** Share of the per-app heap limit available to the tile ledger. */
    const val HEAP_FRACTION: Double = 0.12

    /** Never exceed the historically tuned ceiling, however large the device is. */
    const val CEILING_BYTES: Long = TileMemoryBudget.DEFAULT_MAX_BYTES

    /**
     * @param javaHeapLimitBytes `ActivityManager.memoryClass` in bytes, or
     *   `ActivityManager.getLargeMemoryClass()` × 1 MiB on large-heap builds. `0` when unknown.
     * @param totalRamBytes `ActivityManager.MemoryInfo.totalMem`, used only when the heap limit is unknown.
     */
    fun capFor(javaHeapLimitBytes: Long, totalRamBytes: Long = 0L): Long {
        val base = when {
            javaHeapLimitBytes > 0L -> (javaHeapLimitBytes * HEAP_FRACTION).roundToLong()
            // No heap figure: fall back to a conservative share of physical RAM (a tile ledger is bitmap memory,
            // which is native, so it cannot be a share of the Java heap that does not exist here).
            totalRamBytes > 0L -> (totalRamBytes * 0.02).roundToLong()
            else -> return CEILING_BYTES
        }
        return base.coerceIn(WORKING_SET_FLOOR_BYTES, CEILING_BYTES)
    }

    /** Short label for traces and the benchmark report, so a capture says which cap it ran with. */
    fun labelFor(capBytes: Long): String = "${capBytes / (1024L * 1024L)}MB"
}
