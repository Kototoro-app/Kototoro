package org.skepsun.kototoro.history.data

internal data class HistoryDeletion(val before: HistoryEntity, val deleted: HistoryEntity)

// Both operations run in the repository's transaction. Keep the exact tombstone as the
// precondition for Undo, including its timestamp and progress, even if a title is deleted twice.
internal suspend fun HistoryDao.deleteSelectedHistory(ids: Set<Long>): List<HistoryDeletion> {
    val now = System.currentTimeMillis()
    return ids.chunked(900).flatMap { chunk ->
        findAllByMangaIds(chunk).map { before ->
            val deleted = before.copy(deletedAt = now, updatedAt = now)
            upsertSync(deleted)
            HistoryDeletion(before, deleted)
        }
    }
}

internal suspend fun HistoryDao.restoreSelectedHistory(changes: List<HistoryDeletion>) {
    val now = System.currentTimeMillis()
    for ((before, deleted) in changes) {
        if (findIncludingDeleted(before.mangaId) != deleted) continue
        // Sync favours deletions on timestamp ties, even if Undo runs in the same millisecond.
        update(before.copy(updatedAt = maxOf(now, deleted.updatedAt + 1)))
    }
}
