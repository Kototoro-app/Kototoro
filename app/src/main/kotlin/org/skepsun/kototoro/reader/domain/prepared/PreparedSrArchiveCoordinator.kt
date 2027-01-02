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
    private val trustedLocalAuthority: String? = null,
    private val onArchiveValidation: (PreparedSrStore.ChapterKey) -> Unit = {},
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

    private data class VerifiedChapter(val fingerprint: String, val pageIds: Map<String, String>)

    inner class ReadSession : Closeable {
        private val lock = Any()
        private var closed = false
        private var activeReads = 0
        private val leases = mutableMapOf<String, PreparedSrStore.Lease>()
        private val chapters = PreparedSrChapterMemo<
            PreparedSrStore.ChapterKey, VerifiedChapter, PreparedSrArchiveSource.ArchiveRevision,
        >(capacity = 4)

        internal fun hasCandidate(original: Uri): Boolean {
            return try {
                if (synchronized(lock) { closed }) return false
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
            synchronized(lock) {
                if (closed) return@withContext null
                activeReads++
            }
            try {
                val (archive, name) = PreparedSrArchiveSource.page(original) ?: return@withContext null
                val descriptor = PreparedSrIdentity.descriptorHash(archive.descriptor)
                for (candidate in store.candidates(descriptor, name, recipe)) {
                    currentCoroutineContext().ensureActive()
                    val revision = archive.revision(resolver, trustedLocalAuthority)
                    val chapter = chapters.verified(candidate.key, revision) {
                        onArchiveValidation(candidate.key)
                        val names = candidate.locator.orderedEntryNames
                        val snapshot = archive.read(resolver, names)
                        if (revision != null && archive.revision(resolver, trustedLocalAuthority) != revision) {
                            throw IOException("Archive changed during fingerprint validation")
                        }
                        currentCoroutineContext().ensureActive()
                        VerifiedChapter(snapshot.fingerprint, names.zip(snapshot.orderedPageIds).toMap())
                    }
                    if (chapter.fingerprint != candidate.key.archiveFingerprint) continue
                    val pageId = chapter.pageIds[name] ?: continue
                    val lease = leaseFor(candidate.key) ?: continue
                    // Hash/verify in the store's per-lease lock, never in the session lock.
                    val result = lease.page(pageId)
                    currentCoroutineContext().ensureActive()
                    if (result != null &&
                        (revision == null || archive.revision(resolver, trustedLocalAuthority) == revision) &&
                        store.currentGeneration(candidate.key) == lease.generation &&
                        synchronized(lock) { !closed }
                    ) return@withContext result
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Missing/revoked archive permission, corrupt ZIP or invalidated generation:
                // an unreachable original is not persistent-ready. Do not delete its preparation.
                null
            } finally {
                val released = synchronized(lock) {
                    activeReads--
                    drainLocked()
                }
                released.forEach { it.close() }
            }
        }

        private fun leaseFor(key: PreparedSrStore.ChapterKey): PreparedSrStore.Lease? {
            val generation = store.currentGeneration(key) ?: return null
            synchronized(lock) {
                if (closed) return null
                leases[generation]?.let { return it }
            }
            // Open verifies manifest/page availability, which may touch many files. Do not perform
            // it under the shared reader lock. A racing open has its redundant lease released.
            val opened = store.open(key) ?: return null
            val retained = synchronized(lock) {
                if (closed) null else leases.getOrPut(opened.generation) { opened }
            }
            if (retained !== opened) opened.close()
            return retained
        }

        private fun drainLocked(): List<PreparedSrStore.Lease> =
            if (closed && activeReads == 0) leases.values.toList().also { leases.clear() } else emptyList()

        override fun close() {
            val retained = synchronized(lock) {
                if (closed) return
                closed = true
                drainLocked()
            }
            retained.forEach { it.close() }
        }
    }
}
