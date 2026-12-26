package org.skepsun.kototoro.core.edition

import androidx.room.withTransaction
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.extensions.GlobalExtensionManager
import org.skepsun.kototoro.parsers.model.ContentType
import javax.inject.Inject

/** [PureContentPolicy] with what this device knows about parser sources. */
class PureWorkClassifier(
    private val recordedTypes: Map<String, String?> = emptyMap(),
    private val installedType: (String) -> ContentType? = ::installedParserType,
) {

    fun isSupported(source: String, contentType: String? = null): Boolean = PureContentPolicy.isSupported(
        source = source,
        contentType = contentType,
        installedType = installedType(source),
        recordedType = recordedTypes[source],
    )
}

private fun installedParserType(source: String): ContentType? =
    (GlobalExtensionManager.findKotatsuParserSourceByName(source)
        ?: GlobalExtensionManager.findContentSourceByName(source))?.contentType

/** Keeps novels, videos and works of ecosystems Pure cannot run out of Pure's database. Only call it in Pure. */
class PureLibraryGuard @Inject constructor(
    private val database: MangaDatabase,
) {

    suspend fun classifier(): PureWorkClassifier =
        PureWorkClassifier(database.getSourceOriginsDao().findAll().associate { it.sourceKey to it.contentType })

    /**
     * Drops works Pure cannot open that an older build restored, with their favourites, history, bookmarks,
     * statistics and tracks (foreign keys cascade), so lists, counters and background checks agree.
     *
     * The rows are removed for real rather than marked as deleted: a `deleted_at` tombstone would travel through
     * Google Drive, the sync server or a backup and remove the same works from the full app, while a missing row
     * means nothing to them. Running it again is a no-op.
     *
     * @return number of removed works
     */
    suspend fun purgeUnsupportedWorks(classifier: PureWorkClassifier? = null): Int {
        val dao = database.getMangaDao()
        val known = classifier ?: classifier()
        val unsupported = dao.findSourceContentTypes().filterNot { known.isSupported(it.source, it.contentType) }
        if (unsupported.isEmpty()) return 0
        return database.withTransaction {
            // A running restore switches the constraints off and purges on its own once they are back.
            if (!areForeignKeysEnabled()) return@withTransaction 0
            unsupported.sumOf { dao.purgeWorks(it.source, it.contentType) }
        }
    }

    private fun areForeignKeysEnabled(): Boolean =
        database.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { it.moveToFirst() && it.getInt(0) == 1 }
}
