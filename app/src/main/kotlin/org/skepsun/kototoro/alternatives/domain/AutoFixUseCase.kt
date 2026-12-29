package org.skepsun.kototoro.alternatives.domain

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.model.chaptersCount
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.util.ext.concat
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.SourceScoreFeature
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

class AutoFixUseCase @Inject constructor(
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val alternativesUseCase: AlternativesUseCase,
    private val migrateUseCase: MigrateUseCase,
    private val mangaDataRepository: ContentDataRepository,
    private val sourceScoreRanker: SourceScoreRanker,
) {

    /** Selection stops after four candidates or this deadline; the release value is 40 seconds. */
    internal var candidateTimeoutMillis: Long = 40_000L

    suspend operator fun invoke(mangaId: Long): Outcome {
        val seed = checkNotNull(
            mangaDataRepository.findPreferredLocalContentById(mangaId, withChapters = true)
                ?: mangaDataRepository.findContentById(mangaId, withChapters = true),
        ) { "Content $mangaId not found" }.getDetailsSafe()
        if (seed.isHealthy()) {
            return Outcome(seed, null, followUpFailed = false) // no fix required
        }
        val board = if (SourceScoreFeature.isAvailable) {
            runCatchingCancellable { sourceScoreRanker.boardIfReady() }.getOrNull()
        } else {
            null
        }
        val replacement = alternativesUseCase(seed, throughDisabledSources = false)
            .concat(alternativesUseCase(seed, throughDisabledSources = true))
            .filter { it.isHealthy() }
            .runningFold<Content, Content?>(null) { best, candidate ->
                if (best == null || isBetter(candidate, best, board)) {
                    candidate
                } else {
                    best
                }
            }.selectLastWithTimeout(4, candidateTimeoutMillis, TimeUnit.MILLISECONDS)
        var followUpFailed = false
        val stored = migrateUseCase(
            seed,
            replacement ?: throw NoAlternativesException(ParcelableContent(seed)),
            onPostCommitError = { followUpFailed = true },
        )
        return Outcome(seed, stored, followUpFailed)
    }

    /** [followUpFailed] means the local migration committed but its tracking or update refresh failed. */
    data class Outcome(val seed: Content, val replacement: Content?, val followUpFailed: Boolean)

    private suspend fun Content.isHealthy(): Boolean = runCatchingCancellable {
        val repo = mangaRepositoryFactory.create(source)
        val details = if (this.chapters != null) this else repo.getDetails(this)
        val firstChapter = details.chapters?.firstOrNull() ?: return@runCatchingCancellable false
        val pageUrl = repo.getPageUrl(repo.getPages(firstChapter).first())
        pageUrl.toHttpUrlOrNull() != null
    }.getOrDefault(false)

    private suspend fun Content.getDetailsSafe() = runCatchingCancellable {
        mangaRepositoryFactory.create(source).getDetails(this)
    }.getOrNull()?.takeIf {
        MigrationTargetValidation.isSameWork(this, it, allowCanonicalId = true)
    }?.copy(id = id) ?: this

    /** More chapters first; equal chapter counts use the non-exploratory rank only when a real sample exists. */
    private fun isBetter(candidate: Content, best: Content, board: SourceScoreBoard?): Boolean {
        val chapters = candidate.chaptersCount().compareTo(best.chaptersCount())
        if (chapters != 0) return chapters > 0
        if (board == null || !SourceScoreFeature.isAvailable) return false
        val candidateRank = sourceScoreRanker.rankOf(candidate.source, board)
        val bestRank = sourceScoreRanker.rankOf(best.source, board)
        if (candidateRank.samples <= 0.0 && bestRank.samples <= 0.0) return false
        return candidateRank.rank > bestRank.rank
    }

    @Suppress("UNCHECKED_CAST", "OPT_IN_USAGE")
    private suspend fun <T> Flow<T>.selectLastWithTimeout(
        minCount: Int,
        timeout: Long,
        timeUnit: TimeUnit
    ): T? = channelFlow<T?> {
        var lastValue: T? = null
        launch {
            delay(timeUnit.toMillis(timeout))
            close(InternalTimeoutException(lastValue))
        }
        withIndex().transformWhile { (index, value) ->
            lastValue = value
            emit(value)
            index < minCount && !isClosedForSend
        }.collect {
            send(it)
        }
    }.catch { e ->
        if (e is InternalTimeoutException) {
            emit(e.value as T?)
        } else {
            throw e
        }
    }.lastOrNull()

    class NoAlternativesException(val seed: ParcelableContent) : NoSuchElementException()

    private class InternalTimeoutException(val value: Any?) : CancellationException()
}
