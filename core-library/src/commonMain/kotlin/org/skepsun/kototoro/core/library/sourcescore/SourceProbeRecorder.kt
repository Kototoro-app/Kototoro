package org.skepsun.kototoro.core.library.sourcescore

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.extensions.SourceNsfwOverrideSet
import org.skepsun.kototoro.sourcescore.data.SourceProbeDao
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.LatencyHistogram
import org.skepsun.kototoro.sourcescore.domain.SourceMedium
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceProbeSink
import org.skepsun.kototoro.sourcescore.domain.SourceScoreEligibility
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
import org.skepsun.kototoro.sourcescore.domain.sourceMediumOf

/**
 * Counts finished source operations into daily buckets without ever holding up the operation itself: [record] offers
 * the event to a bounded channel and drops it when that is full, one coroutine adds events up in memory, and the
 * database is written at most every [flushIntervalMillis] or on [flush]. A killed process loses that much.
 *
 * One instance per database, for as long as [scope] lives.
 */
class SourceProbeRecorder(
    private val dao: SourceProbeDao,
    private val scope: CoroutineScope,
    private val nsfwOverrides: () -> SourceNsfwOverrideSet = { SourceNsfwOverrideSet() },
    private val flushIntervalMillis: Long = 30_000,
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : SourceProbeSink {

    private class Probe(
        val at: Long,
        val source: String,
        val medium: SourceMedium,
        val isAdult: Boolean,
        val op: SourceOp,
        val outcome: SourceProbeOutcome,
        val latencyMillis: Long?,
    )

    private sealed interface Message {
        class Record(val event: SourceProbeEvent, val at: Long) : Message
        class Flush(val done: CompletableDeferred<Boolean>?) : Message
        class Clear(val done: CompletableDeferred<Boolean>) : Message
    }

    // A request that never reached the consumer is released, or its caller would wait for ever.
    private val channel = Channel<Message>(CAPACITY, onUndeliveredElement = ::release)

    /**
     * Serializes changes to [pending] with writes/clears and with readers of [rowsIncluding], so statistics never see
     * a count twice or miss one while it moves from memory to the database.
     */
    private val storageLock = Mutex()

    private val mutableChanges = MutableStateFlow(0L)

    /** Increments after every handled record, flush or clear, so an observer can refresh live statistics. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    // Everything below belongs to the consumer coroutine.
    private val pending = LinkedHashMap<List<Any>, SourceProbeEntity>()
    private val unreachable = ArrayDeque<Probe>()
    private val lastAnswers = LinkedHashMap<String, Long>()
    private var purgedOn: Long? = null

    /** The reader asked for the stored counts to go and the database refused; nothing is written before they are gone. */
    private var isClearPending = false
    private var timer: Job? = null

    init {
        scope.launch {
            for (message in channel) handle(message)
        }.invokeOnCompletion {
            channel.cancel()
        }
    }

    /** Never blocks, suspends or throws. Runs on the request's thread, so [nsfwOverrides] is left to the consumer. */
    override fun record(event: SourceProbeEvent) {
        try {
            if (SourceScoreEligibility.isEligible(event.source)) channel.trySend(Message.Record(event, nowMillis()))
        } catch (_: Exception) {
            // Statistics are never worth failing the request they are about.
        }
    }

    /** Writes everything recorded before this call; for when the app goes to the background. */
    suspend fun flush() {
        request { Message.Flush(it) }
    }

    /**
     * Forgets every count, those not written yet included, and which sources answered lately. False if the stored ones
     * could not be deleted; they are then deleted before anything else is written.
     */
    suspend fun clear(): Boolean = request { Message.Clear(it) }

    /**
     * The persisted rows for statistics plus the counts still waiting in memory, read as one consistent snapshot so a
     * concurrent flush neither hides nor duplicates a request.
     */
    suspend fun rowsIncluding(
        fromDay: Long,
        readPersisted: suspend () -> List<SourceProbeEntity>,
    ): List<SourceProbeEntity> = storageLock.withLock {
        val stored = readPersisted()
        if (pending.isEmpty()) {
            stored
        } else {
            stored + pending.values.filter { it.day >= fromDay }
        }
    }

    private suspend fun request(message: (CompletableDeferred<Boolean>) -> Message): Boolean {
        val done = CompletableDeferred<Boolean>()
        try {
            channel.send(message(done))
        } catch (_: CancellationException) {
            // Either this caller was cancelled, or the recorder's scope has ended and there is nothing left to do.
            currentCoroutineContext().ensureActive()
            return false
        }
        return done.await()
    }

    private suspend fun handle(message: Message) {
        var isDone = false
        try {
            when (message) {
                is Message.Record -> {
                    val probe = probeOf(message)
                    if (probe != null) add(probe)
                }
                is Message.Flush -> {
                    if (message.done == null) timer = null
                    write()
                }
                is Message.Clear -> {
                    storageLock.withLock {
                        pending.clear()
                        unreachable.clear()
                        lastAnswers.clear()
                        isClearPending = true
                        clearStoredLocked()
                    }
                }
            }
            isDone = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The counts stay in memory and go with the next write.
        } finally {
            if (message is Message.Record || message is Message.Flush || message is Message.Clear) {
                mutableChanges.update { it + 1 }
            }
            release(message, isDone)
        }
        if ((pending.isNotEmpty() || isClearPending) && timer == null) {
            timer = scope.launch {
                delay(flushIntervalMillis)
                channel.send(Message.Flush(null))
            }
        }
    }

    private fun release(message: Message, isDone: Boolean = false) {
        when (message) {
            is Message.Record -> Unit
            is Message.Flush -> message.done?.complete(isDone)
            is Message.Clear -> message.done.complete(isDone)
        }
    }

    private fun probeOf(message: Message.Record): Probe? {
        val event = message.event
        val medium = sourceMediumOf(event.contentType) ?: return null
        val isAdult = SourceScoreEligibility.isAdult(event.source, event.contentType, nsfwOverrides())
        return Probe(message.at, event.source, medium, isAdult, event.op, event.outcome, event.latencyMillis)
    }

    private suspend fun clearStoredLocked() {
        if (!isClearPending) return
        dao.clear()
        isClearPending = false
    }

    /**
     * An unreachable source counts as failing only if another one answered within five minutes before or after it.
     * That leaves out a phone without a network and keeps a site that is blocked where the reader lives.
     */
    private suspend fun add(probe: Probe) {
        storageLock.withLock {
            lastAnswers.values.removeAll { probe.at - it > CORROBORATION_MILLIS }
            unreachable.removeAll { probe.at - it.at > CORROBORATION_MILLIS }
            when (probe.outcome) {
                SourceProbeOutcome.UNREACHABLE -> when {
                    lastAnswers.keys.any { it != probe.source } -> count(probe)
                    else -> {
                        if (unreachable.size == CAPACITY) unreachable.removeFirst()
                        unreachable.addLast(probe)
                    }
                }
                SourceProbeOutcome.OK, SourceProbeOutcome.EMPTY -> {
                    lastAnswers[probe.source] = probe.at
                    val (confirmed, waiting) = unreachable.partition { it.source != probe.source }
                    unreachable.clear()
                    unreachable.addAll(waiting)
                    confirmed.forEach(::count)
                    count(probe)
                }
                SourceProbeOutcome.FAIL, SourceProbeOutcome.CHALLENGE -> count(probe)
            }
        }
    }

    private fun count(probe: Probe) {
        val isAnswer = probe.outcome == SourceProbeOutcome.OK || probe.outcome == SourceProbeOutcome.EMPTY
        val isFailure = probe.outcome == SourceProbeOutcome.FAIL || probe.outcome == SourceProbeOutcome.UNREACHABLE
        val histogram = LatencyHistogram().let { if (isAnswer && probe.latencyMillis != null) it.plus(probe.latencyMillis) else it }
        val row = SourceProbeEntity(
            day = SourceScoring.dayOf(probe.at),
            source = probe.source,
            medium = probe.medium.wire,
            op = probe.op.wire,
            isAdult = probe.isAdult,
            ok = if (isAnswer) 1 else 0,
            fail = if (isFailure) 1 else 0,
            empty = if (probe.outcome == SourceProbeOutcome.EMPTY) 1 else 0,
            challenge = if (probe.outcome == SourceProbeOutcome.CHALLENGE) 1 else 0,
            latencyHistogram = histogram.encode(),
        )
        val key = listOf(row.day, row.source, row.medium, row.op)
        pending[key] = pending[key]?.plus(row) ?: row
    }

    private suspend fun write() {
        storageLock.withLock {
            clearStoredLocked()
            if (pending.isNotEmpty()) {
                dao.accumulate(pending.values.toList())
                pending.clear()
            }
            val today = SourceScoring.dayOf(nowMillis())
            if (purgedOn != today) {
                dao.deleteBefore(today - SourceScoring.WINDOW_DAYS + 1)
                purgedOn = today
            }
        }
    }

    private companion object {
        const val CAPACITY = 256
        const val CORROBORATION_MILLIS = 5 * 60 * 1000L
    }
}
