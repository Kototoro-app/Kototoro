package org.skepsun.kototoro.sync.lan

import org.skepsun.kototoro.sync.google.data.model.SyncHistory

/**
 * Compares progress already resolved to the same local work by the storage adapter.
 * An inbound ID is never used as the database key. Null means there is no mutation.
 * The eventual database adapter must call this inside the local apply transaction.
 */
object LanProgressReconciler {
    private val chronology = compareBy<SyncHistory>(
        { maxOf(it.updatedAt, it.deletedAt) },
        { it.deletedAt > 0 && it.deletedAt >= it.updatedAt },
        { it.createdAt },
        { it.chapterId },
        { it.parentChapterId },
        { it.page },
        { it.scroll },
        { it.percent },
        { it.chaptersCount },
        { it.furthestChapterId },
        { it.updatedAt },
        { it.deletedAt },
    )

    fun incomingMutation(localWorkId: Long, current: SyncHistory?, received: SyncHistory): SyncHistory? {
        require(current == null || current.mangaId == localWorkId)
        if (current != null && chronology.compare(received, current) <= 0) return null
        if (received.mangaId == localWorkId) return received
        return SyncHistory(
            mangaId = localWorkId,
            createdAt = received.createdAt,
            updatedAt = received.updatedAt,
            chapterId = received.chapterId,
            page = received.page,
            scroll = received.scroll,
            percent = received.percent,
            chaptersCount = received.chaptersCount,
            parentChapterId = received.parentChapterId,
            deletedAt = received.deletedAt,
            furthestChapterId = received.furthestChapterId,
        )
    }
}
