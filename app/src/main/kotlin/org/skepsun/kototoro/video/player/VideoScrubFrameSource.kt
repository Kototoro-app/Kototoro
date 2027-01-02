package org.skepsun.kototoro.video.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.skepsun.kototoro.core.network.CloudFlareHandlingPolicy
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.network.GZipOptions

/** Independent, small stills from the current media; never seeks or borrows the active player. */
internal interface VideoScrubFrameSource : AutoCloseable {
    fun getFrame(positionMs: Long): Bitmap?
    /** May be called on the UI thread while native frame extraction is in progress. */
    fun cancel()
}

internal fun createVideoScrubFrameSource(
    context: Context,
    request: PlaybackRequest,
    httpClient: OkHttpClient,
): VideoScrubFrameSource? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null // no bounded scaled decode on API 26
    if (request.mediaKind in setOf(PlaybackMediaKind.HLS, PlaybackMediaKind.DASH, PlaybackMediaKind.TORRENT)) return null
    if (!request.allowScrubPreview || request.httpInterceptor != null) return null // arbitrary plugin interception isn't safe to repeat
    val origin = request.scrubPreviewOrigin
    val uri = origin?.uri ?: request.uri
    val data = when (uri.scheme?.lowercase()) {
        "file", "content" -> null
        "https", "http" -> {
            // Don't probe unknown/adaptive manifests or resolve a second plugin URL.
            if (request.mediaKind != PlaybackMediaKind.PROGRESSIVE) return null
            PreviewRangeDataSource(
                httpClient, uri.toString(), origin?.headers ?: request.headers,
                contentSource = origin?.source, explicitCookieIsAuthoritative = origin != null,
            )
        }
        else -> return null
    }
    return NativeScrubFrameSource(context.applicationContext, uri, data)
}

@RequiresApi(Build.VERSION_CODES.O_MR1)
private class NativeScrubFrameSource(
    private val context: Context,
    private val uri: android.net.Uri,
    private val data: PreviewRangeDataSource?,
) : VideoScrubFrameSource {
    private val cancelled = AtomicBoolean(false)
    private var retriever: MediaMetadataRetriever? = null
    private var dimensions: Pair<Int, Int>? = null

    override fun getFrame(positionMs: Long): Bitmap? {
        if (cancelled.get()) return null
        val current = retriever ?: MediaMetadataRetriever().also { decoder ->
            retriever = decoder
            if (data != null) decoder.setDataSource(data) else decoder.setDataSource(context, uri)
            val width = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durationMs = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            if (width !in 1..4096 || height !in 1..4096 || width.toLong() * height > 4096L * 2304L || durationMs <= 0L) {
                throw IOException("Unsupported preview dimensions or duration")
            }
            dimensions = if (rotation == 90 || rotation == 270) height to width else width to height
        }
        if (cancelled.get()) return null
        val (width, height) = dimensions ?: return null
        val ratio = minOf(320.0 / width, 180.0 / height, 1.0)
        return current.getScaledFrameAtTime(
            positionMs.coerceAtLeast(0L) * 1_000L,
            MediaMetadataRetriever.OPTION_CLOSEST,
            (width * ratio).toInt().coerceAtLeast(1),
            (height * ratio).toInt().coerceAtLeast(1),
        )
    }

    override fun cancel() {
        cancelled.set(true)
        data?.cancel()
    }

    override fun close() {
        cancel()
        runCatching { retriever?.release() }
        retriever = null
        data?.close()
    }
}

/**
 * Optional progressive HTTP support. Native MMR receives bytes through the player's authorized
 * OkHttp client/headers, not its own unrelated HTTP stack. A server that ignores Range (or redirects)
 * is unsupported: never download whole media or skip arbitrarily many bytes from byte zero.
 * All bytes/cache entries/requests are bounded per drag, and an outstanding request is cancellable.
 */
