package org.skepsun.kototoro.core.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.ChapterEntity
import org.skepsun.kototoro.core.db.entity.TrackerProgressEntity
import org.skepsun.kototoro.history.domain.chapterReadProgress

/** The selected branch must have ascending, contiguous chapter/episode numbers starting at one. */
class RoomAniListProgressStore(
    private val database: MangaDatabase,
    private val branch: String?,
    private val episodes: Boolean = false,
    private val service: Int = 2,
    private val activeAccountId: () -> Int?,
) : AniListLocalProgressStore {
    val mappingScope: String = (if (service == 2) "" else "tracker:$service:") + (if (episodes) "strict-episode-v1:" else "strict-chapter-v1:") +
        (branch?.let { "branch:$it" } ?: "default")

    override suspend fun observe(binding: AniListProgressBinding): LocalTrackingProgress? =
        transaction { snapshot(binding)?.observed }

    override suspend fun canImport(binding: AniListProgressBinding, target: Int): Boolean =
        transaction { snapshot(binding)?.chapters?.let { target in 1..it.size } == true }

    override suspend fun importCompletion(binding: AniListProgressBinding, expected: LocalTrackingProgress, target: Int): Boolean =
        transaction {
            val snapshot = snapshot(binding) ?: return@transaction false
            if (snapshot.observed != expected || target <= expected.count || target !in 1..snapshot.chapters.size) return@transaction false
            val chapter = snapshot.chapters[target - 1]
            database.getTrackerProgressDao().upsert(snapshot.state.copy(importedCount = target, importedChapterId = chapter.chapterId))
            true
        }

    override suspend fun readBaseline(key: AniListProgressBaselineKey): Int? =
        transaction { snapshot(key.binding)?.state?.takeIf { it.listEntryId == key.listEntryId }?.agreedCount }

    override suspend fun saveBaseline(key: AniListProgressBaselineKey, progress: Int) {
        transaction {
            val snapshot = snapshot(key.binding) ?: return@transaction
            if (snapshot.observed.count != progress) return@transaction
            database.getTrackerProgressDao().upsert(snapshot.state.copy(listEntryId = key.listEntryId, agreedCount = progress))
        }
    }

    /** Completion can be presented separately; it is not a resume cursor or a reading event. */
    suspend fun importedCompletion(binding: AniListProgressBinding): Int? =
        transaction { snapshot(binding)?.state?.importedCount?.takeIf { it > 0 } }

    private data class Snapshot(val state: TrackerProgressEntity, val chapters: List<ChapterEntity>, val observed: LocalTrackingProgress)

    private suspend fun snapshot(binding: AniListProgressBinding): Snapshot? {
        if (binding.service != service || binding.mappingScope != mappingScope || activeAccountId() != binding.accountId) return null
        val work = database.getMangaDao().find(binding.localWorkId)?.manga ?: return null
        if (episodes && work.contentType != "VIDEO" ||
            !episodes && work.contentType !in setOf("MANGA", "NOVEL")
        ) return null
        if (service != 2 && work.contentType != binding.mediaKind) return null
        val link = database.getTrackingSiteDao().findLinksByManga(service, binding.localWorkId).singleOrNull() ?: return null
        if (!link.isManual || link.remoteId != binding.mediaId.toLong()) return null
        val chapters = database.getChaptersDao().findAll(binding.localWorkId).filter { it.branch == branch }
        if (chapters.size !in (if (episodes) 2 else 1)..100_000 ||
            chapters.withIndex().any { (i, chapter) -> chapter.number != (i + 1).toFloat() }) return null
        val scope = listOf(binding.accountId, binding.mediaId, link.createdAt, mappingScope).joinToString(":")
        val state = database.getTrackerProgressDao().find(binding.localWorkId, scope)
            ?: TrackerProgressEntity(binding.localWorkId, scope)
        if (state.importedCount > 0 && chapters.getOrNull(state.importedCount - 1)?.chapterId != state.importedChapterId) return null
        val history = database.getHistoryDao().findIncludingDeleted(binding.localWorkId)
        val finished = if (history == null) 0 else {
            if (history.deletedAt != 0L || history.parentChapterId?.let { it != history.chapterId } == true ||
                !history.percent.isFinite() || history.percent !in 0f..1f ||
                history.chaptersCount != chapters.size) return null
            val index = chapters.indexOfFirst { it.chapterId == history.chapterId }
            if (index < 0) return null
            chapterReadProgress(index, history.percent, history.chaptersCount).finished
        }
        val revision = buildString {
            append(scope)
            append(':')
            append(history)
            append(':')
            append(state.importedCount)
            chapters.forEach { append(':'); append(it.chapterId) }
        }
        return Snapshot(state, chapters, LocalTrackingProgress(
            maxOf(finished, state.importedCount), revision, chapters.size.takeIf { episodes },
        ))
    }

    private suspend fun <T> transaction(block: suspend () -> T): T =
        database.useWriterConnection { it.immediateTransaction { block() } }

}
