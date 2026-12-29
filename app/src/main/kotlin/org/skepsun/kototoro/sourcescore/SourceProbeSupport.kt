package org.skepsun.kototoro.sourcescore

import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.TriStateOption
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceProbeSink
import org.skepsun.kototoro.sourcescore.domain.SourceScoreEligibility

/**
 * What is measured: a repository that can say whether it still stands for the public source its name promises. A name
 * alone never qualifies, so nothing that cannot answer is measured.
 */
interface SourceProbeSubject {

    val source: ContentSource

    /**
     * False for self-hosted sources and for sources pointed at an address that is not one of their own. Asked before the
     * request and again when it has finished: a mirror switch may move the source in between.
     */
    fun isProbeEligible(): Boolean

    /**
     * Grows, before the change takes effect, whenever the source is moved to an address that is not its own or back
     * from one. A request that sees it grow may have gone there, whoever moved the source.
     */
    val addressMoves: Int get() = 0

    /**
     * Whether a login may be what the source was asking for. Only asked after a failure that may have been a login wall,
     * and answered from what is known without running code of the source: checking the login may itself send a request.
     * True when unknown.
     */
    fun mayRequireLogin(): Boolean = false
}

/**
 * Android's measurement helper and the only way to record a probe: checks that the [SourceProbeSubject] is a public
 * source, times one operation, classifies its failure with [AndroidSourceFailureClassifier] and hands the result to
 * [SourceProbeRecorder]. Recording never changes the result or the exception.
 */
