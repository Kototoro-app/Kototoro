package org.skepsun.kototoro.download.ui.worker

import com.hippo.unifile.UniFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.Buffer
import okio.BufferedSink
import okio.buffer
import okio.sink
import org.skepsun.kototoro.core.util.ext.ensureSuccess
import org.skepsun.kototoro.download.domain.DownloadByteProgress
import org.skepsun.kototoro.parsers.exception.TooManyRequestExceptions
import org.skepsun.kototoro.parsers.util.await
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** When and how one large video file is fetched over several connections. */
internal data class RangedDownloadPolicy(
    val minBytes: Long = 32L * 1024 * 1024,
    val chunkBytes: Int = 4 * 1024 * 1024,
    val limits: () -> DownloadWindowLimits = { WINDOW },
    val progressStepBytes: Int = 256 * 1024,
    val retryDelayMs: Long = 2_000L,
    val maxRetryDelayMs: Long = 7_200_000L,
) {
    /** What the first connection reads while the server is asked for a chunk; that answer has to beat it. */
    val headBytes: Long get() = 2L * chunkBytes

    companion object {
        /** Holds at most five chunks, 20 MiB, in memory. */
        val WINDOW = DownloadWindowLimits(concurrency = 3, maxPending = 5, readAheadBytes = 8L * 1024 * 1024)
    }
}

/** The one representation all chunks must come from. */
internal data class RangedResource(val etag: String, val totalBytes: Long)

internal data class ContentRange(val first: Long, val last: Long, val total: Long)

private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

internal fun parseContentRange(value: String?): ContentRange? {
    val match = CONTENT_RANGE.matchEntire(value?.trim() ?: return null) ?: return null
    val (first, last, total) = match.destructured
    return ContentRange(
        first = first.toLongOrNull() ?: return null,
        last = last.toLongOrNull() ?: return null,
        total = total.toLongOrNull() ?: return null,
    )
}

private val Response.strongEtag: String?
    get() = header("ETag")?.trim()?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }

private val Response.isIdentityEncoded: Boolean
    get() = header("Content-Encoding").let { it == null || it.equals("identity", ignoreCase = true) }

/** The resource behind [response] when the rest of it, from [start], can safely be split; null keeps one stream. */
internal fun rangedResourceOf(response: Response, start: Long, minBytes: Long): RangedResource? {
    val etag = response.strongEtag ?: return null
    if (!response.isIdentityEncoded) return null
    val length = response.body.contentLength()
    if (length < minBytes) return null
    val total = start + length
    val isSplittable = when (response.code) {
        200 -> start == 0L && response.header("Accept-Ranges").equals("bytes", ignoreCase = true)
        206 -> parseContentRange(response.header("Content-Range")) == ContentRange(start, total - 1, total)
        else -> false
    }
    return if (isSplittable) RangedResource(etag, total) else null
}

internal fun isExactChunk(response: Response, range: LongRange, resource: RangedResource): Boolean {
    val length = response.body.contentLength()
    return response.code == 206 &&
        parseContentRange(response.header("Content-Range")) ==
        ContentRange(range.first, range.last, resource.totalBytes) &&
        response.strongEtag == resource.etag &&
        response.isIdentityEncoded &&
        (length == -1L || length == range.last - range.first + 1)
}

private class UnexpectedRangeException(message: String) : IOException(message)

/** A part could not be loaded; everything before it is on disk, so one plain stream can take over. */
private class RangedDownloadException(override val cause: IOException) : IOException(cause)

/**
 * Reports progress from several connections, one call at a time. The value never goes back while the bytes on disk
 * are kept: what a repeated chunk or a fallback stream fetches again is not shown until it is ahead once more.
 */
internal class VideoStreamProgress(private val onProgress: suspend (DownloadByteProgress) -> Unit) {

    private val mutex = Mutex()
    private var reported = 0L

    /** Skipped while another connection is reporting; it must not make this one wait. */
    suspend fun report(progress: DownloadByteProgress) {
        if (!mutex.tryLock()) return
        try {
            val bytes = maxOf(progress.downloadedBytes, reported)
            reported = progress.totalBytes?.let(bytes::coerceAtMost) ?: bytes
            onProgress(progress.copy(downloadedBytes = reported))
        } finally {
            mutex.unlock()
        }
    }

    /** The file was emptied, so the download really starts over. */
    fun restart() {
        reported = 0L
    }
}

/**
 * Downloads [request] into [outputFile], continuing after the bytes it already holds.
 *
 * The file only ever grows at its end, also when chunks are loaded concurrently, so an interrupted download always
 * leaves a plain prefix that a later run can resume, and storage without random access works too.
 *
 * @param ranged null keeps a single connection whatever the server offers
 */
internal suspend fun downloadVideoStream(
    client: OkHttpClient,
    request: Request,
    outputFile: UniFile,
    ranged: RangedDownloadPolicy?,
    onProgress: suspend (DownloadByteProgress) -> Unit,
) = downloadVideoStream(client, request, outputFile, ranged, null, VideoStreamProgress(onProgress))