internal class PreviewRangeDataSource(
    client: OkHttpClient,
    private val url: String,
    headers: Map<String, String>,
    private val contentSource: ContentSource? = null,
    explicitCookieIsAuthoritative: Boolean = false,
) : MediaDataSource() {
    private val client = client.newBuilder()
        .apply {
            // The built-in cache deliberately suppresses the jar for explicit Cookie headers.
            if (explicitCookieIsAuthoritative && headers.keys.any { it.equals("Cookie", true) }) {
                cookieJar(CookieJar.NO_COOKIES)
            }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(1500, TimeUnit.MILLISECONDS)
        .build()
    private val requestHeaders = headers.filterKeys {
        it.lowercase() !in setOf("range", "accept-encoding", "content-length", "connection", "host", "if-range")
    }
    private val cancelled = AtomicBoolean(false)
    private val call = AtomicReference<Call?>()
    private val blocks = LinkedHashMap<Long, ByteArray>(8, 0.75f, true)
    private var totalSize = -1L
    private var remainingRequests = 64
    private var remainingBytes = 8 * 1024 * 1024L
    private var validator: String? = null

    @Synchronized
    override fun getSize(): Long {
        if (totalSize < 0) block(0)
        return totalSize
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (cancelled.get() || position < 0) throw IOException("Preview closed")
        if (size == 0) return 0
        if (position >= getSize()) return -1
        // MediaDataSource permits short reads. Keep each operation in a single cached block.
        val blockStart = (position / BLOCK_SIZE) * BLOCK_SIZE
        val bytes = block(blockStart)
        val start = (position - blockStart).toInt()
        val count = minOf(size, bytes.size - start)
        if (count <= 0) return -1
        bytes.copyInto(buffer, offset, start, start + count)
        return count
    }

    private fun block(start: Long): ByteArray {
        blocks[start]?.let { return it }
        if (cancelled.get() || remainingRequests-- <= 0 || remainingBytes <= 0) throw IOException("Preview budget exhausted")
        val end = minOf(start + BLOCK_SIZE - 1, if (totalSize > 0) totalSize - 1 else Long.MAX_VALUE)
        val request = Request.Builder().url(url)
            .tag(CloudFlareHandlingPolicy::class.java, CloudFlareHandlingPolicy(allowBrowserTransport = false))
            // Match the exact built-in video cache request policy. In particular, the source
            // tag preserves configured host overrides and source-specific network headers.
            .tag(GZipOptions::class.java, GZipOptions(skip = true))
            .apply {
                contentSource?.let { tag(ContentSource::class.java, it) }
                requestHeaders.forEach { (key, value) -> header(key, value) }
                header("Range", "bytes=$start-$end")
                header("Accept-Encoding", "identity")
                validator?.let { header("If-Range", it) }
            }
            .build()
        val active = client.newCall(request)
        call.set(active)
        if (cancelled.get()) active.cancel()
        try {
            active.execute().use { response ->
                if (response.code != 206) {
                    active.cancel() // do not drain a server that ignored a bounded range
                    throw IOException("Preview requires HTTP range access")
                }
                val contentRange = RANGE.matchEntire(response.header("Content-Range").orEmpty()) ?: throw IOException("Invalid preview range")
                val rangeStart = contentRange.groupValues[1].toLongOrNull() ?: throw IOException("Invalid preview range")
                val rangeEnd = contentRange.groupValues[2].toLongOrNull() ?: throw IOException("Invalid preview range")
                val length = contentRange.groupValues[3].toLongOrNull() ?: throw IOException("Invalid preview length")
                if (rangeStart != start || length <= 0 || rangeEnd < rangeStart || rangeEnd != minOf(end, length - 1)
                    || totalSize >= 0 && totalSize != length) throw IOException("Inconsistent preview range")
                val encoding = response.header("Content-Encoding")
                if (encoding != null && !encoding.equals("identity", true)) throw IOException("Compressed preview range")
                val source = response.body ?: throw IOException("Missing preview range")
                val count = (rangeEnd - rangeStart + 1).toInt()
                if (count > remainingBytes || source.contentLength().let { it != -1L && it != count.toLong() }) {
                    throw IOException("Invalid preview range length")
                }
                // Read exactly one bounded range, and reject any unexpected surplus.
                val input = source.source()
                val result = input.readByteArray(count.toLong())
                if (!input.exhausted()) throw IOException("Oversized preview range")
                val nextValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                    ?: response.header("Last-Modified")
                if (validator != null && validator != nextValidator) throw IOException("Preview media changed")
                validator = nextValidator
                totalSize = length
                remainingBytes -= count
                if (cancelled.get()) throw IOException("Preview closed")
                blocks[start] = result
                while (blocks.size > 8) blocks.remove(blocks.keys.first())
                return result
            }
        } finally {
            call.compareAndSet(active, null)
        }
    }

    fun cancel() {
        cancelled.set(true)
        call.getAndSet(null)?.cancel()
    }

    override fun close() = cancel()

    private companion object {
        const val BLOCK_SIZE = 128L * 1024L
        val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
    }
}
