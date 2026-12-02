package org.skepsun.kototoro.reader.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * H3: the tile residency cap must follow the device, without ever dropping under the measured working set
 * (below it the ledger only churns halo tiles, which cost more than the memory saves) and without exceeding the
 * ceiling the 256 MB figure was tuned against.
 */
class TileBudgetSizingTest {

    private val mib = 1024L * 1024L

    @Test
    fun `a small phone gets a cap sized to its heap`() {
        // 4 GB device: ActivityManager.memoryClass is commonly 256 MB.
        val cap = TileBudgetSizing.capFor(javaHeapLimitBytes = 256L * mib)
        assertEquals((256L * mib * TileBudgetSizing.HEAP_FRACTION).toLong(), cap)
        assertTrue(cap < TileMemoryBudget.DEFAULT_MAX_BYTES)
    }

    @Test
    fun `a large phone is not given a cap under the working set`() {
        // 1 GB heap × 0.12 is 122 MB, still above the floor: no clamp.
        val cap = TileBudgetSizing.capFor(javaHeapLimitBytes = 1024L * mib)
        assertTrue(cap >= TileBudgetSizing.WORKING_SET_FLOOR_BYTES)
        assertTrue(cap <= TileBudgetSizing.CEILING_BYTES)
    }

    @Test
    fun `a tiny heap still gets the working-set floor`() {
        // 128 MB heap: 0.12 is 15 MB, which would thrash; the floor wins.
        assertEquals(TileBudgetSizing.WORKING_SET_FLOOR_BYTES, TileBudgetSizing.capFor(javaHeapLimitBytes = 128L * mib))
    }

    @Test
    fun `a huge heap is still capped at the tuned ceiling`() {
        assertEquals(TileBudgetSizing.CEILING_BYTES, TileBudgetSizing.capFor(javaHeapLimitBytes = 8L * 1024L * mib))
    }

    @Test
    fun `unknown heap falls back to physical ram, then to the ceiling`() {
        // 8 GB of RAM with no heap figure: 2 % is 163 MB.
        val fromRam = TileBudgetSizing.capFor(javaHeapLimitBytes = 0L, totalRamBytes = 8L * 1024L * mib)
        assertEquals((8L * 1024L * mib * 0.02).toLong(), fromRam)
        // Nothing known: keep the historical behaviour instead of guessing small.
        assertEquals(TileBudgetSizing.CEILING_BYTES, TileBudgetSizing.capFor(javaHeapLimitBytes = 0L))
    }

    @Test
    fun `the cap never falls outside floor and ceiling`() {
        val samples = listOf(0L, 64L * mib, 128L * mib, 256L * mib, 512L * mib, 4096L * mib)
        samples.forEach { heap ->
            val cap = TileBudgetSizing.capFor(javaHeapLimitBytes = heap)
            assertTrue(cap in TileBudgetSizing.WORKING_SET_FLOOR_BYTES..TileBudgetSizing.CEILING_BYTES, "heap=$heap cap=$cap")
        }
    }
}
