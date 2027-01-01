package org.skepsun.kototoro.scrobbling.common.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.parsers.model.Content
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells the linked trackers about reading progress, apart from the save that caused it. A tracking site may take a
 * minute to answer or never do so, and neither the reader nor the database may wait for that.
 *
 * Every tracker gets its reports one at a time and in the order they were made, without waiting for the other trackers.
 */
@Singleton
class ReadingProgressReporter @Inject constructor(
    scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queues = scrobblers.map(::Queue)

    /** Returns at once. [manga] carries the ID its history row is stored under. */
    fun report(manga: Content, chapterId: Long) = queues.forEach { it.add(manga, chapterId) }

    private inner class Queue(private val scrobbler: Scrobbler) {

        private val waiting = LinkedHashMap<Pair<Long, Long>, Content>()
        private var isRunning = false

        fun add(manga: Content, chapterId: Long) {
            val mustStart = synchronized(waiting) {
                // Every page turn reports its chapter again: one waiting report of it is enough, behind all others.
                val key = manga.id to chapterId
                waiting.remove(key)
                waiting[key] = manga
                !isRunning.also { isRunning = true }
            }
            if (mustStart) scope.launch { run() }
        }

        private suspend fun run() {
            while (true) {
                val (key, manga) = synchronized(waiting) {
                    val next = waiting.entries.firstOrNull()?.toPair()
                    if (next == null) isRunning = false else waiting.remove(next.first)
                    next
                } ?: return
                try {
                    scrobbler.tryScrobble(manga, chapterId = key.second)
                } catch (e: Exception) {
                    // A timeout inside a tracker counts as a cancellation. It must not end the queue.
                    e.printStackTraceDebug()
                }
            }
        }
    }
}
