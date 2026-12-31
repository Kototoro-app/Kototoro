package org.skepsun.kototoro.core.library.sourcescore

import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.SourceScoreMeta
import org.skepsun.kototoro.sourcescore.SourceScoreMetaResponse
import org.skepsun.kototoro.sourcescore.SourceScoreResponse
import org.skepsun.kototoro.sourcescore.SourceScoreUploadResponse
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScore
import org.skepsun.kototoro.sourcescore.domain.CommunitySourceScores
import org.skepsun.kototoro.sourcescore.domain.LatencyHistogram
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceScoreBoard
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreEligibility
import org.skepsun.kototoro.sourcescore.domain.SourceScoreKey
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSnapshot
import org.skepsun.kototoro.sourcescore.domain.SourceScoreStatisticsCalculator
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncError
import org.skepsun.kototoro.sourcescore.domain.SourceScoreSyncState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadStatistics
import org.skepsun.kototoro.sourcescore.domain.SourceScoring

/** The reader's choices on the services page. Everything is off until they turn it on. */
data class SourceScoreSwitches(
    /** `source_score_download`: use the public scores. */
    val download: Boolean = false,
    /** `source_score_adult`: include adult sources. */
    val adult: Boolean = false,
    val region: SourceScoreRegion = SourceScoreRegion.GLOBAL,
    /** `source_score_upload`: voluntarily upload anonymous daily availability counts. */
    val upload: Boolean = false,
)

/** Where a host keeps the one string of [SourceScoreSyncState]. It must stay out of backups and settings sync. */
interface SourceScoreStateStore {
    fun read(): String?
    /** Returns false when the host could not persist the value (for example a failed `SharedPreferences.commit()`). */
    fun write(value: String?): Boolean

