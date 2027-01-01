package org.skepsun.kototoro.video.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.video.player.VideoScrubFrameSource
import org.skepsun.kototoro.video.ui.compose.VideoTimelineFrame
import org.skepsun.kototoro.video.ui.compose.videoTimelineFrameBucket

/** UI-thread-owned controller; the native retriever only lives on the serialized worker. */
internal class VideoScrubPreviewController(private val scope: CoroutineScope) {
    private class Session(val source: VideoScrubFrameSource) {
        val requests = Channel<Long>(Channel.CONFLATED)
        var job: Job? = null
    }

    var frame: VideoTimelineFrame? by mutableStateOf(null)
        private set
    private val cache = LinkedHashMap<Long, VideoTimelineFrame>(12, 0.75f, true)
    private var session: Session? = null
    private var latestBucket: Long? = null
    private var unavailable = false

    fun request(positionMs: Long, durationMs: Long, createSource: () -> VideoScrubFrameSource?) {
        val bucket = videoTimelineFrameBucket(positionMs)
        if (bucket == latestBucket) return
        latestBucket = bucket
        frame = cache[bucket]
        if (frame != null || unavailable) return
        val active = session ?: createSource()?.let { source ->
            Session(source).also {
                session = it
                it.job = scope.launch {
                    // A single globally serialized worker also covers Activity recreation. Blocking
                    // native decodes cannot be forcefully interrupted, but never accumulate.
                    withContext(worker) {
                        try {
                            for (requested in it.requests) {
                                delay(140)
                                val pending = it.requests.tryReceive().getOrNull() ?: requested
                                val target = (pending * 1_000L + 500L).coerceAtMost((durationMs - 1).coerceAtLeast(0L))
                                val cached = withContext(Dispatchers.Main.immediate) { cache[pending] != null }
                                if (cached) continue
                                val timeout = scope.launch {
                                    delay(1800)
                                    if (session === it) {
                                        unavailable = true
                                        it.source.cancel()
                                        it.requests.close()
                                    }
                                }
                                val bitmap = try {
                                    runCatching { it.source.getFrame(target) }.getOrNull()
                                } finally {
                                    timeout.cancel()
                                }
                                withContext(Dispatchers.Main.immediate) {
                                    if (session === it && !unavailable) {
                                        if (bitmap == null) {
                                            unavailable = true
                                            it.requests.close()
                                        } else {
                                            val result = VideoTimelineFrame(pending, bitmap.asImageBitmap())
                                            cache[pending] = result
                                            while (cache.size > 12) cache.remove(cache.keys.first())
                                            if (latestBucket == pending) frame = result
                                        }
                                    }
                                }
                                if (bitmap == null) break
                            }
                        } finally {
                            it.source.close()
                        }
                    }
                }
            }
        }
        if (active == null) unavailable = true else active.requests.trySend(bucket)
    }

    /** Called on release, cancel, lock or backgrounding. Keep only small stills for the same asset. */
    fun end() {
        latestBucket = null
        frame = null
        unavailable = false
        session?.let {
            it.source.cancel()
            it.requests.close()
            it.job?.cancel()
        }
        session = null
    }

    /** Media switch invalidates all cache entries. */
    fun reset() {
        end()
        cache.clear()
    }

    private companion object {
        val worker = Dispatchers.IO.limitedParallelism(1)
    }
}
