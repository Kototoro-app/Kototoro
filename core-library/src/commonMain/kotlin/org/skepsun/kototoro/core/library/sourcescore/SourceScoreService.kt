package org.skepsun.kototoro.core.library.sourcescore

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.SourceScoreResponse
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoreEligibility
import org.skepsun.kototoro.sourcescore.domain.SourceScoreKey
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSnapshot
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncError
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import org.skepsun.kototoro.sourcescore.domain.SourceScoring

/** The reader's choices on the services page. Everything is off until they turn it on. */
data class SourceScoreSwitches(
    /** `source_score_download`: use the public scores. */
    val download: Boolean = false,
    /** `source_score_adult`: include adult sources. */
    val adult: Boolean = false,
    val region: SourceScoreRegion = SourceScoreRegion.GLOBAL,
)

/** Where a host keeps the one string of [SourceScoreSyncState]. It must stay out of backups and settings sync. */
interface SourceScoreStateStore {
    fun read(): String?
    fun write(value: String?)
}

enum class SourceScoreSyncResult {
    /** Turned off, and nothing downloaded is left. */
    DISABLED,

    /** The table has to be emptied first and could not be; call [SourceScoreService.sync] again later. */
    CLEANUP_PENDING,

    /**
     * The reader chose another region meanwhile, or turned the scores off and on again: the answer was dropped, and
     * what they want now needs its own [SourceScoreService.sync].
     */
    SUPERSEDED,

    /** Checked within the last day, or still backing off. */
    NOT_DUE,
    UPDATED,
    NOT_MODIFIED,

    /** The previous snapshot stays in use; [SourceScoreSyncState.lastError] says what happened. */
    FAILED,
}

/**
 * The public source scores on this device: downloaded at most daily and only while the reader allows it. Nothing here
 * is needed for sources to work: whatever goes wrong, the last snapshot is used until it is too old, and after that
 * this device's own counts are.
 */
