package org.skepsun.kototoro.core.util

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen

/**
 * Re-subscribes to a Room-backed flow that failed with an [IllegalStateException] while reading its rows.
 *
 * Android's cursor window can be lost under a query that is still being read ("Couldn't read row N, col 0 from
 * CursorWindow") when the tables it reads are written at the same moment, for example while the player saves history
 * progress. The next read succeeds, but a flow shared into a view model scope has no handler, so the first failure
 * takes the whole app down. Other failures, and a failure that persists past [maxAttempts] retries, still propagate.
 */
fun <T> Flow<T>.retryTransientReadFailures(maxAttempts: Int = 3, delayMs: Long = 250L): Flow<T> =
    retryWhen { cause, attempt ->
        if (cause is IllegalStateException && attempt < maxAttempts) {
            delay(delayMs * (attempt + 1))
            true
        } else {
            false
        }
    }
