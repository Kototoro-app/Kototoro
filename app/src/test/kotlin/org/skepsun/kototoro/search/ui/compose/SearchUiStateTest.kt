package org.skepsun.kototoro.search.ui.compose

import androidx.compose.runtime.saveable.SaverScope
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.ui.multi.SearchResultsListModel
import org.skepsun.kototoro.search.ui.multi.SearchResultsState
import java.io.IOException

class SearchUiStateTest {

    private val values = SearchAdvancedValues(author = " Oda ", tags = "action, -horror")

    @Test
    fun `filled criteria apply to a search whatever the panel shows`() {
        val request = resolveSearchRequest(" one piece ", values, SearchKind.SIMPLE)
        assertEquals(SearchKind.ADVANCED, request.kind)
        assertEquals(
            AdvancedSearchParams(query = "one piece", author = "Oda", tags = "action, -horror"),
            request.advanced,
        )
    }

    @Test
    fun `criteria alone are enough to search`() {
        assertFalse(resolveSearchRequest("", values, SearchKind.SIMPLE).isEmpty)
        assertTrue(resolveSearchRequest(" ", SearchAdvancedValues(title = " "), SearchKind.ADVANCED).isEmpty)
    }

    @Test
    fun `removing the last criterion returns to a plain search`() {
        val cleared = values.with(SearchAdvancedField.AUTHOR, "").with(SearchAdvancedField.TAGS, "")
        val request = resolveSearchRequest("q", cleared, SearchKind.ADVANCED)
        assertEquals(SearchKind.SIMPLE, request.kind)
        assertNull(request.advanced)
    }

    @Test
    fun `removing one criterion keeps the others`() {
        val remaining = values.with(SearchAdvancedField.AUTHOR, "")
        assertEquals(listOf(SearchAdvancedField.TAGS), remaining.activeFields)
        assertEquals("action, -horror", remaining.tags)
    }

    @Test
    fun `an author suggestion keeps the other criteria and becomes the author`() {
        val request = resolveSearchRequest("Toriyama", values, SearchKind.SIMPLE, SearchKind.AUTHOR)
        assertEquals(SearchKind.ADVANCED, request.kind)
        assertEquals(AdvancedSearchParams(author = "Toriyama", tags = "action, -horror"), request.advanced)
        assertEquals(
            SearchKind.AUTHOR,
            resolveSearchRequest("Toriyama", SearchAdvancedValues(), SearchKind.SIMPLE, SearchKind.AUTHOR).kind,
        )
    }

    @Test
    fun `an advanced search opens with its criteria and they survive saving`() {
        val opened = SearchAdvancedValues.from(AdvancedSearchParams(title = "t", author = "a", tags = "g"))
        assertEquals(SearchAdvancedValues(title = "t", author = "a", tags = "g"), opened)
        val saved = with(SearchAdvancedValues.Saver) { SaverScope { true }.save(opened) }!!
        assertEquals(opened, SearchAdvancedValues.Saver.restore(saved))
    }

    @Test
    fun `the card is hidden only for a finished search with nothing to report`() {
        assertNull(searchStatusModel(SearchResultsState(), 0))
        assertNull(searchStatusModel(SearchResultsState(totalSources = 5, completedSources = 5), 0))
        assertEquals(
            true,
            searchStatusModel(SearchResultsState(sections = listOf(failed("a"))), 0)?.showRetry,
        )
    }

    @Test
    fun `a starting search prepares sources and a running one reports progress without retry`() {
        val starting = searchStatusModel(SearchResultsState(isSearching = true), 0)!!
        assertEquals(SearchStatusTitle.Starting, starting.title)
        assertEquals(SearchStatusDetail.Preparing, starting.detail)
        assertNull(starting.progress)

        val running = searchStatusModel(
            SearchResultsState(
                sections = listOf(failed("a")),
                isSearching = true,
                completedSources = 15,
                totalSources = 60,
            ),
            42,
        )!!
        assertEquals(SearchStatusTitle.ResultsSoFar(42), running.title)
        assertEquals(SearchStatusDetail.Progress(15, 60, 1), running.detail)
        assertEquals(0.25f, running.progress)
        assertFalse(running.showRetry)
    }

    @Test
    fun `refreshing does not count the previous search's failures`() {
        val model = searchStatusModel(
            SearchResultsState(sections = listOf(failed("a")), isSearching = true, isRefreshing = true, totalSources = 6),
            3,
        )!!
        assertEquals(SearchStatusTitle.Refreshing, model.title)
        assertEquals(SearchStatusDetail.Progress(0, 6, 0), model.detail)
    }

    @Test
    fun `a finished search offers retry only when something failed`() {
        val done = searchStatusModel(SearchResultsState(completedSources = 60, totalSources = 60), 128)!!
        assertEquals(SearchStatusIndicator.DONE, done.indicator)
        assertEquals(SearchStatusDetail.Searched(60), done.detail)
        assertFalse(done.showRetry)

        val partial = searchStatusModel(
            SearchResultsState(sections = listOf(failed("a"), failed("b")), completedSources = 60, totalSources = 60),
            128,
        )!!
        assertEquals(SearchStatusIndicator.WARNING, partial.indicator)
        assertEquals(SearchStatusDetail.Progress(60, 60, 2), partial.detail)
        assertTrue(partial.showRetry)
    }

    @Test
    fun `retrying counts the sources still to retry and keeps the search totals for afterwards`() {
        val retrying = SearchResultsState(
            sections = listOf(failed("a"), failed("b")),
            isSearching = true,
            completedSources = 60,
            totalSources = 60,
            retryingSectionKeys = setOf("b"),
            retryTotal = 2,
        )
        val model = searchStatusModel(retrying, 128)!!
        assertEquals(SearchStatusTitle.Results(128), model.title)
        assertEquals(SearchStatusDetail.Retrying(1), model.detail)
        assertEquals(0.5f, model.progress)
        assertFalse(model.showRetry)
        assertEquals(
            SearchStatusDetail.Progress(60, 60, 2),
            searchStatusModel(retrying.finished(), 128)?.detail,
        )
    }

    @Test
    fun `retry moves to its own row for narrow text or large fonts`() {
        assertFalse(searchStatusRetryNeedsOwnRow(210f, 1f))
        assertTrue(searchStatusRetryNeedsOwnRow(179f, 1f))
        assertTrue(searchStatusRetryNeedsOwnRow(300f, 1.3f))
    }

    @Test
    fun `an empty answer thrown by a source is not styled as an error`() {
        assertTrue(isNoResultsError(RuntimeException("没有找到相关漫画")))
        assertTrue(isNoResultsError(RuntimeException("No results found")))
        assertFalse(isNoResultsError(IOException("HTTP error 403")))
        assertFalse(isNoResultsError(IOException()))
    }

    private fun failed(name: String) = SearchResultsListModel(
        titleResId = 0,
        source = object : ContentSource {
            override val name = name
            override val locale = ""
            override val contentType = ContentType.MANGA
        },
        listFilter = null,
        sortOrder = null,
        list = emptyList(),
        error = mockk<IOException>(),
    )
}
