package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.network.await
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.skepsun.kototoro.core.network.CloudFlareHandlingPolicy
import org.skepsun.kototoro.download.ui.worker.cancelWithCoroutine
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.video.data.isTorrentLocator
import org.skepsun.kototoro.video.domain.formatVideoSize
import org.skepsun.kototoro.video.domain.inferPlaybackMediaKind

/**
 * Best-effort byte size of a playable stream.
 *
 * Only progressive HTTP(S) resources and local files can be measured; HLS/DASH manifests,
 * torrents and URLs without a usable `Content-Length` return `null`, and the caller must fall
 * back to hiding the size. The probe never throws and never reads a body: a `HEAD` request is
 * tried first and a one-byte ranged `GET` is only issued when `HEAD` cannot tell the length.
 * Every call is bounded by [callTimeoutMs] so a hanging CDN cannot keep the UI waiting.
 * Requests carry [source], when given, so the client adds the same default headers as the download does.
 */
internal class VideoStreamSizeProbe(
    private val httpClient: OkHttpClient,
    callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
    private val source: ContentSource? = null,
) {

    private val client: OkHttpClient = httpClient.newBuilder()
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()): Long? {
        val target = url.trim()
        if (target.isEmpty()) return null
        localFileSize(target)?.let { return it }
        if (!isHttpUrl(target)) return null
        if (looksLikeAdaptiveManifest(target)) return null
        return resourceLength(target, headers)
    }

    /**
     * The size the built-in downloader would save. Like [probe], but a finished HLS stream is sized too; the
     * result is flagged as an estimate unless every byte is accounted for. [mediaKind] is the kind the source
     * declared. The downloader saves only the manifest of a DASH stream, so showing the size of the whole video
     * would mislead: such a stream has no size and is reported through [onDash].
     */
    suspend fun measure(
        url: String,
        headers: Map<String, String> = emptyMap(),
        mediaKind: PlaybackMediaKind = PlaybackMediaKind.AUTO,
        onDash: () -> Unit = {},
    ): MeasuredVideoSize? {
        val target = url.trim()
        val kind = if (mediaKind == PlaybackMediaKind.AUTO || looksLikeAdaptiveManifest(target)) {
            inferPlaybackMediaKind(target)
        } else {
            mediaKind
        }
        if (kind == PlaybackMediaKind.DASH) {
            onDash()
            return null
        }
        val length = if (kind == PlaybackMediaKind.HLS) null else probe(target, headers)
        val exact = length?.let { MeasuredVideoSize(it, isEstimated = false) }
        // An undeclared stream this small may be a playlist served under a generic content type.
        val mayBeManifest = kind != PlaybackMediaKind.PROGRESSIVE && (length == null || length <= MANIFEST_LIMIT_BYTES)
        if (!mayBeManifest || !isHttpUrl(target)) return exact
        val manifest = runCatchingCancellable { fetchManifest(target, headers) }.getOrNull() ?: return exact
        if (looksLikeDashManifest(manifest)) {
            onDash()
            return null
        }
        return runCatchingCancellable { measureHls(target, manifest, headers) }.getOrNull()
    }

    private suspend fun resourceLength(url: String, headers: Map<String, String>): Long? {
        return when (val head = runCatchingCancellable { headProbe(url, headers) }.getOrDefault(HeadProbe.Unknown)) {
            is HeadProbe.Length -> head.bytes
            HeadProbe.Unknown -> runCatchingCancellable { rangeProbe(url, headers) }.getOrNull()
            HeadProbe.Adaptive, HeadProbe.Missing -> null
        }
    }

    private suspend fun measureHls(url: String, manifest: String, headers: Map<String, String>): MeasuredVideoSize? {
        var playlistUrl = url
        var text = manifest
        var averageBandwidth: Long? = null
        if (text.contains("#EXT-X-STREAM-INF")) {
            val variant = selectHighestBandwidthVariant(url, text) ?: return null
            playlistUrl = variant.url
            averageBandwidth = variant.averageBandwidth
            text = fetchManifest(playlistUrl, headers) ?: return null
        }
        return estimateHlsBytes(parseHlsMediaPlaylist(playlistUrl, text), averageBandwidth) { segment ->
            withTimeoutOrNull(SEGMENT_TIMEOUT_MS) { resourceLength(segment.url, headers) }
        }
    }

    /** Reads an HLS or DASH manifest, giving up before the rest of the body when it does not start like one. */
    private suspend fun fetchManifest(url: String, headers: Map<String, String>): String? {
        val request = requestBuilder(url, headers).get().build()
        return execute(request) { call, response ->
            if (!response.isSuccessful) return@execute null
            val source = response.body.source()
            val prefix = Buffer()
            source.peek().read(prefix, MANIFEST_PREFIX_BYTES)
            val start = prefix.readUtf8()
            val mayBeDash = start.contains("<?xml") || looksLikeDashManifest(start)
            if (!looksLikeHlsManifest(start) && !mayBeDash) {
                call.cancel() // closing alone would first read on for a while, and this may be a whole video
                return@execute null
            }
            // A single read() only drains one buffered chunk (~8 KB), which would cut a long playlist before
            // its end marker and make it look like a live stream; request() buffers up to the limit or EOF.
            source.request(MANIFEST_LIMIT_BYTES)
            source.buffer.readUtf8().takeIf { !mayBeDash || looksLikeDashManifest(it) }
        }
    }

    private suspend fun headProbe(url: String, headers: Map<String, String>): HeadProbe {
        val request = requestBuilder(url, headers).head().build()
        return execute(request) { _, response ->
            if (isAdaptiveContentType(response.header("Content-Type"))) return@execute HeadProbe.Adaptive
            if (response.isSuccessful && isWebPage(response)) return@execute HeadProbe.Unknown
            if (response.code == 404 || response.code == 410) return@execute HeadProbe.Missing
            if (!response.isSuccessful) {
                // Some CDNs reject HEAD (405/501) or gate it behind an authenticated POST (403);
                // a ranged GET is still worth a try. A missing resource is not.
                return@execute HeadProbe.Unknown
            }
            // Head responses carry the length in the header only; OkHttp reports an empty body.
            declaredContentLength(response)
                ?.let(HeadProbe::Length)
                ?: HeadProbe.Unknown
        }
    }

    private suspend fun rangeProbe(url: String, headers: Map<String, String>): Long? {
        val request = requestBuilder(url, headers)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        return execute(request) { call, response ->
            // Without a range the body may be the whole video; none of it is wanted.
            if (response.code == 200) call.cancel()
            if (!response.isSuccessful) return@execute null
            if (isAdaptiveContentType(response.header("Content-Type")) || isWebPage(response)) return@execute null
            totalFromContentRange(response.header("Content-Range"))
                // The server ignored the range and advertised the whole body instead. The length of any other
                // answer is that of a part.
                ?: if (response.code == 200) declaredContentLength(response) else null
        }
    }

    /** Runs [request] off the caller's thread, so that cancelling the coroutine also ends a blocking read. */
    private suspend fun <T> execute(request: Request, block: (Call, Response) -> T): T = withContext(Dispatchers.IO) {
        val call = client.newCall(request)
        call.cancelWithCoroutine { call.await().use { block(call, it) } }
    }

    private fun requestBuilder(url: String, headers: Map<String, String>): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            // Sizes are optional: a probe must never open a browser to solve a challenge.
            .tag(CloudFlareHandlingPolicy::class.java, CloudFlareHandlingPolicy(allowBrowserTransport = false))
            .apply {
                source?.let { tag(ContentSource::class.java, it) }
                headers.forEach { (name, value) ->
                    if (name.isNotBlank() && value.isNotBlank()) header(name, value)
                }
            }
    }

    private sealed interface HeadProbe {
        data class Length(val bytes: Long) : HeadProbe
        data object Adaptive : HeadProbe
        data object Missing : HeadProbe
        data object Unknown : HeadProbe
    }
}

