package org.skepsun.kototoro.migration.domain

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.isBroken
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isUnresolved
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.migration.data.LibraryRow
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import org.skepsun.kototoro.sourcescore.scoreIdentity
import javax.inject.Inject

/** Where the public scores for the hints come from; one evaluation takes one [snapshot]. */
fun interface SourceHealthCommunity {
    suspend fun snapshot(): CommunitySourceScores?
}

class SourceScoreHealthCommunity @Inject constructor(
    private val service: SourceScoreService,
) : SourceHealthCommunity {
    override suspend fun snapshot(): CommunitySourceScores? = service.community()
}

class SourceHealthUseCase @Inject constructor(
    private val database: MangaDatabase,
    private val sourcesRepository: ContentSourcesRepository,
    private val community: SourceHealthCommunity,
) {

    constructor(database: MangaDatabase, sourcesRepository: ContentSourcesRepository) :
        this(database, sourcesRepository, SourceHealthCommunity { null })

    /** Health of every non-local source that has favourites; attention-needing first, then by count. */
    suspend operator fun invoke(now: Long = System.currentTimeMillis()): List<SourceHealth> {
        val rows = database.getMigrationDao().findLibraryRows()
        val disabled = sourcesRepository.getDisabledSources().mapTo(HashSet()) { it.name }
        val hints = CommunityHints(now)
        return rows.groupBy { it.source }
            .mapNotNull { (name, group) -> evaluate(name, group, disabled, hints, now) }
            .sortedWith(
                compareBy<SourceHealth> { it.status.sectionRank }
                    .thenByDescending { it.favouriteCount },
            )
    }

    /** Verdict for a single source, used by the details screen. */
    suspend fun forSource(sourceName: String, now: Long = System.currentTimeMillis()): SourceHealthStatus {
        val rows = database.getMigrationDao().findLibraryRows().filter { it.source == sourceName }
        val disabled = sourcesRepository.getDisabledSources().mapTo(HashSet()) { it.name }
        return evaluate(sourceName, rows, disabled, CommunityHints(now), now)?.status ?: SourceHealthStatus.HEALTHY
    }

    private fun hostOf(url: String?): String? = url?.let {
        runCatching { java.net.URI(it).host }.getOrNull()?.removePrefix("www.")?.takeIf(String::isNotBlank)
    }

    /** Reads the snapshot at most once, and only when a source is failing. */
    private inner class CommunityHints(private val now: Long) {
        private var isLoaded = false
        private var snapshot: CommunitySourceScores? = null

        suspend fun of(source: ContentSource): SourceCommunityHint? {
            if (!isLoaded) {
                snapshot = runCatchingCancellable { community.snapshot() }.getOrNull()
                isLoaded = true
            }
            val identity = source.scoreIdentity() ?: return null
            // Ranking takes entries with fewer samples too; a statement to the reader needs more behind it.
            val entry = snapshot?.effectiveEntry(identity.name, identity.medium, identity.isAdult, now)
                ?.takeIf { it.regionSamples >= SourceScoring.MIN_REGION_SAMPLES }
                ?: return null
            return if (entry.stability < FAILING_FOR_OTHERS) {
                SourceCommunityHint.OTHERS_FAILING
            } else {
                SourceCommunityHint.OTHERS_HEALTHY
            }
        }
    }

    private suspend fun evaluate(
        name: String,
        rows: List<LibraryRow>,
        disabled: Set<String>,
        hints: CommunityHints,
        now: Long,
    ): SourceHealth? {
        // ContentSource(name) only knows jar/Cloudstream sources; the repository also resolves Mihon, Aniyomi, etc.
        val source = sourcesRepository.resolveSource(name)
        if (source.isLocal) return null
        val signals = SourceSignals(
            isUnresolved = source.isUnresolved,
            isBroken = source.isBroken,
            isDisabled = name in disabled,
        )
        val tracks = rows.map { TrackSignal(it.trackResult, it.trackCheckTime, it.trackError) }
        val verdict = SourceHealthClassifier.classify(signals, tracks, now)
        val siteHint = if (signals.isUnresolved) rows.firstNotNullOfOrNull { hostOf(it.publicUrl) } else null
        val lockedOff = verdict.status == SourceHealthStatus.DISABLED && sourcesRepository.lockState(name) == false
        val communityHint = if (verdict.status == SourceHealthStatus.FAILING) hints.of(source) else null
        return SourceHealth(
            source = source,
            status = verdict.status,
            errorSummary = verdict.errorSummary,
            contentIds = rows.map { it.id },
            siteHint = siteHint,
            lockedOff = lockedOff,
            communityHint = communityHint,
        )
    }

    private companion object {
        const val FAILING_FOR_OTHERS = 0.5
    }
}
