package org.skepsun.kototoro.core.library

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.history.domain.HistorySyncReconciler
import org.skepsun.kototoro.sync.google.data.model.SyncHistory
import org.skepsun.kototoro.sync.lan.LanProgressBatch
import org.skepsun.kototoro.sync.lan.LanProgressCodec
import org.skepsun.kototoro.sync.lan.LanProgressEntry
import org.skepsun.kototoro.sync.lan.LanProgressExchange

/** Caller owns the write transaction, shared by the LAN and Drive apply paths. */
suspend fun MangaDatabase.applySyncedHistory(localWorkId: Long, received: SyncHistory): Boolean {
    val dao = getHistoryDao()
    val current = dao.findIncludingDeleted(localWorkId)?.let(::SyncHistory)
    val next = HistorySyncReconciler.incomingMutation(localWorkId, current, received) ?: return false
    dao.upsertSync(next.toEntity())
    return true
}

data class LanProgressImportResult(val changed: Int, val skipped: Int)

/**
 * Shared database adapter. The app supplies a snapshot of configured online source IDs; a LAN
 * message can neither register a source nor create/open a work. Only call from a trusted peer
 * session. SQLite transactions are never held during network I/O.
 */
class LibraryLanProgressSync(private val database: MangaDatabase) {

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
                LanProgressEntry(work.source, work.publicUrl, progress)
            }.groupBy { it.source to it.publicUrl }.values.mapNotNull { it.singleOrNull() }
        } }
        // Maximum legal identity/record lengths fit 128 rows below the wire byte ceiling.
        return entries.chunked(128).map { LanProgressCodec.encode(LanProgressBatch(LanProgressBatch.CURRENT_VERSION, it)) }
    }

    suspend fun importBatch(payload: ByteArray, configuredOnlineSources: Set<String>): LanProgressImportResult {
        return importBatches(listOf(payload), configuredOnlineSources)
    }

    /** Validates the complete transfer before opening its atomic local transaction. */
    suspend fun importBatches(payloads: List<ByteArray>, configuredOnlineSources: Set<String>): LanProgressImportResult {
        require(payloads.size <= LanProgressExchange.MAX_BATCHES)
        require(payloads.sumOf { it.size.toLong() } <= LanProgressExchange.MAX_TRANSFER_BYTES.toLong())
        val batches = payloads.map(LanProgressCodec::decode)
        return database.useWriterConnection { connection -> connection.immediateTransaction {
            var changed = 0
            var skipped = 0
            for (remote in batches.asSequence().flatMap { it.entries.asSequence() }) {
                val workId = if (remote.source in configuredOnlineSources) {
                    database.getMangaDao().findIdsByExactSourceAndPublicUrl(remote.source, remote.publicUrl).singleOrNull()
                } else null
                if (workId == null) {
                    skipped++
                } else if (database.applySyncedHistory(workId, remote.progress)) {
                    changed++
                }
            }
            LanProgressImportResult(changed, skipped)
        } }
    }
}
