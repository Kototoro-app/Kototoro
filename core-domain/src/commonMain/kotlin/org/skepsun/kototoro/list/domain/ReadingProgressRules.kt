package org.skepsun.kototoro.list.domain

/** Completion threshold shared by history filtering and the Android progress indicator. */
fun isReadingCompleted(percent: Float): Boolean = percent >= 0.99999f

/**
 * Overall progress of a title while the reader sits on [pageIndex] of [pagesCount] inside the chapter at
 * [chapterIndex] of [chaptersCount].
 *
 * The last page of the last chapter is pinned to 100%: multiplying float chapter weights otherwise lands a
 * completed read at 99.x%, which leaves the title neither completed nor marked as read (issue #750).
 *
 * Returns [ReadingProgress.PROGRESS_NONE] when the reader cannot tell where it is.
 */
fun readingProgressOf(
    chapterIndex: Int,
    chaptersCount: Int,
    pageIndex: Int,
    pagesCount: Int,
): Float {
    if (chaptersCount <= 0 || pagesCount <= 0 || chapterIndex < 0) {
        return ReadingProgress.PROGRESS_NONE
    }
    if (chapterIndex >= chaptersCount - 1 && pageIndex >= pagesCount - 1) {
        return ReadingProgress.PROGRESS_COMPLETED
    }
    val pagePercent = (pageIndex + 1) / pagesCount.toFloat()
    val perChapter = 1f / chaptersCount
    return perChapter * chapterIndex + perChapter * pagePercent
}

/**
 * How far into an episode, in percent of its duration, it counts as watched: what remains is typically the ending
 * credits. The user picks the value; the top of [VIDEO_WATCHED_THRESHOLD_RANGE] leaves only a full playback.
 */
const val VIDEO_WATCHED_THRESHOLD_DEFAULT = 90
val VIDEO_WATCHED_THRESHOLD_RANGE: IntRange = 70..100

/** Progress inside one episode as recorded in history; snaps to 1 from [thresholdPercent] of the duration on. */
fun videoEpisodeProgress(
    positionMs: Long,
    durationMs: Long,
    thresholdPercent: Int = VIDEO_WATCHED_THRESHOLD_DEFAULT,
): Float {
    if (durationMs <= 0L) return 0f
    val fraction = positionMs.toDouble() / durationMs
    val threshold = thresholdPercent.coerceIn(VIDEO_WATCHED_THRESHOLD_RANGE) / 100.0
    return if (fraction >= threshold) 1f else fraction.coerceAtLeast(0.0).toFloat()
}
