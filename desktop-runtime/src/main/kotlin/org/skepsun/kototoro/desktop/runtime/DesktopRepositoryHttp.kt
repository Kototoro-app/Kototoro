@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)

package org.skepsun.kototoro.desktop.runtime

import kotlinx.coroutines.*
import java.io.*
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resumeWithException

internal class RepositoryHttpException(val status: Int) : IOException(DesktopRuntimeStrings.text("runtime.repository.requestFailed", "repository request failed: HTTP %d", status))

/** The network deadline; a package's local conversion runs after it, so it is never charged to this budget. */
private const val NETWORK_TIMEOUT_MS = 30_000L

/** Owned HTTP responses; cancellation closes a streaming body as well as cancelling the header future. */
internal class DesktopRepositoryHttp : Closeable {
    private val closed = AtomicBoolean()
    private var client: HttpClient? = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL).build()
    private val pending = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()
    private val bodies = ConcurrentHashMap.newKeySet<InputStream>()

    suspend fun <T> read(uri: URI, limit: Long, consume: suspend (URI, InputStream) -> T): T = withTimeout(NETWORK_TIMEOUT_MS) {
        readResponse(uri, limit, consume = consume)
    }

    /**
     * Downloads a package body into [target]; only the network read is bounded by the deadline. [consume] is called
     * with the finished file, so an APK conversion or a ZIP verification never counts against the download budget.
     * [onProgress] receives the decoded byte count and the declared total (-1 when the body is gzip-compressed or the
     * server sent no length, because the compressed length is not a total for the decoded bytes).
     */
    suspend fun download(
        uri: URI,
        limit: Long,
        target: Path,
        onProgress: ((Long, Long) -> Unit)? = null,
        consume: suspend (URI, Path) -> Unit,
    ) {
        withTimeout(NETWORK_TIMEOUT_MS) {
            readResponse(uri, limit, onProgress = onProgress) { _, input ->
                Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING).use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        consume(uri, target)
    }

    private suspend fun <T> readResponse(
        uri: URI,
        limit: Long,
        onProgress: ((Long, Long) -> Unit)? = null,
        consume: suspend (URI, InputStream) -> T,
    ): T = withContext(Dispatchers.IO) {
        check(!closed.get()) { DesktopRuntimeStrings.text("runtime.repository.closed", "the repository connection is closed") }
        val request = HttpRequest.newBuilder(repositoryUri(uri.toString())).timeout(Duration.ofSeconds(30))
            .header("Accept-Encoding", "gzip").GET().build()
        val future = requireNotNull(client).sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
        pending += future
        if (closed.get()) future.cancel(true)
        val response = try {
            suspendCancellableCoroutine<HttpResponse<InputStream>> { continuation ->
                continuation.invokeOnCancellation { future.cancel(true) }
                future.whenComplete { value, error ->
                    if (error != null) continuation.resumeWithException(error.cause ?: error)
                    else continuation.resume(value) { _, lost, _ -> lost.body().close() }
                }
            }
        } finally { pending -= future }
        val body = response.body()
        bodies += body
        val cancellation = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (it != null) runCatching { body.close() }
        }
        try {
            check(!closed.get()) { DesktopRuntimeStrings.text("runtime.repository.closed", "the repository connection is closed") }
            currentCoroutineContext().ensureActive()
            require(response.uri().scheme == uri.scheme || response.uri().scheme == "https") { DesktopRuntimeStrings.text("runtime.repository.insecureRedirect", "refused an insecure repository redirect") }
            if (response.statusCode() !in 200..299) throw RepositoryHttpException(response.statusCode())
            val declared = response.headers().firstValueAsLong("Content-Length").orElse(-1L)
            require(declared <= limit) { DesktopRuntimeStrings.text("runtime.repository.tooLarge", "the repository data exceeds the size limit") }
            val input = PushbackInputStream(LimitedRepositoryInput(body, limit), 2)
            val prefix = ByteArray(2)
            val first = input.readNBytes(prefix, 0, 2)
            if (first > 0) input.unread(prefix, 0, first)
            val gzip = first == 2 && prefix[0] == 0x1f.toByte() && prefix[1] == 0x8b.toByte()
            val decoded = if (gzip) GZIPInputStream(input) else input
            // A compressed body's Content-Length counts bytes the decoder has not produced yet, so it is no total.
            val counted = if (onProgress == null) decoded else ProgressReportingInput(decoded, if (gzip) -1L else declared, onProgress)
            LimitedRepositoryInput(counted, limit).use { consume(response.uri(), it) }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            throw error
        } finally { cancellation.dispose(); bodies -= body; body.close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pending.forEach { it.cancel(true) }
        bodies.forEach { runCatching { it.close() } }
        client = null
    }
}

internal fun repositoryUri(value: String): URI {
    val uri = URI(value.trim()).normalize()
    require(uri.isAbsolute && uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.fragment == null) { DesktopRuntimeStrings.text("runtime.repository.invalidUrl", "enter an HTTP(S) repository URL without credentials or a fragment") }
    return uri
}

private class LimitedRepositoryInput(private val input: InputStream, private val limit: Long) : InputStream() {
    private var count = 0L
    override fun read(): Int = input.read().also {
        if (it >= 0) { count++; require(count <= limit) { DesktopRuntimeStrings.text("runtime.repository.tooLarge", "the repository data exceeds the size limit") } }
    }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = input.read(bytes, offset, length).also {
        if (it > 0) { count += it; require(count <= limit) { DesktopRuntimeStrings.text("runtime.repository.tooLarge", "the repository data exceeds the size limit") } }
    }
    override fun close() = input.close()
}

/**
 * Reports how much of a package body has arrived. Android throttles its install progress to four updates a second
 * (`ExtensionInstallService`); the same here, or a 64 MB download would write the UI state on every chunk.
 */
private class ProgressReportingInput(
    private val input: InputStream,
    private val contentLength: Long,
    private val report: (Long, Long) -> Unit,
) : InputStream() {
    private var count = 0L
    private var reportedAt = 0L

    override fun read(): Int = input.read().also { if (it >= 0) advance(1) }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = input.read(bytes, offset, length).also {
        if (it > 0) advance(it)
    }

    private fun advance(count: Int) {
        this.count += count
        val now = System.nanoTime()
        // The last chunk is always reported so the bar reaches its end before the download screen goes away.
        if (contentLength in 0..this.count || now - reportedAt >= 250_000_000L) {
            reportedAt = now
            report(this.count, contentLength)
        }
    }

    override fun close() = input.close()
}
