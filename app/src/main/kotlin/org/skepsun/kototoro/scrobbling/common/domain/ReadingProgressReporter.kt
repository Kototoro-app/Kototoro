package org.skepsun.kototoro.scrobbling.common.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeout
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.util.findById
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.common.data.PendingProgress
import org.skepsun.kototoro.scrobbling.common.data.REPORT_TIMEOUT_MS
import org.skepsun.kototoro.scrobbling.common.data.ReaderProgress
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Capture the link at the end of the history transaction, publish only after commit. A queue holds
 * absolute counts, never the chapter list. Counts subsume smaller counts on the same revision.
 * Simkl history adds individual episodes, so distinct episodes keep their own slots.
 * On overflow discard the oldest pending item. Reports are best effort, never replayed after process death.
 */
@Singleton
class ReadingProgressReporter internal constructor(
    trackers: List<ReaderProgress>,
    scope: CoroutineScope,
) {
    @Inject constructor(scrobblers: Set<@JvmSuppressWildcards Scrobbler>) : this(
        scrobblers.mapNotNull { it.readerProgress }, processLifecycleScope + Dispatchers.Default,
    )

    private val queues = trackers.associate { it.service.id to Queue(it, scope) }

    private class LastChapter(chapters: List<ContentChapter>, val id: Long, val number: Int) {
        val catalog = WeakReference(chapters)
    }

    @Volatile private var lastChapter: LastChapter? = null

    internal suspend fun snapshot(db: MangaDatabase, workId: Long): List<PendingProgress> {
        if (workId == 0L) return emptyList()
        val sessions = queues.mapNotNull { (id, queue) ->
            runCatchingCancellable { queue.tracker.session() }.getOrNull()?.let { id to it }
        }.toMap()
        if (sessions.isEmpty()) return emptyList()
        return db.getScrobblingDao().progressBindings(workId).mapNotNull { binding ->
            val session = sessions[binding.entry.scrobbler] ?: return@mapNotNull null
            PendingProgress(binding, session).takeIf { it.active }
        }
    }

    internal fun report(pending: List<PendingProgress>, manga: Content, chapterId: Long) {
        if (pending.isEmpty()) return
        val chapters = manga.chapters ?: return
        // Repeated saves from the same immutable catalog should not rescan a long series on every page.
        val last = lastChapter
        val number = if (last != null && last.id == chapterId && last.catalog.get() === chapters) last.number else {
            val chapter = chapters.findById(chapterId) ?: return
            resolveAbsoluteChapterNumber(chapters, chapter).also { lastChapter = LastChapter(chapters, chapterId, it) }
        }
        for (report in pending) {
            val entry = report.binding.entry
            if (report.active && number > entry.chapter) queues[entry.scrobbler]?.add(report, number)
        }
    }

    private class Queue(val tracker: ReaderProgress, private val scope: CoroutineScope) {
        private val waiting = linkedMapOf<Pair<Long, Int>, Pair<PendingProgress, Int>>()
        private val ready = Channel<Unit>(Channel.CONFLATED)

        init {
            scope.launch {
                for (signal in ready) {
                    while (isActive) {
                        val (report, number) = synchronized(waiting) {
                            val key = waiting.keys.firstOrNull()
                            waiting.remove(key)
                        } ?: break
                        if (!report.active) continue
                        try {
                            // Bound the entire report. The shared client allows 300s per HTTP call.
                            withTimeout(REPORT_TIMEOUT_MS) { tracker.dispatch(report, number) }
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (report.active) e.printStackTraceDebug()
                        }
                    }
                }
            }.invokeOnCompletion {
                ready.close()
                synchronized(waiting) { waiting.clear() }
            }
        }

        fun add(report: PendingProgress, number: Int) = synchronized(waiting) {
            if (!scope.isActive || !report.active) return@synchronized
            val episode = if (tracker.service == ScrobblerService.SIMKL) number else 0
            val key = report.binding.entry.mangaId to episode
            val previous = waiting[key]
            if (previous != null && previous.first.active && previous.second >= number) return@synchronized
            waiting[key] = report to number
            if (waiting.size > 64) waiting.remove(waiting.keys.first())
            ready.trySend(Unit)
            Unit
        }
    }
}
