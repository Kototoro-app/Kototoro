package org.skepsun.kototoro.sync.domain

import android.accounts.Account
import android.content.ContentProviderClient
import android.content.ContentProviderOperation
import android.content.ContentProviderResult
import android.content.Context
import android.content.OperationApplicationException
import android.content.SyncResult
import android.content.SyncStats
import android.database.Cursor
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.net.toUri
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.IOException
import org.jetbrains.annotations.Blocking
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.db.TABLE_FAVOURITES
import org.skepsun.kototoro.core.db.TABLE_FAVOURITE_CATEGORIES
import org.skepsun.kototoro.core.db.TABLE_HISTORY
import org.skepsun.kototoro.core.db.TABLE_MANGA
import org.skepsun.kototoro.core.db.TABLE_MANGA_TAGS
import org.skepsun.kototoro.core.db.TABLE_TAGS
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.edition.PureLibraryGuard
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.util.ext.buildContentValues
import org.skepsun.kototoro.core.util.ext.map
import org.skepsun.kototoro.core.util.ext.mapToSet
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.favourites.data.FavouriteEntity
import org.skepsun.kototoro.history.data.HistoryEntity
import org.skepsun.kototoro.sync.data.SyncAuthApi
import org.skepsun.kototoro.sync.data.SyncAuthenticator
import org.skepsun.kototoro.tracker.domain.remapLegacyExtensionChapterId
import org.skepsun.kototoro.sync.data.SyncInterceptor
import org.skepsun.kototoro.sync.data.SyncSettings
import org.skepsun.kototoro.sync.data.model.FavouriteCategorySyncDto
import org.skepsun.kototoro.sync.data.model.FavouriteSyncDto
import org.skepsun.kototoro.sync.data.model.HistorySyncDto
import org.skepsun.kototoro.sync.data.model.ContentSyncDto
import org.skepsun.kototoro.sync.data.model.ContentTagSyncDto
import org.skepsun.kototoro.sync.data.model.SyncDto
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit

