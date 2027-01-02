package org.skepsun.kototoro.scrobbling.common.data

import androidx.room.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

/** Only the routing and progress fields are needed on the history save path. */
data class ProgressTarget(
    val scrobbler: Int,
    val id: Int,
    @ColumnInfo(name = "manga_id") val mangaId: Long,
    @ColumnInfo(name = "target_id") val targetId: Long,
    @ColumnInfo(name = "media_type") val mediaType: String,
    val chapter: Int,
    val status: String?,
)

fun ScrobblingEntity.progressTarget() = ProgressTarget(scrobbler, id, mangaId, targetId, mediaType, chapter, status)

/**
 * Whether both rows are one entry of the tracker's list. Its ID alone does not tell: the same number can be another work
 * of another media kind. Older links were saved without the kind.
 */
fun ScrobblingEntity.isSameEntry(other: ScrobblingEntity): Boolean =
    scrobbler == other.scrobbler && targetId == other.targetId && isSameKind(mediaType, other.mediaType)

private fun isSameKind(a: String, b: String) = a.isBlank() || b.isBlank() || a.equals(b, ignoreCase = true)

/** What [copy] knows about the same entry and this row does not. */
private fun ScrobblingEntity.withDetailsOf(copy: ScrobblingEntity) = copy(
    mediaType = mediaType.ifBlank { copy.mediaType },
    remoteTitle = remoteTitle ?: copy.remoteTitle,
    remoteTitleVariantsJson = remoteTitleVariantsJson ?: copy.remoteTitleVariantsJson,
    remoteCoverUrl = remoteCoverUrl ?: copy.remoteCoverUrl,
    remoteUrl = remoteUrl ?: copy.remoteUrl,
)

/** Leaves the entry in the account list without its title. */
private suspend fun ScrobblingDao.unlink(entity: ScrobblingEntity) {
    upsert(entity.copy(mangaId = 0L))
    delete(entity)
}

/** Ephemeral, like the reader queue. Re-inserting even an identical row ends the previous revision. */
class ProgressBinding(val entry: ProgressTarget, val revision: Job)

@Dao
abstract class ScrobblingDao {

    private companion object {
        const val PREFERRED_ORDER = """
			CASE WHEN manga_id != 0 THEN 0 ELSE 1 END,
			CASE WHEN rating > 0 THEN 0 ELSE 1 END,
			CASE WHEN comment IS NOT NULL AND comment != '' THEN 0 ELSE 1 END,
			CASE WHEN chapter > 0 THEN 0 ELSE 1 END,
			CASE WHEN media_type != '' THEN 0 ELSE 1 END,
			CASE
				WHEN (remote_title IS NOT NULL AND remote_title != '')
					OR (remote_cover_url IS NOT NULL AND remote_cover_url != '')
					OR (remote_url IS NOT NULL AND remote_url != '')
				THEN 0 ELSE 1
			END,
			manga_id DESC,
			id DESC
        """
    }

    // Only accessed inside Room write transactions. Keep more than the maximum queue depth per service.
    private val revisions = mutableMapOf<Int, LinkedHashMap<Long, CompletableJob>>()

    private fun invalidate(service: Int, workId: Long) {
        revisions[service]?.remove(workId)?.cancel()
    }

    @Query("""
        SELECT scrobbler, id, manga_id, target_id, media_type, chapter, status
        FROM scrobblings WHERE manga_id = :workId ORDER BY rowid
    """)
    protected abstract suspend fun entriesForProgress(workId: Long): List<ProgressTarget>

    @Transaction
    open suspend fun progressBindings(workId: Long): List<ProgressBinding> =
        entriesForProgress(workId).groupBy { it.scrobbler }.mapNotNull { (service, entries) ->
            // The row that findByLocalManga returns. Copies of one entry are still one link, but never guess between
            // different remote entries or media kinds.
            val entry = entries.last()
            val isOneLink = entries.all { a ->
                a.targetId == entry.targetId && entries.all { b -> isSameKind(a.mediaType, b.mediaType) }
            }
            if (!isOneLink) return@mapNotNull null
            val active = revisions.getOrPut(service) { linkedMapOf() }
            val revision = active.remove(workId) ?: Job()
            active[workId] = revision
            if (active.size > 128) invalidate(service, active.keys.first())
            ProgressBinding(entry, revision)
        }

    @Transaction
    open suspend fun moveDownloadBindings(downloadId: Long, ownerId: Long) {
        revisions.keys.forEach {
            invalidate(it, downloadId)
            invalidate(it, ownerId)
        }
        moveBindings(downloadId, ownerId)
    }

