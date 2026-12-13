package org.skepsun.kototoro.sync.lan

import org.junit.jupiter.api.Test
import org.skepsun.kototoro.history.domain.HistorySyncReconciler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.skepsun.kototoro.sync.google.data.model.SyncHistory

class LanProgressReconcilerTest {
    @Test
    fun laterIntentionalRewindWinsAndKeepsActualEditTime() {
        val current = SyncHistory(44, 10, 50, chapterId = 9, page = 88)
        val received = SyncHistory(900, 10, 51, chapterId = 2, page = 3, furthestChapterId = 9)
        val next = requireNotNull(HistorySyncReconciler.incomingMutation(44, current, received))
        assertEquals(44L, next.mangaId)
        assertEquals(51L, next.updatedAt)
        assertEquals(2L, next.chapterId)
        assertEquals(9L, next.furthestChapterId)
        assertNull(HistorySyncReconciler.incomingMutation(44, next, current))
        assertNull(HistorySyncReconciler.incomingMutation(44, next, received))
    }

    @Test
    fun deletionBeatsSameTimeEditButNotLaterRead() {
        val played = SyncHistory(44, 10, 50, chapterId = 9, page = 88)
        val deleted = SyncHistory(900, 10, 50, deletedAt = 50)
        val next = requireNotNull(HistorySyncReconciler.incomingMutation(44, played, deleted))
        assertEquals(50L, next.deletedAt)
        assertNull(HistorySyncReconciler.incomingMutation(44, next, played))
        val revisited = SyncHistory(900, 10, 53, chapterId = 1)
        assertEquals(0L, HistorySyncReconciler.incomingMutation(44, next, revisited)?.deletedAt)
    }
}
