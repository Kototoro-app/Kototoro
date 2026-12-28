package org.skepsun.kototoro.core.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import org.skepsun.kototoro.core.db.entity.MangaEntity
import org.skepsun.kototoro.core.db.entity.MangaTagsEntity
import org.skepsun.kototoro.core.db.entity.MangaWithTags
import org.skepsun.kototoro.core.db.entity.TagEntity

@Dao
abstract class MangaDao {

    data class MissingContentTypeRow(
        val id: Long,
        val source: String,
    )

    data class SourceContentTypeRow(
        val source: String,
        val contentType: String?,
    )

    data class LibrarySourceReferenceRow(val id: Long, val source: String, val favourite: Boolean)

    /** Active library references for source recovery, independent of the History screen’s display limit. */
    @Query(
        """
        SELECT DISTINCT m.manga_id AS id, m.source AS source, 1 AS favourite
        FROM manga m
        INNER JOIN favourites f ON f.manga_id = m.manga_id
        INNER JOIN favourite_categories fc ON fc.category_id = f.category_id
        WHERE f.deleted_at = 0 AND fc.deleted_at = 0 AND (:sourceKey IS NULL OR m.source = :sourceKey)
        UNION ALL
        SELECT m.manga_id AS id, m.source AS source, 0 AS favourite
        FROM manga m
        INNER JOIN history h ON h.manga_id = m.manga_id
        WHERE h.deleted_at = 0 AND (:sourceKey IS NULL OR m.source = :sourceKey)
        """,
    )
    abstract suspend fun findLibrarySourceReferences(sourceKey: String? = null): List<LibrarySourceReferenceRow>

    @Transaction
    @Query("SELECT * FROM manga WHERE manga_id = :id")
    abstract suspend fun find(id: Long): MangaWithTags?

    @Query("SELECT EXISTS(SELECT * FROM manga WHERE manga_id = :id)")
    abstract suspend operator fun contains(id: Long): Boolean

    @Query("SELECT MIN(manga_id) FROM manga")
    abstract suspend fun findMinId(): Long?

    @Transaction
    @Query("SELECT * FROM manga WHERE public_url = :publicUrl")
    abstract suspend fun findByPublicUrl(publicUrl: String): MangaWithTags?

    @Transaction
    @Query("SELECT * FROM manga WHERE source = :source AND url = :url LIMIT 1")
    abstract suspend fun findBySourceAndUrl(source: String, url: String): MangaWithTags?

    @Transaction
    @Query("SELECT * FROM manga WHERE source = :source AND public_url = :publicUrl LIMIT 1")
    abstract suspend fun findBySourceAndPublicUrl(source: String, publicUrl: String): MangaWithTags?

    @Query("SELECT manga_id AS id, source, public_url AS publicUrl, url FROM manga WHERE url IN (:urls)")
    protected abstract suspend fun findLanInternalUrlsImpl(urls: Collection<String>): List<LanIdentityRow>

    suspend fun findLanInternalUrls(urls: Collection<String>): List<LanIdentityRow> =
        urls.flatMapSqliteQueryChunks(::findLanInternalUrlsImpl)

    data class LanIdentityRow(val id: Long, val source: String, val publicUrl: String, val url: String)

    // No public_url index: scan once per bounded group of URLs, rather than once per record.
    @Query("SELECT manga_id AS id, source, public_url AS publicUrl, url FROM manga WHERE public_url IN (:urls)")
    abstract suspend fun findLanIdentities(urls: List<String>): List<LanIdentityRow>

    /**
     * Primary-key probe for local novel folders without `index.json`: prefers an existing legacy
     * path-hashed row over a modern URI-hashed row in a single `INTEGER PRIMARY KEY` lookup.
     */
    @Query(
        """
        SELECT manga_id FROM manga
        WHERE manga_id IN (:legacyId, :currentId) AND source = :source
        ORDER BY CASE WHEN manga_id = :legacyId THEN 0 ELSE 1 END
        LIMIT 1
        """,
    )
    abstract suspend fun findLocalFolderRowIdByIds(
        source: String,
        legacyId: Long,
        currentId: Long,
    ): Long?