    /** A link that the owner already has stays its only one. */
    @Query("""
        UPDATE OR IGNORE scrobblings SET manga_id = :ownerId WHERE manga_id = :downloadId
        AND scrobbler NOT IN (SELECT scrobbler FROM scrobblings WHERE manga_id = :ownerId)
    """)
    protected abstract suspend fun moveBindings(downloadId: Long, ownerId: Long)

    /** [bind] leaves a title one link. Of the rows that older versions saved for one title, the last one added counts. */
    @Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId ORDER BY rowid DESC LIMIT 1")
    abstract suspend fun findByLocalManga(scrobbler: Int, mangaId: Long): ScrobblingEntity?

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id = :entityId
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract suspend fun findByEntity(scrobbler: Int, entityId: Long): ScrobblingEntity?

    @Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId ORDER BY rowid DESC LIMIT 1")
    abstract fun observeByLocalManga(scrobbler: Int, mangaId: Long): Flow<ScrobblingEntity?>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id = :entityId
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract fun observeByEntity(scrobbler: Int, entityId: Long): Flow<ScrobblingEntity?>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler
			AND manga_id = :entityId
			AND target_id = :targetId
			AND media_type = :mediaType
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract suspend fun findPreferredByEntityTargetAndMediaType(
        scrobbler: Int,
        entityId: Long,
        targetId: Long,
        mediaType: String,
    ): ScrobblingEntity?

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler
			AND manga_id = :entityId
			AND target_id = :targetId
			AND media_type = :mediaType
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract fun observePreferredByEntityTargetAndMediaType(
        scrobbler: Int,
        entityId: Long,
        targetId: Long,
        mediaType: String,
    ): Flow<ScrobblingEntity?>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id IN (:mangaIds)
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract suspend fun findByLocalMangaIds(scrobbler: Int, mangaIds: List<Long>): List<ScrobblingEntity>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id IN (:entityIds)
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract suspend fun findByEntityIds(scrobbler: Int, entityIds: List<Long>): List<ScrobblingEntity>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id IN (:mangaIds)
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract fun observeByLocalMangaIds(scrobbler: Int, mangaIds: List<Long>): Flow<List<ScrobblingEntity>>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND manga_id IN (:entityIds)
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract fun observeByEntityIds(scrobbler: Int, entityIds: List<Long>): Flow<List<ScrobblingEntity>>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND target_id = :targetId
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract suspend fun findByTargetId(scrobbler: Int, targetId: Long): ScrobblingEntity?

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND target_id = :targetId
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract fun observeByTargetId(scrobbler: Int, targetId: Long): Flow<ScrobblingEntity?>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler
			AND target_id = :targetId
			AND media_type = :mediaType
		ORDER BY $PREFERRED_ORDER
		LIMIT 1
        """,
    )
    abstract suspend fun findByTargetIdAndMediaType(
        scrobbler: Int,
        targetId: Long,
        mediaType: String,
    ): ScrobblingEntity?

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND target_id = :targetId
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract suspend fun findAllByTargetId(scrobbler: Int, targetId: Long): List<ScrobblingEntity>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler AND target_id = :targetId
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract fun observeAllByTargetId(scrobbler: Int, targetId: Long): Flow<List<ScrobblingEntity>>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract fun observe(scrobbler: Int): Flow<List<ScrobblingEntity>>

    @Query(
        """
		SELECT * FROM scrobblings
		WHERE scrobbler = :scrobbler
		ORDER BY $PREFERRED_ORDER
        """,
    )
    abstract suspend fun findAllByScrobbler(scrobbler: Int): List<ScrobblingEntity>

    @Query("SELECT * FROM scrobblings")
    abstract suspend fun findAllByScrobblerEntries(): List<ScrobblingEntity>

    /** A preview fetch is independent of progress and must never reinsert a deleted link. */
    @Query("""
        UPDATE scrobblings SET remote_title = :title, remote_cover_url = :cover, remote_url = :url,
            remote_title_variants = :variants
        WHERE scrobbler = :service AND id = :entryId AND manga_id = :workId AND target_id = :mediaId
        AND media_type = :mediaType
    """)
    abstract suspend fun updatePreview(
        service: Int, entryId: Int, workId: Long, mediaId: Long, mediaType: String,
        title: String?, cover: String?, url: String?, variants: String?,
    )

    @Upsert
    protected abstract suspend fun save(entity: ScrobblingEntity)

    @Transaction
    open suspend fun upsert(entity: ScrobblingEntity) {
        invalidate(entity.scrobbler, entity.mangaId)
        save(entity)
    }

    /**
     * Saves [entity] in place of the copies that its title, or no title, has of the same entry. It takes over their media
     * kind and preview if it has none: a library sync brings these along, an edit does not.
     */
    @Transaction
    open suspend fun saveEntry(entity: ScrobblingEntity): ScrobblingEntity {
        val copies = findAllByTargetId(entity.scrobbler, entity.targetId)
            .filter { (it.mangaId == entity.mangaId || it.mangaId == 0L) && it.isSameEntry(entity) }
        copies.forEach { delete(it) }
        return copies.fold(entity) { saved, copy -> saved.withDetailsOf(copy) }.also { upsert(it) }
    }

    /** Makes [entity] the only link of its title. An entry that it was linked to before stays in the account list. */
    @Transaction
    open suspend fun bind(entity: ScrobblingEntity): ScrobblingEntity {
        if (entity.mangaId != 0L) {
            findByLocalMangaIds(entity.scrobbler, listOf(entity.mangaId))
                .filterNot { it.isSameEntry(entity) }
                .forEach { unlink(it) }
        }
        return saveEntry(entity)
    }

    @Query("""
        UPDATE scrobblings SET chapter = :progress, status = COALESCE(:status, status)
        WHERE scrobbler = :service AND id = :entryId AND manga_id = :workId AND target_id = :mediaId
        AND media_type = :mediaType AND chapter = :expectedChapter AND status IS :expectedStatus
    """)
    protected abstract suspend fun compareAndSetChapter(
        service: Int, entryId: Int, workId: Long, mediaId: Long, mediaType: String,
        expectedChapter: Int, expectedStatus: String?, progress: Int, status: String?,
    ): Int

    /** Explicit edits can move backwards. A reader confirmation must still own the revision and advance it. */
    @Transaction
    open suspend fun updateCachedChapter(
        entry: ScrobblingEntity,
        progress: Int,
        status: String?,
        revision: Job? = null,
    ): Boolean {
        if (revision != null) {
            if (!revision.isActive || revisions[entry.scrobbler]?.get(entry.mangaId) !== revision) return false
            if (progress <= entry.chapter) return false
        }
        val changed = compareAndSetChapter(
            entry.scrobbler, entry.id, entry.mangaId, entry.targetId, entry.mediaType,
            entry.chapter, entry.status, progress, status,
        ) == 1
        if (changed && revision == null) invalidate(entry.scrobbler, entry.mangaId)
        return changed
    }

    /** Keep the online library entry while disconnecting it from this reading source. */
    @Transaction
    open suspend fun detachLocalBindings(scrobbler: Int, mangaId: Long, keepTargetId: Long? = null) {
        findByLocalMangaIds(scrobbler, listOf(mangaId))
            .filter { it.targetId != keepTargetId }
            .forEach { unlink(it) }
    }

    @Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
    protected abstract suspend fun removeLocal(scrobbler: Int, mangaId: Long)

    @Transaction
    open suspend fun deleteByLocalManga(scrobbler: Int, mangaId: Long) {
        invalidate(scrobbler, mangaId)
        removeLocal(scrobbler, mangaId)
    }

    suspend fun deleteByEntity(scrobbler: Int, entityId: Long) = deleteByLocalManga(scrobbler, entityId)

    @Delete
    protected abstract suspend fun removeEntry(entity: ScrobblingEntity)

    @Transaction
    open suspend fun delete(entity: ScrobblingEntity) {
        invalidate(entity.scrobbler, entity.mangaId)
        removeEntry(entity)
    }

    @Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler")
    protected abstract suspend fun removeService(scrobbler: Int)

    @Transaction
    open suspend fun deleteByScrobbler(scrobbler: Int) {
        revisions.remove(scrobbler)?.values?.forEach { it.cancel() }
        removeService(scrobbler)
    }

    @Query("DELETE FROM scrobblings")
    protected abstract suspend fun removeAll()

    @Transaction
    open suspend fun deleteAll() {
        revisions.values.forEach { active -> active.values.forEach { it.cancel() } }
        revisions.clear()
        removeAll()
    }

    @Query("SELECT * FROM scrobblings ORDER BY scrobbler, rowid LIMIT :limit OFFSET :offset")
    protected abstract suspend fun findAll(offset: Int, limit: Int): List<ScrobblingEntity>

    fun dumpEnabled(): Flow<ScrobblingEntity> = flow {
        val window = 10
        var offset = 0
        while (currentCoroutineContext().isActive) {
            val list = findAll(offset, window)
            if (list.isEmpty()) {
                break
            }
            offset += window
            list.forEach { emit(it) }
        }
    }
}
