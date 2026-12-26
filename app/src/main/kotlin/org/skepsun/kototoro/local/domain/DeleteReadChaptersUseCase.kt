package org.skepsun.kototoro.local.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.fold
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.model.ids
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.domain.model.LocalContent
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.util.findById
import org.skepsun.kototoro.parsers.util.recoverCatchingCancellable
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import javax.inject.Inject
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.toContentChapters
import org.skepsun.kototoro.core.source.MihonModelRules

class DeleteReadChaptersUseCase @Inject constructor(
    private val localContentRepository: LocalMangaRepository,
    private val historyRepository: HistoryRepository,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val db: MangaDatabase,
) {

    suspend operator fun invoke(manga: Content): Int {
        val localContent = if (manga.isLocal) {
            LocalContent(manga)
        } else {
            checkNotNull(localContentRepository.findSavedContent(manga)) { "Cannot find local manga" }
        }
        val task = getDeletionTask(localContent) ?: return 0
        localContentRepository.deleteChapters(task.manga.manga, task.chaptersIds)
        return task.chaptersIds.size
    }

    suspend operator fun invoke(): Int {
        val list = localContentRepository.getAll()
        if (list.isEmpty()) {
            return 0
        }
        return channelFlow {
            for (manga in list) {
                launch(Dispatchers.Default) {
                    val task = runCatchingCancellable {
                        val localContent = if (manga.isLocal) {
                            LocalContent(manga)
                        } else {
                            localContentRepository.findSavedContent(manga)
                        }
                        localContent?.let { getDeletionTask(it) }
                    }.onFailure {
                        it.printStackTraceDebug()
                    }.getOrNull()
                    if (task != null) {
                        send(task)
                    }
                }
            }
        }.buffer().map {
            runCatchingCancellable {
                localContentRepository.deleteChapters(it.manga.manga, it.chaptersIds)
                it.chaptersIds.size
            }.onFailure {
                it.printStackTraceDebug()
            }.getOrDefault(0)
        }.fold(0) { acc, x -> acc + x }
    }

    private suspend fun getDeletionTask(manga: LocalContent): DeletionTask? {
        val history = historyRepository.getOne(manga.manga) ?: return null
        val localChapters = getLocalChapters(manga)
        val remoteContent = runCatchingCancellable {
            localContentRepository.getRemoteContent(manga.manga)
        }.getOrNull()
        val remoteMangaId = remoteContent?.id ?: manga.manga.id
        val parentUrl = remoteContent?.url ?: manga.manga.url
        val dbChapters = runCatchingCancellable {
            db.getChaptersDao().findAll(remoteMangaId).toContentChapters()
        }.getOrDefault(emptyList())
        val (combined, localIdByCanonicalId) = mergeChaptersDeduped(localChapters, dbChapters, parentUrl)

        val (chapters, finalLocalIdByCanonicalId) = if (combined.any { it.id == history.chapterId }) {
            combined to localIdByCanonicalId
        } else {
            mergeChaptersDeduped(localChapters, getAllChaptersRemote(manga, combined), parentUrl)
        }
        if (chapters.isEmpty()) {
            return null
        }
        val sortedChapters = chapters.sortedBy { it.number }
        val historyChapter = sortedChapters.findById(history.chapterId) ?: return null
        val branch = historyChapter.branch
        val protectedIds = buildSet {
            add(historyChapter.id)
            addAll(MihonModelRules.legacyChapterIds(historyChapter.url, historyChapter.source.name, parentUrl))
        }
        val filteredChapters = sortedChapters
            .filter { x -> x.branch == branch }
            .takeWhile { it.id !in protectedIds }

        val toDeleteIds = filteredChapters.mapNotNullTo(HashSet()) { chapter ->
            finalLocalIdByCanonicalId[chapter.id]
        } - protectedIds
        return if (toDeleteIds.isEmpty()) {
            null
        } else {
            DeletionTask(
                manga = manga,
                chaptersIds = toDeleteIds,
            )
        }
    }

    /**
     * Deduplicates [localChapters] against [remoteChapters], treating a legacy 32-bit local chapter ID that
     * maps onto a migrated 63-bit remote chapter as the same chapter so stable sorting never places the current
     * chapter's local copy before its remote copy and deletes the chapter being read.
     */
    private fun mergeChaptersDeduped(
        localChapters: List<ContentChapter>,
        remoteChapters: List<ContentChapter>,
        parentUrl: String,
    ): Pair<List<ContentChapter>, Map<Long, Long>> {
        if (localChapters.isEmpty()) return remoteChapters.distinctBy { it.id } to emptyMap()
        if (remoteChapters.isEmpty()) {
            return localChapters.distinctBy { it.id } to localChapters.associate { it.id to it.id }
        }
        val legacyToRemote = HashMap<Long, ContentChapter>()
        for (remote in remoteChapters) {
            for (legacyId in MihonModelRules.legacyChapterIds(remote.url, remote.source.name, parentUrl)) {
                legacyToRemote[legacyId] = remote
            }
        }
        val localIdByCanonicalId = HashMap<Long, Long>(localChapters.size)
        val seenIds = HashSet<Long>(localChapters.size + remoteChapters.size)
        val result = ArrayList<ContentChapter>(localChapters.size + remoteChapters.size)
        for (local in localChapters) {
            val matchedRemote = legacyToRemote[local.id]
            val canonicalId = matchedRemote?.id ?: local.id
            localIdByCanonicalId.putIfAbsent(canonicalId, local.id)
            if (seenIds.add(canonicalId)) {
                result += if (matchedRemote != null) {
                    local.copy(id = matchedRemote.id, branch = matchedRemote.branch)
                } else {
                    local
                }
            }
        }
        for (remote in remoteChapters) {
            if (seenIds.add(remote.id)) {
                result += remote
            }
        }
        return result to localIdByCanonicalId
    }

    private suspend fun getLocalChapters(manga: LocalContent): List<ContentChapter> {
        return manga.manga.chapters.let {
            if (it.isNullOrEmpty()) {
                runCatchingCancellable {
                    localContentRepository.getDetails(manga.manga).chapters
                }.getOrNull()
            } else {
                it
            }
        }.orEmpty()
    }

    private suspend fun getAllChaptersRemote(manga: LocalContent, fallback: List<ContentChapter>): List<ContentChapter> = runCatchingCancellable {
        val remoteContent = checkNotNull(localContentRepository.getRemoteContent(manga.manga))
        checkNotNull(mangaRepositoryFactory.create(remoteContent.source).getDetails(remoteContent).chapters)
    }.getOrDefault(fallback)

    private class DeletionTask(
        val manga: LocalContent,
        val chaptersIds: Set<Long>,
    )
}