class SourceProbeTracker internal constructor(
    private val sink: SourceProbeSink,
    private val isNetworkVerified: () -> Boolean,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    @Inject
    constructor(recorder: SourceProbeRecorder, networkState: NetworkState) : this(
        sink = recorder,
        isNetworkVerified = { networkState.isInternetVerified },
    )

    fun isEligible(subject: SourceProbeSubject): Boolean = runCatching {
        SourceScoreEligibility.isEligible(subject.source.name) && subject.isProbeEligible()
    }.getOrDefault(false)

    /** [subject] null, no [origin] or an ineligible source just runs [block]. */
    suspend fun <T> measure(
        subject: SourceProbeSubject?,
        op: SourceOp,
        origin: ProbeOrigin?,
        success: (T) -> SourceProbeOutcome?,
        block: suspend () -> T,
    ): T {
        val attempt = subject?.let { begin(it, op, origin) } ?: return block()
        val swallowed = SwallowedProbeFailure()
        val result = try {
            withContext(swallowed + attempt.guard) { block() }
        } catch (error: Throwable) {
            if (swallowed.isReplay) attempt.discard() else attempt.fail(error)
            throw error
        }
        if (swallowed.isReplay) attempt.discard()
        val failure = swallowed.error
        if (failure != null) {
            attempt.fail(failure)
        } else {
            attempt.succeed(runCatching { success(result) }.getOrNull())
        }
        return result
    }

    /**
     * Measures a stream as one operation: the first element that [isAnswer] accepts is a success, a normal end without
     * one an empty answer, and a failure of [upstream] itself is the source's. A collector that stops early or fails on
     * its own says nothing about the source.
     */
    fun <T> measureFlow(
        subject: SourceProbeSubject,
        op: SourceOp,
        upstream: Flow<T>,
        isAnswer: (T) -> Boolean,
    ): Flow<T> = flow {
        val attempt = begin(subject, op, currentCoroutineContext()[ProbeOrigin])
        if (attempt == null) {
            emitAll(upstream)
            return@flow
        }
        val swallowed = SwallowedProbeFailure()
        emitAll(
            upstream
                .flowOn(swallowed + attempt.guard)
                .onEach {
                    if (swallowed.isReplay) attempt.discard() else if (isAnswer(it)) attempt.succeed(SourceProbeOutcome.OK)
                }
                .catch { error ->
                    if (swallowed.isReplay) attempt.discard() else attempt.fail(error)
                    throw error
                },
        )
        val failure = swallowed.error
        when {
            swallowed.isReplay -> attempt.discard()
            failure != null -> attempt.fail(failure)
            else -> attempt.succeed(SourceProbeOutcome.EMPTY)
        }
    }

    /**
     * An answer that arrived with another operation: same outcome, no time of its own. Call it under the
     * [ProbeEligibilityGuard] of that operation, whose eligibility it shares.
     */
    suspend fun recordDerived(
        subject: SourceProbeSubject,
        op: SourceOp,
        origin: ProbeOrigin?,
        outcome: SourceProbeOutcome?,
    ) {
        if (origin != ProbeOrigin.User || outcome == null) return
        val isIntact = currentCoroutineContext()[ProbeEligibilityGuard]?.isIntact != false
        if (isIntact && isEligible(subject)) record(subject.source, op, outcome, null)
    }

    private suspend fun begin(subject: SourceProbeSubject, op: SourceOp, origin: ProbeOrigin?): Attempt? {
        if (origin != ProbeOrigin.User) return null
        val context = currentCoroutineContext()
        val operation = if (op == SourceOp.CONTENT) context[ContentProbeOperation] else null
        // Taken before the address is looked at, so that no move can slip in between.
        val guard = context[ProbeEligibilityGuard] ?: ProbeEligibilityGuard(subject)
        if (!isEligible(subject) || !guard.isIntact) {
            operation?.revoke()
            return null
        }
        return Attempt(subject, op, operation, guard, timeSource.markNow())
    }

    private fun record(source: ContentSource, op: SourceOp, outcome: SourceProbeOutcome, latencyMillis: Long?) {
        runCatching {
            val contentType = runCatching { source.getContentType().name }.getOrElse { source.contentType.name }
            sink.record(SourceProbeEvent(source.name, contentType, op, outcome, latencyMillis))
        }
    }

    /** One started operation; only its first result counts. */
    private inner class Attempt(
        private val subject: SourceProbeSubject,
        private val op: SourceOp,
        private val operation: ContentProbeOperation?,
        val guard: ProbeEligibilityGuard,
        private val start: TimeMark,
    ) {
        private val isFinished = AtomicBoolean()

        /** Null when this way of asking does not apply to the source: what an earlier one found still stands. */
        fun succeed(outcome: SourceProbeOutcome?) {
            if (!isFinished.compareAndSet(false, true) || !checkEligible() || outcome == null) return
            finish(outcome, start.elapsedNow().inWholeMilliseconds)
        }

        /** The source was not asked after all, so there is nothing to say about it. */
        fun discard() {
            if (isFinished.compareAndSet(false, true)) checkEligible()
        }

        fun fail(error: Throwable) {
            if (!isFinished.compareAndSet(false, true) || !checkEligible()) return
            val outcome = runCatching {
                AndroidSourceFailureClassifier.classify(
                    error = error,
                    isNetworkVerified = isNetworkVerified(),
                    mayRequireLogin = AndroidSourceFailureClassifier.mayBeLoginWall(error) && subject.mayRequireLogin(),
                )
            }.getOrNull()
            finish(outcome, latencyMillis = null)
        }

        private fun checkEligible(): Boolean =
            (guard.isIntact && isEligible(subject)).also { if (!it) operation?.revoke() }

        private fun finish(outcome: SourceProbeOutcome?, latencyMillis: Long?) {
            when {
                operation != null -> operation.offer(
                    outcome?.let {
                        ContentProbeOperation.Answer(it, latencyMillis) { total ->
                            // The rest of the chapter may have moved the source without asking it anything measured.
                            if (guard.isIntact && isEligible(subject)) record(subject.source, op, it, total)
                        }
                    },
                )
                outcome != null -> record(subject.source, op, outcome, latencyMillis)
            }
        }
    }
}

/**
 * One operation's right to be recorded, which it can only lose: once a request of it goes to an address that is not the
 * source's own, neither it nor what is derived from it counts, wherever the source ends up afterwards.
 */
class ProbeEligibilityGuard(private val subject: SourceProbeSubject) :
    kotlin.coroutines.AbstractCoroutineContextElement(ProbeEligibilityGuard) {

    private val movesAtStart = subject.addressMoves

    @Volatile
    private var isRevoked = false

    val isIntact: Boolean get() = !isRevoked && subject.addressMoves == movesAtStart

    companion object Key : kotlin.coroutines.CoroutineContext.Key<ProbeEligibilityGuard> {

        /** Call before the request to the foreign address is made. */
        suspend fun revoke() {
            val context = currentCoroutineContext()
            context[ProbeEligibilityGuard]?.isRevoked = true
            context[ContentProbeOperation]?.revoke()
        }
    }
}

/**
 * What a repository knows about its answer and the caller cannot see: that a failed request was answered with an empty
 * or old result, or that the source was not asked at all. Otherwise either would count as an answer of the source.
 */
class SwallowedProbeFailure : kotlin.coroutines.AbstractCoroutineContextElement(SwallowedProbeFailure) {

    @Volatile
    var error: Throwable? = null
        private set

    @Volatile
    var isReplay = false
        private set

