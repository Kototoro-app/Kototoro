package org.skepsun.kototoro.scrobbling.common.data

import androidx.room.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive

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

    @Query("UPDATE OR IGNORE scrobblings SET manga_id = :ownerId WHERE manga_id = :downloadId")
    abstract suspend fun moveDownloadBindings(downloadId: Long, ownerId: Long)

    @Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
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

    @Query("SELECT * FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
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

    @Upsert
    abstract suspend fun upsert(entity: ScrobblingEntity)

    @Query("""
        UPDATE scrobblings SET chapter = :progress
        WHERE scrobbler = :service AND id = :entryId AND manga_id = :workId AND target_id = :mediaId
        AND media_type = :mediaType AND chapter < :progress
    """)
    abstract suspend fun advanceCachedChapter(service: Int, entryId: Int, workId: Long, mediaId: Long, mediaType: String, progress: Int)

    /**
     * Notes the progress a tracker has confirmed. Its answer can take a minute, so this changes nothing but the progress
     * (and [status], if given) and does nothing once the link is gone or leads elsewhere.
     */
    @Query("""
        UPDATE scrobblings SET chapter = :progress, status = COALESCE(:status, status)
        WHERE scrobbler = :service AND id = :entryId AND manga_id = :workId AND target_id = :mediaId
        AND media_type = :mediaType
    """)
    abstract suspend fun updateCachedChapter(
        service: Int,
        entryId: Int,
        workId: Long,
        mediaId: Long,
        mediaType: String,
        progress: Int,
        status: String?,
    )

    /** Keep the online library entry while disconnecting it from this reading source. */
    @Transaction
    open suspend fun detachLocalBindings(scrobbler: Int, mangaId: Long, keepTargetId: Long? = null) {
        findByLocalMangaIds(scrobbler, listOf(mangaId))
            .filter { it.targetId != keepTargetId }
            .forEach { entity ->
                upsert(entity.copy(mangaId = 0L))
                delete(entity)
            }
    }

    @Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :mangaId")
    abstract suspend fun deleteByLocalManga(scrobbler: Int, mangaId: Long)

    @Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler AND manga_id = :entityId")
    abstract suspend fun deleteByEntity(scrobbler: Int, entityId: Long)

    @Delete
    abstract suspend fun delete(entity: ScrobblingEntity)

    @Query("DELETE FROM scrobblings WHERE scrobbler = :scrobbler")
    abstract suspend fun deleteByScrobbler(scrobbler: Int)

    @Query("DELETE FROM scrobblings")
    abstract suspend fun deleteAll()

    @Query("SELECT * FROM scrobblings ORDER BY scrobbler LIMIT :limit OFFSET :offset")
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
