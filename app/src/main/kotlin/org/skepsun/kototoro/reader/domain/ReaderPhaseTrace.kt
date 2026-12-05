package org.skepsun.kototoro.reader.domain

import android.os.Build
import android.os.Trace
import java.util.concurrent.atomic.AtomicInteger

/**
 * Named sections for the page-loading path (readiness item H0 of
 * `docs/architecture/renderer-engine-review-2026-12.md`).
 *
 * Why this exists: the reader had system traces for tile session teardown (`Reader.TileSessionClose`) and for a
 * close lock, but **none** along the path a page actually takes — acquire permit, download, decode, scale,
 * super-resolution, encode, present. Without those sections a slow chapter cannot be attributed to the network or
 * to the decoder, so every performance claim is a guess. They are what `TraceSectionMetric` in `:macrobenchmark`
 * reads, and cost nothing when tracing is off.
 *
 * Every phase suspends, and a coroutine can resume on another thread. `Trace.beginSection`/`endSection` must pair
 * on one thread, so these are async sections: each one carries its own cookie and ends wherever the coroutine
 * finishes, and concurrent pages with the same phase do not close each other's sections.
 *
 * Naming: `Reader.<Phase>`, matching the existing `Reader.TileSessionClose` /
 * `Reader.SessionCloseWriteLock` sections so a capture groups them together.
 */
internal object ReaderPhaseTrace {

    /** Returned by [begin] when tracing is off; [end] ignores it. */
    const val NO_SECTION = 0

    private val cookies = AtomicInteger()

    /** Opens [name] and returns the cookie to pass to [end], or [NO_SECTION] when tracing is off. */
    fun begin(name: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !Trace.isEnabled()) return NO_SECTION
        var cookie = cookies.incrementAndGet()
        if (cookie == NO_SECTION) cookie = cookies.incrementAndGet()
        Trace.beginAsyncSection(name, cookie)
        return cookie
    }

    /** Closes the section [begin] opened; safe to call with [NO_SECTION]. */
    fun end(name: String, cookie: Int) {
        if (cookie == NO_SECTION || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        Trace.endAsyncSection(name, cookie)
    }

    /** Runs [block] inside the [name] section, wherever it suspends and resumes. */
    suspend fun <T> section(name: String, block: suspend () -> T): T {
        val cookie = begin(name)
        return try {
            block()
        } finally {
            end(name, cookie)
        }
    }

    const val ACQUIRE_PERMIT = "Reader.AcquirePermit"
    const val DOWNLOAD = "Reader.Download"
    const val PREPARE = "Reader.Prepare"
    const val SUPERRESOLUTION = "Reader.SuperResolution"
    const val RESAMPLE = "Reader.Resample"
    const val DECODE_ASSET = "Reader.DecodeAsset"
}