    /**
     * Finds an existing local work for an unindexed novel folder by exact `url`/`public_url` or
     * directory-boundary `SUBSTR` prefix without loading tags or deserializing full entities.
     */
    @Query(
        """
        SELECT manga_id FROM manga
        WHERE source = :source
            AND (
                (:url <> '' AND url = :url)
                OR (:publicUrl <> '' AND public_url = :publicUrl)
                OR (
                    title = :title
                    AND (
                        SUBSTR(public_url, 1, LENGTH(:pathPrefix)) = :pathPrefix
                        OR SUBSTR(url, 1, LENGTH(:fileUriPrefix)) = :fileUriPrefix
                        OR SUBSTR(url, 1, LENGTH(:singleSlashUriPrefix)) = :singleSlashUriPrefix
                        OR SUBSTR(url, 1, LENGTH(:encodedUriPrefix)) = :encodedUriPrefix
                        OR SUBSTR(url, 1, LENGTH(:legacyEpubPrefix)) = :legacyEpubPrefix
                    )
                )
            )
        ORDER BY CASE
            WHEN (:url <> '' AND url = :url) OR (:publicUrl <> '' AND public_url = :publicUrl) THEN 0
            ELSE 1
        END
        LIMIT 1
        """,
    )
    abstract suspend fun findLocalFolderRowIdByPath(
        source: String,
        title: String,
        url: String,
        publicUrl: String,
        pathPrefix: String,
        fileUriPrefix: String,
        singleSlashUriPrefix: String,
        encodedUriPrefix: String,
        legacyEpubPrefix: String,
    ): Long?

    @Transaction
    @Query("SELECT * FROM manga WHERE source = :source")
    abstract suspend fun findAllBySource(source: String): List<MangaWithTags>

    /** Distinct source keys referenced by any stored work (T2B.3 origin materialization). */
    @Query("SELECT DISTINCT source FROM manga WHERE source IS NOT NULL AND source <> ''")
    abstract suspend fun distinctSources(): List<String>

    /**
     * Distinct Mihon/Aniyomi source keys still backing an active (non-deleted) favourite or
     * history entry. Drives the missing-extension recommendations, so tombstones and plain
     * browse-cache rows never keep an extension recommended.
     */
    @Query(
        """
        SELECT DISTINCT m.source FROM manga AS m
        WHERE (m.source LIKE 'MIHON\_%' ESCAPE '\' OR m.source LIKE 'ANIYOMI\_%' ESCAPE '\')
            AND (
                EXISTS (SELECT 1 FROM favourites AS f WHERE f.manga_id = m.manga_id AND f.deleted_at = 0)
                OR EXISTS (SELECT 1 FROM history AS h WHERE h.manga_id = m.manga_id AND h.deleted_at = 0)
            )
        """,
    )
    abstract fun observeExtensionSourcesReferencedByUserState(): Flow<List<String>>

    @Transaction
    @Query("SELECT * FROM manga WHERE source IN (:sources)")
    abstract suspend fun findAllBySources(sources: Collection<String>): List<MangaWithTags>

    @Query("SELECT * FROM manga WHERE manga_id IN (:ids)")
    protected abstract suspend fun findEntitiesByIdsImpl(ids: Collection<Long>): List<MangaEntity>

    suspend fun findEntitiesByIds(ids: Collection<Long>): List<MangaEntity> {
        return ids.flatMapSqliteQueryChunks(::findEntitiesByIdsImpl)
    }

    @Transaction
    @Query("SELECT * FROM manga WHERE manga_id IN (:ids)")
    protected abstract suspend fun findWithTagsByIdsImpl(ids: Collection<Long>): List<MangaWithTags>

    suspend fun findWithTagsByIds(ids: Collection<Long>): List<MangaWithTags> {
        return ids.flatMapSqliteQueryChunks(::findWithTagsByIdsImpl)
    }

    @Query(
        """
		SELECT manga_id AS id, source
		FROM manga
		WHERE content_type IS NULL AND source IN (:sources)
		ORDER BY manga_id
		LIMIT :limit
        """,
    )
    abstract suspend fun findMissingContentTypes(
        sources: Collection<String>,
        limit: Int,
    ): List<MissingContentTypeRow>

    @Query("UPDATE manga SET content_type = :contentType WHERE manga_id = :id AND content_type IS NULL")
    abstract suspend fun setContentTypeIfMissing(id: Long, contentType: String): Int

    @Query("SELECT content_type FROM manga WHERE manga_id = :id")
    protected abstract suspend fun findContentType(id: Long): String?