class SourceScoreService(
    private val probes: SourceProbeDao,
    private val scores: SourceScoreDao,
    private val api: SourceScoreApi,
    private val stateStore: SourceScoreStateStore,
    private val switches: () -> SourceScoreSwitches,
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    /** One check at a time, the request included. */
    private val lock = Mutex()

    /**
     * Held while the table and the state that describes it change, and while both are read: the two are one snapshot.
     * Never held during a request, so no page waits for the server. Taken after [lock] where both are needed.
     */
    private val snapshotLock = Mutex()

    /**
     * Removals asked for and carried out in this process. A removal stays due when the scores are turned on again
     * before it is done, and also when a check that began earlier writes its state over the note of it.
     */
    private val removalsRequested = MutableStateFlow(0L)

    @Volatile
    private var removalsDone = 0L

    /** When the scores were last checked, and why the last try failed; for the settings page. */
    fun state(): SourceScoreSyncState = SourceScoreSyncState.decode(stateStore.read())

    /** Something downloaded is to be removed and may still be stored. */
    fun isCleanupPending(): Boolean = isRemovalDue() || (!switches().download && stateStore.read() != null)

    private fun isRemovalDue(): Boolean = removalsRequested.value != removalsDone || state().isCleanupPending

    /**
     * Notes that the table has to be emptied, before anyone gets round to it: whatever happens to this process,
     * [isCleanupPending] says so until [sync] has done it, and turning the scores on again does not take it back. Does
     * nothing while scores are on.
     */
    fun markCleanupPending() {
        if (switches().download) return
        removalsRequested.update { it + 1 }
        stateStore.write(CLEANUP_PENDING_STATE)
    }

    /**
     * Downloads the snapshot when one is due, or now with [force]. Turned off, it removes what was downloaded, so call
     * it when the switch changes too. A removal that is still due comes before any download, whatever the switch says.
     */
    suspend fun sync(force: Boolean = false): SourceScoreSyncResult = lock.withLock {
        val current = switches()
        if (!current.download) return@withLock disable()
        if (isRemovalDue() && !remove()) return@withLock SourceScoreSyncResult.CLEANUP_PENDING
        val state = state()
        val region = current.region.name
        val now = nowMillis()
        if (!force && !isDue(state, region, now)) return@withLock SourceScoreSyncResult.NOT_DUE

        val response = try {
            // An ETag without the rows it stands for (a restored preference file) would answer 304 to an empty table.
            val etag = state.etag?.takeIf { state.region == region && scores.count() == state.rows }
            overtaken(current)?.let { return@withLock it }
            api.scores(region, etag)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return@withLock failed(state, SourceScoreSyncError.STORAGE)
        }
        // The reader may have turned it off, or moved, while the request was running.
        overtaken(current)?.let { return@withLock it }
        when (response) {
            is SourceScoreResponse.Updated -> store(response, current, state)
            SourceScoreResponse.NotModified -> {
                save(state.copy(checkedAt = nowMillis(), nextAttemptAt = 0, failures = 0, lastError = null))
                SourceScoreSyncResult.NOT_MODIFIED
            }
            is SourceScoreResponse.UnsupportedSchema -> failed(state, SourceScoreSyncError.UNSUPPORTED_SCHEMA)
            SourceScoreResponse.Malformed -> failed(state, SourceScoreSyncError.MALFORMED)
            is SourceScoreResponse.HttpError -> failed(state, SourceScoreSyncError.HTTP)
            is SourceScoreResponse.NetworkError -> failed(state, SourceScoreSyncError.NETWORK)
        }
    }

    /** What to do instead of going on with a check begun under [begun]; null while nothing changed. */
    private suspend fun overtaken(begun: SourceScoreSwitches): SourceScoreSyncResult? {
        val now = switches()
        return when {
            !now.download -> disable()
            // Off and on again since: this answer belongs to before.
            isRemovalDue() -> if (remove()) SourceScoreSyncResult.SUPERSEDED else SourceScoreSyncResult.CLEANUP_PENDING
            now.region != begun.region -> SourceScoreSyncResult.SUPERSEDED
            else -> null
        }
    }

    /**
     * The stored snapshot; null when turned off, never downloaded, unreadable, about to be removed or of a region the
     * reader has left. Its rows and its state are always of one download. How old it may be is decided by
     * [CommunitySourceScores.effectiveEntry].
     */
    suspend fun community(): CommunitySourceScores? {
        val current = switches()
        if (!current.download || isRemovalDue()) return null
        val (state, rows) = snapshotLock.withLock {
            val state = state()
            if (state.generatedAt <= 0 || state.region != current.region.name) return null
            state to (attempt { scores.findAll() } ?: return null)
        }
        // The lock ends with the process: one that died between the two writes left rows the state does not describe.
        if (rows.size != state.rows || rows.any { it.region != state.region || it.generatedAt != state.generatedAt }) return null
        val now = switches()
        if (!now.download || now.region != current.region || isRemovalDue()) return null
        return CommunitySourceScores(
            generatedAt = state.generatedAt,
            priors = state.priors.mapNotNull { (wire, prior) -> SourceMedium.ofWire(wire)?.let { it to prior } }.toMap(),
            sources = rows.mapNotNull { row ->
                val medium = SourceMedium.ofWire(row.medium) ?: return@mapNotNull null
                SourceScoreKey(row.source, medium) to CommunitySourceScore(
                    stability = row.stability,
                    popularity = row.popularity,
                    samples = row.samples,
                    regionSamples = state.regionSamples[SourceScoreSyncState.regionSamplesKey(row.source, row.medium)] ?: 0,
                )
            }.toMap(),
            includeAdult = now.adult,
        )
    }

    /** The ranks as of now, from the database only; take one per visit of a page. */
    suspend fun board(): SourceScoreBoard {
        val now = nowMillis()
        val rows = attempt { probes.findSince(SourceScoring.dayOf(now) - SourceScoring.WINDOW_DAYS + 1) }
        return SourceScoreBoard(rows.orEmpty(), community(), now)
    }

    /** A clock set back leaves times in the future behind; those must not hold the next check for longer than usual. */
    private fun isDue(state: SourceScoreSyncState, region: String, now: Long): Boolean {
        val isBackingOff = state.nextAttemptAt - now in 1..MAX_BACKOFF_MILLIS
        val isFresh = state.region == region && now - state.checkedAt in 0 until CHECK_INTERVAL_MILLIS
        return !isBackingOff && !isFresh
    }

    private suspend fun store(
        response: SourceScoreResponse.Updated,
        begun: SourceScoreSwitches,
        state: SourceScoreSyncState,
    ): SourceScoreSyncResult {
        val region = begun.region.name
        val snapshot = SourceScoreSnapshot.parse(response.text)?.takeIf { it.region == region }
            ?: return failed(state, SourceScoreSyncError.MALFORMED)
        val rows = snapshot.sources
            .filter { SourceScoreEligibility.isEligible(it.id) && SourceMedium.ofWire(it.medium) != null }
            .distinctBy { it.id to it.medium }
            .map {
                SourceScoreEntity(
                    source = it.id,
                    medium = it.medium,
                    region = region,
                    stability = it.stability.coerceIn(0.0, 1.0),
                    popularity = it.popularity.coerceIn(0.0, 1.0),
                    samples = it.samples.coerceAtLeast(0.0),
                    p50Millis = it.p50Millis,
                    challengeRate = it.challengeRate.coerceIn(0.0, 1.0),
                    generatedAt = snapshot.generatedAt,
                )
            }
        overtaken(begun)?.let { return it }
        val stored = SourceScoreSyncState(
            region = region,
            etag = response.etag,
            generatedAt = snapshot.generatedAt,
            priors = snapshot.priors.mapValues { it.value.stability.coerceIn(0.0, 1.0) },
            rows = rows.size,
            regionSamples = snapshot.sources.associate {
                SourceScoreSyncState.regionSamplesKey(it.id, it.medium) to it.regionSamples.toInt().coerceAtLeast(0)
            },
            checkedAt = nowMillis(),
        )
        snapshotLock.withLock {
            attempt { scores.replaceAll(rows) } ?: return failed(state, SourceScoreSyncError.STORAGE)
            save(stored)
        }
        // Turned off while this was written: it has to go again, and nobody was shown it meanwhile.
        return overtaken(begun) ?: SourceScoreSyncResult.UPDATED
    }

    /** Writes the state, but never over the note of a removal that was asked for meanwhile. */
    private fun save(state: SourceScoreSyncState?) {
        stateStore.write(state?.encode())
        if (removalsRequested.value != removalsDone) stateStore.write(CLEANUP_PENDING_STATE)
    }

    /** Waits 1, 2, 4 … 24 hours and touches nothing that was downloaded. */
    private fun failed(state: SourceScoreSyncState, error: SourceScoreSyncError): SourceScoreSyncResult {
        val delay = (MIN_BACKOFF_MILLIS shl state.failures.coerceIn(0, 5)).coerceAtMost(MAX_BACKOFF_MILLIS)
        save(state.copy(nextAttemptAt = nowMillis() + delay, failures = state.failures + 1, lastError = error))
        return SourceScoreSyncResult.FAILED
    }

    private suspend fun disable(): SourceScoreSyncResult =
        if (remove()) SourceScoreSyncResult.DISABLED else SourceScoreSyncResult.CLEANUP_PENDING

    /** Empties the table, and only then forgets that this was due. False when it could not. */
    private suspend fun remove(): Boolean = snapshotLock.withLock {
        val requested = removalsRequested.value
        val isRemoved = attempt { scores.clear() } != null
        if (isRemoved) {
            removalsDone = requested
            save(null)
        } else {
            stateStore.write(CLEANUP_PENDING_STATE)
        }
        isRemoved
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private companion object {
        /** Without a generation time the rows count for nothing, even if scores are turned on again before they are gone. */
        val CLEANUP_PENDING_STATE = SourceScoreSyncState(isCleanupPending = true).encode()

        const val CHECK_INTERVAL_MILLIS = 24 * 60 * 60 * 1000L
        const val MIN_BACKOFF_MILLIS = 60 * 60 * 1000L
        const val MAX_BACKOFF_MILLIS = 24 * 60 * 60 * 1000L
    }
}
