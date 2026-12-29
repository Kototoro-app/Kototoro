package org.skepsun.kototoro.sourcescore

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadPreview
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion

/** Why upload cannot be enabled right now. */
enum class SourceScoreUploadBlocker {
    NONE,
    PURE,
    WITHDRAW_PENDING,
    KEY_UNAVAILABLE,
}

/** A switch/withdrawal transition that could not be persisted, reported to the settings page. */
enum class SourceScoreUploadError {
    ENABLE_NOT_SAVED,
    DISABLE_NOT_SAVED,
    WITHDRAW_NOT_SAVED,
}

/**
 * Changes the score switches and carries out what follows from them. That work belongs to the process, not to the
 * settings page: turning the download off and leaving at once must still remove what was downloaded.
 *
 * Upload and download transitions are enqueued into single-consumer FIFO channels drained by a background
 * `Dispatchers.IO` coroutine. Callers only enqueue, so a UI click never touches the key store, synchronous preference
 * commits or upload locks; the order in which user intents arrive is the order in which they are applied.
 */
@Singleton
class SourceScoreControl internal constructor(
    private val settings: AppSettings,
    private val service: SourceScoreService,
    private val ranker: SourceScoreRanker,
    private val recorder: SourceProbeRecorder,
    private val scheduler: SourceScoreWorker.Scheduler,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {

    @Inject
    constructor(
        settings: AppSettings,
        service: SourceScoreService,
        ranker: SourceScoreRanker,
        recorder: SourceProbeRecorder,
        scheduler: SourceScoreWorker.Scheduler,
    ) : this(settings, service, ranker, recorder, scheduler, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private interface QueuedCommand {
        val done: CompletableDeferred<Unit>
        fun releaseResources() {}
    }

    private class UploadCommand(
        val enabled: Boolean,
        val withdraw: Boolean,
        val sequence: Long,
        override val done: CompletableDeferred<Unit>,
        private val releaseRevocation: (() -> Unit)? = null,
    ) : QueuedCommand {
        private val released = AtomicBoolean(false)

        override fun releaseResources() {
            if (releaseRevocation != null && released.compareAndSet(false, true)) {
                releaseRevocation.invoke()
            }
        }
    }

    private data class DownloadCommand(
        val enabled: Boolean,
        override val done: CompletableDeferred<Unit>,
    ) : QueuedCommand

    /**
     * An ordered command queue with one consumer at a time. Commands are accepted with a non-blocking send; the
     * consumer always runs on [dispatcher] (IO) and exits once the queue is empty, so no long-lived worker is left
     * behind in tests or short-lived scopes.
     *
     * All queue and consumer bookkeeping lives in one short [queueLock] critical section; IO, key-store work and
     * suspending handlers never run under it. A producer only starts a consumer after releasing the lock, and an
     * empty consumer clears [consumerActive] under the same lock, so a concurrent enqueue can never miss its wakeup.
     */
    private class CommandQueue<T : QueuedCommand>(
        private val scope: CoroutineScope,
        private val dispatcher: CoroutineDispatcher,
        private val handle: suspend (T) -> Unit,
    ) {
        private val queueLock = Any()
        private val commands = ArrayDeque<T>()
        private var consumerActive = false

        fun trySend(command: T): Boolean {
            var accepted = false
            var startConsumer = false
            synchronized(queueLock) {
                if (scope.isActive) {
                    commands.addLast(command)
                    accepted = true
                    if (!consumerActive) {
                        consumerActive = true
                        startConsumer = true
                    }
                }
            }
            if (!accepted) {
                finishCommand(command)
                return false
            }
            return if (startConsumer) launchConsumer() else true
        }

        private fun launchConsumer(): Boolean {
            val job = try {
                scope.launch(dispatcher) { drain() }
            } catch (_: Throwable) {
                terminatePending()
                return false
            }
            job.invokeOnCompletion { cause ->
                if (cause != null) terminatePending()
            }
            return true
        }

        private suspend fun drain() {
            while (true) {
                if (!scope.isActive) {
                    terminatePending()
                    return
                }
                val command = synchronized(queueLock) {
                    val next = commands.removeFirstOrNull()
                    if (next == null) {
                        consumerActive = false
                        return
                    }
                    next
                }
                try {
                    handle(command)
                } catch (error: CancellationException) {
                    if (!scope.isActive) {
                        terminatePending()
                        return
                    }
                    // A single command was cancelled while the owning scope stays alive: swallow it and keep
                    // consuming, so later withdrawal/cleanup intents are never dropped.
                } catch (_: Throwable) {
                    // One failed transition must not stop the later user intents from being consumed.
                } finally {
                    finishCommand(command)
                }
                if (!scope.isActive) {
                    terminatePending()
                    return
                }
            }
        }

        private fun terminatePending() {
            val pending = synchronized(queueLock) {
                consumerActive = false
                if (commands.isEmpty()) {
                    emptyList()
                } else {
                    commands.toList().also { commands.clear() }
                }
            }
            pending.forEach(::finishCommand)
        }

        private fun finishCommand(command: T) {
            runCatching { command.releaseResources() }
            command.done.complete(Unit)
        }
    }

    /** One upload state transition at a time. */
    private val uploadOps = Mutex()
    private val uploadOpCounter = AtomicLong(0)
    private val latestUploadOp = AtomicLong(0)

    /** Kept true while an explicit withdrawal request has not been durably written; blocks every later enable. */
    private val _pendingWithdrawIntent = MutableStateFlow(false)
    val pendingWithdrawIntent: StateFlow<Boolean> = _pendingWithdrawIntent.asStateFlow()

    private val _uploadError = MutableStateFlow<SourceScoreUploadError?>(null)
    val uploadError: StateFlow<SourceScoreUploadError?> = _uploadError.asStateFlow()

    private val uploadQueue = CommandQueue<UploadCommand>(scope, Dispatchers.IO) { handleUploadCommand(it) }
    private val downloadQueue = CommandQueue<DownloadCommand>(scope, Dispatchers.IO) { handleDownloadCommand(it) }

    /** Entering a page that shows scores: refresh the board and ask for a background check. */
    fun onPageOpened(): Job = scope.launch(Dispatchers.IO) {
        runCatching { scheduler.enqueue() }
        runCatchingCancellable { ranker.refresh() }
    }

    fun setDownloadEnabled(enabled: Boolean): Job {
        settings.isSourceScoreDownloadEnabled = enabled
        if (!enabled) ranker.dropCommunity()
        val done = CompletableDeferred<Unit>()
        downloadQueue.trySend(DownloadCommand(enabled, done))
        return done
    }

    fun setAdultEnabled(enabled: Boolean): Job {
        val changed = settings.isSourceScoreAdultEnabled != enabled
        settings.isSourceScoreAdultEnabled = enabled
        if (!enabled) ranker.dropCommunity()
        return scope.launch(Dispatchers.IO) {
            if (changed) {
                // Adult/privacy conditions changed: abort any prepared or in-flight upload before it can be sent.
                runCatching { service.invalidateUploadAuthorization() }
                runCatching { scheduler.onUploadPrivacyChanged() }
            }
            runCatchingCancellable { ranker.refresh() }
        }
    }

    fun setRegion(region: SourceScoreRegion): Job? {
        if (settings.sourceScoreRegion == region) return null
        settings.sourceScoreRegion = region
        ranker.dropCommunity()
        return scope.launch(Dispatchers.IO) {
            runCatching { service.invalidateUploadAuthorization() }
            if (settings.isSourceScoreUploadEnabled) runCatching { scheduler.onUploadPrivacyChanged() }
            if (settings.isSourceScoreDownloadEnabled) {
                runCatchingCancellable { service.sync(force = true) }
                runCatching { scheduler.enqueue() }
            }
            runCatchingCancellable { ranker.refresh() }
        }
    }

    /** Whether enabling voluntary upload is possible right now (never in Pure; no pending withdrawal; key usable). */
    fun uploadEnableBlocker(): SourceScoreUploadBlocker = when {
        !SourceScoreFeature.isAvailable -> SourceScoreUploadBlocker.PURE
        _pendingWithdrawIntent.value ||
            runCatching { service.hasWithdrawalPending(nowMillis()) }.getOrDefault(false) ->
            SourceScoreUploadBlocker.WITHDRAW_PENDING
        !runCatching { service.isUploadKeyAvailable() }.getOrDefault(false) ->
            SourceScoreUploadBlocker.KEY_UNAVAILABLE
        else -> SourceScoreUploadBlocker.NONE
    }

    fun canEnableUpload(): Boolean = uploadEnableBlocker() == SourceScoreUploadBlocker.NONE

    /** Remaining days still queued for withdrawal, for the settings page and the enable blocker. */
    fun pendingWithdrawDays(): Set<Long> = runCatching { service.pendingWithdrawDays(nowMillis()) }.getOrDefault(emptySet())

    /** Consumes and clears the latest switch/withdrawal persistence failure for a one-shot UI message. */
    fun consumeUploadFailure(): SourceScoreUploadError? = _uploadError.value.also { _uploadError.value = null }

    /**
     * Turns voluntary upload on or off. Enabling refuses when the platform key store cannot seal a secret, when a
     * withdrawal is still pending (or an explicit withdrawal request could not be persisted yet), or when writing the
     * preferences fails; the first upload day is always the next full UTC day (including after turning off and on
     * again the same day). Turning off either queues the last seven uploaded days (and any POST whose answer was never
     * received) for withdrawal or destroys the key at once.
     *
     * Every transition is enqueued and executed on the single `Dispatchers.IO` consumer in call order, so a later
     * enable always runs after the withdrawal transition it was preceded by. An explicit withdrawal request is
     * mandatory and is never skipped because a newer operation sequence appeared; a later enable sees the persisted
     * queue or the still-pending withdrawal intent and is refused.
     */
    fun setUploadEnabled(enabled: Boolean, withdraw: Boolean = false): Job {
        val done = CompletableDeferred<Unit>()
        val releaseRevocation: (() -> Unit)? = if (!enabled) {
            if (withdraw) {
                _pendingWithdrawIntent.value = true
                service.setUploadWithdrawIntentPending(true)
            }
            // Synchronous, lock-free revocation on the calling thread before the command is queued: even if the IO
            // consumer is busy or not scheduled yet, no existing or newly started worker can pass final POST admission.
            service.beginUploadRevocation()
            val release: () -> Unit = { service.endUploadRevocation() }
            release
        } else {
            null
        }
        val sequence = uploadOpCounter.incrementAndGet()
        latestUploadOp.set(sequence)
        uploadQueue.trySend(UploadCommand(enabled, withdraw, sequence, done, releaseRevocation))
        return done
    }

    private suspend fun handleUploadCommand(command: UploadCommand) {
        try {
            if (!command.enabled) {
                runCatching { scheduler.cancelUpload() }
            }
            uploadOps.withLock {
                if (command.enabled) {
                    if (latestUploadOp.get() != command.sequence) return@withLock
                    enableUploadLocked(command.sequence)
                } else if (command.withdraw) {
                    // An accepted withdrawal intent is a mandatory state transition, never superseded by a later on.
                    disableUploadLocked(withdraw = true)
                } else {
                    if (latestUploadOp.get() != command.sequence) return@withLock
                    disableUploadLocked(withdraw = false)
                }
            }
        } finally {
            // The persistence attempt (success or rollback) is complete: release the synchronous revocation gate.
            command.releaseResources()
        }
    }

    private suspend fun handleDownloadCommand(command: DownloadCommand) {
        if (!command.enabled) {
            // Written down first: if the process ends here, the next start still finds the table to empty.
            runCatching { service.markCleanupPending(force = true) }
        }
        runCatchingCancellable { service.sync(force = true) }
        runCatching { scheduler.enqueue() }
        runCatchingCancellable { ranker.refresh() }
    }

    private suspend fun enableUploadLocked(sequence: Long) {
        if (!SourceScoreFeature.isAvailable) return
        if (_pendingWithdrawIntent.value) return
        if (runCatching { service.hasWithdrawalPending(nowMillis()) }.getOrDefault(false)) return
        val wasEnabled = runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)
        val ready = runCatchingCancellable { service.prepareUpload() }.getOrDefault(false)
        if (!ready) return
        // A newer off (or another on) arrived while the key was being prepared: let that one decide.
        if (latestUploadOp.get() != sequence) return
        if (_pendingWithdrawIntent.value) return
        val since = SourceScoreDays.today(nowMillis()) + 1
        val committed = runCatching { settings.updateSourceScoreUpload(enabled = true, since = since) }.getOrDefault(false)
        if (!committed) {
            // Never report enabled when persistence failed; drop a key newly created for this attempt only.
            if (!wasEnabled) runCatchingCancellable { service.discardNewUploadKey() }
            _uploadError.value = SourceScoreUploadError.ENABLE_NOT_SAVED
            return
        }
        _uploadError.value = null
        runCatching { service.invalidateUploadAuthorization() }
        runCatching { scheduler.onUploadSwitched() }
    }

    private suspend fun disableUploadLocked(withdraw: Boolean) {
        val disabled = runCatchingCancellable { service.disableUpload(withdraw) }.getOrDefault(false)
        if (!disabled) {
            _uploadError.value = if (withdraw) {
                SourceScoreUploadError.WITHDRAW_NOT_SAVED
            } else {
                SourceScoreUploadError.DISABLE_NOT_SAVED
            }
            return
        }
        // The upload state store normally commits switch + start day + state together; only hosts without one still
        // need the switch written to their settings (seen in lightweight test service constructions).
        if (runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)) {
            val committed = runCatching { settings.updateSourceScoreUpload(enabled = false, since = 0L) }
                .getOrDefault(false)
            if (!committed) {
                _uploadError.value = if (withdraw) {
                    SourceScoreUploadError.WITHDRAW_NOT_SAVED
                } else {
                    SourceScoreUploadError.DISABLE_NOT_SAVED
                }
                return
            }
        }
        _pendingWithdrawIntent.value = false
        service.setUploadWithdrawIntentPending(false)
        _uploadError.value = null
        runCatching { scheduler.onUploadSwitched() }
    }

    /**
     * The exact body the next upload would send, for the transparency dialog. Runs without [uploadOps]: the network
     * call may take seconds and must not hold any upload transition lock. The authorization generation is checked
     * again after preparation so a stale body is never shown as ready.
     */
    suspend fun previewNextUpload(): SourceScoreUploadPreview = withContext(Dispatchers.IO) {
        if (!SourceScoreFeature.isAvailable) return@withContext SourceScoreUploadPreview.Empty
        if (!runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)) {
            return@withContext SourceScoreUploadPreview.Empty
        }
        val generation = service.uploadAuthorizationGeneration()
        val result = runCatchingCancellable { service.previewNextUpload() }
            .getOrElse { SourceScoreUploadPreview.TransientError(it.message) }
        if (service.uploadAuthorizationGeneration() != generation) {
            val stillEnabled = runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)
            if (stillEnabled) {
                SourceScoreUploadPreview.TransientError("authorization_changed")
            } else {
                SourceScoreUploadPreview.Empty
            }
        } else if (!runCatching { settings.isSourceScoreUploadEnabled }.getOrDefault(false)) {
            SourceScoreUploadPreview.Empty
        } else {
            result
        }
    }

    /** False when the stored counts could not be removed yet; the recorder tries again before it writes anything. */
    suspend fun clearLocalStats(): Boolean = scope.async(Dispatchers.IO) {
        service.invalidateUploadAuthorization()
        if (settings.isSourceScoreUploadEnabled) scheduler.onUploadPrivacyChanged()
        val isCleared = runCatchingCancellable { recorder.clear() }.getOrDefault(false)
        runCatchingCancellable { ranker.refresh() }
        isCleared
    }.await()
}
