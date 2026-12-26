package org.skepsun.kototoro.tracker.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.room.RoomRawQuery
import kotlinx.coroutines.flow.Flow
import org.skepsun.kototoro.core.db.MangaQueryBuilder
import org.skepsun.kototoro.core.db.ListFilterCriteria

@Dao
abstract class TracksDao : MangaQueryBuilder.ConditionCallback {

    @Query("SELECT * FROM tracks ORDER BY last_check_time ASC LIMIT :limit OFFSET :offset")
    abstract suspend fun findAll(offset: Int, limit: Int): List<TrackEntity>

    /** Like [findAll], leaving out titles whose source reports [skippedState] (a `ContentState` name). */
    @Query(
        "SELECT tracks.* FROM tracks LEFT JOIN manga ON manga.manga_id = tracks.manga_id " +
            "WHERE manga.state IS NULL OR manga.state != :skippedState " +
            "ORDER BY tracks.last_check_time ASC LIMIT :limit OFFSET :offset",
    )
    abstract suspend fun findAllExceptState(skippedState: String, offset: Int, limit: Int): List<TrackEntity>

    /** Every track, least recently checked first, with its title's source; the run picks its batch from it. */
    @Query(
        "SELECT tracks.manga_id AS manga_id, manga.source AS source, " +
            "IFNULL(track_schedule.next_check_time, 0) AS next_check_time FROM tracks " +
            "LEFT JOIN manga ON manga.manga_id = tracks.manga_id " +
            "LEFT JOIN track_schedule ON track_schedule.manga_id = tracks.manga_id " +
            "ORDER BY tracks.last_check_time ASC",
    )
    abstract suspend fun findQueue(): List<TrackQueueEntry>

    /** Like [findQueue], leaving out titles whose source reports [skippedState] (a `ContentState` name). */
    @Query(
        "SELECT tracks.manga_id AS manga_id, manga.source AS source, " +
            "IFNULL(track_schedule.next_check_time, 0) AS next_check_time FROM tracks " +
            "LEFT JOIN manga ON manga.manga_id = tracks.manga_id " +
            "LEFT JOIN track_schedule ON track_schedule.manga_id = tracks.manga_id " +
            "WHERE manga.state IS NULL OR manga.state != :skippedState " +
            "ORDER BY tracks.last_check_time ASC",
    )
    abstract suspend fun findQueueExceptState(skippedState: String): List<TrackQueueEntry>

    /**
     * [findQueue] narrowed by the reader's skip options: titles in [skippedState] (null keeps all), titles never
     * opened, and titles that still have something unread (new chapters, or history short of the end).
     */
    @Query(
        "SELECT tracks.manga_id AS manga_id, manga.source AS source, " +
            "IFNULL(track_schedule.next_check_time, 0) AS next_check_time FROM tracks " +
            "LEFT JOIN manga ON manga.manga_id = tracks.manga_id " +
            "LEFT JOIN track_schedule ON track_schedule.manga_id = tracks.manga_id " +
            "LEFT JOIN history ON history.manga_id = tracks.manga_id AND history.deleted_at = 0 " +
            "WHERE (:skippedState IS NULL OR manga.state IS NULL OR manga.state != :skippedState) " +
            "AND (NOT :skipNotStarted OR history.manga_id IS NOT NULL) " +
            "AND (NOT :skipUnread OR (tracks.chapters_new = 0 AND " +
            "(history.manga_id IS NULL OR history.percent < 0 OR history.percent >= 0.999))) " +
            "ORDER BY tracks.last_check_time ASC",
    )
    abstract suspend fun findQueueFiltered(
        skippedState: String?,
        skipNotStarted: Boolean,
        skipUnread: Boolean,
    ): List<TrackQueueEntry>

    @Query(
        "SELECT COUNT(*) FROM tracks LEFT JOIN manga ON manga.manga_id = tracks.manga_id " +
            "WHERE manga.state IS NULL OR manga.state != :skippedState",
    )
    abstract suspend fun getTracksCountExceptState(skippedState: String): Int

