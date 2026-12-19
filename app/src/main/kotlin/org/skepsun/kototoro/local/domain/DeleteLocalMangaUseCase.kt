package org.skepsun.kototoro.local.domain

import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.IOException
import javax.inject.Inject

class DeleteLocalContentUseCase @Inject constructor(
    private val localContentRepository: LocalMangaRepository,
    private val historyRepository: HistoryRepository,
) {

    suspend operator fun invoke(manga: Content) {
        val victim = if (manga.isLocal) manga else localContentRepository.findSavedContent(manga)?.manga
        checkNotNull(victim) { "Cannot find saved manga for ${manga.title}" }
        val original = if (manga.isLocal) localContentRepository.getRemoteContent(manga) else manga
        localContentRepository.delete(victim) || throw IOException("Unable to delete file")
        runCatchingCancellable {
            historyRepository.deleteOrSwap(victim, original)
        }.onFailure {
            it.printStackTraceDebug()
        }
    }

    suspend operator fun invoke(ids: Set<Long>, onRemoved: (Int) -> Unit = {}) {
        val list = localContentRepository.getAll()
        val targets = list.asSequence().filter { it.id in ids }.associateBy { it.id }
        deleteSelectedFiles(ids, targets, onRemoved) { invoke(it) }
    }
}

// File deletes cannot be rolled back. Refresh and report the completed part even if a
// later delete fails, while letting the existing error handler surface that failure.
internal suspend fun <T : Any> deleteSelectedFiles(
    ids: Set<Long>,
    files: Map<Long, T>,
    onRemoved: (Int) -> Unit,
    delete: suspend (T) -> Unit,
) {
    var removed = 0
    try {
        for ((id, file) in files) {
            if (id !in ids) continue
            delete(file)
            removed++
        }
        check(removed == ids.size) { "Removed $removed files but ${ids.size} requested" }
    } finally {
        if (removed > 0) onRemoved(removed)
    }
}
