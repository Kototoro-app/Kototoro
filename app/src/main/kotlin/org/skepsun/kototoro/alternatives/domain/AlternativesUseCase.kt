package org.skepsun.kototoro.alternatives.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.util.ext.toLocale
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.core.model.getLocale
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.SearchV2Helper
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.isSameLanguage
import java.util.Locale
import javax.inject.Inject

private const val MAX_PARALLELISM = 4

class AlternativesUseCase @Inject constructor(
    private val sourcesRepository: ContentSourcesRepository,
    private val searchHelperFactory: SearchV2Helper.Factory,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val sourceScoreRanker: SourceScoreRanker,
) {

    suspend operator fun invoke(manga: Content, throughDisabledSources: Boolean, pinnedOnly: Boolean = false): Flow<Content> {
        val sources = getSources(manga.source, throughDisabledSources).let { list ->
            if (pinnedOnly) {
                val pinned = sourcesRepository.getPinnedSources()
                val pinnedNames = pinned.map { it.name }.toSet()
                list.filter { it.name in pinnedNames }
            } else list
        }
        if (sources.isEmpty()) {
            return emptyFlow()
        }
        val semaphore = Semaphore(MAX_PARALLELISM)
        return channelFlow {
            for (source in sources) {
                launch {
                    val searchHelper = searchHelperFactory.create(source)
                    val list = runCatchingCancellable {
                        semaphore.withPermit {
                            searchHelper(manga.title, SearchKind.TITLE)?.manga
                        }
                    }.getOrNull()
                    list?.forEach { m ->
                        if (m.id != manga.id) {
                            launch {
                                val details = runCatchingCancellable {
                                    mangaRepositoryFactory.create(m.source).getDetails(m).also {
                                        MigrationTargetValidation.requireSameWork(m, it, allowCanonicalId = true)
                                    }.copy(id = m.id)
                                }.getOrDefault(m)
                                send(details)
                            }
                        }
                    }
                }
            }
        }
    }

    internal suspend fun getSources(ref: ContentSource, disabled: Boolean): List<ContentSource> {
        val sources = (if (disabled) {
            sourcesRepository.getDisabledSources()
        } else {
            sourcesRepository.getEnabledSources()
        }).toList()
        // The language/content-type priority is always the primary order, warm or cold; Pure never reads scores.
        val board = if (SourceScoreFeature.isAvailable) {
            runCatchingCancellable { sourceScoreRanker.boardIfReady() }.getOrNull()
        } else {
            null
        }
        return sources.groupBy { it.priority(ref) }.entries
            .sortedByDescending { it.key }
            .flatMap { (_, group) ->
                if (board == null) group else rankGroup(group, board)
            }
    }

    private fun rankGroup(group: List<ContentSource>, board: org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard): List<ContentSource> {
        val ranks = group.associateWith { sourceScoreRanker.rankOf(it, board) }
        return if (ranks.values.none { it.samples > 0.0 }) {
            group
        } else {
            group.sortedByDescending { ranks.getValue(it).rank }
        }
    }

    private fun ContentSource.priority(ref: ContentSource): Int {
        var res = 0
        if (isSameLanguage(this.getLocale(), ref.getLocale())) {
            res += 4
        } else if (isSameLanguage(this.getLocale(), Locale.getDefault())) {
            res += 2
        }
        if (this.getContentType() == ref.getContentType()) {
            res++
        }
        return res
    }
}
