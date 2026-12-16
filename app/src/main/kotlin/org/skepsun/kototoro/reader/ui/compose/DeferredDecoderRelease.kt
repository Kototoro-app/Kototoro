package org.skepsun.kototoro.reader.ui.compose

import kotlin.coroutines.cancellation.CancellationException

/**
 * Turns region decodes that arrive after [close] into cancellations, and releases the decoder once.
 *
 * Telephoto closes an `ImageRegionDecoder` from `DisposableEffect.onDispose` on the main thread, while tiles queued
 * from the composition's coroutine scope can still reach `decodeRegion()` afterwards. If such a stale tile reaches an
 * already recycled decoder and fails with an `IOException`, that exception is thrown by a cancelling coroutine, so it
 * becomes the coroutine's final cause and crashes the app (the ZIP case is #1084).
 *
 * A decode that starts after [close] throws [CancellationException] without touching the decoder: the image is gone,
 * so its tiles are no longer wanted. [release] runs exactly once, after the last decode that was already running when
 * [close] was called has finished. (Mihon's `ImageDecoder.recycle()` already waits for running decodes itself; this
 * guard adds the stale-tile handling and keeps the ordering the same for decoders that do not.)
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