/**
 * @param validator ETag the existing bytes are known to come from; a changed resource is then downloaded anew
 * @param allowRestart false once the file was emptied to start over, which must not happen again and again
 */
private suspend fun downloadVideoStream(
    client: OkHttpClient,
    request: Request,
    outputFile: UniFile,
    ranged: RangedDownloadPolicy?,
    validator: String?,
    progress: VideoStreamProgress,
    allowRestart: Boolean = true,
): Unit = withContext(Dispatchers.IO) {
    val resumeAt = outputFile.length().coerceAtLeast(0L)
    val call = client.newCall(
        request.newBuilder().apply {
            if (resumeAt > 0L) {
                header("Range", "bytes=$resumeAt-")
                validator?.let { header("If-Range", it) }
            }
        }.build(),
    )
    var resource: RangedResource? = null
    val isRestartNeeded = try {
        call.cancelWithCoroutine {
            call.await().use { response ->
                if (resumeAt > 0L && !canContinue(response, resumeAt, validator)) {
                    call.cancel()
                    return@use true
                }
                response.ensureSuccess()
                val append = resumeAt > 0L && response.code == 206
                if (resumeAt > 0L && !append) {
                    // The server ignored Range (200) or returned a full representation. Do not
                    // append a second copy to the partial file.
                    outputFile.clear()
                    progress.restart()
                }
                val start = if (append) resumeAt else 0L
                resource = ranged?.let { rangedResourceOf(response, start, it.minBytes) }
                outputFile.openOutputStream(append).sink().buffer().use { sink ->
                    val splittable = resource
                    if (ranged != null && splittable != null) {
                        SplitVideoDownload(client, request, splittable, start, ranged, sink, progress)
                            .download(call, response)
                    } else {
                        val total = response.body.contentLength().takeIf { it > 0 }?.let { it + start }
                        copyVideoWithProgress(response.body.source(), sink, start, total, progress::report)
                    }
                }
                false
            }
        }
    } catch (e: RangedDownloadException) {
        waitBeforeFallback(e.cause, checkNotNull(ranged))
        return@withContext downloadVideoStream(
            client, request, outputFile, ranged = null, resource?.etag, progress, allowRestart,
        )
    }
    if (isRestartNeeded) {
        if (!allowRestart) throw IOException("The server refused to send the video from its beginning")
        outputFile.clear()
        progress.restart()
        downloadVideoStream(client, request, outputFile, ranged, null, progress, allowRestart = false)
    }
}

/** Empties the file. Some storage providers ignore the request, and going on would then corrupt the video. */
private fun UniFile.clear() {
    openOutputStream(false).use { it.flush() }
    if (length() != 0L) throw IOException("The storage did not empty the partial video file")
}

/** False when [response] cannot be joined to the bytes already on disk and the file has to start over. */
private fun canContinue(response: Response, resumeAt: Long, validator: String?): Boolean = when (response.code) {
    416 -> false
    206 -> {
        val range = parseContentRange(response.header("Content-Range"))
        val etag = response.strongEtag
        (range == null || range.first == resumeAt) && (validator == null || etag == null || etag == validator)
    }
    else -> true
}

private suspend fun waitBeforeFallback(cause: IOException, policy: RangedDownloadPolicy) {
    if (cause !is TooManyRequestExceptions) return
    val delayMs = DownloadPolicy.retryDelayMs(policy.retryDelayMs.toInt(), cause.getRetryDelay())
    if (delayMs > policy.maxRetryDelayMs) throw cause
    delay(delayMs)
}

private const val READ_BYTES = 64 * 1024L

/**
 * Downloads the rest of one file, from [start], over several connections.
 *
 * The first connection is never kept waiting: it streams the head of the file to disk while the first chunk after the
 * head is requested. If the answer is good and arrives before the head is done, chunks take over from there. If not,
 * the first connection just goes on to the end. That covers servers that do not honour the range, and also fast
 * connections with a long round trip, on which asking for every chunk costs more than parallel loading gains.
 */
