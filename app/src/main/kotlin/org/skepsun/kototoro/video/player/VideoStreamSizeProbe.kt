package org.skepsun.kototoro.video.player

import eu.kanade.tachiyomi.network.await
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.video.data.isTorrentLocator
import org.skepsun.kototoro.video.domain.VideoDownloadManifest

/**
 * Best-effort byte size of a playable stream.
 *
 * Only progressive HTTP(S) resources and local files can be measured; HLS/DASH manifests,
 * torrents and URLs without a usable `Content-Length` return `null`, and the caller must fall
 * back to hiding the size. The probe never throws and never reads a body: a `HEAD` request is
 * tried first and a one-byte ranged `GET` is only issued when `HEAD` cannot tell the length.
 * Every call is bounded by [callTimeoutMs] so a hanging CDN cannot keep the UI waiting.
 */
internal class VideoStreamSizeProbe(
    private val httpClient: OkHttpClient,
    callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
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
     * Like [probe], but a finished HLS playlist is also sized by sampling a few of its segments.
     * The result of that path is flagged as an estimate.
     */
    suspend fun measure(url: String, headers: Map<String, String> = emptyMap()): MeasuredVideoSize? {
        probe(url, headers)?.let { return MeasuredVideoSize(it, isEstimated = false) }
        val target = url.trim()
        if (!isHttpUrl(target)) return null
        val bytes = runCatchingCancellable { estimateHls(target, headers) }.getOrNull() ?: return null
        return MeasuredVideoSize(bytes, isEstimated = true)
    }

    private suspend fun resourceLength(url: String, headers: Map<String, String>): Long? {
        return when (val head = runCatchingCancellable { headProbe(url, headers) }.getOrNull()) {
            is HeadProbe.Length -> head.bytes
            HeadProbe.Unknown -> runCatchingCancellable { rangeProbe(url, headers) }.getOrNull()
            HeadProbe.Adaptive, HeadProbe.Missing, null -> null
        }
    }

    private suspend fun estimateHls(url: String, headers: Map<String, String>): Long? {
        var playlistUrl = url
        var text = fetchHlsText(playlistUrl, headers) ?: return null
        if (text.contains("#EXT-X-STREAM-INF")) {
            playlistUrl = selectHighestBandwidthVariant(playlistUrl, text) ?: return null
            text = fetchHlsText(playlistUrl, headers) ?: return null
        }
        return estimateHlsBytes(parseHlsMediaPlaylist(playlistUrl, text)) { segment ->
            resourceLength(segment.url, headers)
        }
    }

    /** Reads a playlist body, giving up before the rest of the body when it does not start like one. */
    private suspend fun fetchHlsText(url: String, headers: Map<String, String>): String? =
        readDownloadHls(url, headers)?.text

    internal suspend fun readDownloadHls(url: String, headers: Map<String, String>): VideoDownloadManifest? {
        if (!isHttpUrl(url)) return null
        val request = requestBuilder(url, headers).get().build()
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) return null
            val source = response.body.source()
            val prefix = Buffer()
            source.peek().read(prefix, HLS_PREFIX_BYTES)
            if (!looksLikeHlsManifest(prefix.readUtf8())) return null
            // A single read() only drains one buffered chunk (~8 KB), which would cut a long playlist before
            // its end marker and make it look like a live stream; request() buffers up to the limit or EOF.
            source.request(HLS_PLAYLIST_LIMIT_BYTES)
            return VideoDownloadManifest(response.request.url.toString(), source.buffer.readUtf8())
        }
    }

    private suspend fun headProbe(url: String, headers: Map<String, String>): HeadProbe {
        val request = requestBuilder(url, headers).head().build()
        client.newCall(request).await().use { response ->
            if (isAdaptiveContentType(response.header("Content-Type"))) return HeadProbe.Adaptive
            if (response.code == 404 || response.code == 410) return HeadProbe.Missing
            if (!response.isSuccessful) {
                // Some CDNs reject HEAD (405/501) or gate it behind an authenticated POST (403);
                // a ranged GET is still worth a try. A missing resource is not.
                return HeadProbe.Unknown
            }
            // Head responses carry the length in the header only; OkHttp reports an empty body.
            return declaredContentLength(response)
                ?.let(HeadProbe::Length)
                ?: HeadProbe.Unknown
        }
    }

    private suspend fun rangeProbe(url: String, headers: Map<String, String>): Long? {
        val request = requestBuilder(url, headers)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) return null
            if (isAdaptiveContentType(response.header("Content-Type"))) return null
            totalFromContentRange(response.header("Content-Range"))?.let { return it }
            // Server ignored the range and advertised the whole body instead.
            return declaredContentLength(response)
        }
    }

    private fun requestBuilder(url: String, headers: Map<String, String>): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply {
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

private const val HLS_PREFIX_BYTES = 16L

private const val HLS_PLAYLIST_LIMIT_BYTES = 4L * 1024 * 1024

/** A stream size; [isEstimated] is set when it was extrapolated rather than read from the server. */
data class MeasuredVideoSize(val bytes: Long, val isEstimated: Boolean)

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

/** Declared total size of a response, ignoring the empty body OkHttp reports for `HEAD`. */
private fun declaredContentLength(response: Response): Long? {
    val fromHeader = response.header("Content-Length")?.trim()?.toLongOrNull()
    val bytes = fromHeader ?: response.body.contentLength()
    return bytes.takeIf { it > 0 }
}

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