    /**
     * Atomically persists the upload switch, its first UTC day and the upload bookkeeping where the host keeps them
     * together. Hosts that only carry the state string can leave the default implementation.
     */
    fun writeUpload(enabled: Boolean, since: Long, state: String?): Boolean = write(state)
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
    /** `source_score_upload_state`; null in hosts and tests that never upload. */
    private val uploadStateStore: SourceScoreStateStore? = null,
    /** `source_score_upload_since`: first UTC day whose counts may be uploaded. */
    private val uploadSinceDay: () -> Long = { 0L },
    private val uploadKeyStore: SourceScoreUploadKeyStore = UnavailableSourceScoreUploadKeyStore,
    /** The reader's current adult-source marks; unioned with the row flag, never used to clear it. */
    private val currentAdultSource: (String) -> Boolean = { false },
    private val random: Random = Random.Default,
    /**
     * Optional live recorder so statistics include counts not flushed to the database yet. Hosts without one still get
     * database-only statistics; the upload path itself always reads the persisted rows as before.
     */
    private val probeRecorder: SourceProbeRecorder? = null,
) {
    /** One check at a time, the request included. */
    private val lock = Mutex()

    /** One upload, withdrawal or key operation at a time. */
    private val uploadLock = Mutex()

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

    /** Incremented whenever upload authorization or a privacy condition changes; in-flight posts compare it. */
    private val uploadGeneration = MutableStateFlow(0L)

    /**
     * Synchronous close-upload revocations whose durable transition has not finished yet. The settings entry point
     * increments this lock-free before queueing the disable, and the background consumer decrements it after its
     * persistence attempt (success or rollback). Final POST admission refuses to send while it is non-zero.
     */
    private val pendingUploadRevocations = MutableStateFlow(0)

    /** Lock-free mirror of the controller's explicit withdrawal intent, checked by final POST admission. */
    @Volatile
    private var withdrawIntentPending = false

    /** The last immutable batch prepared for preview or upload, reused only while all its conditions still hold. */
    @Volatile
    private var cachedUploadBatch: UploadBatch? = null

    /** Serializes final upload authorization checks and synchronous POST admission with its pre-POST state persistence. */
    private val authLock = Mutex()

    /** When the scores were last checked, and why the last try failed; for the settings page. */
    fun state(): SourceScoreSyncState = SourceScoreSyncState.decode(stateStore.read())

    /** Something downloaded is to be removed and may still be stored. */
    fun isCleanupPending(): Boolean = isRemovalDue() || (!switches().download && stateStore.read() != null)

    private fun isRemovalDue(): Boolean = removalsRequested.value != removalsDone || state().isCleanupPending

    /** Whether the platform can seal the upload secret right now (without creating a wrapping key). */
    fun isUploadKeyAvailable(): Boolean = runCatching { uploadKeyStore.isAvailable() }.getOrDefault(false)

    /** Current upload/withdrawal bookkeeping; safe to read from the settings page. */
    fun uploadState(): SourceScoreUploadState = SourceScoreUploadState.decode(uploadStateStore?.read())

    /** Live counter changes from the attached probe recorder, or null when none was supplied. */
    val probeChanges: StateFlow<Long>? get() = probeRecorder?.changes

    /**
     * Local-only statistics for the settings pages: today's UTC request counts, settled pending upload data, the
     * earliest possible upload instant and the last accepted upload. Reads preferences and probe rows only; it never
     * fetches metadata or performs any other network request.
     */
    suspend fun uploadStatistics(now: Long = nowMillis()): SourceScoreUploadStatistics {
        val current = try {
            switches()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return SourceScoreStatisticsCalculator.empty(now, error = "settings_unreadable")
        }
        val since = try {
            uploadSinceDay()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return SourceScoreStatisticsCalculator.empty(now, current.upload, error = "settings_unreadable")
        }
        val rawState = try {
            uploadStateStore?.read()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return SourceScoreStatisticsCalculator.empty(now, current.upload, since, error = "state_unreadable")
        }
        val state = if (rawState == null) {
            SourceScoreUploadState()
        } else {
            SourceScoreUploadState.decodeOrNull(rawState)
                ?: return SourceScoreStatisticsCalculator.empty(
                    now,
                    current.upload,
                    since,
                    error = "state_unreadable",
                )
        }
        val today = SourceScoreDays.today(now)
        val windowStart = if (current.upload && since > 0) {
            maxOf(since, today - SourceScoreStatisticsCalculator.UPLOAD_WINDOW_DAYS)
        } else {
            today
        }
        val fromDay = minOf(today, windowStart)
        val rows = try {
            val recorder = probeRecorder
            if (recorder != null) {
                recorder.rowsIncluding(fromDay) { probes.findSince(fromDay) }
            } else {
                probes.findSince(fromDay)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return SourceScoreStatisticsCalculator.empty(
                now,
                current.upload,
                since,
                error = "probe_storage",
                uploadState = state,
            )
        }
        return SourceScoreStatisticsCalculator.calculate(
            nowMillis = now,
            uploadEnabled = current.upload,
            allowAdult = current.adult,
            uploadSinceDay = since,
            uploadState = state,
            rows = rows,
            currentAdultSource = { source ->
                try {
                    currentAdultSource(source)
                } catch (_: Exception) {
                    false
                }
            },
        )
    }

    /**
     * Withdrawable days still inside the seven-day window, plus any day ahead of today caused by a temporary clock
     * rollback (candidate selection for an actual withdrawal request stays strictly `<= today - 1`).
     */
    fun pendingWithdrawDays(now: Long = nowMillis()): Set<Long> {
        val today = SourceScoreDays.today(now)
        val from = today - WITHDRAW_WINDOW_DAYS
        return uploadState().withdrawDays.filterTo(LinkedHashSet()) { it >= from }
    }

    /** True while a withdrawal queue blocks silently enabling upload again. */
    fun hasWithdrawalPending(now: Long = nowMillis()): Boolean = pendingWithdrawDays(now).isNotEmpty()

    /** Makes every already-prepared upload stale, so neither PoW nor a later POST can send it. */
    fun invalidateUploadAuthorization() {
        uploadGeneration.update { it + 1 }
        cachedUploadBatch = null
    }

    /**
     * Lock-free synchronous revocation for a close-upload entry point: immediately invalidates every prepared batch
     * and blocks final upload POST admission until [endUploadRevocation] is called after the consumer has persisted
     * the disable (or rolled it back). Never touches disk, the key store or a mutex.
     */
    fun beginUploadRevocation() {
        pendingUploadRevocations.update { it + 1 }
        uploadGeneration.update { it + 1 }
        cachedUploadBatch = null
    }

    /** Releases one synchronous close-upload revocation after the consumer has finished its persistence attempt. */
    fun endUploadRevocation() {
        pendingUploadRevocations.update { current -> (current - 1).coerceAtLeast(0) }
    }

    /** Lock-free mirror of an explicit withdrawal intent that has not been durably saved yet. */
    fun setUploadWithdrawIntentPending(pending: Boolean) {
        withdrawIntentPending = pending
    }

    /** Lock-free read of the pending withdrawal intent checked by final upload POST admission. */
    fun isWithdrawIntentPending(): Boolean = withdrawIntentPending

    private fun uploadPostAdmissionOpen(): Boolean =
        pendingUploadRevocations.value == 0 && !isWithdrawIntentPending()

    /** For tests and diagnostics; not part of the protocol. */
    fun uploadAuthorizationGeneration(): Long = uploadGeneration.value

    /**
     * Makes sure a key exists and can be opened, without turning upload on. False when the platform key store is
     * unavailable or refused to seal a new key; nothing is ever written in plaintext instead. A key with upload
     * history is never overwritten while it is unreadable.
     */
    suspend fun prepareUpload(): Boolean = uploadLock.withLock {
        if (!isUploadKeyAvailable()) return@withLock false
        val state = uploadState()
        when (val key = readKeyState()) {
            is SourceScoreUploadKeyState.Present -> key.key.size == SourceScoreCrypto.SECRET_BYTES
            SourceScoreUploadKeyState.NotFound -> if (hasUploadHistory(state)) false else createKey() != null
            SourceScoreUploadKeyState.TransientUnavailable -> false
            SourceScoreUploadKeyState.Corrupted -> if (hasUploadHistory(state)) {
                false
            } else {
                uploadKeyStore.delete()
                createKey() != null
            }
        }
    }

    /** Removes a key that was just created for an enable attempt that failed to commit, as long as there is no history. */
    suspend fun discardNewUploadKey() {
        uploadLock.withLock {
            cachedUploadBatch = null
            if (!hasUploadHistory(uploadState())) uploadKeyStore.delete()
        }
    }

    /**
     * The exact UTF-8 JSON body the next [uploadOnce] would send, or an explicit empty/temporary-failure answer.
     * Preview and upload share the same immutable batch rules, so they cannot drift apart. The network call for
     * `/v1/meta` happens without holding [uploadLock]; the authorization generation is re-checked after preparing.
     */
    suspend fun previewNextUpload(): SourceScoreUploadPreview {
        val startedGeneration = uploadGeneration.value
        val current = switches()
        if (!current.upload) return SourceScoreUploadPreview.Empty
        val now = nowMillis()
        val metaResult = fetchMetaDetailed(force = false)
        val meta = metaResult.meta
            ?: return SourceScoreUploadPreview.TransientError(metaResult.error)
        return uploadLock.withLock {
            val latest = switches()
            if (!latest.upload) return@withLock SourceScoreUploadPreview.Empty
            if (uploadGeneration.value != startedGeneration) {
                return@withLock SourceScoreUploadPreview.TransientError("authorization_changed")
            }
            if (SourceScoreDays.today(nowMillis()) != SourceScoreDays.today(now)) {
                return@withLock SourceScoreUploadPreview.TransientError("day_changed")
            }
            when (val prepared = prepareBatch(now, meta, latest, allowCreateKey = false)) {
                BatchPreparation.NoData -> SourceScoreUploadPreview.Empty
                is BatchPreparation.KeyUnavailable ->
                    SourceScoreUploadPreview.TransientError(prepared.error)
                is BatchPreparation.TransientError ->
                    SourceScoreUploadPreview.TransientError(prepared.error)
                is BatchPreparation.Ready -> {
                    val stillValid = authLock.withLock {
                        uploadGeneration.value == startedGeneration && switches().upload
                    }
                    if (!stillValid) {
                        SourceScoreUploadPreview.TransientError("authorization_changed")
                    } else {
                        SourceScoreUploadPreview.Ready(prepared.batch.body.decodeToString())
                    }
                }
            }
        }
    }

    /**
     * Uploads at most one completed UTC day, oldest first: one day per call, at least six hours after the previous
     * submission. Failures follow the protocol's Retry-After or exponential backoff (1 hour doubling up to 24 hours),
     * always with the six-hour pseudonym spacing floor. All suspending queries and the PoW happen before the final
     * synchronous authorization check, which is serialized with [invalidateUploadAuthorization].
     */
    suspend fun uploadOnce(): SourceScoreUploadResult = uploadLock.withLock {
        val current = switches()
        if (!current.upload) return@withLock SourceScoreUploadResult.NOT_ENABLED
        val now = nowMillis()
        val state = uploadState()
        if (isBackingOff(state.nextAttemptAt, now)) return@withLock SourceScoreUploadResult.NOT_DUE
        if (inSpacingWindow(state.lastUploadAt, now) || inSpacingWindow(state.lastSubmittedAt, now)) {
            return@withLock SourceScoreUploadResult.NOT_DUE
        }
        val generation = uploadGeneration.value
        val startedAdult = current.adult
        val startedRegion = uploadRegionName(current.region)
        val startedSince = uploadSinceDay()
        val startedToday = SourceScoreDays.today(now)
        val metaResult = fetchMetaDetailed(force = false)
        val meta = metaResult.meta
        if (meta == null) {
            val received = nowMillis()
            val saved = saveUploadState(
                state.copy(
                    lastAttemptAt = received,
                    nextAttemptAt = maxOf(
                        state.nextAttemptAt,
                        received + metaBackoffDelay(state.failures, metaResult.retryAfterSeconds),
                    ),
                    failures = state.failures + 1,
                    lastError = metaResult.error,
                ),
            )
            return@withLock when {
                !saved -> SourceScoreUploadResult.PERSIST_FAILED
                metaResult.rateLimited -> SourceScoreUploadResult.RATE_LIMITED
                else -> SourceScoreUploadResult.FAILED
            }
        }
        val afterMeta = switches()
        val stillAuthorized = afterMeta.upload &&
            uploadGeneration.value == generation &&
            afterMeta.adult == startedAdult &&
            uploadRegionName(afterMeta.region) == startedRegion &&
            uploadSinceDay() == startedSince &&
            SourceScoreDays.today(nowMillis()) == startedToday
        if (!stillAuthorized) {
            cachedUploadBatch = null
            return@withLock SourceScoreUploadResult.CANCELLED
        }
        uploadWithMeta(
            now,
            meta,
            afterMeta,
            generation,
            allowPowRefresh = true,
            priorAttemptedDays = state.attemptedDays,
        )
    }

    private suspend fun uploadWithMeta(
        now: Long,
        meta: SourceScoreMeta,
        current: SourceScoreSwitches,
        generation: Long,
        allowPowRefresh: Boolean,
        priorAttemptedDays: Set<Long>,
    ): SourceScoreUploadResult {
        val today = SourceScoreDays.today(now)
        val state = uploadState()
        return when (val prepared = prepareBatch(now, meta, current, allowCreateKey = true)) {
            BatchPreparation.NoData -> SourceScoreUploadResult.NO_DATA
            is BatchPreparation.KeyUnavailable -> keyUnavailable(state, now, prepared.error)
            is BatchPreparation.TransientError -> transientBatchFailure(state, now, prepared.error)
            is BatchPreparation.Ready -> {
                val batch = prepared.batch
                val auth = UploadAuth(
                    generation = generation,
                    upload = true,
                    adult = current.adult,
                    region = uploadRegionName(current.region),
                    since = uploadSinceDay(),
                    today = today,
                    day = batch.day,
                )
                val outcome = sendBatch(batch, meta, auth, allowPowRefresh)
                when (val result = outcome.result) {
                    is BatchSendResult.StaleMeta -> {
                        // The first POST was refused with 403; the new meta no longer covers this batch. Re-prepare
                        // once under the refreshed meta, without allowing another 403 refresh.
                        // A day that was already in attemptedDays before this attempt may have been accepted by an
                        // earlier request whose answer was lost; never erase that unknown submission here.
                        if (batch.day !in priorAttemptedDays && !clearAttemptedDay(batch.day)) {
                            cachedUploadBatch = null
                            return SourceScoreUploadResult.PERSIST_FAILED
                        }
                        val now2 = nowMillis()
                        val current2 = switches()
                        val stillAuthorized = current2.upload &&
                            uploadGeneration.value == generation &&
                            current2.adult == auth.adult &&
                            uploadRegionName(current2.region) == auth.region &&
                            uploadSinceDay() == auth.since &&
                            SourceScoreDays.today(now2) == auth.today
                        if (!stillAuthorized) {
                            cachedUploadBatch = null
                            SourceScoreUploadResult.CANCELLED
                        } else {
                            uploadWithMeta(
                                now2,
                                result.meta,
                                current2,
                                generation,
                                allowPowRefresh = false,
                                priorAttemptedDays = priorAttemptedDays,
                            )
                        }
                    }
                    else -> applyUploadOutcome(batch, outcome, priorAttemptedDays)
                }
            }
        }
    }

    private fun clearAttemptedDay(day: Long): Boolean {
        val current = uploadState()
        if (day !in current.attemptedDays) return true
        return saveUploadState(current.copy(attemptedDays = current.attemptedDays - day))
    }

    private fun applyUploadOutcome(
        batch: UploadBatch,
        outcome: SendOutcome,
        priorAttemptedDays: Set<Long>,
    ): SourceScoreUploadResult {
        val result = outcome.result
        if (result is BatchSendResult.PersistFailed) {
            cachedUploadBatch = null
            return SourceScoreUploadResult.PERSIST_FAILED
        }
        if (result is BatchSendResult.Cancelled || result is BatchSendResult.StaleMeta) {
            cachedUploadBatch = null
            return SourceScoreUploadResult.CANCELLED
        }
        val received = outcome.receivedAt.takeIf { it > 0 } ?: nowMillis()
        val today = SourceScoreDays.today(received)
        val current = uploadState()
        val submittedAt = outcome.submittedAt
        val lastSubmittedAt = if (submittedAt > 0) submittedAt else current.lastSubmittedAt
        val lastSubmittedDay = if (submittedAt > 0) batch.day else current.lastSubmittedDay
        val updated = when (result) {
            is BatchSendResult.Accepted -> current.copy(
                uploadedDays = current.uploadedDays + batch.day,
                discardedDays = current.discardedDays - batch.day,
                attemptedDays = current.attemptedDays - batch.day,
                lastUploadAt = received,
                lastUploadRequests = batch.requestCount,
                lastAttemptAt = received,
                lastSubmittedAt = lastSubmittedAt,
                lastSubmittedDay = lastSubmittedDay,
                nextAttemptAt = 0,
                failures = 0,
                lastError = null,
            ).prune(today)
            is BatchSendResult.Rejected -> current.copy(
                uploadedDays = current.uploadedDays - batch.day,
                discardedDays = current.discardedDays + batch.day,
                attemptedDays = if (batch.day in priorAttemptedDays) {
                    current.attemptedDays
                } else {
                    current.attemptedDays - batch.day
                },
                lastAttemptAt = received,
                lastSubmittedAt = lastSubmittedAt,
                lastSubmittedDay = lastSubmittedDay,
                nextAttemptAt = maxOf(current.nextAttemptAt, 0L),
                failures = 0,
                lastError = "rejected",
            ).prune(today)
            is BatchSendResult.RateLimited -> current.copy(
                lastAttemptAt = received,
                lastSubmittedAt = lastSubmittedAt,
                lastSubmittedDay = lastSubmittedDay,
                nextAttemptAt = maxOf(
                    current.nextAttemptAt,
                    received + backoffDelay(current.failures, result.retryAfterSeconds, afterSubmission = submittedAt > 0),
                ),
                failures = current.failures + 1,
                lastError = result.error ?: "rate_limited",
            ).prune(today)
            is BatchSendResult.Failed -> current.copy(
                lastAttemptAt = received,
                lastSubmittedAt = lastSubmittedAt,
                lastSubmittedDay = lastSubmittedDay,
                nextAttemptAt = maxOf(
                    current.nextAttemptAt,
                    received + backoffDelay(current.failures, result.retryAfterSeconds, afterSubmission = submittedAt > 0),
                ),
                failures = current.failures + 1,
                lastError = result.error,
            ).prune(today)
            is BatchSendResult.Cancelled, is BatchSendResult.StaleMeta, is BatchSendResult.PersistFailed -> current
        }
        val saved = saveUploadState(updated)
        cachedUploadBatch = null
        if (!saved) return SourceScoreUploadResult.PERSIST_FAILED
        return when (result) {
            is BatchSendResult.Accepted -> SourceScoreUploadResult.UPLOADED
            is BatchSendResult.Rejected -> SourceScoreUploadResult.DISCARDED
            is BatchSendResult.RateLimited -> SourceScoreUploadResult.RATE_LIMITED
            is BatchSendResult.Failed -> SourceScoreUploadResult.FAILED
            is BatchSendResult.Cancelled,
            is BatchSendResult.StaleMeta,
            is BatchSendResult.PersistFailed,
            -> SourceScoreUploadResult.CANCELLED
        }
    }

    /**
     * Handles the next withdrawal day with the current key, one day per call. Spacing, Retry-After and backoff all
     * apply; a refused day stays queued with its failure state until withdrawn or expired. When nothing withdrawable is
     * left, or every queued day has left the seven-day window, the key is destroyed only after the cleared state was
     * committed.
     */
    suspend fun withdrawOnce(): SourceScoreUploadResult = uploadLock.withLock {
        if (switches().upload) return@withLock SourceScoreUploadResult.NOT_ENABLED
        val now = nowMillis()
        var state = uploadState()
        if (state.withdrawDays.isEmpty()) return@withLock SourceScoreUploadResult.NO_DATA
        if (isBackingOff(state.nextAttemptAt, now)) return@withLock SourceScoreUploadResult.NOT_DUE
        val today = SourceScoreDays.today(now)
        val pruned = state.prune(today)
        val eligible = candidateWithdrawDays(pruned, today)
        if (eligible.isEmpty()) {
            if (pruned.withdrawDays.isEmpty()) {
                val cleared = clearedUploadState(pruned, now)
                if (!saveUploadState(cleared)) return@withLock SourceScoreUploadResult.PERSIST_FAILED
                uploadKeyStore.delete()
                cachedUploadBatch = null
                return@withLock SourceScoreUploadResult.NO_DATA
            }
            // Clock moved back: the remaining queued days are in the future. Keep them and the key; wait until the
            // earliest future day becomes withdrawable instead of deleting the key or scheduling a zero-delay loop.
            val waitUntil = (pruned.withdrawDays.min() + 1) * DAY_MILLIS
            val saved = saveUploadState(
                pruned.copy(nextAttemptAt = maxOf(pruned.nextAttemptAt, waitUntil)),
            )
            return@withLock if (saved) SourceScoreUploadResult.NOT_DUE else SourceScoreUploadResult.PERSIST_FAILED
        }
        if (pruned != state) {
            if (!saveUploadState(pruned)) return@withLock SourceScoreUploadResult.PERSIST_FAILED
            state = pruned
        }
        if (inSpacingWindow(state.lastSubmittedAt, now)) return@withLock SourceScoreUploadResult.NOT_DUE
        val generation = uploadGeneration.value
        val region = uploadRegionName(switches().region)
        val since = uploadSinceDay()
        val metaResult = fetchMetaDetailed(force = false)
        val meta = metaResult.meta
        if (meta == null) {
            val received = nowMillis()
            val saved = saveUploadState(
                state.copy(
                    lastAttemptAt = received,
                    nextAttemptAt = maxOf(
                        state.nextAttemptAt,
                        received + metaBackoffDelay(state.failures, metaResult.retryAfterSeconds),
                    ),
                    failures = state.failures + 1,
                    lastError = metaResult.error,
                ),
            )
            return@withLock when {
                !saved -> SourceScoreUploadResult.PERSIST_FAILED
                metaResult.rateLimited -> SourceScoreUploadResult.RATE_LIMITED
                else -> SourceScoreUploadResult.FAILED
            }
        }
        if (switches().upload || uploadGeneration.value != generation) {
            cachedUploadBatch = null
            return@withLock SourceScoreUploadResult.CANCELLED
        }
        withdrawWithMeta(now, meta, generation, region, since, allowPowRefresh = true)
    }

    private fun candidateWithdrawDays(state: SourceScoreUploadState, today: Long): Set<Long> =
        state.withdrawDays.filterTo(LinkedHashSet()) { it <= today - 1 }

    private suspend fun withdrawWithMeta(
        now: Long,
        meta: SourceScoreMeta,
        generation: Long,
        region: String,
        since: Long,
        allowPowRefresh: Boolean,
    ): SourceScoreUploadResult {
        val today = SourceScoreDays.today(now)
        val state = uploadState()
        val pruned = state.prune(today)
        val eligible = candidateWithdrawDays(pruned, today)
        if (eligible.isEmpty()) {
            if (pruned.withdrawDays.isEmpty()) {
                val cleared = clearedUploadState(pruned, now)
                if (!saveUploadState(cleared)) return SourceScoreUploadResult.PERSIST_FAILED
                uploadKeyStore.delete()
                cachedUploadBatch = null
                return SourceScoreUploadResult.NO_DATA
            }
            val waitUntil = (pruned.withdrawDays.min() + 1) * DAY_MILLIS
            val saved = saveUploadState(
                pruned.copy(nextAttemptAt = maxOf(pruned.nextAttemptAt, waitUntil)),
            )
            return if (saved) SourceScoreUploadResult.NOT_DUE else SourceScoreUploadResult.PERSIST_FAILED
        }
        if (pruned != state) {
            if (!saveUploadState(pruned)) return SourceScoreUploadResult.PERSIST_FAILED
        }
        val window = withdrawWindow(meta, today)
        if (window == null) {
            val received = nowMillis()
            val saved = saveUploadState(
                pruned.copy(
                    lastAttemptAt = received,
                    nextAttemptAt = maxOf(pruned.nextAttemptAt, received + metaBackoffDelay(pruned.failures, null)),
                    failures = pruned.failures + 1,
                    lastError = "meta_malformed",
                ),
            )
            return if (saved) SourceScoreUploadResult.FAILED else SourceScoreUploadResult.PERSIST_FAILED
        }
        val eligibleInWindow = eligible.filterTo(LinkedHashSet()) { it in window }
        if (eligibleInWindow.isEmpty()) {
            // Queue exists, but the server window does not cover any queued day yet. Wait at least for the cached
            // meta to expire instead of re-enqueueing a zero-delay worker.
            val next = maxOf(pruned.nextAttemptAt, nowMillis() + SourceScoreApi.META_CACHE_MILLIS)
            val saved = saveUploadState(pruned.copy(nextAttemptAt = next))
            return if (saved) SourceScoreUploadResult.NOT_DUE else SourceScoreUploadResult.PERSIST_FAILED
        }
        val day = eligibleInWindow.min()
        val secret: ByteArray = when (val key = readKeyState()) {
            is SourceScoreUploadKeyState.Present -> key.key
            SourceScoreUploadKeyState.NotFound ->
                return withdrawKeyFailure(pruned, now, "key_missing")
            SourceScoreUploadKeyState.TransientUnavailable ->
                return withdrawKeyFailure(pruned, now, "key_temporary")
            SourceScoreUploadKeyState.Corrupted ->
                return withdrawKeyFailure(pruned, now, "key_corrupted")
        }
        if (secret.size != SourceScoreCrypto.SECRET_BYTES) {
            return withdrawKeyFailure(pruned, now, "key_invalid")
        }
        val keyId = SourceScoreCrypto.keyFingerprint(secret)
        val dayText = SourceScoreDays.format(day)
        val rid = SourceScoreCrypto.rid(secret, dayText)
        val current = switches()
        val body = withdrawBody(day, rid, region)
        if (body.isEmpty() || body.size > MAX_BODY_BYTES) return SourceScoreUploadResult.FAILED
        val limits = effectiveLimits(meta)
        if (body.size > limits.bodyBytes) return SourceScoreUploadResult.FAILED
        val batch = UploadBatch(
            day = day,
            dayText = dayText,
            rid = rid,
            region = region,
            body = body,
            keyId = keyId,
            conditions = BatchConditions(
                day = day,
                dayText = dayText,
                rid = rid,
                region = region,
                adult = current.adult,
                since = since,
                today = today,
                generation = generation,
                keyId = keyId,
                rowsFingerprint = null,
                maxBodyBytes = limits.bodyBytes,
                maxRows = limits.rows,
                maxSources = limits.sources,
                withdraw = true,
            ),
            withdraw = true,
            rowCount = 0,
            sourceCount = 0,
            requestCount = 0L,
        )
        val auth = UploadAuth(
            generation = generation,
            upload = false,
            adult = current.adult,
            region = region,
            since = since,
            today = today,
            day = day,
        )
        val outcome = sendBatch(batch, meta, auth, allowPowRefresh)
        val result = outcome.result
        if (result is BatchSendResult.StaleMeta) {
            val now2 = nowMillis()
            val current2 = switches()
            val stillAuthorized = !current2.upload &&
                uploadGeneration.value == generation &&
                uploadRegionName(current2.region) == region &&
                uploadSinceDay() == since &&
                SourceScoreDays.today(now2) == today
            return if (!stillAuthorized) {
                cachedUploadBatch = null
                SourceScoreUploadResult.CANCELLED
            } else {
                withdrawWithMeta(
                    now2,
                    result.meta,
                    generation,
                    uploadRegionName(current2.region),
                    uploadSinceDay(),
                    allowPowRefresh = false,
                )
            }
        }
        return applyWithdrawOutcome(day, outcome)
    }

    private fun withdrawKeyFailure(state: SourceScoreUploadState, now: Long, error: String): SourceScoreUploadResult {
        val saved = saveUploadState(
            state.copy(
                lastAttemptAt = now,
                nextAttemptAt = maxOf(state.nextAttemptAt, now + keyBackoffDelay(state.failures)),
                failures = state.failures + 1,
                lastError = error,
            ),
        )
        return if (saved) SourceScoreUploadResult.KEY_UNAVAILABLE else SourceScoreUploadResult.PERSIST_FAILED
    }

    private fun applyWithdrawOutcome(day: Long, outcome: SendOutcome): SourceScoreUploadResult {
        val result = outcome.result
        if (result is BatchSendResult.PersistFailed) {
            cachedUploadBatch = null
            return SourceScoreUploadResult.PERSIST_FAILED
        }
        if (result is BatchSendResult.Cancelled || result is BatchSendResult.StaleMeta) {
            cachedUploadBatch = null
            return SourceScoreUploadResult.CANCELLED
        }
        val now2 = outcome.receivedAt.takeIf { it > 0 } ?: nowMillis()
        val today2 = SourceScoreDays.today(now2)
        val current = uploadState()
        val lastSubmittedAt = outcome.submittedAt.takeIf { it > 0 } ?: current.lastSubmittedAt
        val lastSubmittedDay = if (outcome.submittedAt > 0) day else current.lastSubmittedDay
        val from = today2 - WITHDRAW_WINDOW_DAYS
        return when (result) {
            is BatchSendResult.Accepted -> {
                val remaining = current.withdrawDays - day
                val kept = remaining.filterTo(LinkedHashSet()) { it >= from }
                if (kept.isEmpty()) {
                    val cleared = clearedUploadState(current, now2)
                    if (!saveUploadState(cleared)) return SourceScoreUploadResult.PERSIST_FAILED
                    uploadKeyStore.delete()
                } else {
                    val saved = saveUploadState(
                        current.copy(
                            withdrawDays = kept,
                            attemptedDays = current.attemptedDays - day,
                            lastAttemptAt = now2,
                            lastSubmittedAt = lastSubmittedAt,
                            lastSubmittedDay = lastSubmittedDay,
                            nextAttemptAt = maxOf(current.nextAttemptAt, now2 + withdrawDelay()),
                            failures = 0,
                            lastError = null,
                        ).prune(today2),
                    )
                    if (!saved) return SourceScoreUploadResult.PERSIST_FAILED
                }
                cachedUploadBatch = null
                SourceScoreUploadResult.WITHDRAWN
            }
            is BatchSendResult.Rejected -> {
                val kept = current.withdrawDays.filterTo(LinkedHashSet()) { it >= from }
                if (kept.isEmpty()) {
                    val cleared = clearedUploadState(current, now2)
                    if (!saveUploadState(cleared)) return SourceScoreUploadResult.PERSIST_FAILED
                    uploadKeyStore.delete()
                } else {
                    val saved = saveUploadState(
                        current.copy(
                            withdrawDays = kept,
                            lastAttemptAt = now2,
                            lastSubmittedAt = lastSubmittedAt,
                            lastSubmittedDay = lastSubmittedDay,
                            nextAttemptAt = maxOf(
                                current.nextAttemptAt,
                                now2 + backoffDelay(current.failures, null, afterSubmission = true),
                            ),
                            failures = current.failures + 1,
                            lastError = "withdraw_rejected",
                        ).prune(today2),
                    )
                    if (!saved) return SourceScoreUploadResult.PERSIST_FAILED
                }
                cachedUploadBatch = null
                SourceScoreUploadResult.WITHDRAW_REJECTED
            }
            is BatchSendResult.RateLimited -> {
                val saved = saveUploadState(
                    current.copy(
                        lastAttemptAt = now2,
                        lastSubmittedAt = lastSubmittedAt,
                        lastSubmittedDay = lastSubmittedDay,
                        nextAttemptAt = maxOf(
                            current.nextAttemptAt,
                            now2 + backoffDelay(current.failures, result.retryAfterSeconds, afterSubmission = outcome.submittedAt > 0),
                        ),
                        failures = current.failures + 1,
                        lastError = result.error ?: "rate_limited",
                    ).prune(today2),
                )
                cachedUploadBatch = null
                if (!saved) SourceScoreUploadResult.PERSIST_FAILED else SourceScoreUploadResult.RATE_LIMITED
            }
            is BatchSendResult.Failed -> {
                val saved = saveUploadState(
                    current.copy(
                        lastAttemptAt = now2,
                        lastSubmittedAt = lastSubmittedAt,
                        lastSubmittedDay = lastSubmittedDay,
                        nextAttemptAt = maxOf(
                            current.nextAttemptAt,
                            now2 + backoffDelay(current.failures, result.retryAfterSeconds, afterSubmission = outcome.submittedAt > 0),
                        ),
                        failures = current.failures + 1,
                        lastError = result.error,
                    ).prune(today2),
                )
                cachedUploadBatch = null
                if (!saved) SourceScoreUploadResult.PERSIST_FAILED else SourceScoreUploadResult.FAILED
            }
            is BatchSendResult.Cancelled,
            is BatchSendResult.StaleMeta,
            is BatchSendResult.PersistFailed,
            -> SourceScoreUploadResult.CANCELLED
        }
    }

    /**
     * Turns upload off. With [withdraw], the days uploaded in the last seven days (including POSTs whose answer was
     * never received) are queued and the key stays until they are gone; without it the key and every queued day are
     * destroyed at once. The upload switch, start day and bookkeeping are committed together; on failure nothing is
     * deleted and false is returned.
     */
    suspend fun disableUpload(withdraw: Boolean): Boolean = uploadLock.withLock {
        cachedUploadBatch = null
        val now = nowMillis()
        val state = uploadState()
        if (!withdraw) {
            val cleared = clearedUploadState(state, now)
            val persisted = saveUploadTransition(enabled = false, since = 0L, state = cleared)
            if (!persisted) return@withLock false
            uploadKeyStore.delete()
            return@withLock true
        }
        val today = SourceScoreDays.today(now)
        val from = today - WITHDRAW_WINDOW_DAYS
        val pending = LinkedHashSet<Long>()
        pending += state.withdrawDays.filter { it >= from }
        pending += state.uploadedDays.filter { it >= from }
        pending += state.attemptedDays.filter { it >= from }
        if (pending.isEmpty()) {
            val cleared = clearedUploadState(state, now)
            val persisted = saveUploadTransition(enabled = false, since = 0L, state = cleared)
            if (!persisted) return@withLock false
            uploadKeyStore.delete()
            return@withLock true
        }
        val spacingUntil = if (state.lastSubmittedAt > 0) {
            state.lastSubmittedAt + MIN_UPLOAD_INTERVAL_MILLIS
        } else {
            0L
        }
        val nextState = state.copy(
            withdrawDays = pending,
            nextAttemptAt = maxOf(state.nextAttemptAt, spacingUntil),
            lastError = null,
        ).prune(today)
        saveUploadTransition(enabled = false, since = 0L, state = nextState)
    }

    /** The worker's single step: one upload day while upload is on, otherwise one withdrawal day. */
    suspend fun processOnce(): SourceScoreUploadResult =
        if (switches().upload) uploadOnce() else withdrawOnce()

    /**
     * Notes that the table has to be emptied, before anyone gets round to it: whatever happens to this process,
     * [isCleanupPending] says so until [sync] has done it, and turning the scores on again does not take it back. Does
     * nothing while scores are on.
     */
    fun markCleanupPending(force: Boolean = false) {
        if (!force && switches().download) return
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

    private fun saveUploadState(state: SourceScoreUploadState?): Boolean =
        persistUploadState(switches().upload, uploadSinceDay(), state)

    private fun saveUploadTransition(
        enabled: Boolean,
        since: Long,
        state: SourceScoreUploadState?,
    ): Boolean = persistUploadState(enabled, since, state)

    private fun persistUploadState(
        enabled: Boolean,
        since: Long,
        state: SourceScoreUploadState?,
    ): Boolean = uploadStateStore?.writeUpload(enabled, since, state?.encode()) ?: true

    private fun readKeyState(): SourceScoreUploadKeyState =
        try {
            uploadKeyStore.read()
        } catch (_: Exception) {
            SourceScoreUploadKeyState.TransientUnavailable
        }

    private fun createKey(): ByteArray? = try {
        uploadKeyStore.getOrCreate()?.takeIf { it.size == SourceScoreCrypto.SECRET_BYTES }
    } catch (_: Exception) {
        null
    }

    private fun hasUploadHistory(state: SourceScoreUploadState): Boolean =
        state.uploadedDays.isNotEmpty() ||
            state.attemptedDays.isNotEmpty() ||
            state.withdrawDays.isNotEmpty()

    private fun keyUnavailable(state: SourceScoreUploadState, now: Long, error: String): SourceScoreUploadResult {
        val saved = saveUploadState(
            state.copy(
                lastAttemptAt = now,
                nextAttemptAt = maxOf(state.nextAttemptAt, now + keyBackoffDelay(state.failures)),
                failures = state.failures + 1,
                lastError = error,
            ),
        )
        return if (saved) SourceScoreUploadResult.KEY_UNAVAILABLE else SourceScoreUploadResult.PERSIST_FAILED
    }

    private fun transientBatchFailure(
        state: SourceScoreUploadState,
        now: Long,
        error: String,
    ): SourceScoreUploadResult {
        val saved = saveUploadState(
            state.copy(
                lastAttemptAt = now,
                nextAttemptAt = maxOf(state.nextAttemptAt, now + backoffDelay(state.failures, null, false)),
                failures = state.failures + 1,
                lastError = error,
            ),
        )
        return if (saved) SourceScoreUploadResult.FAILED else SourceScoreUploadResult.PERSIST_FAILED
    }

    private fun keyBackoffDelay(failures: Int): Long =
        (MIN_BACKOFF_MILLIS shl failures.coerceIn(0, 5)).coerceAtMost(MAX_BACKOFF_MILLIS)

    private fun metaBackoffDelay(failures: Int, retryAfterSeconds: Long?): Long {
        val exponential = keyBackoffDelay(failures)
        val retry = retryAfterSeconds?.coerceAtLeast(1)?.times(1000L) ?: 0L
        return maxOf(exponential, retry)
    }

    /**
     * A POST (or a withdrawal) backoff: the server's Retry-After and exponential backoff, with a six-hour floor once a
     * request was actually submitted so two pseudonyms or operations cannot be linked by timing. Values above 24 hours
     * are preserved, never truncated.
     */
    private fun backoffDelay(failures: Int, retryAfterSeconds: Long?, afterSubmission: Boolean): Long {
        val exponential = (MIN_BACKOFF_MILLIS shl failures.coerceIn(0, 5)).coerceAtMost(MAX_BACKOFF_MILLIS)
        val retry = retryAfterSeconds?.coerceAtLeast(1)?.times(1000L) ?: 0L
        var delay = maxOf(exponential, retry)
        if (afterSubmission) delay = maxOf(delay, MIN_UPLOAD_INTERVAL_MILLIS)
        return delay
    }

    private fun isBackingOff(nextAttemptAt: Long, now: Long): Boolean = nextAttemptAt > now

    /** Six-hour pseudonym spacing; a clock set back keeps the full conservative wait instead of skipping it. */
    private fun inSpacingWindow(timestamp: Long, now: Long): Boolean =
        timestamp > 0 && now < timestamp + MIN_UPLOAD_INTERVAL_MILLIS

    private fun withdrawDelay(): Long =
        WITHDRAW_MIN_INTERVAL_MILLIS + random.nextLong(0, WITHDRAW_RANDOM_EXTRA_MILLIS)

    /**
     * State written when the key and every linkable day set are being cleared. An unexpired submission spacing or
     * Retry-After is kept (with all day sets empty) so a later enable cannot bypass a long server backoff; only when
     * both timestamps are zero/expired is the stored state removed entirely.
     */
    private fun clearedUploadState(state: SourceScoreUploadState, now: Long): SourceScoreUploadState? {
        val lastSubmittedAt = state.lastSubmittedAt.takeIf {
            it > 0 && now < it + MIN_UPLOAD_INTERVAL_MILLIS
        } ?: 0L
        val nextAttemptAt = state.nextAttemptAt.takeIf { it > now } ?: 0L
        if (lastSubmittedAt == 0L && nextAttemptAt == 0L) return null
        return SourceScoreUploadState(
            lastSubmittedAt = lastSubmittedAt,
            lastSubmittedDay = if (lastSubmittedAt > 0) state.lastSubmittedDay else 0L,
            nextAttemptAt = nextAttemptAt,
        )
    }

    /**
     * Only dates older than the seven-day withdrawal window are expired. A day ahead of [today] (a temporary clock
     * rollback) is kept so it can still be uploaded/withdrawn once the clock catches up; candidate selection itself
     * remains strictly limited to days `<= today - 1`.
     */
    private fun SourceScoreUploadState.prune(today: Long): SourceScoreUploadState {
        val from = today - WITHDRAW_WINDOW_DAYS
        return copy(
            uploadedDays = uploadedDays.filterTo(LinkedHashSet()) { it >= from },
            discardedDays = discardedDays.filterTo(LinkedHashSet()) { it >= from },
            attemptedDays = attemptedDays.filterTo(LinkedHashSet()) { it >= from },
            withdrawDays = withdrawDays.filterTo(LinkedHashSet()) { it >= from },
        )
    }

    private fun uploadRegionName(region: SourceScoreRegion): String = region.forUpload().name

    /** Null only for an invalid meta date string; an empty intersection is an empty range, never unbounded. */
    private fun withdrawWindow(meta: SourceScoreMeta, today: Long): LongRange? {
        val metaFrom = SourceScoreDays.parse(meta.withdrawFrom) ?: return null
        val metaTo = SourceScoreDays.parse(meta.withdrawTo) ?: return null
        val from = maxOf(today - WITHDRAW_WINDOW_DAYS, metaFrom)
        val to = minOf(today - 1, metaTo)
        return from..to
    }

    /** Null for an invalid date, an inactive authorization or an empty intersection; never unbounded. */
    private fun uploadWindow(meta: SourceScoreMeta, today: Long, since: Long): LongRange? {
        if (since <= 0) return null
        val metaFrom = SourceScoreDays.parse(meta.uploadFrom) ?: return null
        val metaTo = SourceScoreDays.parse(meta.uploadTo) ?: return null
        val from = maxOf(since, today - UPLOAD_WINDOW_DAYS, metaFrom)
        val to = minOf(today - 1, metaTo)
        return if (from <= to) from..to else null
    }

    private fun validMeta(meta: SourceScoreMeta): Boolean =
        listOf(meta.today, meta.uploadFrom, meta.uploadTo, meta.withdrawFrom, meta.withdrawTo)
            .all { SourceScoreDays.parse(it) != null }

    private fun batchFitsMeta(batch: UploadBatch, meta: SourceScoreMeta, today: Long, since: Long): Boolean {
        val limits = effectiveLimits(meta)
        if (batch.body.isEmpty() || batch.body.size > MAX_BODY_BYTES || batch.body.size > limits.bodyBytes) return false
        if (batch.withdraw) {
            val window = withdrawWindow(meta, today) ?: return false
            return batch.day in window
        }
        val window = uploadWindow(meta, today, since) ?: return false
        if (batch.day !in window) return false
        return batch.rowCount <= limits.rows && batch.sourceCount <= limits.sources
    }

    private sealed interface BatchPreparation {
        data class Ready(val batch: UploadBatch) : BatchPreparation
        data object NoData : BatchPreparation
        data class KeyUnavailable(val error: String) : BatchPreparation
        data class TransientError(val error: String) : BatchPreparation
    }

    private suspend fun prepareBatch(
        now: Long,
        meta: SourceScoreMeta,
        current: SourceScoreSwitches,
        allowCreateKey: Boolean,
    ): BatchPreparation {
        val candidate = when (val lookup = nextUploadCandidate(now, meta, current)) {
            is CandidateLookup.Found -> lookup.candidate
            CandidateLookup.None -> {
                cachedUploadBatch = null
                return BatchPreparation.NoData
            }
            is CandidateLookup.StorageFailed -> {
                cachedUploadBatch = null
                return BatchPreparation.TransientError(lookup.error)
            }
        }
        val state = uploadState()
        val keyResult = when (val key = readKeyState()) {
            is SourceScoreUploadKeyState.Present -> {
                if (key.key.size == SourceScoreCrypto.SECRET_BYTES) {
                    key.key to null
                } else {
                    null to "key_invalid"
                }
            }
            SourceScoreUploadKeyState.NotFound -> when {
                !allowCreateKey -> null to "key_unavailable"
                hasUploadHistory(state) -> null to "key_missing_history"
                else -> createKey()?.let { it to null } ?: (null to "key_unavailable")
            }
            SourceScoreUploadKeyState.TransientUnavailable -> null to "key_temporary"
            SourceScoreUploadKeyState.Corrupted -> when {
                hasUploadHistory(state) -> null to "key_corrupted"
                !allowCreateKey -> null to "key_corrupted"
                else -> {
                    uploadKeyStore.delete()
                    createKey()?.let { it to null } ?: (null to "key_unavailable")
                }
            }
        }
        val secret = keyResult.first ?: return BatchPreparation.KeyUnavailable(keyResult.second ?: "key_unavailable")
        val keyId = SourceScoreCrypto.keyFingerprint(secret)
        val region = uploadRegionName(current.region)
        val today = SourceScoreDays.today(now)
        val dayText = SourceScoreDays.format(candidate.day)
        val rid = SourceScoreCrypto.rid(secret, dayText)
        val limits = effectiveLimits(meta)
        val conditions = BatchConditions(
            day = candidate.day,
            dayText = dayText,
            rid = rid,
            region = region,
            adult = current.adult,
            since = uploadSinceDay(),
            today = today,
            generation = uploadGeneration.value,
            keyId = keyId,
            rowsFingerprint = candidate.rowsFingerprint,
            maxBodyBytes = limits.bodyBytes,
            maxRows = limits.rows,
            maxSources = limits.sources,
            withdraw = false,
        )
        cachedUploadBatch?.takeIf { it.conditions == conditions }?.let { return BatchPreparation.Ready(it) }
        val body = candidate.render(rid, region).encodeToByteArray()
        if (body.isEmpty() || body.size > MAX_BODY_BYTES || body.size > limits.bodyBytes) {
            cachedUploadBatch = null
            return BatchPreparation.NoData
        }
        val batch = UploadBatch(
            day = candidate.day,
            dayText = dayText,
            rid = rid,
            region = region,
            body = body,
            keyId = keyId,
            conditions = conditions,
            withdraw = false,
            rowCount = candidate.rowCount,
            sourceCount = candidate.sourceCount,
            requestCount = candidate.requestCount,
        )
        cachedUploadBatch = batch
        return BatchPreparation.Ready(batch)
    }

    private data class UploadAuth(
        val generation: Long,
        val upload: Boolean,
        val adult: Boolean,
        val region: String,
        val since: Long,
        val today: Long,
        val day: Long,
    )

    /**
     * Every suspending check and query belongs here, before PoW and before the final synchronous admission: the state,
     * switches, the probe rows and their effective-adult snapshot/fingerprint.
     */
    private suspend fun precheckUploadPost(
        batch: UploadBatch,
        meta: SourceScoreMeta,
        auth: UploadAuth,
    ): List<SnapshotProbeRow>? {
        val current = switches()
        val state = uploadState()
        val limits = effectiveLimits(meta)
        val today = SourceScoreDays.today(nowMillis())
        val window = uploadWindow(meta, today, auth.since) ?: return null
        val authValid = current.upload &&
            uploadPostAdmissionOpen() &&
            uploadGeneration.value == auth.generation &&
            current.adult == auth.adult &&
            uploadRegionName(current.region) == auth.region &&
            uploadSinceDay() == auth.since &&
            today == auth.today &&
            !batch.withdraw &&
            batch.body.isNotEmpty() &&
            batch.body.size <= MAX_BODY_BYTES &&
            batch.body.size <= limits.bodyBytes &&
            batch.rowCount <= limits.rows &&
            batch.sourceCount <= limits.sources &&
            batch.day in window &&
            batch.day !in state.uploadedDays &&
            batch.day !in state.discardedDays
        if (!authValid) return null
        val rows = try {
            probes.findSince(batch.day)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
        val snapshot = snapshotRows(rows)
        val fingerprint = fingerprint(eligibleSnapshotRows(snapshot, batch.day, auth.adult))
        if (fingerprint.isEmpty() || fingerprint != batch.conditions.rowsFingerprint) return null
        return snapshot
    }

    private fun precheckWithdrawPost(batch: UploadBatch, meta: SourceScoreMeta, auth: UploadAuth): Boolean {
        val current = switches()
        val state = uploadState()
        val limits = effectiveLimits(meta)
        val today = SourceScoreDays.today(nowMillis())
        val window = withdrawWindow(meta, today) ?: return false
        if (current.upload ||
            uploadGeneration.value != auth.generation ||
            uploadRegionName(current.region) != auth.region ||
            uploadSinceDay() != auth.since ||
            today != auth.today ||
            !batch.withdraw ||
            batch.body.isEmpty() ||
            batch.body.size > MAX_BODY_BYTES ||
            batch.body.size > limits.bodyBytes ||
            batch.day !in window ||
            batch.day !in state.withdrawDays
        ) {
            return false
        }
        val keyNow = readKeyState()
        return keyNow is SourceScoreUploadKeyState.Present &&
            keyNow.key.size == SourceScoreCrypto.SECRET_BYTES &&
            SourceScoreCrypto.keyFingerprint(keyNow.key) == batch.keyId
    }

    /**
     * Synchronous final admission for an upload POST, serialized with [invalidateUploadAuthorization] and with the
     * pre-POST persistence of the possibly-submitted day. No suspending call may happen between this check and
     * `api.postProbes`.
     */
    private sealed interface AdmitResult {
        data class Admitted(val sentAt: Long) : AdmitResult
        data object Rejected : AdmitResult
        data object PersistFailed : AdmitResult
    }

    private fun admitUploadPost(
        batch: UploadBatch,
        meta: SourceScoreMeta,
        auth: UploadAuth,
        snapshot: List<SnapshotProbeRow>,
    ): AdmitResult {
        val sentAt = nowMillis()
        val limits = effectiveLimits(meta)
        val today = SourceScoreDays.today(sentAt)
        val current = switches()
        val state = uploadState()
        val window = uploadWindow(meta, today, auth.since) ?: return AdmitResult.Rejected
        val effectiveAdultUnchanged = snapshot.all { row ->
            row.effectiveAdult == (row.recordedAdult || currentAdultSource(row.source))
        }
        val authValid = current.upload &&
            uploadGeneration.value == auth.generation &&
            current.adult == auth.adult &&
            uploadRegionName(current.region) == auth.region &&
            uploadSinceDay() == auth.since &&
            today == auth.today &&
            !batch.withdraw &&
            batch.body.isNotEmpty() &&
            batch.body.size <= MAX_BODY_BYTES &&
            batch.body.size <= limits.bodyBytes &&
            batch.rowCount <= limits.rows &&
            batch.sourceCount <= limits.sources &&
            batch.day in window &&
            batch.day !in state.uploadedDays &&
            batch.day !in state.discardedDays &&
            effectiveAdultUnchanged
        if (!authValid) return AdmitResult.Rejected
        val updatedState = state.copy(
            lastSubmittedAt = sentAt,
            lastSubmittedDay = batch.day,
            attemptedDays = state.attemptedDays + batch.day,
        )
        val persisted = persistUploadState(
            enabled = current.upload,
            since = uploadSinceDay(),
            state = updatedState,
        )
        if (!persisted) return AdmitResult.PersistFailed
        // A close-upload entry point runs lock-free, so it may have revoked between the check above and the
        // persistence of this admission. Re-check before returning: a revoked admission must not leave the device.
        if (!uploadPostAdmissionOpen() || uploadGeneration.value != auth.generation) return AdmitResult.Rejected
        return AdmitResult.Admitted(sentAt)
    }

    /** Synchronous final admission for a withdrawal POST; records the submitted time before the request leaves. */
    private fun admitWithdrawPost(batch: UploadBatch, meta: SourceScoreMeta, auth: UploadAuth): AdmitResult {
        val sentAt = nowMillis()
        val limits = effectiveLimits(meta)
        val today = SourceScoreDays.today(sentAt)
        val current = switches()
        val state = uploadState()
        val window = withdrawWindow(meta, today) ?: return AdmitResult.Rejected
        val keyNow = readKeyState()
        val keyMatches = keyNow is SourceScoreUploadKeyState.Present &&
            keyNow.key.size == SourceScoreCrypto.SECRET_BYTES &&
            SourceScoreCrypto.keyFingerprint(keyNow.key) == batch.keyId
        val authValid = !current.upload &&
            uploadGeneration.value == auth.generation &&
            uploadRegionName(current.region) == auth.region &&
            uploadSinceDay() == auth.since &&
            today == auth.today &&
            batch.withdraw &&
            batch.body.isNotEmpty() &&
            batch.body.size <= MAX_BODY_BYTES &&
            batch.body.size <= limits.bodyBytes &&
            batch.day in window &&
            batch.day in state.withdrawDays &&
            keyMatches
        if (!authValid) return AdmitResult.Rejected
        val updatedState = state.copy(
            lastSubmittedAt = sentAt,
            lastSubmittedDay = batch.day,
        )
        val persisted = persistUploadState(
            enabled = false,
            since = uploadSinceDay(),
            state = updatedState,
        )
        return if (persisted) AdmitResult.Admitted(sentAt) else AdmitResult.PersistFailed
    }

    private sealed interface CandidateLookup {
        data class Found(val candidate: UploadCandidate) : CandidateLookup
        data object None : CandidateLookup
        data class StorageFailed(val error: String) : CandidateLookup
    }

    private suspend fun nextCandidate(
        now: Long,
        meta: SourceScoreMeta,
        current: SourceScoreSwitches,
    ): CandidateLookup {
        val today = SourceScoreDays.today(now)
        val window = uploadWindow(meta, today, uploadSinceDay()) ?: return CandidateLookup.None
        val from = window.first
        val to = window.last
        val state = uploadState()
        val rows = try {
            probes.findSince(from)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return CandidateLookup.StorageFailed("probe_storage")
        }
        // One immutable snapshot for filtering, fingerprinting, JSON rendering and the final send check.
        val snapshot = snapshotRows(rows)
        val byDay = snapshot.asSequence()
            .filter { it.day in from..to && it.day !in state.uploadedDays && it.day !in state.discardedDays }
            .groupBy { it.day }
        val limits = effectiveLimits(meta)
        for (day in from..to) {
            val dayRows = byDay[day] ?: continue
            buildCandidate(day, dayRows, current.adult, uploadRegionName(current.region), limits)?.let {
                return CandidateLookup.Found(it)
            }
        }
        return CandidateLookup.None
    }

    private suspend fun nextUploadCandidate(
        now: Long,
        meta: SourceScoreMeta,
        current: SourceScoreSwitches,
    ): CandidateLookup =
        nextCandidate(now, meta, current)

    private fun effectiveLimits(meta: SourceScoreMeta): UploadLimits = UploadLimits(
        bodyBytes = minOf(MAX_BODY_BYTES, meta.limits.bodyBytes),
        rows = minOf(MAX_ROWS, meta.limits.rows),
        sources = minOf(MAX_SOURCES, meta.limits.sources),
    )

    /** A probe row frozen with the effective adult flag (recorded NSFW or a current override) for one operation. */
    private data class SnapshotProbeRow(
        val day: Long,
        val source: String,
        val medium: String,
        val op: String,
        val recordedAdult: Boolean,
        val effectiveAdult: Boolean,
        val ok: Int,
        val fail: Int,
        val empty: Int,
        val challenge: Int,
        val latencyHistogram: String,
    )

    private fun snapshotRows(rows: List<SourceProbeEntity>): List<SnapshotProbeRow> =
        rows.map { row ->
            SnapshotProbeRow(
                day = row.day,
                source = row.source,
                medium = row.medium,
                op = row.op,
                recordedAdult = row.isAdult,
                effectiveAdult = row.isAdult || currentAdultSource(row.source),
                ok = row.ok,
                fail = row.fail,
                empty = row.empty,
                challenge = row.challenge,
                latencyHistogram = row.latencyHistogram,
            )
        }

    private fun eligibleSnapshotRows(
        rows: List<SnapshotProbeRow>,
        day: Long,
        allowAdult: Boolean,
    ): List<SnapshotProbeRow> = rows.asSequence()
        .filter { row ->
            if (row.day != day) return@filter false
            SourceScoreEligibility.isEligible(row.source) &&
                SourceMedium.ofWire(row.medium) != null &&
                SourceOp.ofWire(row.op) != null &&
                (!row.effectiveAdult || allowAdult)
        }
        .sortedWith(compareBy<SnapshotProbeRow> { it.source }.thenBy { it.medium }.thenBy { it.op })
        .toList()

    private fun fingerprint(rows: List<SnapshotProbeRow>): String = rows.joinToString("\u0000") { row ->
        "${row.source}|${row.medium}|${row.op}|${row.effectiveAdult}|${row.ok}|${row.fail}|${row.empty}|" +
            "${row.challenge}|${row.latencyHistogram}"
    }

    private fun buildCandidate(
        day: Long,
        rows: List<SnapshotProbeRow>,
        allowAdult: Boolean,
        region: String,
        limits: UploadLimits,
    ): UploadCandidate? {
        val eligible = eligibleSnapshotRows(rows, day, allowAdult)
        val rowsFingerprint = fingerprint(eligible)
        val iterator = eligible.iterator()
        val headerBytes = headerBytes(day, region)
        var bytes = headerBytes
        val selected = ArrayList<String>()
        val sources = HashSet<String>()
        var requestCount = 0L
        while (iterator.hasNext()) {
            if (selected.size >= limits.rows) break
            val row = iterator.next()
            if (row.source !in sources && sources.size >= limits.sources) break
            val json = rowJson(row) ?: continue
            val separator = if (selected.isEmpty()) 0 else 1
            val size = json.encodeToByteArray().size
            if (bytes + separator + size > limits.bodyBytes) break
            selected += json
            sources += row.source
            bytes += separator + size
            requestCount += rowRequestCount(row)
        }
        return if (selected.isEmpty()) {
            null
        } else {
            UploadCandidate(day, selected, rowsFingerprint, selected.size, sources.size, requestCount)
        }
    }

    /** Requests represented by one JSON probe row after the same 500-per-counter clamp used by [rowJson]. */
    private fun rowRequestCount(row: SnapshotProbeRow): Long {
        val ok = row.ok.coerceIn(0, MAX_COUNT)
        val fail = row.fail.coerceIn(0, MAX_COUNT)
        val challenge = row.challenge.coerceIn(0, MAX_COUNT)
        val total = ok.toLong() + fail.toLong() + challenge.toLong()
        return if (total > 0L) total else 0L
    }

    private fun headerBytes(day: Long, region: String): Int {
        val header = "{\"v\":1,\"day\":\"${SourceScoreDays.format(day)}\",\"rid\":\"${"0".repeat(32)}\"," +
            "\"region\":\"$region\",\"probes\":["
        return header.encodeToByteArray().size + 2 // closing ]}
    }

    private fun rowJson(row: SnapshotProbeRow): String? {
        val medium = SourceMedium.ofWire(row.medium) ?: return null
        val op = SourceOp.ofWire(row.op) ?: return null
        val ok = row.ok.coerceIn(0, MAX_COUNT)
        val fail = row.fail.coerceIn(0, MAX_COUNT)
        val challenge = row.challenge.coerceIn(0, MAX_COUNT)
        val empty = row.empty.coerceIn(0, ok)
        if (ok.toLong() + fail.toLong() + challenge.toLong() == 0L) return null
        val histogram = LatencyHistogram.decode(row.latencyHistogram)
        val p50 = if (ok > 0) histogram.p50?.coerceIn(MIN_LATENCY_MS, MAX_LATENCY_MS) else null
        val p90 = p50?.let { histogram.p90?.coerceIn(MIN_LATENCY_MS, MAX_LATENCY_MS)?.coerceAtLeast(it) }
        return buildString {
            append("{\"source\":\"").append(row.source)
            append("\",\"medium\":\"").append(medium.wire)
            append("\",\"op\":\"").append(op.wire).append('"')
            if (row.effectiveAdult) append(",\"adult\":true")
            append(",\"ok\":").append(ok)
            append(",\"fail\":").append(fail)
            append(",\"empty\":").append(empty)
            append(",\"challenge\":").append(challenge)
            if (p50 != null) {
                append(",\"p50_ms\":").append(p50)
                if (p90 != null) append(",\"p90_ms\":").append(p90)
            }
            append('}')
        }
    }

    private fun withdrawBody(day: Long, rid: String, region: String): ByteArray =
        "{\"v\":1,\"day\":\"${SourceScoreDays.format(day)}\",\"rid\":\"$rid\",\"region\":\"$region\",\"probes\":[]}"
            .encodeToByteArray()

    private sealed interface BatchSendResult {
        data object Accepted : BatchSendResult
        data object Rejected : BatchSendResult
        data object Cancelled : BatchSendResult
        data object PersistFailed : BatchSendResult
        data class RateLimited(val retryAfterSeconds: Long?, val error: String?) : BatchSendResult
        data class Failed(val retryAfterSeconds: Long?, val error: String?) : BatchSendResult
        data class StaleMeta(val meta: SourceScoreMeta) : BatchSendResult
    }

    private sealed interface PostOutcome {
        data object Cancelled : PostOutcome
        data object PersistFailed : PostOutcome
        data class Sent(val attempt: PostAttempt) : PostOutcome
    }

    private data class MetaFetch(
        val meta: SourceScoreMeta?,
        val error: String?,
        val retryAfterSeconds: Long? = null,
        val rateLimited: Boolean = false,
    )

    private data class SendOutcome(
        val result: BatchSendResult,
        val submittedAt: Long = 0,
        val receivedAt: Long = 0,
    )

    private data class PostAttempt(
        val response: SourceScoreUploadResponse,
        val sentAt: Long,
        val receivedAt: Long,
    )

    private suspend fun sendBatch(
        batch: UploadBatch,
        meta: SourceScoreMeta,
        auth: UploadAuth,
        allowPowRefresh: Boolean,
    ): SendOutcome {
        val first = when (val firstOutcome = postOnce(batch, meta, auth)) {
            PostOutcome.Cancelled -> return SendOutcome(BatchSendResult.Cancelled)
            PostOutcome.PersistFailed -> return SendOutcome(BatchSendResult.PersistFailed)
            is PostOutcome.Sent -> firstOutcome.attempt
        }
        var submission = first
        var response = first.response
        if (response is SourceScoreUploadResponse.PowRefused) {
            if (!allowPowRefresh) {
                return SendOutcome(BatchSendResult.Rejected, submission.sentAt, nowMillis())
            }
            val refreshed = fetchMetaDetailed(force = true)
            val newMeta = refreshed.meta
            if (newMeta == null) {
                return SendOutcome(
                    result = BatchSendResult.Failed(refreshed.retryAfterSeconds, refreshed.error ?: "meta_unavailable"),
                    submittedAt = submission.sentAt,
                    receivedAt = nowMillis(),
                )
            }
            val checkedAt = nowMillis()
            if (!batchFitsMeta(batch, newMeta, SourceScoreDays.today(checkedAt), auth.since)) {
                return SendOutcome(BatchSendResult.StaleMeta(newMeta), submission.sentAt, checkedAt)
            }
            val second = when (val secondOutcome = postOnce(batch, newMeta, auth)) {
                PostOutcome.Cancelled ->
                    return SendOutcome(BatchSendResult.Cancelled, submission.sentAt, nowMillis())
                PostOutcome.PersistFailed ->
                    return SendOutcome(BatchSendResult.PersistFailed, submission.sentAt, nowMillis())
                is PostOutcome.Sent -> secondOutcome.attempt
            }
            submission = second
            response = second.response
            if (response is SourceScoreUploadResponse.PowRefused) {
                return SendOutcome(BatchSendResult.Rejected, submission.sentAt, nowMillis())
            }
        }
        val receivedAt = nowMillis()
        val result = when (response) {
            is SourceScoreUploadResponse.Accepted -> BatchSendResult.Accepted
            is SourceScoreUploadResponse.Rejected -> BatchSendResult.Rejected
            is SourceScoreUploadResponse.PowRefused -> BatchSendResult.Rejected
            is SourceScoreUploadResponse.RateLimited ->
                BatchSendResult.RateLimited(response.retryAfterSeconds, response.error)
            is SourceScoreUploadResponse.Unavailable ->
                BatchSendResult.Failed(response.retryAfterSeconds, "unavailable")
            is SourceScoreUploadResponse.HttpError ->
                BatchSendResult.Failed(null, "http_${response.status}")
            is SourceScoreUploadResponse.NetworkError ->
                BatchSendResult.Failed(null, "network")
        }
        return SendOutcome(result, submission.sentAt, receivedAt)
    }

    private suspend fun postOnce(
        batch: UploadBatch,
        meta: SourceScoreMeta,
        auth: UploadAuth,
    ): PostOutcome {
        val snapshot = if (batch.withdraw) {
            if (!precheckWithdrawPost(batch, meta, auth)) return PostOutcome.Cancelled
            null
        } else {
            precheckUploadPost(batch, meta, auth) ?: return PostOutcome.Cancelled
        }
        val nonce = SourceScoreCrypto.pow(batch.dayText, batch.rid, batch.body, meta.powBits)
        val context = currentCoroutineContext()
        context.ensureActive()
        // Final synchronous admission, serialized with invalidateUploadAuthorization(). No suspension between this
        // block and api.postProbes(); an in-flight revocation can only invalidate a later request.
        val admission = authLock.withLock {
            if (!context.isActive) return PostOutcome.Cancelled
            if (batch.withdraw) {
                admitWithdrawPost(batch, meta, auth)
            } else {
                admitUploadPost(batch, meta, auth, snapshot!!)
            }
        }
        val sentAt = when (admission) {
            is AdmitResult.Admitted -> admission.sentAt
            AdmitResult.Rejected -> return PostOutcome.Cancelled
            AdmitResult.PersistFailed -> return PostOutcome.PersistFailed
        }
        val response = api.postProbes(batch.body, nonce)
        val receivedAt = nowMillis()
        return PostOutcome.Sent(PostAttempt(response, sentAt, receivedAt))
    }

    private suspend fun fetchMetaDetailed(force: Boolean): MetaFetch =
        when (val result = api.meta(forceRefresh = force)) {
            is SourceScoreMetaResponse.Ok -> if (validMeta(result.meta)) {
                MetaFetch(result.meta, null)
            } else {
                MetaFetch(null, "meta_malformed")
            }
            SourceScoreMetaResponse.Malformed -> MetaFetch(null, "meta_malformed")
            is SourceScoreMetaResponse.HttpError -> MetaFetch(
                meta = null,
                error = if (result.status == 429) "meta_rate_limited" else "meta_${result.status}",
                retryAfterSeconds = result.retryAfterSeconds,
                rateLimited = result.status == 429,
            )
            is SourceScoreMetaResponse.NetworkError -> MetaFetch(null, "meta_network")
        }

    private data class UploadLimits(val bodyBytes: Int, val rows: Int, val sources: Int)

    private data class BatchConditions(
        val day: Long,
        val dayText: String,
        val rid: String,
        val region: String,
        val adult: Boolean,
        val since: Long,
        val today: Long,
        val generation: Long,
        val keyId: String,
        val rowsFingerprint: String?,
        val maxBodyBytes: Int,
        val maxRows: Int,
        val maxSources: Int,
        val withdraw: Boolean,
    )

    private class UploadBatch(
        val day: Long,
        val dayText: String,
        val rid: String,
        val region: String,
        val body: ByteArray,
        val keyId: String,
        val conditions: BatchConditions,
        val withdraw: Boolean,
        val rowCount: Int,
        val sourceCount: Int,
        val requestCount: Long,
    )

    private class UploadCandidate(
        val day: Long,
        private val rows: List<String>,
        val rowsFingerprint: String,
        val rowCount: Int,
        val sourceCount: Int,
        val requestCount: Long,
    ) {
        fun render(rid: String, region: String): String = buildString {
            append("{\"v\":1,\"day\":\"").append(SourceScoreDays.format(day))
            append("\",\"rid\":\"").append(rid)
            append("\",\"region\":\"").append(region)
            append("\",\"probes\":[")
            rows.forEachIndexed { index, row ->
                if (index > 0) append(',')
                append(row)
            }
            append("]}")
        }
    }

    private companion object {
        /** Without a generation time the rows count for nothing, even if scores are turned on again before they are gone. */
        val CLEANUP_PENDING_STATE = SourceScoreSyncState(isCleanupPending = true).encode()

        const val CHECK_INTERVAL_MILLIS = 24 * 60 * 60 * 1000L
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        const val MIN_BACKOFF_MILLIS = 60 * 60 * 1000L
        const val MAX_BACKOFF_MILLIS = 24 * 60 * 60 * 1000L
        const val MIN_UPLOAD_INTERVAL_MILLIS = 6 * 60 * 60 * 1000L
        const val WITHDRAW_MIN_INTERVAL_MILLIS = 6 * 60 * 60 * 1000L
        const val WITHDRAW_RANDOM_EXTRA_MILLIS = 6 * 60 * 60 * 1000L

        const val UPLOAD_WINDOW_DAYS = 3L
        const val WITHDRAW_WINDOW_DAYS = 7L
        const val MAX_ROWS = 256
        const val MAX_SOURCES = 128
        const val MAX_COUNT = 500
        const val MAX_BODY_BYTES = 64 * 1024
        const val MIN_LATENCY_MS = 50L
        const val MAX_LATENCY_MS = 120_000L
    }
}