private class SplitVideoDownload(
    private val client: OkHttpClient,
    private val request: Request,
    private val resource: RangedResource,
    private val start: Long,
    private val policy: RangedDownloadPolicy,
    private val sink: BufferedSink,
    private val progress: VideoStreamProgress,
) {
    private val tailStart = start + policy.headBytes
    private val chunkCount =
        ((resource.totalBytes - tailStart + policy.chunkBytes - 1) / policy.chunkBytes).coerceAtLeast(0L).toInt()

    /** Every byte once, whichever connection received it and whether or not it is written yet. */
    private val received = AtomicLong(start)

    /** Completed with true by the chunks or with false by the first connection, whichever is earlier. */
    private val isSplit = CompletableDeferred<Boolean>()
    private val isHeadWritten = CompletableDeferred<Unit>()

    /** One of these belongs to the first connection until the head is done. */
    private val connections = Semaphore(policy.limits().concurrency.coerceAtLeast(2), acquiredPermits = 1)

    suspend fun download(call: Call, response: Response) = coroutineScope {
        progress.report(DownloadByteProgress(start, resource.totalBytes))
        if (chunkCount == 0) {
            copy(response, start, resource.totalBytes)
            return@coroutineScope
        }
        val tail = async { runCatchingCancellable { downloadTail() } }
        copy(response, start, tailStart)
        // Chunks that failed this early have not written anything, so they can still be done without.
        if (isSplit.complete(false) || (tail.isCompleted && tail.await().isFailure)) {
            tail.cancel()
            copy(response, tailStart, resource.totalBytes)
        } else {
            call.cancel()
            connections.release()
            isHeadWritten.complete(Unit)
            tail.await().getOrThrow()
        }
        progress.report(DownloadByteProgress(resource.totalBytes, resource.totalBytes))
    }

    /** Streams the first response to disk between two positions of the file. */
    private suspend fun copy(response: Response, from: Long, until: Long) {
        val source = response.body.source()
        val buffer = Buffer()
        var position = from
        var unreported = 0L
        while (position < until) {
            val read = try {
                source.read(buffer, minOf(READ_BYTES, until - position))
            } catch (e: IOException) {
                // On its own this connection fails like any single stream; otherwise one can replace all of them.
                throw if (isSplit.isCompleted && isSplit.await()) RangedDownloadException(e) else e
            }
            if (read == -1L) throw EOFException("Video ended at $position of ${resource.totalBytes}")
            sink.write(buffer, read)
            position += read
            unreported += read
            val total = received.addAndGet(if (from < tailStart) read else 0L)
            if (unreported >= policy.progressStepBytes) {
                unreported = 0L
                currentCoroutineContext().ensureActive()
                progress.report(DownloadByteProgress(if (from < tailStart) total else position, resource.totalBytes))
            }
        }
    }

    private suspend fun downloadTail() {
        val probeCall = newCall(0)
        val probe = open(probeCall, 0)
        // From here the first chunk owns the response and closes it as soon as it is read.
        val isProbeTaken = AtomicBoolean()
        try {
            if (!isSplit.complete(true)) return
            loadInOrder(
                indices = 0 until chunkCount,
                limits = policy.limits,
                load = { index ->
                    connections.withPermit {
                        load(index) {
                            isProbeTaken.set(true)
                            probeCall to probe
                        }
                    }
                },
            ) { _, bytes ->
                isHeadWritten.await()
                sink.write(bytes)
                sink.flush()
            }
        } finally {
            if (!isProbeTaken.get()) {
                probeCall.cancel()
                probe.closeQuietly()
            }
        }
    }

    private suspend fun load(index: Int, takeProbe: () -> Pair<Call, Response>): ByteArray {
        val range = rangeOf(index)
        val bytes = ByteArray((range.last - range.first + 1).toInt())
        var counted = 0
        // A second attempt starts over but only counts what the first one did not get.
        val onRead: suspend (Int) -> Unit = { size ->
            if (size > counted) {
                val total = received.addAndGet((size - counted).toLong())
                counted = size
                progress.report(DownloadByteProgress(total, resource.totalBytes))
            }
        }
        suspend fun request() = newCall(index).let { call ->
            call.cancelWithCoroutine { open(call, index).use { read(it, bytes, onRead) } }
        }
        try {
            try {
                if (index == 0) {
                    val (call, response) = takeProbe()
                    call.cancelWithCoroutine {
                        response.use {
                            try {
                                read(it, bytes, onRead)
                            } catch (e: IOException) {
                                call.cancel() // the retry must not share the server with a half-read answer
                                throw e
                            }
                        }
                    }
                } else {
                    request()
                }
            } catch (e: UnexpectedRangeException) {
                throw e
            } catch (e: TooManyRequestExceptions) {
                throw e
            } catch (_: IOException) {
                delay(policy.retryDelayMs)
                request()
            }
        } catch (e: IOException) {
            throw RangedDownloadException(e)
        }
        return bytes
    }

    private suspend fun read(from: Response, into: ByteArray, onRead: suspend (Int) -> Unit) {
        val source = from.body.source()
        var size = 0
        var reported = 0
        while (size < into.size) {
            val read = source.read(into, size, into.size - size)
            if (read == -1) throw EOFException("Chunk ended at $size of ${into.size}")
            size += read
            if (size - reported >= policy.progressStepBytes || size == into.size) {
                reported = size
                onRead(size)
            }
        }
    }

    private fun rangeOf(index: Int): LongRange {
        val first = tailStart + index.toLong() * policy.chunkBytes
        return first..minOf(first + policy.chunkBytes, resource.totalBytes) - 1
    }

    private fun newCall(index: Int): Call {
        val range = rangeOf(index)
        return client.newCall(
            request.newBuilder()
                .header("Range", "bytes=${range.first}-${range.last}")
                .header("If-Range", resource.etag)
                .build(),
        )
    }

    private suspend fun open(call: Call, index: Int): Response {
        val response = call.await()
        if (!isExactChunk(response, rangeOf(index), resource)) {
            call.cancel() // do not drain a whole video that was sent instead of the chunk
            response.closeQuietly()
            throw UnexpectedRangeException("Unexpected answer to a range request: HTTP ${response.code}")
        }
        return response
    }
}
