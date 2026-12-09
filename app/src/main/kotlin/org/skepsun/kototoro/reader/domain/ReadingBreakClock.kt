package org.skepsun.kototoro.reader.domain

/**
 * Counts continuous reading time for the break reminder. Time adds up across chapters, books and reader screens;
 * being away for [resetAfterMillis] counts as a break and starts over.
 */
class ReadingBreakClock(
    private val intervalMillis: Long = 60 * 60_000L,
    private val resetAfterMillis: Long = 5 * 60_000L,
) {
    private var readMillis = 0L
    private var resumedAt: Long? = null
    private var pausedAt: Long? = null

    fun resume(now: Long) {
        pausedAt?.let { if (now - it >= resetAfterMillis) readMillis = 0L }
        pausedAt = null
        resumedAt = now
    }

    fun pause(now: Long) {
        resumedAt?.let { readMillis += now - it }
        resumedAt = null
        pausedAt = now
    }

    /** True once per interval of reading; the count then starts again. */
    fun takeIfDue(now: Long): Boolean {
        val since = resumedAt ?: return false
        if (readMillis + (now - since) < intervalMillis) return false
        reset(now)
        return true
    }

    fun reset(now: Long) {
        readMillis = 0L
        if (resumedAt != null) resumedAt = now
    }
}
