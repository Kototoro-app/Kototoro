package org.skepsun.kototoro.local.data.index

import android.content.Context
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.LocalStorageManager
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.local.novel.LocalNovelRepository
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class LocalContentIndex @Inject constructor(
    private val mangaDataRepository: ContentDataRepository,
    private val db: MangaDatabase,
    @ApplicationContext context: Context,
    private val localContentRepositoryProvider: Provider<LocalMangaRepository>,
    private val localNovelRepositoryProvider: Provider<LocalNovelRepository>,
    private val storageManager: LocalStorageManager,
) : FlowCollector<LocalContent?> {

private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
private val mutex = Mutex()

private val currentVersion: Int
    get() = prefs.getInt(KEY_VERSION, 0)

override suspend fun emit(value: LocalContent?) {
    if (value != null) {
        put(value)
    }
}

suspend fun update() = mutex.withLock {
    updateIndex(readableRootKeys())
}

private suspend fun updateIndex(rootKeys: Set<String>) {
    val dao = db.getLocalContentIndexDao()
    val indexed = HashSet<Long>()
    val repairDownloadOwners = currentVersion < 8
    // One transaction per entry: a failed write inside a nested transaction marks the outer one for
    // rollback even when caught, so a single bad entry (e.g. a foreign key violation) used to fail the
    // whole rebuild on every list load. Stale rows are removed afterwards instead of clearing up front.
    val index = suspend { content: LocalContent ->
        runCatchingCancellable {
            db.withTransaction {
                val id = upsert(content)
                if (repairDownloadOwners && !content.manga.isLocal) repairDownloadOwner(content, id)
                id
            }
        }.onSuccess {
            indexed.add(it)
        }.onFailure {
            android.util.Log.w(
                TAG,
                "Skipped local entry id=${content.manga.id} source=${content.manga.source.name} " +
                    "uri=${content.toUri()}: ${it.javaClass.simpleName}: ${it.message}",
            )
        }
    }
    localContentRepositoryProvider.get()
        .getRawListAsFlow()
        .collect { index(it) }
    // novels
    localNovelRepositoryProvider.get()
        .getAllLocalNovels()
        .forEach { index(it) }
    db.withTransaction {
        for (row in dao.findAllPaths()) {
            if (row.mangaId !in indexed) {
                dao.delete(row.mangaId)
            }
        }
    }
    // Capture roots before scanning so a concurrent directory change remains pending.
    prefs.edit {
        putInt(KEY_VERSION, VERSION)
        putStringSet(KEY_ROOTS, rootKeys)
    }
}

    suspend fun updateIfRequired() = mutex.withLock {
        val roots = readableRootKeys()
        if (currentVersion < VERSION || prefs.getStringSet(KEY_ROOTS, null) != roots) {
            updateIndex(roots)
        }
    }

    // Import notifications also drive this index's writer. List consumers must wait for the
    // committed index change rather than racing the writer on the same notification.
    fun observeChanges(): Flow<Unit> = db.invalidationTracker
        .createFlow("local_index", emitInitialState = false)
        .map { Unit }

    suspend fun get(mangaId: Long, withDetails: Boolean): LocalContent? {
        updateIfRequired()
        return getIndexed(mangaId, withDetails, waitForPendingUpdate = true)
    }

    /** Resolve an indexed root without starting a library scan or rewriting the index. */
    internal suspend fun getIndexed(
        mangaId: Long,
        withDetails: Boolean,
        waitForPendingUpdate: Boolean = false,
    ): LocalContent? {
        val dao = db.getLocalContentIndexDao()
        val path = dao.findPath(mangaId)
            ?: (if (waitForPendingUpdate && mutex.isLocked) mutex.withLock { dao.findPath(mangaId) } else null)
            ?: return null
        return runCatchingCancellable {
            val uri = path.toUri()
            if (uri.scheme == null) {
                val dir = File(path)
                val novel = localNovelRepositoryProvider.get().getLocalNovel(dir, withDetails)
                if (novel != null) return@runCatchingCancellable novel
                LocalContentParser(dir).getContent(withDetails)
            } else {
                // A downloaded folder keeps the remote url in its manga, so the indexed path is the location.
                (localContentRepositoryProvider.get().getLinkedVideoDirectoryContent(uri, withDetails)
                    ?: LocalContentParser(uri).getContent(withDetails)).copy(storageUri = uri)
            }
        }.onFailure {
            it.printStackTraceDebug()
        }.getOrNull()?.let { content ->
            if (content.manga.id == mangaId) content else content.copy(manga = content.manga.copy(id = mangaId))
        }
    }

    suspend operator fun contains(mangaId: Long): Boolean {
        return db.getLocalContentIndexDao().findPath(mangaId) != null
    }

    suspend fun put(manga: LocalContent) = mutex.withLock {
        db.withTransaction {
            upsert(manga)
        }
    }

    suspend fun delete(mangaId: Long) = mutex.withLock {
        db.getLocalContentIndexDao().delete(mangaId)
    }

    suspend fun getAvailableTags(skipNsfw: Boolean): List<String> {
        val dao = db.getLocalContentIndexDao()
        return if (skipNsfw) {
            dao.findTags(isNsfw = false)
        } else {
            dao.findTags()
        }
    }

    private suspend fun upsert(manga: LocalContent): Long {
        // Local chapter URLs describe payloads on disk. Keep them out of the remote catalog.
        val stored = mangaDataRepository.storeContentAndReturn(
            manga.manga.copy(chapters = null),
            replaceExisting = true,
        )
        db.getLocalContentIndexDao().upsert(
            LocalContentIndexEntity(
                mangaId = stored.id,
                path = manga.toUri().toString(),
            ),
        )
        return stored.id
    }

    /** Old SAF scans stored the document URI in both remote URL fields. */
    private suspend fun repairDownloadOwner(content: LocalContent, ownerId: Long) {
        val path = content.toUri().toString()
        val old = db.getMangaDao().findBySourceAndUrl(content.manga.source.name, path)?.manga ?: return
        if (old.id == ownerId || old.publicUrl != path || old.title != content.manga.title ||
            db.getLocalContentIndexDao().findPath(old.id) != path
        ) return

        val history = db.getHistoryDao()
        history.find(old.id)?.let { previous ->
            val current = history.findIncludingDeleted(ownerId)
            if (current == null || previous.updatedAt > current.updatedAt) {
                history.upsertSync(previous.copy(mangaId = ownerId))
            }
            history.delete(old.id)
        }
        db.getScrobblingDao().moveDownloadBindings(old.id, ownerId)
        db.getTrackingSiteDao().moveDownloadLinks(old.id, ownerId)
    }

    private fun LocalContent.toEntity() = LocalContentIndexEntity(
        mangaId = manga.id,
        path = toUri().toString(),
    )

    private suspend fun readableRootKeys(): Set<String> {
        val linkedVideoDirs = storageManager.linkedVideoDirectoryUris
        return buildSet {
            for (root in storageManager.getAllReadableRoots()) {
                add(root.key)
                if (root.uri in linkedVideoDirs) add("linked-video:${root.key}")
            }
        }
    }

    companion object {

        private const val TAG = "LocalContentIndex"
        private const val PREF_NAME = "_local_index"
        private const val KEY_VERSION = "ver"
        private const val KEY_ROOTS = "readable_roots"
        private const val VERSION = 8
    }
}
