package org.skepsun.kototoro.history.domain

import org.skepsun.kototoro.list.domain.ReadingProgress
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus

/**
 * Statuses the user never picked by hand, so finishing a title may upgrade them to [ScrobblingStatus.COMPLETED].
 * Everything else (ON_HOLD, DROPPED, RE_READING, COMPLETED) is a deliberate choice and must survive.
 */
private val AUTO_COMPLETABLE_STATUSES: Set<ScrobblingStatus?> = setOf(
    null,
    ScrobblingStatus.PLANNED,
    ScrobblingStatus.READING,
)

/**
 * The reading status to store after the reader reached [percent], or `null` when nothing should change.
 * A known ongoing publication can be caught up without being finished. Unknown publication state
 * retains the existing read-through behavior. Explicitly chosen statuses are never cleared.
 *
 * Pure on purpose: the repositories only talk to the database, the whole decision lives here (issue #750).
 */
fun readingStatusAfterCompletion(
    current: ScrobblingStatus?,
    percent: Float,
    enabled: Boolean,
    publicationState: ContentState? = null,
): ScrobblingStatus? {
    if (!enabled || !ReadingProgress.isCompleted(percent) || publicationState == ContentState.ONGOING) {
        return null
    }
    return if (current in AUTO_COMPLETABLE_STATUSES) ScrobblingStatus.COMPLETED else null
}
