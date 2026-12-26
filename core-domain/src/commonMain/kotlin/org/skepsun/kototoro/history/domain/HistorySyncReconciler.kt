package org.skepsun.kototoro.history.domain

import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.sync.google.data.model.SyncHistory

/**
 * Compares progress already resolved to the same local work by the storage adapter.
 * An inbound ID is never used as the database key. Null means there is no mutation.
 * The eventual database adapter must call this inside the local apply transaction.
 */
object HistorySyncReconciler {
    val chronology = compareBy<SyncHistory>(
        { maxOf(it.updatedAt, it.deletedAt) },
        { it.deletedAt > 0 },
        { !MihonModelRules.isLegacyChapterIdShape(it.chapterId) },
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
        // The DAO intentionally keeps an existing createdAt and does not clear a known
        // furthest chapter when an older peer omits it. Compare exactly what would be stored.
        val projected = SyncHistory(
            mangaId = localWorkId,
            createdAt = current?.createdAt ?: received.createdAt,
            updatedAt = received.updatedAt,
            chapterId = received.chapterId,
            page = received.page,
            scroll = received.scroll,
            percent = received.percent,
            chaptersCount = received.chaptersCount,
            parentChapterId = received.parentChapterId,
            deletedAt = received.deletedAt,
            furthestChapterId = received.furthestChapterId.takeUnless { it == 0L } ?: current?.furthestChapterId ?: 0L,
        )
        return projected.takeIf { current == null || chronology.compare(it, current) > 0 }
    }
}
