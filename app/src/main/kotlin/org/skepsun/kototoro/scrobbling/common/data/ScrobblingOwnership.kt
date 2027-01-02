package org.skepsun.kototoro.scrobbling.common.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.skepsun.kototoro.core.db.MangaDatabase

suspend fun MangaDatabase.findScrobblingByManga(
    scrobbler: Int,
    mangaId: Long,
): ScrobblingEntity? {
    return getScrobblingDao().findByLocalManga(scrobbler, mangaId)
}

suspend fun MangaDatabase.findPreferredScrobblingByTargetAndMediaType(
    scrobbler: Int,
    mangaId: Long,
    targetId: Long,
    mediaType: String,
): ScrobblingEntity? {
    return getScrobblingDao().findByTargetIdAndMediaType(
        scrobbler = scrobbler,
        targetId = targetId,
        mediaType = mediaType,
    )
}

suspend fun MangaDatabase.deleteScrobblingByManga(
    scrobbler: Int,
    mangaId: Long,
) {
    getScrobblingDao().deleteByLocalManga(scrobbler, mangaId)
}

suspend fun MangaDatabase.rebindScrobblingToManga(
    scrobbler: Int,
    sourceMangaId: Long,
    targetMangaId: Long,
    sourceTargetId: Long,
    sourceMediaType: String,
    fallback: () -> ScrobblingEntity,
): ScrobblingEntity {
    val dao = getScrobblingDao()
    val current = dao.findAllByTargetId(scrobbler, sourceTargetId)
        .firstOrNull { it.mangaId == sourceMangaId && it.mediaType == sourceMediaType }
    return rebindScrobblingToManga(
        dao = dao,
        current = current,
        scrobbler = scrobbler,
        targetMangaId = targetMangaId,
        fallback = fallback,
    )
}

private suspend fun rebindScrobblingToManga(
    dao: ScrobblingDao,
    current: ScrobblingEntity?,
    scrobbler: Int,
    targetMangaId: Long,
    fallback: () -> ScrobblingEntity,
): ScrobblingEntity {
    val rebound = (current ?: fallback()).copy(
        mangaId = targetMangaId,
    )
    if (current != null && (current.mangaId != targetMangaId || current.mediaType != rebound.mediaType || current.id != rebound.id)) {
        dao.delete(current)
    }
    return dao.bind(rebound)
}

/** Notes the progress a tracker has confirmed for [entity], unless it was unlinked or changed while the site answered. */
suspend fun MangaDatabase.updateScrobblingProgress(
    entity: ScrobblingEntity,
    progress: Int,
    status: String? = null,
) = getScrobblingDao().updateCachedChapter(entity, progress, status)

/** Saves [entity] as the one link that the title has to this tracker. */
suspend fun MangaDatabase.upsertScrobblingForManga(
    entity: ScrobblingEntity,
    mangaId: Long = entity.mangaId,
): ScrobblingEntity = getScrobblingDao().bind(entity.copy(mangaId = mangaId))

/**
 * A backup does not tell when a title was linked, so it never moves a title away from the entry it is linked to now.
 * Older versions could save several links for one title; of those the last one counts, as it did in the app.
 * [restored] collects the links that came from this backup, as tracker and title.
 */
suspend fun MangaDatabase.restoreScrobbling(entity: ScrobblingEntity, restored: MutableSet<Pair<Int, Long>>) {
    val dao = getScrobblingDao()
    val link = entity.scrobbler to entity.mangaId
    val current = if (entity.mangaId != 0L) dao.findByLocalManga(entity.scrobbler, entity.mangaId) else null
    if (current == null || current.isSameEntry(entity) || link in restored) {
        dao.bind(entity)
        if (current == null) restored += link
    }
}

suspend fun MangaDatabase.upsertScrobbling(
    entity: ScrobblingEntity,
): ScrobblingEntity {
    getScrobblingDao().upsert(entity)
    return entity
}

suspend fun MangaDatabase.upsertScrobblingPreview(
    entity: ScrobblingEntity,
    title: String? = entity.remoteTitle,
    coverUrl: String? = entity.remoteCoverUrl,
    url: String? = entity.remoteUrl,
    titleVariantsJson: String? = entity.remoteTitleVariantsJson,
): ScrobblingEntity {
    val normalized = entity.copy(
        remoteTitle = title ?: entity.remoteTitle,
        remoteTitleVariantsJson = titleVariantsJson ?: entity.remoteTitleVariantsJson,
        remoteCoverUrl = coverUrl ?: entity.remoteCoverUrl,
        remoteUrl = url ?: entity.remoteUrl,
    )
    getScrobblingDao().updatePreview(
        entity.scrobbler, entity.id, entity.mangaId, entity.targetId, entity.mediaType,
        normalized.remoteTitle, normalized.remoteCoverUrl, normalized.remoteUrl, normalized.remoteTitleVariantsJson,
    )
    return normalized
}

fun ScrobblingDao.observeByMangaCandidates(
    scrobbler: Int,
    mangaIds: List<Long>,
): Flow<List<ScrobblingEntity>> {
    val distinctMangaIds = mangaIds.distinct()
    if (distinctMangaIds.isEmpty()) {
        return flowOf(emptyList())
    }
    return observeByLocalMangaIds(scrobbler, distinctMangaIds)
}

suspend fun ScrobblingDao.findByMangaCandidates(
    scrobbler: Int,
    mangaIds: List<Long>,
): List<ScrobblingEntity> {
    val distinctMangaIds = mangaIds.distinct()
    if (distinctMangaIds.isEmpty()) {
        return emptyList()
    }
    return findByLocalMangaIds(scrobbler, distinctMangaIds)
}

fun Iterable<ScrobblingEntity>.preferredScrobblingByTargetId(): Map<Long, ScrobblingEntity> {
    return groupBy { it.targetId }
        .mapValuesNotNull { (_, values) -> values.preferredScrobblingEntity() }
}

fun Iterable<ScrobblingEntity>.preferredMangaMappingByTargetId(): Map<Long, Long> {
    return preferredScrobblingByTargetId()
        .mapValuesNotNull { (_, entity) -> entity.mangaId.takeIf { it != 0L } }
}

fun Iterable<ScrobblingEntity>.preferredScrobblingByTargetAndMediaType(): Map<ScrobblingTargetKey, ScrobblingEntity> {
    return groupBy { ScrobblingTargetKey(it.targetId, it.mediaType) }
        .mapValuesNotNull { (_, values) -> values.preferredScrobblingEntity() }
}

private inline fun <K, V, R : Any> Map<K, V>.mapValuesNotNull(transform: (Map.Entry<K, V>) -> R?): Map<K, R> {
    val result = LinkedHashMap<K, R>(size)
    for (entry in entries) {
        transform(entry)?.let { result[entry.key] = it }
    }
    return result
}

data class ScrobblingTargetKey(
    val targetId: Long,
    val mediaType: String,
)
