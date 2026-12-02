package org.skepsun.kototoro.reader.domain

import android.os.Build
import android.os.Trace

/**
 * Named sections for the page-loading path (readiness item H0 of
 * `docs/architecture/renderer-engine-review-2026-12.md`).
 *
 * Why this exists: the reader had system traces for tile session teardown (`Reader.TileSessionClose`) and for a
 * close lock, but **none** along the path a page actually takes — acquire permit, download, decode, scale,
 * super-resolution, encode, present. Without those sections a slow chapter cannot be attributed to the network or
 * to the decoder, so every performance claim is a guess. These sections cost nothing when tracing is off
 * (`Trace.beginSection` is a no-op then) and are what `TraceSectionMetric` in `:macrobenchmark` reads.
 *
 * Naming: `Reader.<Phase>`, matching the existing `Reader.TileSessionClose` /
 * `Reader.SessionCloseWriteLock` sections so a capture groups them together.
 */
internal object ReaderPhaseTrace {

    /** Whether sections are worth opening at all on this device. */
    val enabled: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Trace.isEnabled()

    inline fun <T> section(name: String, block: () -> T): T {
        if (!enabled) return block()
        Trace.beginSection(name)
        return try {
            block()
        } finally {
            Trace.endSection()
        }
    }

    /** Suspending variant: the same section, without forcing the caller to nest lambdas by hand. */
    suspend inline fun <T> sectionSuspend(name: String, crossinline block: suspend () -> T): T {
        if (!enabled) return block()
        Trace.beginSection(name)
        return try {
            block()
        } finally {
            Trace.endSection()
        }
    }

    /**
     * Opens a section whose end is not in the same scope (a task that completes later, e.g. a download deferred).
     * Returns `false` when nothing was opened, so the caller can skip the matching [end].
     */
    fun begin(name: String): Boolean {
        if (!enabled) return false
        Trace.beginSection(name)
        return true
    }

    fun end(opened: Boolean) {
        if (opened) Trace.endSection()
    }

    const val ACQUIRE_PERMIT = "Reader.AcquirePermit"
    const val DOWNLOAD = "Reader.Download"
    const val PREPARE = "Reader.Prepare"
    const val SUPERRESOLUTION = "Reader.SuperResolution"
    const val TRANSLATION_SCHEDULE = "Reader.TranslationSchedule"
    const val PRESENT = "Reader.Present"
}