class SyncHelper @AssistedInject constructor(
    @ApplicationContext context: Context,
    @BaseHttpClient baseHttpClient: OkHttpClient,
    @Assisted private val account: Account,
    @Assisted private val provider: ContentProviderClient,
    private val settings: SyncSettings,
    private val db: MangaDatabase,
) {

    private val authorityHistory = context.getString(R.string.sync_authority_history)
    private val authorityFavourites = context.getString(R.string.sync_authority_favourites)
    private val mediaTypeJson = "application/json".toMediaType()
    private val httpClient = baseHttpClient.newBuilder()
        .authenticator(SyncAuthenticator(context, account, settings, SyncAuthApi(OkHttpClient())))
        .addInterceptor(SyncInterceptor(context, account))
        .build()
    private val baseUrl: String by lazy {
        settings.syncUrl
    }
    private val defaultGcPeriod: Long // gc period if sync enabled
        get() = TimeUnit.DAYS.toMillis(4)

    @WorkerThread
    fun syncFavourites(stats: SyncStats) {
        val payload = Json.encodeToString(
            SyncDto(
                history = null,
                favourites = getFavourites(),
                categories = getFavouriteCategories(),
                timestamp = System.currentTimeMillis(),
            ),
        )
        val request = Request.Builder()
            .url("$baseUrl/resource/$TABLE_FAVOURITES")
            .post(payload.toRequestBody(mediaTypeJson))
            .build()
        val response = httpClient.newCall(request).execute().parseDtoOrNull()
        response?.categories?.let { categories ->
            val categoriesResult = upsertFavouriteCategories(categories.withoutPureDeletions())
            stats.numDeletes += categoriesResult.firstOrNull()?.count?.toLong() ?: 0L
            stats.numInserts += categoriesResult.drop(1).sumOf { it.count?.toLong() ?: 0L }
        }
        response?.favourites?.let { favourites ->
            val favouritesResult = upsertFavourites(favourites.supportedBy { it.manga })
            stats.numDeletes += favouritesResult.firstOrNull()?.count?.toLong() ?: 0L
            stats.numInserts += favouritesResult.drop(1).sumOf { it.count?.toLong() ?: 0L }
            stats.numEntries += stats.numInserts + stats.numDeletes
        }
        gcFavourites()
    }

    @Blocking
    @WorkerThread
    fun syncHistory(stats: SyncStats) {
        val payload = Json.encodeToString(
            SyncDto(
                history = getHistory(),
                favourites = null,
                categories = null,
                timestamp = System.currentTimeMillis(),
            ),
        )
        val request = Request.Builder()
            .url("$baseUrl/resource/$TABLE_HISTORY")
            .post(payload.toRequestBody(mediaTypeJson))
            .build()
        val response = httpClient.newCall(request).execute().parseDtoOrNull()
        response?.history?.let { history ->
            val result = upsertHistory(history.supportedBy { it.manga })
            stats.numDeletes += result.firstOrNull()?.count?.toLong() ?: 0L
            stats.numInserts += result.drop(1).sumOf { it.count?.toLong() ?: 0L }
            stats.numEntries += stats.numInserts + stats.numDeletes
        }
        gcHistory()
    }

    fun onError(e: Throwable) {
        e.printStackTraceDebug()
    }

    fun onSyncComplete(result: SyncResult) {
        if (BuildConfig.DEBUG) {
            Log.i("Sync", "Sync finished: ${result.toDebugString()}")
        }
    }

    /** Pure ignores works it cannot open; the server merges what it receives, so it keeps them for the full app. */
    private inline fun <T> List<T>.supportedBy(manga: (T) -> ContentSyncDto): List<T> {
        if (!EditionProfile.isPure) return this
        val classifier = runBlocking { PureLibraryGuard(db).classifier() }
        return filter { classifier.isSupported(manga(it).source) }
    }

    private fun upsertHistory(history: List<HistorySyncDto>): Array<ContentProviderResult> {
        val operations = ArrayList<ContentProviderOperation>()
        history.forEach {
            operations.addAll(upsertContent(it.manga, authorityHistory))
        }
        val result = if (operations.isEmpty()) emptyArray() else provider.applyBatch(operations)
        history.forEach { dto ->
            upsertHistoryEntry(dto)
        }
        return result
    }

    private fun upsertFavouriteCategories(categories: List<FavouriteCategorySyncDto>): Array<ContentProviderResult> {
        val uri = uri(authorityFavourites, TABLE_FAVOURITE_CATEGORIES)
        val operations = ArrayList<ContentProviderOperation>()
        categories.mapTo(operations) {
            ContentProviderOperation.newInsert(uri)
                .withValues(it.toContentValues())
                .build()
        }
        return provider.applyBatch(operations)
    }

    private fun upsertFavourites(favourites: List<FavouriteSyncDto>): Array<ContentProviderResult> {
        val operations = ArrayList<ContentProviderOperation>()
        favourites.forEach {
            operations.addAll(upsertContent(it.manga, authorityFavourites))
        }
        val result = if (operations.isEmpty()) emptyArray() else provider.applyBatch(operations)
        favourites.forEach { dto ->
            upsertFavouriteEntry(dto)
        }
        return result
    }

    private fun upsertContent(manga: ContentSyncDto, authority: String): List<ContentProviderOperation> {
        val tags = manga.tags
        val result = ArrayList<ContentProviderOperation>(tags.size * 2 + 1)
        for (tag in tags) {
            result += ContentProviderOperation.newInsert(uri(authority, TABLE_TAGS))
                .withValues(tag.toContentValues())
                .build()
            result += ContentProviderOperation.newInsert(uri(authority, TABLE_MANGA_TAGS))
                .withValues(
                    buildContentValues(2) {
                        put("manga_id", manga.id)
                        put("tag_id", tag.id)
                    },
                ).build()
        }
        result.add(
            0,
            ContentProviderOperation.newInsert(uri(authority, TABLE_MANGA))
                .withValues(manga.toContentValues())
                .build(),
        )
        return result
    }

    private fun getHistory(): List<HistorySyncDto> {
        // Tombstones matter for sync, so deleted rows are exported too.
        val entries = runBlocking { db.getHistoryDao().findAllEntriesIncludingDeleted() }
        return entries.map { entry ->
            HistorySyncDto(
                mangaId = entry.mangaId,
                createdAt = entry.createdAt,
                updatedAt = entry.updatedAt,
                chapterId = entry.chapterId,
                page = entry.page,
                scroll = entry.scroll,
                percent = entry.percent,
                deletedAt = entry.deletedAt,
                chaptersCount = entry.chaptersCount,
                manga = getContent(authorityHistory, entry.mangaId),
            )
        }
    }

    private fun getFavourites(): List<FavouriteSyncDto> {
        // Tombstones matter for sync, so deleted rows are exported too.
        val entries = runBlocking { db.getFavouritesDao().findAllEntriesIncludingDeleted() }
        return entries.map { entry ->
            FavouriteSyncDto(
                mangaId = entry.mangaId,
                manga = getContent(authorityFavourites, entry.mangaId),
                categoryId = entry.categoryId.toInt(),
                sortKey = entry.sortKey,
                pinned = entry.isPinned,
                createdAt = entry.createdAt,
                deletedAt = entry.deletedAt,
                updatedAt = entry.updatedAt,
            )
        }
    }

    private fun upsertHistoryEntry(dto: HistorySyncDto) {
        val mangaId = dto.mangaId.takeIf(::mangaExists) ?: return
        runBlocking {
            val chapterId = db.remapLegacyExtensionChapterId(mangaId, dto.chapterId)
            db.getHistoryDao().upsertSync(
                HistoryEntity(
                    mangaId = mangaId,
                    createdAt = dto.createdAt,
                    updatedAt = dto.updatedAt,
                    chapterId = chapterId,
                    page = dto.page,
                    scroll = dto.scroll,
                    percent = dto.percent,
                    deletedAt = dto.deletedAt,
                    chaptersCount = dto.chaptersCount,
                    parentChapterId = null,
                ),
            )
        }
    }

    private fun upsertFavouriteEntry(dto: FavouriteSyncDto) {
        val mangaId = dto.mangaId.takeIf(::mangaExists) ?: return
        runBlocking {
            val dao = db.getFavouritesDao()
            // The sync server's protocol has no folders: keep the local one.
            val folder = dao.find(mangaId, dto.categoryId.toLong())?.folder
            dao.upsert(
                FavouriteEntity(
                    mangaId = mangaId,
                    categoryId = dto.categoryId.toLong(),
                    sortKey = dto.sortKey,
                    isPinned = dto.pinned,
                    createdAt = dto.createdAt,
                    deletedAt = dto.deletedAt,
                    updatedAt = dto.updatedAt,
                    folder = folder,
                ),
            )
        }
    }

    private fun mangaExists(mangaId: Long): Boolean {
        return runBlocking {
            db.getMangaDao().contains(mangaId)
        }
    }

    private fun getFavouriteCategories(): List<FavouriteCategorySyncDto> =
        provider.query(authorityFavourites, TABLE_FAVOURITE_CATEGORIES).map { cursor ->
            FavouriteCategorySyncDto(cursor)
        }.filterNot {
            // Pure cannot tell whether the full app still keeps novels or videos in a category deleted here.
            EditionProfile.isPure && it.deletedAt != 0L
        }

    /** Pure does not tell the server about its category deletions, so the server keeps sending those back. */
    private fun List<FavouriteCategorySyncDto>.withoutPureDeletions(): List<FavouriteCategorySyncDto> {
        if (!EditionProfile.isPure) return this
        val deleted = runBlocking { db.getFavouriteCategoriesDao().dump() }
            .mapNotNullTo(HashSet()) { it.categoryId.takeIf { _ -> it.deletedAt != 0L } }
        return filterNot { it.categoryId in deleted }
    }

    private fun getContent(authority: String, id: Long): ContentSyncDto {
        val tags = requireNotNull(
            provider.query(
                uri(authority, TABLE_MANGA_TAGS),
                arrayOf("tag_id"),
                "manga_id = ?",
                arrayOf(id.toString()),
                null,
            )?.mapToSet {
                val tagId = it.getLong(it.getColumnIndexOrThrow("tag_id"))
                getTag(authority, tagId)
            },
        )
        return requireNotNull(
            provider.query(
                uri(authority, TABLE_MANGA),
                null,
                "manga_id = ?",
                arrayOf(id.toString()),
                null,
            )?.use { cursor ->
                cursor.moveToFirst()
                ContentSyncDto(cursor, tags)
            },
        )
    }

    private fun getTag(authority: String, tagId: Long): ContentTagSyncDto = requireNotNull(
        provider.query(
            uri(authority, TABLE_TAGS),
            null,
            "tag_id = ?",
            arrayOf(tagId.toString()),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                ContentTagSyncDto(cursor)
            } else {
                null
            }
        },
    )

    private fun gcFavourites() {
        val deletedAt = System.currentTimeMillis() - defaultGcPeriod
        val selection = "deleted_at != 0 AND deleted_at < ?"
        val args = arrayOf(deletedAt.toString())
        provider.delete(uri(authorityFavourites, TABLE_FAVOURITES), selection, args)
        if (!EditionProfile.isPure) {
            // Pure's tombstones are the only record of its category deletions, see withoutPureDeletions().
            provider.delete(uri(authorityFavourites, TABLE_FAVOURITE_CATEGORIES), selection, args)
        }
    }

    private fun gcHistory() {
        val deletedAt = System.currentTimeMillis() - defaultGcPeriod
        val selection = "deleted_at != 0 AND deleted_at < ?"
        val args = arrayOf(deletedAt.toString())
        provider.delete(uri(authorityHistory, TABLE_HISTORY), selection, args)
    }

    private fun ContentProviderClient.query(authority: String, table: String): Cursor {
        val uri = uri(authority, table)
        return query(uri, null, null, null, null)
            ?: throw OperationApplicationException("Query failed: $uri")
    }

    private fun uri(authority: String, table: String) = "content://$authority/$table".toUri()

    private fun Response.parseDtoOrNull(): SyncDto? = use {
        when {
            !isSuccessful -> throw IOException(body.string())
            code == HttpURLConnection.HTTP_NO_CONTENT -> null
            else -> Json.decodeFromString<SyncDto>(body.string())
        }
    }

    @AssistedFactory
    interface Factory {

        fun create(
            account: Account,
            contentProviderClient: ContentProviderClient,
        ): SyncHelper
    }
}
