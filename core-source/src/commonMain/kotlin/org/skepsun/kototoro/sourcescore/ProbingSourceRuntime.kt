package org.skepsun.kototoro.sourcescore

import kotlinx.coroutines.currentCoroutineContext
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceChapterContent
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceProbeSink
import kotlin.time.TimeSource

/**
 * Reports how the reader's own requests to a source end, and changes nothing else about them: results and exceptions
 * pass through untouched, and calls without [ProbeOrigin.User] are not even timed.
 *
 * Wrap the runtime inside `SourceEndpoint`, where failures still have their original types. `by delegate` matters:
 * several [SourceRuntime] operations default to "unsupported", so a forgotten forward would switch them off.
 */
class ProbingSourceRuntime(
    private val delegate: SourceRuntime,
    private val sink: SourceProbeSink,
    /** The installed source behind a name; a list request carries only the name. Null leaves the request uncounted. */
    private val sourceOf: (String) -> SourceRef?,
    /** What a failure says about the source; null when it says nothing. */
    private val outcomeOf: (Throwable) -> SourceProbeOutcome? = SourceFailureAttribution::outcomeOf,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : SourceRuntime by delegate {

    /** Only the first batch counts: later pages repeat the same answer and would favour long scrolling. */
    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?): List<SourceContent> {
        if (offset != 0) return delegate.getList(sourceName, offset, order, filter)
        return measure({ sourceOf(sourceName) }, SourceOp.SEARCH, { result ->
            // A search may rightly find nothing; a site's unfiltered front page may not be empty.
            val isBrowsing = filter == null || filter.copy(query = filter.query?.ifBlank { null }) == SourceFilter()
            if (result.isEmpty() && isBrowsing) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
        }) { delegate.getList(sourceName, offset, order, filter) }
    }

    override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode): SourceContent {
        if (fetchMode == SourceDetailsFetchMode.CHAPTERS_REFRESH) {
            return measure({ content.source }, SourceOp.CHAPTERS, ::chaptersOutcome) { delegate.getDetails(content, fetchMode) }
        }
        val details = measure({ content.source }, SourceOp.DETAILS, { SourceProbeOutcome.OK }) {
            delegate.getDetails(content, fetchMode)
        }
        // The chapters came along with the details, so they have an outcome but no time of their own.
        if (isUserRequest()) {
            chaptersOutcome(details)?.let { report(content.source, SourceOp.CHAPTERS, it, latencyMillis = null) }
        }
        return details
    }

    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> =
        measure({ chapter.source }, SourceOp.CONTENT, { pages ->
            if (pages.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
        }) { delegate.getPages(chapter, nextChapterUrl) }

    /** Null means "no text, ask for pages": the [getPages] that follows is the attempt that counts. */
    override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?): SourceChapterContent? =
        measure({ chapter.source }, SourceOp.CONTENT, { content ->
            when {
                content == null -> null
                content.html.isBlank() && content.images.isEmpty() -> SourceProbeOutcome.EMPTY
                else -> SourceProbeOutcome.OK
            }
        }) { delegate.getChapterContent(chapter, nextChapterUrl) }

    /** A runtime that returned no chapter list at all did not claim the work has none. */
    private fun chaptersOutcome(content: SourceContent): SourceProbeOutcome? = content.chapters?.let {
        if (it.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
    }

    private suspend fun isUserRequest(): Boolean = currentCoroutineContext()[ProbeOrigin] == ProbeOrigin.User

    private suspend inline fun <T> measure(
        source: () -> SourceRef?,
        op: SourceOp,
        success: (T) -> SourceProbeOutcome?,
        request: () -> T,
    ): T {
        if (!isUserRequest()) return request()
        val start = timeSource.markNow()
        val result = try {
            request()
        } catch (error: Throwable) {
            runCatching { outcomeOf(error)?.let { report(source(), op, it, latencyMillis = null) } }
            throw error
        }
        val latency = start.elapsedNow().inWholeMilliseconds
        runCatching { success(result)?.let { report(source(), op, it, latency) } }
        return result
    }

    private fun report(source: SourceRef?, op: SourceOp, outcome: SourceProbeOutcome, latencyMillis: Long?) {
        if (source == null) return
        runCatching { sink.record(SourceProbeEvent(source.name, source.contentType, op, outcome, latencyMillis)) }
    }
}
