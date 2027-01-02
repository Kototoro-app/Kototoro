package org.skepsun.kototoro.reader.domain.prepared

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * File/SAF bridge for explicitly retained chapters. The renderer supplied by the preparation
 * worker must write one complete, verified encoded image directly into its bounded transaction.
 * Reads only validate archive metadata and stored image bytes; they cannot start an SR engine.
 */
internal class PreparedSrArchiveCoordinator(
    private val resolver: ContentResolver,
    private val store: PreparedSrStore,
) {
    suspend fun prepare(
        owner: String,
        recipe: String,
        originalPages: List<Uri>,
        reservationBytes: Long,
        renderPage: suspend (Uri, String, PreparedSrStore.Transaction) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val chapter = PreparedSrArchiveSource.chapter(originalPages)
            ?: throw IOException("Chapter preparation requires pages in one seekable ZIP archive")
        val snapshot = chapter.archive.read(resolver, chapter.names)
        val key = PreparedSrStore.ChapterKey(owner, snapshot.fingerprint, recipe)
        val locator = PreparedSrStore.ArchiveLocator(
            PreparedSrIdentity.descriptorHash(chapter.archive.descriptor), chapter.names,
        )
        store.begin(key, snapshot.orderedPageIds, reservationBytes, locator).use { transaction ->
            for ((index, uri) in originalPages.withIndex()) {
                currentCoroutineContext().ensureActive()
                renderPage(uri, snapshot.orderedPageIds[index], transaction)
            }
            // A concurrent download/replacement must not publish a stale result.
            currentCoroutineContext().ensureActive()
            check(chapter.archive.read(resolver, chapter.names) == snapshot) { "Original chapter changed during preparation" }
            transaction.commit()
        }
    }

    fun openReadSession(): ReadSession = ReadSession()

    inner class ReadSession : Closeable {
        private val lock = Any()
        private var closed = false
        private val leases = mutableMapOf<PreparedSrStore.ChapterKey, PreparedSrStore.Lease>()

        internal fun hasCandidate(original: Uri): Boolean {
            return try {
                val (archive, name) = PreparedSrArchiveSource.page(original) ?: return false
                store.hasArchiveCandidate(PreparedSrIdentity.descriptorHash(archive.descriptor), name)
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Return only a committed, current recipe match. Keep this session alive as long as
         * consumers may use its returned file paths, even after their page-load tasks complete.
         */
        suspend fun page(original: Uri, recipe: String): File? = withContext(Dispatchers.IO) {
            try {
                val (archive, name) = PreparedSrArchiveSource.page(original) ?: return@withContext null
                val descriptor = PreparedSrIdentity.descriptorHash(archive.descriptor)
                for (candidate in store.candidates(descriptor, name, recipe)) {
                    currentCoroutineContext().ensureActive()
                    val names = candidate.locator.orderedEntryNames
                    val snapshot = archive.read(resolver, names)
                    if (snapshot.fingerprint != candidate.key.archiveFingerprint) continue
                    val index = names.indexOf(name)
                    if (index < 0) continue
                    val result = synchronized(lock) {
                        if (closed) return@synchronized null
                        val lease = leases[candidate.key] ?: store.open(candidate.key)?.also {
                            leases[candidate.key] = it
                        } ?: return@synchronized null
                        lease.page(snapshot.orderedPageIds[index])
                    }
                    if (result != null) return@withContext result
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Missing/revoked archive permission, corrupt ZIP or invalidated generation:
                // an unreachable original is not persistent-ready. Do not delete its preparation.
                null
            }
        }

        override fun close() {
            val retained = synchronized(lock) {
                if (closed) return
                closed = true
                leases.values.toList().also { leases.clear() }
            }
            retained.forEach { it.close() }
        }
    }
}
