package org.skepsun.kototoro.tracking.domain

import org.skepsun.kototoro.core.db.dao.TrackingSiteDao
import org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity

/** One manual target per website and local work; callers provide the surrounding transaction. */
suspend fun TrackingSiteDao.confirmManualTrackingLink(
    service: Int,
    remoteId: Long,
    mangaId: Long,
    sourceName: String,
    now: Long,
) {
    require(service > 0 && remoteId > 0 && sourceName.isNotBlank())
    val previousLinks = findLinksByManga(service, mangaId)
    val previous = previousLinks.firstOrNull { it.remoteId == remoteId }
    val lastManualEdit = previousLinks.filter(TrackingSiteLinkEntity::isManual)
        .maxOfOrNull(TrackingSiteLinkEntity::updatedAt) ?: 0L
    val lastRemoval = findUnlink(service, mangaId)?.removedAt ?: 0L
    val reboundAt = maxOf(now, maxOf(lastManualEdit, lastRemoval).coerceAtMost(Long.MAX_VALUE - 2L) + 1L)
    deleteLinksByManga(service, mangaId)
    deleteUnlink(service, mangaId)
    upsertLink(TrackingSiteLinkEntity(service, remoteId, mangaId, sourceName, 1f, true,
        previous?.createdAt ?: now, reboundAt))
}