private const val DEFAULT_CALL_TIMEOUT_MS = 6_000L

/** Keeps a slow segment host within the time one stream may take, so the other samples still count. */
private const val SEGMENT_TIMEOUT_MS = 4_000L

private const val MANIFEST_PREFIX_BYTES = 64L

private const val MANIFEST_LIMIT_BYTES = 4L * 1024 * 1024

/** A stream size; [isEstimated] is set when it was extrapolated rather than read from the server. */
data class MeasuredVideoSize(val bytes: Long, val isEstimated: Boolean) {

    /** Compact label; "~" marks an estimate. */
    val label: String
        get() = (if (isEstimated) "~" else "") + formatVideoSize(bytes)
}

private const val CONTENT_RANGE_PREFIX = "bytes"

internal fun totalFromContentRange(header: String?): Long? {
    val value = header?.trim().orEmpty()
    if (!value.startsWith(CONTENT_RANGE_PREFIX, ignoreCase = true)) return null
    val total = value.substringAfter('/', missingDelimiterValue = "").trim()
    if (total.isEmpty() || total == "*") return null
    return total.toLongOrNull()?.takeIf { it > 0 }
}

internal fun isAdaptiveContentType(contentType: String?): Boolean {
    val normalized = contentType?.lowercase().orEmpty()
    if (normalized.isEmpty()) return false
    return normalized.contains("mpegurl") ||
        normalized.contains("m3u8") ||
        normalized.contains("dash+xml")
}

/** A login, warning or error page served in place of the video, e.g. Google Drive's virus scan notice. */
private fun isWebPage(response: Response): Boolean {
    return response.header("Content-Type")?.trim()?.startsWith("text/html", ignoreCase = true) == true
}

/**
 * Declared total size of a response, ignoring the empty body OkHttp reports for `HEAD`. The length of a
 * compressed representation is not the size of the file.
 */
private fun declaredContentLength(response: Response): Long? {
    if (response.header("Content-Encoding").let { it != null && !it.equals("identity", ignoreCase = true) }) return null
    val fromHeader = response.header("Content-Length")?.trim()?.toLongOrNull()
    val bytes = fromHeader ?: response.body.contentLength()
    return bytes.takeIf { it > 0 }
}

internal fun looksLikeDashManifest(text: String): Boolean = text.contains("<MPD")

internal fun looksLikeAdaptiveManifest(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".m3u8") || path.endsWith(".m3u") || path.endsWith(".mpd")
}

internal fun isHttpUrl(url: String): Boolean {
    if (url.isTorrentLocator()) return false
    return url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
}

private fun localFileSize(url: String): Long? {
    val path = when {
        url.startsWith("file://", ignoreCase = true) -> runCatching { URI(url).path }.getOrNull()
        url.startsWith("/") -> url
        else -> null
    } ?: return null
    return runCatching { File(path).takeIf { it.isFile }?.length() }.getOrNull()?.takeIf { it > 0 }
}
