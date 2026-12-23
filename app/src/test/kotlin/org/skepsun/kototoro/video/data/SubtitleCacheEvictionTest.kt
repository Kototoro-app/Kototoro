package org.skepsun.kototoro.video.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SubtitleCacheEvictionTest {
    @Test
    fun repeatedLargeShiftEvictsOnlyUnreferencedKnownFiles() {
        val entries = (1..8).map { SubtitleCacheEntry("shift-$it", 8L, it.toLong(), true) }
        val retained = setOf("shift-7", "shift-8")
        assertEquals(listOf("shift-1"), subtitleCacheEvictionPlan(entries, retained, 8, 64))
        assertEquals(listOf("shift-1", "shift-2"), subtitleCacheEvictionPlan(entries, retained, 16, 64))
        assertEquals(emptyList<String>(), subtitleCacheEvictionPlan(entries, retained, 0, 64))
    }

    @Test
    fun lateOlderWriteCannotOverwriteNewerCommittedOrRollbackOffset() {
        val gate = SubtitleTimingRevisionGate()
        assertTrue(gate.accept("track", 10))
        assertTrue(gate.accept("track", 30))
        assertFalse(gate.accept("track", 20))
        assertTrue(gate.accept("other-track", 20))
    }

    @Test
    fun attachedAndUnexpectedFilesAreNeverEvicted() {
        val entries = listOf(
            SubtitleCacheEntry("active", 8, 0, true),
            SubtitleCacheEntry("rollback", 8, 1, true),
            SubtitleCacheEntry("unexpected", 8, 2, false),
            SubtitleCacheEntry("old", 8, 3, true),
        )
        assertEquals(listOf("old"), subtitleCacheEvictionPlan(entries, setOf("active", "rollback"), 8, 32))
        assertNull(subtitleCacheEvictionPlan(entries, setOf("active", "rollback"), 16, 32))
    }
}
