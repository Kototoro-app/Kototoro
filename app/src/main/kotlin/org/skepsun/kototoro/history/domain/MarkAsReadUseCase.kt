package org.skepsun.kototoro.history.domain

import dagger.Reusable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.parsers.model.Content
import javax.inject.Inject

@Reusable
class MarkAsReadUseCase @Inject constructor(
    private val historyRepository: HistoryRepository,
    private val mangaRepositoryFactory: ContentRepository.Factory,
) {

    suspend fun markSelection(items: Collection<Content>, onChanged: (Int) -> Unit) = supervisorScope {
        val results = items.distinctBy { it.id }.map { item ->
            async { runCatchingCancellable { mark(item, countChanges = true) } }
        }.awaitAll()
        onChanged(results.count { it.getOrNull() == true })
        results.firstOrNull { it.isFailure }?.getOrThrow()
        Unit
    }

    suspend operator fun invoke(manga: Content) {
        mark(manga, countChanges = false)
    }

    private suspend fun mark(manga: Content, countChanges: Boolean): Boolean {
        val repo = mangaRepositoryFactory.create(manga.source)
        val details = if (manga.chapters.isNullOrEmpty()) {
            repo.getDetails(manga)
        } else {
            manga
        }
        val lastChapter = checkNotNull(details.chapters).last()
        val pages = repo.getPages(lastChapter)
        val prior = if (countChanges) historyRepository.getOne(details) else null
        historyRepository.addOrUpdate(
            manga = details,
            chapterId = lastChapter.id,
            page = pages.lastIndex,
            scroll = 0,
            percent = 1f,
            force = true,
        )
        return prior == null || prior.chapterId != lastChapter.id || prior.page != pages.lastIndex || prior.percent != 1f
    }

    suspend operator fun invoke(manga: Collection<Content>) {
        when (manga.size) {
            0 -> Unit
            1 -> invoke(manga.first())
            else -> supervisorScope {
                manga.map {
                    launch {
                        invoke(it)
                    }
                }.joinAll()
            }
        }
    }
}