    @Query("SELECT content_rating_override FROM preferences WHERE manga_id = :id")
    protected abstract suspend fun findContentRatingOverride(id: Long): String?

    @Query("UPDATE manga SET content_type = :contentType WHERE content_type IS NULL AND source IN (:sources)")
    abstract suspend fun setContentTypeIfMissingForSources(
        sources: Collection<String>,
        contentType: String,
    ): Int

    @Query("SELECT * FROM manga_tags WHERE manga_id IN (:ids)")
    protected abstract suspend fun findTagRelationsByMangaIdsImpl(ids: Collection<Long>): List<MangaTagsEntity>

    suspend fun findTagRelationsByMangaIds(ids: Collection<Long>): List<MangaTagsEntity> {
        return ids.flatMapSqliteQueryChunks(::findTagRelationsByMangaIdsImpl)
    }

    @Query("SELECT author FROM manga WHERE author LIKE :query GROUP BY author ORDER BY COUNT(author) DESC LIMIT :limit")
    abstract suspend fun findAuthors(query: String, limit: Int): List<String>

    @Query("SELECT author FROM manga WHERE manga.source = :source AND author IS NOT NULL AND author != '' GROUP BY author ORDER BY COUNT(author) DESC LIMIT :limit")
    abstract suspend fun findAuthorsBySource(source: String, limit: Int): List<String>

    /**
     * Stored works whose title or alternative titles match [query] (a LIKE pattern), best matches first:
     * titles matching [prefix] (the same text as a "starts with" pattern), then other title matches,
     * then alternative-title-only matches, shorter titles before longer ones. The order has to be in
     * SQL because [limit] cuts the rows before any caller can rank them.
     */
    @Transaction
    @Query(
        """
		SELECT * FROM manga
		WHERE (title LIKE :query OR alt_title LIKE :query)
			AND (
				EXISTS(SELECT 1 FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0)
				OR EXISTS(SELECT 1 FROM favourites WHERE favourites.manga_id = manga.manga_id AND favourites.deleted_at = 0)
				OR EXISTS(SELECT 1 FROM stats WHERE stats.manga_id = manga.manga_id)
				OR EXISTS(SELECT 1 FROM preferences WHERE preferences.manga_id = manga.manga_id)
			)
		ORDER BY CASE WHEN title LIKE :prefix THEN 0 WHEN title LIKE :query THEN 1 ELSE 2 END, LENGTH(title)
		LIMIT :limit
        """,
    )
    abstract suspend fun searchByTitle(query: String, prefix: String, limit: Int): List<MangaWithTags>

    @Transaction
    @Query(
        """
		SELECT * FROM manga
		WHERE (title LIKE :query OR alt_title LIKE :query)
			AND source = :source
			AND (
				EXISTS(SELECT 1 FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0)
				OR EXISTS(SELECT 1 FROM favourites WHERE favourites.manga_id = manga.manga_id AND favourites.deleted_at = 0)
				OR EXISTS(SELECT 1 FROM stats WHERE stats.manga_id = manga.manga_id)
				OR EXISTS(SELECT 1 FROM preferences WHERE preferences.manga_id = manga.manga_id)
			)
		ORDER BY CASE WHEN title LIKE :prefix THEN 0 WHEN title LIKE :query THEN 1 ELSE 2 END, LENGTH(title)
		LIMIT :limit
        """,
    )
    abstract suspend fun searchByTitle(query: String, prefix: String, source: String, limit: Int): List<MangaWithTags>

    @Upsert
    protected abstract suspend fun upsertEntity(manga: MangaEntity)

