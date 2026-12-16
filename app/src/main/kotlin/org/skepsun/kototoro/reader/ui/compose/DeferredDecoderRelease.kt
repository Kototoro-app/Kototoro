package org.skepsun.kototoro.reader.ui.compose

import kotlin.coroutines.cancellation.CancellationException

/**
 * Releases a native image decoder only after every region decode that is still running has finished.
 *
 * Telephoto closes an `ImageRegionDecoder` from `DisposableEffect.onDispose` on the main thread, while tile decodes
 * launched from the composition's coroutine scope may still be running or queued on `Dispatchers.IO`. Releasing the
 * decoder right away lets those decodes hit a recycled decoder. Throwing an `IOException` there crashes the app
 * (#1084), because a non-cancellation exception thrown by a cancelling coroutine becomes its final cause and is
 * reported as uncaught.
 *
 * With this guard, [close] only marks the decoder closed and the last decode to finish releases it. A decode that
 * starts after [close] throws [CancellationException]: the image is gone, so its tiles are no longer wanted.
 */
internal class DeferredDecoderRelease(
    private val release: () -> Unit,
) {

    private val lock = Any()
    private var activeDecodes = 0
    private var closed = false

    fun <T> decode(block: () -> T): T {
        synchronized(lock) {
            if (closed) {
                throw CancellationException("Image region decoder was closed")
            }
            activeDecodes++
        }
        try {
            return block()
        } finally {
            val releaseNow = synchronized(lock) {
                activeDecodes--
                closed && activeDecodes == 0
            }
            if (releaseNow) {
                release()
            }
        }
    }

    fun close() {
        val releaseNow = synchronized(lock) {
            if (closed) {
                return
            }
            closed = true
            activeDecodes == 0
        }
        if (releaseNow) {
            release()
        }
    }
}