    @Query("SELECT * FROM tracks ORDER BY last_check_time DESC")
    abstract fun observeAll(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY last_check_time DESC")
    abstract suspend fun dump(): List<TrackEntity>

    @Query("SELECT manga_id FROM tracks")
    abstract suspend fun findAllIds(): LongArray

    @Query("SELECT * FROM tracks WHERE chapters_new > 0 ORDER BY last_check_time DESC")
    abstract suspend fun findUpdated(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE manga_id = :mangaId LIMIT 1")
    abstract suspend fun find(mangaId: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE manga_id IN (:entityIds) ORDER BY last_chapter_date DESC, last_check_time DESC")
    abstract suspend fun findByEntityIds(entityIds: Collection<Long>): List<TrackEntity>

    @Query("SELECT IFNULL(chapters_new, 0) FROM tracks WHERE manga_id = :mangaId LIMIT 1")
    abstract suspend fun findNewChapters(mangaId: Long): Int

    @Query("SELECT manga_id, IFNULL(chapters_new, 0) AS chapters_new FROM tracks WHERE manga_id IN (:mangaIds)")
    abstract suspend fun findNewChapters(mangaIds: List<Long>): List<NewChaptersCountEntry>

    @Query("SELECT COUNT(*) FROM tracks")
    abstract suspend fun getTracksCount(): Int

    @Query("SELECT COUNT(*) FROM tracks WHERE chapters_new > 0")
    abstract fun observeUpdateContentCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM (" + UNREAD_WORK_IDS_QUERY + ")")
    abstract fun observeUnreadWorkCount(): Flow<Int>

    @Query(UNREAD_WORK_IDS_QUERY)
    abstract suspend fun findUnreadWorkIds(): List<Long>

    @Query("SELECT IFNULL(chapters_new, 0) FROM tracks WHERE manga_id = :mangaId LIMIT 1")
    abstract fun observeNewChapters(mangaId: Long): Flow<Int>

    fun observeUpdatedContent(
        limit: Int,
        filterOptions: Set<ListFilterCriteria>,
        contentTypes: Collection<String>? = null,
    ): Flow<List<TrackEntity>> = observeContentImpl(
        MangaQueryBuilder("tracks", this)
            .where("chapters_new > 0")
            .filters(filterOptions)
            .let { builder ->
                if (contentTypes.isNullOrEmpty()) {
                    builder
                } else {
                    builder.where(
                        "(SELECT content_type FROM manga WHERE manga.manga_id = tracks.manga_id) IN (${
                            contentTypes.joinToString(",") { "'${it}'" }
                        })",
                    )
                }
            }
            .limit(limit)
            .orderBy("${pinnedSortExpr("tracks.manga_id")} DESC, last_chapter_date DESC")
            .build(),
    )

    @Query("DELETE FROM tracks")
    abstract suspend fun clear()

    @Query("UPDATE tracks SET chapters_new = 0")
    abstract suspend fun clearCounters()

    @Query("UPDATE tracks SET chapters_new = 0 WHERE manga_id = :mangaId")
    abstract suspend fun clearCounter(mangaId: Long)

    /**
     * Clears pending counters that no update record backs, except for titles from [localSources]. A remote title's
     * counter is written together with its records, so such a counter is left over from versions that did not keep
     * records; a local copy's counter may still be live, since reading it counts down by position.
     */
    @Query(
        "UPDATE tracks SET chapters_new = 0 WHERE chapters_new > 0 " +
            "AND NOT EXISTS (SELECT 1 FROM track_logs WHERE track_logs.manga_id = tracks.manga_id) " +
            "AND NOT EXISTS (SELECT 1 FROM manga WHERE manga.manga_id = tracks.manga_id " +
            "AND manga.source IN (:localSources))",
    )
    abstract suspend fun clearUnrecordedCounters(localSources: List<String>): Int

    @Query("UPDATE tracks SET chapters_new = :count WHERE manga_id = :mangaId AND chapters_new != :count")
    abstract suspend fun updateCounter(mangaId: Long, count: Int)

    @Query("UPDATE tracks SET last_chapter_id = :lastChapterId WHERE manga_id = :mangaId")
    abstract suspend fun updateLastChapterId(mangaId: Long, lastChapterId: Long): Int

    /** Recover a missing anchor from its latest unread batch, without adding overlapping historical events. */
    @Query(
        """
        INSERT OR IGNORE INTO tracks(
            manga_id,
            last_chapter_id,
            chapters_new,
            last_check_time,
            last_chapter_date,
            last_result,
            last_error
        )
        SELECT log.manga_id,
            0,
            CASE
                WHEN log.chapters LIKE 'New chapters x %' THEN CAST(SUBSTR(log.chapters, 16) AS INTEGER)
                WHEN log.chapters = '' THEN 1
                ELSE LENGTH(log.chapters) - LENGTH(REPLACE(log.chapters, CHAR(10), '')) + 1
            END,
            log.created_at,
            0,
            1,
            NULL
        FROM track_logs AS log
        WHERE log.unread = 1
            AND EXISTS (
                SELECT 1 FROM manga WHERE manga.manga_id = log.manga_id
            )
            AND NOT EXISTS (
                SELECT 1 FROM tracks WHERE tracks.manga_id = log.manga_id
            )
            AND log.id = (
                SELECT latest.id FROM track_logs AS latest
                WHERE latest.manga_id = log.manga_id AND latest.unread = 1
                ORDER BY latest.created_at DESC, latest.id DESC
                LIMIT 1
            )
        """,
    )
    abstract suspend fun insertTracksFromUnreadLogs()

    @Query("DELETE FROM tracks WHERE manga_id = :mangaId")
    abstract suspend fun delete(mangaId: Long)

    @Query(
        """
        DELETE FROM tracks
        WHERE manga_id NOT IN (:protectedIds) AND manga_id NOT IN (
            SELECT manga_id
            FROM history
            WHERE deleted_at = 0

            UNION

            SELECT f.manga_id
            FROM favourites f
            INNER JOIN favourite_categories fc ON fc.category_id = f.category_id
            WHERE f.deleted_at = 0
                AND fc.deleted_at = 0
                AND fc.track = 1
        )
        """,
    )
    abstract suspend fun gc(protectedIds: List<Long> = emptyList())

    @Upsert
    abstract suspend fun upsert(entity: TrackEntity)

    @RawQuery(observedEntities = [TrackEntity::class])
    protected abstract fun observeContentImpl(query: RoomRawQuery): Flow<List<TrackEntity>>

    override fun getCondition(option: ListFilterCriteria): String? = when (option) {
        ListFilterCriteria.Macro.FAVORITE -> favouriteExistsExpr("tracks.manga_id")
        is ListFilterCriteria.Favorite -> favouriteExistsExpr("tracks.manga_id", option.categoryId)
        is ListFilterCriteria.Tag -> "EXISTS(SELECT * FROM manga_tags " +
            "WHERE manga_tags.manga_id = tracks.manga_id " +
            "AND tag_id = ${option.tagId})"
        ListFilterCriteria.Macro.NSFW -> "(SELECT nsfw FROM manga " +
            "WHERE manga.manga_id = tracks.manga_id) = 1"
        else -> null
    }

    private fun favouriteExistsExpr(localMangaIdExpr: String, categoryId: Long? = null): String {
        val categoryFilter = categoryId?.let { " AND f.category_id = $it" }.orEmpty()
        return "EXISTS(SELECT 1 FROM favourites f " +
            "WHERE f.manga_id = $localMangaIdExpr AND f.deleted_at = 0$categoryFilter)"
    }

    private fun pinnedSortExpr(localMangaIdExpr: String): String {
        return "IFNULL((" +
            "SELECT MAX(pinned) FROM favourites f " +
            "WHERE f.manga_id = $localMangaIdExpr AND f.deleted_at = 0" +
            "), 0)"
    }
}

/** Reminder badges count distinct unseen works; pending chapters only stand in when no event exists. */
private const val UNREAD_WORK_IDS_QUERY = """
    SELECT manga_id FROM track_logs WHERE unread = 1
    UNION
    SELECT manga_id FROM tracks
    WHERE chapters_new > 0
        AND NOT EXISTS (SELECT 1 FROM track_logs WHERE track_logs.manga_id = tracks.manga_id)
"""
