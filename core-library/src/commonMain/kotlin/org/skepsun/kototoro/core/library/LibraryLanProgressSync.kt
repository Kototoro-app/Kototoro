package org.skepsun.kototoro.core.library

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.history.domain.HistorySyncReconciler
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.AuthenticatedLanProgressChannel
import org.skepsun.kototoro.sync.lan.LanProgressBatch
import org.skepsun.kototoro.sync.lan.LanProgressCodec
import org.skepsun.kototoro.sync.lan.LanProgressEntry
import org.skepsun.kototoro.sync.lan.LanProgressExchange
import org.skepsun.kototoro.tracker.domain.remapLegacyExtensionChapterId

/** Caller owns the write transaction, shared by the LAN and Drive apply paths. */
suspend fun MangaDatabase.applySyncedHistory(localWorkId: Long, received: SyncHistory): Boolean {
    val dao = getHistoryDao()
    val current = dao.findIncludingDeleted(localWorkId)?.let(::SyncHistory)
    val next = HistorySyncReconciler.incomingMutation(localWorkId, current, received) ?: return false
    val raw = next.toEntity()
    val remapped = raw.copy(
        chapterId = remapLegacyExtensionChapterId(localWorkId, raw.chapterId),
        parentChapterId = raw.parentChapterId?.let { remapLegacyExtensionChapterId(localWorkId, it) },
        furthestChapterId = remapLegacyExtensionChapterId(localWorkId, raw.furthestChapterId),
    )
    dao.upsertSync(remapped)
    return true
}

data class LanProgressImportResult(
    val changed: Int,
    val unchanged: Int = 0,
    val unavailableSource: Int = 0,
    val missingWork: Int = 0,
    val ambiguousWork: Int = 0,
    val addedWorks: Int = 0,
) {
    val skipped: Int get() = unavailableSource + missingWork + ambiguousWork
}

/**
 * Shared database adapter. The app supplies a snapshot of configured online source IDs; a LAN
 * message can never register a source or open a work. Creation requires explicit opt-in. Only call from a trusted peer
 * session. SQLite transactions are never held during network I/O.
 */
