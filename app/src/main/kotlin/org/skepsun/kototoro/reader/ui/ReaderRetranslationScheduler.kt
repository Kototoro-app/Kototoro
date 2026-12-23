package org.skepsun.kototoro.reader.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.skepsun.kototoro.parsers.model.ContentPage

/**
 * Tracks chapter/batch retranslations separately from single-page retries so retrying one page never cancels
 * an in-flight chapter job (or a retry for a different page).
 *
 * Replaced jobs stay tracked until completion so a third replacement arriving while the second is still
 * joining the first still waits for the first job's cleanup to finish before starting new work.
 */
internal class ReaderRetranslationScheduler(
    private val launch: (start: CoroutineStart, block: suspend CoroutineScope.() -> Unit) -> Job,
    private val canContinue: () -> Boolean,
    private val retranslatePage: suspend (ContentPage) -> Unit,
) {
    private val lock = Any()
    private val activeBatchJobs = LinkedHashSet<Job>()
    private val activePageJobs = HashMap<Long, LinkedHashSet<Job>>()

    fun scheduleBatch(pages: List<ContentPage>, onStart: () -> Unit = {}): Job? {
        if (pages.isEmpty()) return null
        val job: Job
        val previousJobs: List<Job>
        synchronized(lock) {
            previousJobs = buildList {
                addAll(activeBatchJobs)
                activePageJobs.values.forEach(::addAll)
            }
            job = launch(CoroutineStart.LAZY) {
                previousJobs.forEach { it.join() }
                ensureActive()
                if (!canContinue()) return@launch
                onStart()
                for (page in pages) {
                    ensureActive()
                    if (!canContinue()) break
                    retranslatePage(page)
                }
            }
            activeBatchJobs += job
            // Cancel replaced jobs synchronously after installing the new job so callbacks cannot drop it
            // and no old job leaks if the replacement is cancelled before starting.
            previousJobs.forEach(Job::cancel)
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                activeBatchJobs.remove(job)
            }
        }
        job.start()
        return job
    }

    fun schedulePage(page: ContentPage, onStart: () -> Unit = {}): Job {
        val job: Job
        val previousJobs: List<Job>
        synchronized(lock) {
            previousJobs = activePageJobs[page.id]?.toList().orEmpty()
            job = launch(CoroutineStart.LAZY) {
                previousJobs.forEach { it.join() }
                ensureActive()
                if (!canContinue()) return@launch
                onStart()
                retranslatePage(page)
            }
            activePageJobs.getOrPut(page.id) { LinkedHashSet() } += job
            previousJobs.forEach(Job::cancel)
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                val jobs = activePageJobs[page.id] ?: return@synchronized
                jobs.remove(job)
                if (jobs.isEmpty()) activePageJobs.remove(page.id)
            }
        }
        job.start()
        return job
    }

    fun cancelAll() {
        val jobs = synchronized(lock) {
            buildList {
                addAll(activeBatchJobs)
                activePageJobs.values.forEach(::addAll)
            }
        }
        jobs.forEach(Job::cancel)
    }
}