    @Update(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun update(manga: MangaEntity): Int

    @Query("UPDATE manga SET nsfw = :isNsfw, content_rating = :contentRating WHERE manga_id = :mangaId")
    abstract suspend fun updateContentRating(mangaId: Long, isNsfw: Boolean, contentRating: String?)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertTagRelation(tag: MangaTagsEntity): Long

    @Query("DELETE FROM manga_tags WHERE manga_id = :mangaId")
    abstract suspend fun clearTagRelation(mangaId: Long)

    @Transaction
    @Delete
    abstract suspend fun delete(subjects: Collection<MangaEntity>)

    // Soft-deleted history/favourites cascade with their manga, and sync needs those tombstones to beat
    // stale remote rows, so any history/favourites row (deleted or not) keeps the manga alive.
    @Query(
        """
		DELETE FROM manga
		WHERE NOT EXISTS(SELECT 1 FROM history WHERE history.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM favourites WHERE favourites.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM stats WHERE stats.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM preferences WHERE preferences.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT * FROM bookmarks WHERE bookmarks.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM suggestions WHERE suggestions.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM scrobblings WHERE scrobblings.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM local_index WHERE local_index.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM tracking_site_links WHERE tracking_site_links.manga_id == manga.manga_id AND is_manual = 1)
			AND manga.manga_id NOT IN (:idsToKeep)
        """,
    )
    abstract suspend fun cleanup(idsToKeep: Set<Long>)

    @Query(
        """
		DELETE FROM manga
		WHERE NOT EXISTS(SELECT 1 FROM history WHERE history.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM favourites WHERE favourites.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM stats WHERE stats.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM preferences WHERE preferences.manga_id = manga.manga_id)
			AND NOT EXISTS(SELECT * FROM bookmarks WHERE bookmarks.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM suggestions WHERE suggestions.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM scrobblings WHERE scrobblings.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM local_index WHERE local_index.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM tracks WHERE tracks.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT * FROM track_logs WHERE track_logs.manga_id == manga.manga_id)
			AND NOT EXISTS(SELECT 1 FROM tracking_site_links WHERE tracking_site_links.manga_id == manga.manga_id AND is_manual = 1)
        """,
    )
    abstract suspend fun cleanupSyncResidue(): Int

    /**
     * Remote manga without url and public url cannot be opened, and sync can never match
     * them to their own copy; their favourites/history/tracks cascade with them.
     */
    @Query(
        """
		DELETE FROM manga
		WHERE url = '' AND public_url = ''
			AND source != 'LOCAL'
			AND NOT EXISTS(SELECT * FROM local_index WHERE local_index.manga_id == manga.manga_id)
        """,
    )
    abstract suspend fun deleteUnidentifiableRemote(): Int

    @Query("SELECT DISTINCT source, content_type AS contentType FROM manga")
    abstract suspend fun findSourceContentTypes(): List<SourceContentTypeRow>

    /**
     * Hard-deletes every work of [source] stored with exactly [contentType], without leaving tombstones for sync.
     * User state cascades with the manga row; the two binding tables without a foreign key are cleared here.
     */
    @Transaction
    open suspend fun purgeWorks(source: String, contentType: String?): Int {
        purgeScrobblings(source, contentType)
        purgeTrackingLinks(source, contentType)
        return purgeManga(source, contentType)
    }

    @Query("DELETE FROM scrobblings WHERE manga_id IN (:ids)")
    abstract suspend fun deleteScrobblingsOf(ids: Collection<Long>)

    @Query(
        "DELETE FROM scrobblings WHERE manga_id IN " +
            "(SELECT manga_id FROM manga WHERE source = :source AND content_type IS :contentType)",
    )
    protected abstract suspend fun purgeScrobblings(source: String, contentType: String?)

    @Query(
        "DELETE FROM tracking_site_links WHERE manga_id IN " +
            "(SELECT manga_id FROM manga WHERE source = :source AND content_type IS :contentType)",
    )
    protected abstract suspend fun purgeTrackingLinks(source: String, contentType: String?)

    @Query("DELETE FROM manga WHERE source = :source AND content_type IS :contentType")
    protected abstract suspend fun purgeManga(source: String, contentType: String?): Int

    @Transaction
    open suspend fun upsert(manga: MangaEntity, tags: Iterable<TagEntity>? = null) {
        val stableManga = if (manga.contentType == null) {
            manga.copy(contentType = findContentType(manga.id))
        } else {
            manga
        }.withRatingOverride(findContentRatingOverride(manga.id))
        upsertEntity(stableManga)
        if (tags != null) {
            clearTagRelation(manga.id)
            tags.map {
                MangaTagsEntity(manga.id, it.id)
            }.forEach {
                insertTagRelation(it)
            }
        }
    }
}

/** The user's own adult or safe mark outlives a refresh, which brings the rating of the source again. */
private fun MangaEntity.withRatingOverride(rating: String?): MangaEntity = when (rating) {
    "ADULT" -> copy(isNsfw = true, contentRating = rating)
    "SAFE" -> copy(isNsfw = false, contentRating = rating)
    else -> this
}
