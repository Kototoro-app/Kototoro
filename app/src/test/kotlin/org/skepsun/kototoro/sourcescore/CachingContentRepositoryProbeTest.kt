package org.skepsun.kototoro.sourcescore

import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.UnknownHostException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceProbeSink

class CachingContentRepositoryProbeTest {

    private val site = object : ContentSource {
        override val name = "SITE"
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }

    private val events = java.util.concurrent.CopyOnWriteArrayList<SourceProbeEvent>()
    private val sink = object : SourceProbeSink {
        override fun record(event: SourceProbeEvent) {
            events += event
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache = mockk<MemoryContentCache>(relaxed = true)

    @org.junit.jupiter.api.BeforeEach
    fun clearCaches() {
        coEvery { cache.getDetails(site, any()) } returns null
        coEvery { cache.getPages(site, any()) } returns null
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    private var networkValidated = true
    private var loginRequired = false
    private val tracker = SourceProbeTracker(sink, { networkValidated })

    private fun content(chapters: List<ContentChapter>? = listOf(chapter())) = Content(
        id = 1L,
        title = "Work",
        altTitles = emptySet(),
        url = "/work/1",
        publicUrl = "https://example.test/work/1",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        largeCoverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        description = null,
        chapters = chapters,
        source = site,
    )

    private fun chapter() = ContentChapter(
        id = 10L,
        title = "Chapter 1",
        number = 1f,
        volume = 0,
        url = "/chapter/10",
        scanlator = null,
        uploadDate = 0L,
        branch = null,
        source = site,
    )

    private fun page() = ContentPage(
        id = 100L,
        url = "https://example.test/1.jpg",
        preview = null,
        source = site,
    )

    private inner class FakeRepository(
        private val eligible: () -> Boolean = { true },
        private val detailsResult: suspend (Content) -> Content = { it },
        private val pagesResult: suspend (ContentChapter) -> List<ContentPage> = { listOf(page()) },
    ) : CachingContentRepository(cache, tracker, scope) {
        override val source: ContentSource = site
        override val sortOrders: Set<SortOrder> = emptySet()
        override var defaultSortOrder: SortOrder = SortOrder.POPULARITY
        override val filterCapabilities: ContentListFilterCapabilities = mockk(relaxed = true)
        override suspend fun getList(offset: Int, order: SortOrder?, filter: ContentListFilter?): List<Content> = emptyList()
        override suspend fun getPageUrl(page: ContentPage): String = page.url
        override suspend fun getFilterOptions(): ContentListFilterOptions = mockk(relaxed = true)
        override suspend fun getDetailsImpl(manga: Content): Content = detailsResult(manga)
        override suspend fun getPagesImpl(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> =
            pagesResult(chapter)
        override suspend fun getRelatedContentImpl(seed: Content): List<Content> = emptyList()
        override fun isProbeEligible(): Boolean = eligible()
        override fun mayRequireLogin(): Boolean = loginRequired
        fun links(upstream: Flow<String>): Flow<String> = measureContentFlow(upstream) { it.isNotBlank() }

        suspend fun measureChapterContent(chapter: ContentChapter): List<ContentPage> =
            measureContent({ pages ->
                if (pages.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
            }) { getPages(chapter) }
    }

    private fun outcomes(op: SourceOp) = events.filter { it.op == op }.map { it.outcome }

    @Test
    fun `no origin records nothing`() = runBlocking {
        val repo = FakeRepository()
        repo.getDetails(content())
        repo.getPages(chapter(), null)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `details records details and derived chapters once`() = runBlocking {
        val repo = FakeRepository()
        withContext(ProbeOrigin.User) { repo.getDetails(content()) }
        assertEquals(listOf(SourceProbeOutcome.OK), outcomes(SourceOp.DETAILS))
        assertEquals(listOf(SourceProbeOutcome.OK), outcomes(SourceOp.CHAPTERS))
    }

    @Test
    fun `empty chapters derive EMPTY and a null chapter list records nothing for chapters`() = runBlocking {
        val repo = FakeRepository()
        withContext(ProbeOrigin.User) { repo.getDetails(content(chapters = emptyList())) }
        assertEquals(listOf(SourceProbeOutcome.EMPTY), outcomes(SourceOp.CHAPTERS))
        events.clear()
        withContext(ProbeOrigin.User) { repo.getDetails(content(chapters = null)) }
        assertEquals(emptyList<SourceProbeOutcome>(), outcomes(SourceOp.CHAPTERS))
    }

    @Test
    fun `chapters refresh uses the chapters op`() = runBlocking {
        val repo = FakeRepository()
        withContext(ProbeOrigin.User) {
            repo.getDetails(content(), ContentRepository.DetailsFetchMode.CHAPTERS_REFRESH)
        }
        assertEquals(listOf(SourceProbeOutcome.OK), outcomes(SourceOp.CHAPTERS))
        assertTrue(outcomes(SourceOp.DETAILS).isEmpty())
    }

    @Test
    fun `pages record content OK, EMPTY and failures`() = runBlocking {
        val ok = FakeRepository()
        withContext(ProbeOrigin.User) { ok.getPages(chapter(), null) }
        assertEquals(listOf(SourceProbeOutcome.OK), outcomes(SourceOp.CONTENT))
        events.clear()

        val empty = FakeRepository(pagesResult = { emptyList() })
        withContext(ProbeOrigin.User) { empty.getPages(chapter(), null) }
        assertEquals(listOf(SourceProbeOutcome.EMPTY), outcomes(SourceOp.CONTENT))
        events.clear()

        val failing = FakeRepository(pagesResult = { throw IllegalStateException("parse") })
        runCatching {
            withContext(ProbeOrigin.User) { failing.getPages(chapter(), null) }
        }
        assertEquals(listOf(SourceProbeOutcome.FAIL), outcomes(SourceOp.CONTENT))
    }

    @Test
    fun `network failures depend on validated network`() = runBlocking {
        val repo = FakeRepository(pagesResult = { throw UnknownHostException("down") })
        networkValidated = true
        runCatching { withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) } }
        assertEquals(listOf(SourceProbeOutcome.UNREACHABLE), outcomes(SourceOp.CONTENT))
        events.clear()
        networkValidated = false
        runCatching { withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) } }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `cache hits are not probes`() = runBlocking {
        val repo = FakeRepository()
        coEvery { cache.getPages(site, any()) } returns listOf(page())
        withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `ineligible ecosystems are never measured`() = runBlocking {
        val repo = FakeRepository(eligible = { false })
        withContext(ProbeOrigin.User) {
            repo.getDetails(content())
            repo.getPages(chapter(), null)
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `measured chapter content suppresses inner page probes`() = runBlocking {
        val repo = FakeRepository()
        withContext(ProbeOrigin.User) { repo.measureChapterContent(chapter()) }
        assertEquals(listOf(SourceProbeOutcome.OK), outcomes(SourceOp.CONTENT))
        assertEquals(1, events.size)
    }

    @Test
    fun `a source that moves away during the request is not measured`() = runBlocking {
        var isAtHome = true
        val repo = FakeRepository(eligible = { isAtHome }, detailsResult = { isAtHome = false; it })
        withContext(ProbeOrigin.User) { repo.getDetails(content()) }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a browser check the reader could pass by signing in is not the source's failure`() = runBlocking {
        val repo = FakeRepository(pagesResult = { throw InteractiveActionRequiredException(site, "https://example.test") })
        runCatching { withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) } }
        assertEquals(listOf(SourceProbeOutcome.CHALLENGE), outcomes(SourceOp.CONTENT))
        events.clear()
        loginRequired = true
        runCatching { withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) } }
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a failure the repository answered with an empty list still counts as one`() = runBlocking {
        val repo = FakeRepository(pagesResult = {
            SwallowedProbeFailure.report(IllegalStateException("parse"))
            emptyList()
        })
        withContext(ProbeOrigin.User) { repo.getPages(chapter(), null) }
        assertEquals(listOf(SourceProbeOutcome.FAIL), outcomes(SourceOp.CONTENT))
    }

    @Test
    fun `text and its fallback are one operation with the last word`() = runBlocking {
        var pages: suspend (ContentChapter) -> List<ContentPage> = { error("no text") }
        val repo = FakeRepository(pagesResult = { pages(it) })
        suspend fun open(fallback: suspend (ContentChapter) -> List<ContentPage>) = withContext(ProbeOrigin.User) {
            ContentProbeOperation.run {
                pages = { error("no text") }
                runCatching { repo.measureChapterContent(chapter()) }
                pages = fallback
                runCatching { repo.getPages(chapter(), null) }
            }
        }
        open { listOf(page()) }
        assertEquals(listOf(SourceProbeOutcome.OK), events.map { it.outcome })
        events.clear()
        open { emptyList() }
        assertEquals(listOf(SourceProbeOutcome.EMPTY), events.map { it.outcome })
        events.clear()
        open { error("no pages either") }
        assertEquals(listOf(SourceProbeOutcome.FAIL), events.map { it.outcome })
    }

    @Test
    fun `leaving a chapter that has not arrived says nothing`() = runBlocking {
        val repo = FakeRepository(pagesResult = { error("broken") })
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default + ProbeOrigin.User) {
            ContentProbeOperation.run {
                runCatching { repo.getPages(chapter(), null) }
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a stream of links is one operation`() = runBlocking {
        val repo = FakeRepository()
        withContext(ProbeOrigin.User) {
            repo.links(flowOf("", "a", "b")).collect {}
            assertEquals(listOf(SourceProbeOutcome.OK), events.map { it.outcome })
            events.clear()
            repo.links(flowOf("", " ")).collect {}
            assertEquals(listOf(SourceProbeOutcome.EMPTY), events.map { it.outcome })
            events.clear()
            runCatching { repo.links(flow { error("broken") }).collect {} }
            assertEquals(listOf(SourceProbeOutcome.FAIL), events.map { it.outcome })
            events.clear()
            // The player failing, or the reader leaving, is not the source.
            runCatching { repo.links(flowOf("", "a")).collect { error("player") } }
            withTimeoutOrNull(50) { repo.links(flow { awaitCancellation() }).collect {} }
            assertTrue(events.isEmpty())
        }
        repo.links(flowOf("a")).collect {}
        assertTrue(events.isEmpty(), "nobody asked")
    }
}