    companion object Key : kotlin.coroutines.CoroutineContext.Key<SwallowedProbeFailure> {
        suspend fun report(error: Throwable) {
            currentCoroutineContext()[SwallowedProbeFailure]?.error = error
        }

        /** The answer is a remembered one, or belongs to a request somebody else is making. Say so before giving it. */
        suspend fun reportReplay() {
            currentCoroutineContext()[SwallowedProbeFailure]?.isReplay = true
        }
    }
}

/** Marks a coroutine already inside a measurement of chapter content, so inner page requests are not counted twice. */
object ContentProbeSuppressed :
    kotlin.coroutines.CoroutineContext.Element,
    kotlin.coroutines.CoroutineContext.Key<ContentProbeSuppressed> {
    override val key: kotlin.coroutines.CoroutineContext.Key<*> get() = this
}

/**
 * One chapter the reader opened, however many requests it takes: text first, then pages, then another host. Only the
 * last answer is recorded, so a source that needed its fallback is neither failing nor counted twice.
 */
class ContentProbeOperation private constructor() :
    kotlin.coroutines.AbstractCoroutineContextElement(ContentProbeOperation) {

    internal class Answer(
        val outcome: SourceProbeOutcome,
        val latencyMillis: Long?,
        val record: (latencyMillis: Long?) -> Unit,
    )

    private var last: Answer? = null
    private var latencyMillis = 0L
    private var isClosed = false

    /** For good: the chapter, or a part of it, was asked for at an address that is not the source's own. */
    @Synchronized
    internal fun revoke() {
        isClosed = true
        last = null
    }

    /** Null for a failure that says nothing about the source; what came before it was not the final word either. */
    @Synchronized
    internal fun offer(answer: Answer?) {
        if (isClosed) return
        last = answer
        latencyMillis += answer?.latencyMillis ?: 0L
    }

    @Synchronized
    private fun close(isCancelled: Boolean) {
        isClosed = true
        // A reader who leaves after the text arrived did get it; a failure they did not wait out is no verdict.
        last?.takeIf { !isCancelled || it.outcome == SourceProbeOutcome.OK }
            ?.let { it.record(if (it.latencyMillis == null) null else latencyMillis) }
        last = null
    }

    companion object Key : kotlin.coroutines.CoroutineContext.Key<ContentProbeOperation> {

        /** Counts every content request made by [block] as one operation. Nested calls belong to the outer one. */
        suspend fun <T> run(block: suspend () -> T): T {
            if (currentCoroutineContext()[ContentProbeOperation] != null) return block()
            val operation = ContentProbeOperation()
            var isCancelled = false
            return try {
                withContext(operation) { block() }
            } catch (error: CancellationException) {
                isCancelled = true
                throw error
            } finally {
                operation.close(isCancelled)
            }
        }
    }
}

/**
 * Whether a user-requested operation may carry [ProbeOrigin.User]. Global incognito always wins; an NSFW source asks
 * (or is incognito) unless the reader explicitly answered "not incognito"; a reader session whose incognito state is
 * still undecided never records.
 */
fun interface SourceProbeRequestGate {
    fun canRecord(isNsfw: Boolean, sessionIncognito: Boolean?, readerSession: Boolean): Boolean
}

class SettingsSourceProbeGate @Inject constructor(
    private val settings: AppSettings,
) : SourceProbeRequestGate {
    override fun canRecord(isNsfw: Boolean, sessionIncognito: Boolean?, readerSession: Boolean): Boolean =
        SourceProbeGate.canMarkUserRequest(settings, isNsfw, sessionIncognito, readerSession)
}

object SourceProbeGate {

    fun canMarkUserRequest(
        settings: AppSettings,
        isNsfw: Boolean,
        sessionIncognito: Boolean? = null,
        readerSession: Boolean = false,
    ): Boolean = runCatching {
        if (!SourceScoreFeature.isAvailable) return@runCatching false
        if (settings.isIncognitoModeEnabled(isNsfw)) return@runCatching false
        if (readerSession && sessionIncognito != false) return@runCatching false
        if (sessionIncognito == true) return@runCatching false
        val nsfwMode = settings.incognitoModeForNsfw
        if (isNsfw && nsfwMode == TriStateOption.ENABLED) return@runCatching false
        if (isNsfw && nsfwMode == TriStateOption.ASK && sessionIncognito != false) return@runCatching false
        true
    }.getOrDefault(false)
}

/** Runs [block] with [ProbeOrigin.User] only when [allowed]; otherwise leaves the context untouched. */
suspend inline fun <T> withUserProbeOrigin(allowed: Boolean, crossinline block: suspend () -> T): T {
    if (!allowed) return block()
    return withContext(ProbeOrigin.User) { block() }
}
