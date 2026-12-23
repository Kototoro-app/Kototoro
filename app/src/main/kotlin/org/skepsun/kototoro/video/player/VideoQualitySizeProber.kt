package org.skepsun.kototoro.video.player

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.skepsun.kototoro.aniyomi.AniyomiHostedStream
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.video.domain.VideoCandidate
import org.skepsun.kototoro.video.domain.parseVideoSizeHint
import javax.inject.Inject

/** Measures the download size of each quality option offered before a video download. */
class VideoQualitySizeProber @Inject constructor(
    @ContentHttpClient private val httpClient: OkHttpClient,
) {

    /**
     * Measures the candidates of [source], a few at a time, and reports each result as soon as it is known.
     * A size baked into the stream's title stands in, as an estimate, for one that cannot be measured;
     * `null` means the size is unknown, as it always is for DASH, which the downloader cannot save whole.
     */
    suspend fun measureEach(
        candidates: List<VideoCandidate>,
        source: ContentSource,
        onMeasured: suspend (title: String, size: MeasuredVideoSize?) -> Unit,
    ) = coroutineScope {
        val probe = VideoStreamSizeProbe(httpClient, source = source)
        val limit = Semaphore(MEASURE_CONCURRENCY)
        candidates.map { candidate ->
            async {
                var isDash = false
                val measured = if (AniyomiHostedStream.isPlaceholder(candidate.url)) {
                    null
                } else {
                    limit.withPermit {
                        withTimeoutOrNull(MEASURE_TIMEOUT_MS) {
                            probe.measure(candidate.url, candidate.headers.orEmpty(), candidate.mediaKind) { isDash = true }
                        }
                    }
                }
                val hint = if (isDash) null else parseVideoSizeHint(candidate.title)
                onMeasured(candidate.title.trim(), measured ?: hint?.let { MeasuredVideoSize(it, isEstimated = true) })
            }
        }.awaitAll()
    }

    private companion object {
        const val MEASURE_TIMEOUT_MS = 15_000L
        const val MEASURE_CONCURRENCY = 4
    }
}