class LibraryLanProgressSync private constructor(
    private val database: MangaDatabase,
    private val declaredHomepage: suspend (String) -> String?,
    private val includeWorks: Boolean,
) {
    constructor(
        database: MangaDatabase,
        declaredHomepage: suspend (String) -> String? = { null },
    ) : this(database, declaredHomepage, false)

    /** Scope the selection to this operation, not to the device or a persistent pairing grant. */
    fun forExchange(syncMissingWorks: Boolean) =
        LibraryLanProgressSync(database, declaredHomepage, syncMissingWorks)

    suspend fun exchange(
        channel: AuthenticatedLanProgressChannel,
        initiator: Boolean,
        export: suspend () -> List<ByteArray>,
        apply: suspend (List<ByteArray>) -> Unit,
    ) = if (includeWorks) {
        LanProgressExchange.exchangeIncludingWorks(channel, initiator, export, apply)
    } else {
        LanProgressExchange.exchange(channel, initiator, export, apply)
    }

    suspend fun exportBatches(configuredOnlineSources: Set<String>): List<ByteArray> {
        val entries = database.useReaderConnection { connection -> connection.deferredTransaction {
            val history = database.getHistoryDao().findAllEntriesIncludingDeleted()
            val works = database.getMangaDao().findEntitiesByIds(history.map { it.mangaId }).associateBy { it.id }
            history.mapNotNull { row ->
                val work = works[row.mangaId] ?: return@mapNotNull null
                val progress = SyncHistory(row)
                if (work.source !in configuredOnlineSources ||
                    !LanProgressCodec.isSupportedIdentity(work.source, work.publicUrl) ||
                    !LanProgressCodec.isSupportedProgress(progress)
                ) return@mapNotNull null
                val metadata = if (includeWorks && LanWorkImport.hasReadingPosition(progress)) LanWorkImport.metadata(work) else null
                LanProgressEntry(work.source, work.publicUrl, progress, metadata)
            }.groupBy { it.source to it.publicUrl }.values.mapNotNull { it.singleOrNull() }
        } }
        val version = if (includeWorks) 2 else LanProgressBatch.CURRENT_VERSION
        return entries.chunked(if (includeWorks) 64 else 128).map {
            LanProgressCodec.encode(LanProgressBatch(version, it), includeWorks)
        }
    }

    suspend fun importBatch(payload: ByteArray, configuredOnlineSources: Set<String>): LanProgressImportResult {
        return importBatches(listOf(payload), configuredOnlineSources)
    }

    /** Validates the complete transfer before opening its atomic local transaction. */
    suspend fun importBatches(payloads: List<ByteArray>, configuredOnlineSources: Set<String>): LanProgressImportResult {
        require(payloads.size <= LanProgressExchange.MAX_BATCHES)
        require(payloads.sumOf { it.size.toLong() } <= LanProgressExchange.MAX_TRANSFER_BYTES.toLong())
        val entries = payloads.flatMap { LanProgressCodec.decode(it, includeWorks).entries }
        if (includeWorks) require(entries.distinctBy { it.source to it.publicUrl }.size == entries.size)
        // Resolve only enabled local providers, once per source and outside the SQLite transaction.
        val homes = entries.asSequence().filter { it.work != null && it.source in configuredOnlineSources }
            .map { it.source }.distinct().toList().associateWith { source ->
                try { declaredHomepage(source) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
        val candidates = entries.mapNotNull { remote -> LanWorkImport.candidate(remote, homes[remote.source]) }
        val candidatesByKey = candidates.associateBy { it.source to it.publicUrl }
        val counts = candidates.groupingBy { it.source to it.url }.eachCount()
        return database.useWriterConnection { connection -> connection.immediateTransaction {
            var changed = 0
            var unchanged = 0
            var unavailableSource = 0
            var missingWork = 0
            var ambiguousWork = 0
            val dao = database.getMangaDao()
            var addedWorks = 0
            var nextId = if (candidates.isEmpty()) 0L else minOf(dao.findMinId() ?: 0L, 0L)
            val occupied = dao.findLanInternalUrls(candidates.map { it.url }.distinct())
                .mapTo(hashSetOf()) { it.source to it.url }
            val matches = entries.asSequence()
                .filter { it.source in configuredOnlineSources }
                .map { it.publicUrl }
                .distinct()
                .chunked(500)
                .toList()
                .flatMap { dao.findLanIdentities(it) }
                .groupBy({ it.source to it.publicUrl }, { it.id })
            for (remote in entries) {
                val ids = matches[remote.source to remote.publicUrl]
                when {
                    remote.source !in configuredOnlineSources -> unavailableSource++
                    ids == null -> {
                        val candidate = candidatesByKey[remote.source to remote.publicUrl]
                        if (candidate == null || nextId == Long.MIN_VALUE) {
                            missingWork++
                        } else if ((candidate.source to candidate.url) in occupied ||
                            counts[candidate.source to candidate.url] != 1
                        ) {
                            ambiguousWork++
                        } else {
                            // Like Drive collision remapping, use the next free negative ID. A peer's
                            // numeric primary key is not an authority over the local library.
                            val localId = --nextId
                            dao.upsert(candidate.copy(id = localId))
                            check(database.applySyncedHistory(localId, remote.progress))
                            addedWorks++
                            changed++
                        }
                    }
                    ids.size != 1 -> ambiguousWork++
                    database.applySyncedHistory(ids.single(), remote.progress) -> changed++
                    else -> unchanged++
                }
            }
            LanProgressImportResult(changed, unchanged, unavailableSource, missingWork, ambiguousWork, addedWorks)
        } }
    }
}
