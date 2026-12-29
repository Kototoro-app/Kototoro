package org.skepsun.kototoro.sourcescore

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceChapterContent
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceDescriptor
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceError
import org.skepsun.kototoro.core.source.SourceErrorCode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceFilterOptions
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRateLimitException
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRemoteException
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class ProbingSourceRuntimeTest {

    private val time = TestTimeSource()
    private val ref = SourceRef("MANGADEX", "en", "MANGA")
    private val work = SourceContent(1, "t", emptySet(), "u", "p", 0f, null, null, emptySet(), null, emptySet(), ref)
    private val chapter = SourceChapter(1, null, 1f, 0, "c", null, 0, null, ref)
    private val page = SourcePage(1, "p", null, ref)

    private var list = listOf(work)
    private var details = work.copy(chapters = listOf(chapter))
    private var pages = listOf(page)
    private var text: SourceChapterContent? = SourceChapterContent("<p>x</p>")
    private var failure: Throwable? = null

    private val delegate = object : SourceRuntime {
        private fun <T> answer(value: T): T {
            time += 250.milliseconds
            failure?.let { throw it }
            return value
        }
        override suspend fun getSources() = listOf(ref)
        override suspend fun describe(sourceName: String): SourceDescriptor = TODO()
        override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions = TODO()
        override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?) = answer(list)
        override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode) = answer(details)
        override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?) = answer(pages)
        override suspend fun getPageUrl(page: SourcePage) = page.url
        override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?) = answer(text)
        override suspend fun getRelated(content: SourceContent) = listOf(content)
        // Has a default in the interface: only delegation reaches this one.
        override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>) = 7
    }

    private val events = mutableListOf<SourceProbeEvent>()
    private val runtime = ProbingSourceRuntime(delegate, events::add, { ref.takeIf { r -> r.name == it } }, timeSource = time)

    private suspend fun recorded(block: suspend () -> Unit): List<Triple<SourceOp, SourceProbeOutcome, Long?>> {
        events.clear()
        withContext(ProbeOrigin.User) { runCatching { block() } }
        return events.map { Triple(it.op, it.outcome, it.latencyMillis) }
    }

    @Test
    fun `nothing is recorded without the reader's mark`() = runTest {
        suspend fun everything() {
            runtime.getList("MANGADEX", 0, null, null)
            runtime.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE)
            runtime.getDetails(work, SourceDetailsFetchMode.CHAPTERS_REFRESH)
            runtime.getPages(chapter, null)
            runtime.getChapterContent(chapter, null)
        }
        everything()
        failure = IllegalStateException("parse")
        runCatching { runtime.getPages(chapter, null) }
        assertEquals(emptyList<SourceProbeEvent>(), events)
        failure = null
        withContext(ProbeOrigin.User) { everything() }
        assertEquals(6, events.size)
    }

    @Test
    fun `marked operations report their outcome and time`() = runTest {
        val ok = SourceProbeOutcome.OK
        assertEquals(listOf(Triple(SourceOp.SEARCH, ok, 250L)), recorded { runtime.getList("MANGADEX", 0, null, null) })
        assertEquals(SourceProbeEvent("MANGADEX", "MANGA", SourceOp.SEARCH, ok, 250), events.single())
        assertEquals(
            listOf(Triple(SourceOp.DETAILS, ok, 250L), Triple(SourceOp.CHAPTERS, ok, null)),
            recorded { runtime.getDetails(work, SourceDetailsFetchMode.FORCE_REFRESH) },
        )
        assertEquals(
            listOf(Triple(SourceOp.CHAPTERS, ok, 250L)),
            recorded { runtime.getDetails(work, SourceDetailsFetchMode.CHAPTERS_REFRESH) },
        )
        assertEquals(listOf(Triple(SourceOp.CONTENT, ok, 250L)), recorded { runtime.getPages(chapter, null) })
        assertEquals(listOf(Triple(SourceOp.CONTENT, ok, 250L)), recorded { runtime.getChapterContent(chapter, null) })
    }

    @Test
    fun `empty answers are told apart from searches that found nothing`() = runTest {
        list = emptyList()
        val empty = SourceProbeOutcome.EMPTY
        assertEquals(empty, recorded { runtime.getList("MANGADEX", 0, null, null) }.single().second)
        assertEquals(empty, recorded { runtime.getList("MANGADEX", 0, null, SourceFilter(query = " ")) }.single().second)
        assertEquals(SourceProbeOutcome.OK, recorded { runtime.getList("MANGADEX", 0, null, SourceFilter(query = "x")) }.single().second)
        assertEquals(SourceProbeOutcome.OK, recorded { runtime.getList("MANGADEX", 0, null, SourceFilter(year = 2020)) }.single().second)
        details = work.copy(chapters = emptyList())
        assertEquals(
            listOf(SourceProbeOutcome.OK, empty),
            recorded { runtime.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE) }.map { it.second },
        )
        pages = emptyList()
        assertEquals(empty, recorded { runtime.getPages(chapter, null) }.single().second)
        text = SourceChapterContent(" ")
        assertEquals(empty, recorded { runtime.getChapterContent(chapter, null) }.single().second)
    }

    @Test
    fun `later batches, unknown sources and missing answers are left out`() = runTest {
        assertEquals(0, recorded { runtime.getList("MANGADEX", 20, null, null) }.size)
        assertEquals(0, recorded { runtime.getList("GONE", 0, null, null) }.size)
        text = null
        assertEquals(0, recorded { runtime.getChapterContent(chapter, null) }.size)
        details = work.copy(chapters = null)
        assertEquals(listOf(SourceOp.DETAILS), recorded { runtime.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE) }.map { it.first })
    }

    @Test
    fun `failures reach the caller unchanged and are counted once`() = runTest {
        val error = IllegalStateException("parse")
        failure = error
        val thrown = withContext(ProbeOrigin.User) {
            runCatching { runtime.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE) }.exceptionOrNull()
        }
        assertSame(error, thrown)
        // No chapters event: the failed details already said it.
        assertEquals(listOf(SourceProbeEvent("MANGADEX", "MANGA", SourceOp.DETAILS, SourceProbeOutcome.FAIL)), events)
    }

    @Test
    fun `a broken recorder or lookup changes neither result nor exception`() = runTest {
        val broken = ProbingSourceRuntime(delegate, { error("sink") }, { error("lookup") }, { error("classify") })
        withContext(ProbeOrigin.User) {
            assertSame(pages, broken.getPages(chapter, null))
            assertSame(list, broken.getList("MANGADEX", 0, null, null))
            assertSame(details, broken.getDetails(work, SourceDetailsFetchMode.ALLOW_CACHE))
            val error = IOException("down")
            failure = error
            assertSame(error, runCatching { broken.getPages(chapter, null) }.exceptionOrNull())
        }
    }

    @Test
    fun `operations with interface defaults still reach the runtime`() = runTest {
        assertEquals(7, runtime.importCookies("MANGADEX", "u", emptyList()))
    }

    @Test
    fun `only failures of the source itself count against it`() {
        fun outcome(error: Throwable) = SourceFailureAttribution.outcomeOf(error)
        fun remote(code: SourceErrorCode) = SourceRemoteException(SourceError(code, "m"))
        val ignored = listOf(
            CancellationException(), SourceRateLimitException(), IllegalStateException("HTTP error 429"),
            IllegalStateException("HTTP error 404"), IOException("Status=410"), SourceUnavailableException("x"),
            SourceOperationUnsupportedException(), UnsupportedOperationException(), NoClassDefFoundError("a/B"), NotImplementedError(),
            RuntimeException(LinkageError()), remote(SourceErrorCode.RATE_LIMITED), remote(SourceErrorCode.UNSUPPORTED_OPERATION),
            remote(SourceErrorCode.INVALID_ARGUMENT), remote(SourceErrorCode.SOURCE_UNAVAILABLE),
        )
        ignored.forEach { assertNull(outcome(it), it.toString()) }
        assertEquals(SourceProbeOutcome.CHALLENGE, outcome(IOException(SourceChallengeException("https://a.b/c"))))
        assertEquals(SourceProbeOutcome.CHALLENGE, outcome(remote(SourceErrorCode.CHALLENGE_REQUIRED)))
        assertEquals(SourceProbeOutcome.UNREACHABLE, outcome(RuntimeException(SocketTimeoutException())))
        assertEquals(SourceProbeOutcome.UNREACHABLE, outcome(remote(SourceErrorCode.RUNTIME_FAILURE)))
        assertEquals(SourceProbeOutcome.FAIL, outcome(IllegalStateException("HTTP error 503")))
        assertEquals(SourceProbeOutcome.FAIL, outcome(NullPointerException()))
        val loop = RuntimeException("a").also { a -> a.initCause(RuntimeException("b", a)) }
        assertTrue(outcome(loop) == SourceProbeOutcome.FAIL)
    }
}
