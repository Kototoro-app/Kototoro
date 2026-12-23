package org.skepsun.kototoro.download.ui.worker

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * How far [loadInOrder] may run ahead of the piece being written.
 *
 * @property concurrency pieces loading at the same time
 * @property maxPending pieces started but not written yet, loading ones included
 * @property readAheadBytes once this much is waiting for its turn, only [concurrency] pieces may be pending
 */
internal data class DownloadWindowLimits(
    val concurrency: Int,
    val maxPending: Int,
    val readAheadBytes: Long,
) {
    /** The same connections, but no piece is loaded beyond the next [concurrency] ones. */
    fun withoutReadAhead() = copy(maxPending = concurrency)
}

/**
 * Shares connections and memory between the video downloads of this process. A few of them run at their
 * own limits; more split [MAX_CONNECTIONS], and beyond [MAX_READ_AHEAD_DOWNLOADS] none reads ahead.
 */
internal class VideoDownloadLoad {

    private val active = AtomicInteger()

    suspend fun <T> track(block: suspend () -> T): T {
        active.incrementAndGet()
        try {
            return block()
        } finally {
            active.decrementAndGet()
        }
    }

    fun share(limits: DownloadWindowLimits): DownloadWindowLimits {
        val downloads = active.get().coerceAtLeast(1)
        val shared = limits.copy(concurrency = (MAX_CONNECTIONS / downloads).coerceIn(1, limits.concurrency))
        return if (downloads > MAX_READ_AHEAD_DOWNLOADS) shared.withoutReadAhead() else shared
    }

    companion object {
        /** Four series at a time, the default, with three connections each. */
        const val MAX_CONNECTIONS = 12
        const val MAX_READ_AHEAD_DOWNLOADS = 2

        val shared = VideoDownloadLoad()
    }
}

private data class DownloadWindow(
    val running: Int = 0,
    val pending: Int = 0,
    val bufferedBytes: Long = 0L,
    val isFailed: Boolean = false,
) {
    fun canStart(limits: DownloadWindowLimits): Boolean = pending < limits.concurrency ||
        (running < limits.concurrency && pending < limits.maxPending && bufferedBytes < limits.readAheadBytes)
}

/**
 * Loads pieces concurrently and hands them to [consume] strictly in order, one at a time. A slow piece does not idle
 * the other slots until the read-ahead in [limits] is used up. When a piece fails nothing new is started, the pieces
 * before it are still consumed, and then its error is thrown.
 *
 * @param limits read again whenever a piece is loaded or consumed, so it may change during the download
 */
internal suspend fun loadInOrder(
    indices: IntRange,
    limits: () -> DownloadWindowLimits,
    load: suspend (Int) -> ByteArray,
    consume: suspend (Int, ByteArray) -> Unit,
) = coroutineScope {
    val window = MutableStateFlow(DownloadWindow())
    val queue = Channel<Deferred<Result<ByteArray>>>(Channel.UNLIMITED)
    launch {
        for (index in indices) {
            // Only this coroutine starts pieces, so nothing can take the free slot after the check.
            if (window.first { it.isFailed || it.canStart(limits()) }.isFailed) break
            window.update { it.copy(running = it.running + 1, pending = it.pending + 1) }
            queue.send(
                async {
                    runCatchingCancellable { load(index) }.also { result ->
                        val size = result.getOrNull()?.size ?: 0
                        window.update {
                            it.copy(
                                running = it.running - 1,
                                bufferedBytes = it.bufferedBytes + size,
                                isFailed = it.isFailed || result.isFailure,
                            )
                        }
                    }
                },
            )
        }
        queue.close()
    }
    var index = indices.first
    for (piece in queue) {
        val bytes = piece.await().getOrThrow()
        consume(index++, bytes)
        window.update { it.copy(pending = it.pending - 1, bufferedBytes = it.bufferedBytes - bytes.size) }
    }
}

/** Runs [block], which may block on this call's body, and cancels the call as soon as the coroutine is cancelled. */
internal suspend fun <T> Call.cancelWithCoroutine(block: suspend () -> T): T = coroutineScope {
    var isDone = false
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!isDone) cancel()
        }
    }
    try {
        block().also { isDone = true }
    } catch (e: IOException) {
        // A cancelled call fails with an I/O error, which callers would take for a network problem and retry.
        currentCoroutineContext().ensureActive()
        throw e
    } finally {
        watcher.cancel()
    }
}
